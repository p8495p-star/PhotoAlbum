package ru.photoframe.tv;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

final class LocalHttpServer {
    static final int PORT = 8765;
    private final Context context;
    private final SharedPreferences prefs;
    private final String deviceId;
    private final String pin;
    private volatile boolean running;
    private ServerSocket server;
    private Thread acceptThread;
    private int pinFailures = 0;
    private long pinLockUntil = 0L;
    private final Runnable onPaired;

    LocalHttpServer(Context context, String deviceId, String pin, Runnable onPaired) {
        this.context = context.getApplicationContext();
        this.prefs = this.context.getSharedPreferences("photo_frame_pairing", Context.MODE_PRIVATE);
        this.deviceId = deviceId;
        this.pin = pin;
        this.onPaired = onPaired;
    }

    void start() throws Exception {
        if (running) return;
        server = new ServerSocket(PORT, 20);
        running = true;
        acceptThread = new Thread(() -> {
            while (running) {
                try {
                    Socket socket = server.accept();
                    socket.setSoTimeout(180000);
                    new Thread(() -> handle(socket), "PhotoFrame-HTTP").start();
                } catch (Exception e) {
                    if (running) android.util.Log.e("PhotoFrame", "HTTP accept failed", e);
                }
            }
        }, "PhotoFrame-HTTP-Accept");
        acceptThread.start();
    }

    void stop() {
        running = false;
        try { if (server != null) server.close(); } catch (Exception ignored) { }
    }

    private void handle(Socket socket) {
        try (Socket s = socket) {
            InputStream in = s.getInputStream();
            OutputStream out = new BufferedOutputStream(s.getOutputStream());
            String requestLine = readLine(in);
            if (requestLine == null || requestLine.trim().isEmpty()) return;
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) { respond(out, 400, "Bad Request", "{}"); return; }
            String method = parts[0].toUpperCase(Locale.ROOT);
            String path = parts[1];
            Map<String, String> headers = new HashMap<>();
            String line;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                int colon = line.indexOf(':');
                if (colon > 0) headers.put(line.substring(0, colon).trim().toLowerCase(Locale.ROOT), line.substring(colon + 1).trim());
            }
            String route = path.split("\\?", 2)[0];
            Map<String, String> query = parseQuery(path);
            if ("GET".equals(method) && "/api/info".equals(route)) {
                JSONObject info = new JSONObject();
                info.put("deviceId", deviceId);
                info.put("deviceName", android.os.Build.MODEL == null ? "Android TV" : android.os.Build.MODEL);
                info.put("pinRequired", prefs.getAll().isEmpty());
                respond(out, 200, "OK", info.toString());
                return;
            }
            if ("GET".equals(method) && "/api/pair".equals(route)) {
                long now = System.currentTimeMillis();
                if (now < pinLockUntil) {
                    respond(out, 429, "Too Many Requests", "{\"error\":\"Слишком много попыток. Попробуй через минуту.\"}");
                    return;
                }
                if (!pin.equals(query.get("pin"))) {
                    pinFailures++;
                    if (pinFailures >= 5) {
                        pinFailures = 0;
                        pinLockUntil = now + 60000L;
                    }
                    respond(out, 403, "Forbidden", "{\"error\":\"Неверный код\"}");
                    return;
                }
                pinFailures = 0;
                String phoneId = query.get("deviceId");
                if (phoneId == null || phoneId.length() > 128) { respond(out, 400, "Bad Request", "{\"error\":\"Не указан телефон\"}"); return; }
                String token = UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "");
                prefs.edit().putString("phone_" + phoneId, token).apply();
                if (onPaired != null) new android.os.Handler(android.os.Looper.getMainLooper()).post(onPaired);
                JSONObject result = new JSONObject();
                result.put("token", token);
                result.put("deviceId", deviceId);
                respond(out, 200, "OK", result.toString());
                return;
            }
            if (route.startsWith("/api/") && !authorized(headers.get("x-frame-token"))) {
                respond(out, 401, "Unauthorized", "{\"error\":\"Сначала сопрягите телефон с ТВ\"}");
                return;
            }
            if ("POST".equals(method) && "/api/upload".equals(route)) {
                String kind = headers.get("x-file-kind");
                if (!"photo".equals(kind) && !"video".equals(kind) && !"music".equals(kind) && !"playlist".equals(kind)) {
                    respond(out, 400, "Bad Request", "{\"error\":\"Неизвестный тип файла\"}");
                    return;
                }
                long length = parseLong(headers.get("content-length"), -1);
                if (length < 0 || length > 4L * 1024 * 1024 * 1024) {
                    respond(out, 413, "Payload Too Large", "{\"error\":\"Некорректный размер файла\"}");
                    return;
                }
                String rawName = headers.get("x-file-name");
                String name = safeName(decode(rawName == null ? "media_" + System.currentTimeMillis() : rawName));
                File folder = new File(new File(context.getFilesDir(), "media"), kind);
                if (!folder.exists() && !folder.mkdirs()) { respond(out, 500, "Internal Server Error", "{\"error\":\"Не удалось создать папку\"}"); return; }
                File destination = uniqueFile(folder, name);
                try (FileOutputStream file = new FileOutputStream(destination)) {
                    byte[] buffer = new byte[64 * 1024];
                    long remaining = length;
                    while (remaining > 0) {
                        int n = in.read(buffer, 0, (int) Math.min(buffer.length, remaining));
                        if (n < 0) throw new java.io.EOFException("Передача оборвалась");
                        file.write(buffer, 0, n);
                        remaining -= n;
                    }
                    file.getFD().sync();
                } catch (Exception e) {
                    destination.delete();
                    throw e;
                }
                JSONObject result = new JSONObject();
                result.put("ok", true);
                result.put("name", destination.getName());
                result.put("kind", kind);
                result.put("bytes", destination.length());
                respond(out, 201, "Created", result.toString());
                return;
            }
            if ("GET".equals(method) && "/api/files".equals(route)) {
                JSONArray array = new JSONArray();
                File media = new File(context.getFilesDir(), "media");
                for (String kind : new String[]{"photo", "video", "music", "playlist"}) {
                    File folder = new File(media, kind);
                    File[] files = folder.listFiles();
                    if (files == null) continue;
                    for (File f : files) {
                        JSONObject item = new JSONObject();
                        item.put("name", f.getName());
                        item.put("kind", kind);
                        item.put("bytes", f.length());
                        array.put(item);
                    }
                }
                JSONObject result = new JSONObject();
                result.put("items", array);
                respond(out, 200, "OK", result.toString());
                return;
            }
            respond(out, 404, "Not Found", "{\"error\":\"Not found\"}");
        } catch (Exception e) {
            android.util.Log.e("PhotoFrame", "HTTP request failed", e);
            try { socket.close(); } catch (Exception ignored) { }
        }
    }

    private boolean authorized(String token) {
        if (token == null) return false;
        for (Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
            if (entry.getKey().startsWith("phone_") && token.equals(entry.getValue())) return true;
        }
        return false;
    }

    private String readLine(InputStream in) throws Exception {
        StringBuilder b = new StringBuilder();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') break;
            if (c != '\r') b.append((char) c);
            if (b.length() > 8192) throw new IllegalArgumentException("HTTP line too long");
        }
        if (c == -1 && b.length() == 0) return null;
        return b.toString();
    }

    private Map<String, String> parseQuery(String path) throws Exception {
        Map<String, String> map = new HashMap<>();
        int q = path.indexOf('?');
        if (q < 0 || q == path.length() - 1) return map;
        for (String part : path.substring(q + 1).split("&")) {
            String[] pair = part.split("=", 2);
            map.put(decode(pair[0]), pair.length > 1 ? decode(pair[1]) : "");
        }
        return map;
    }

    private String decode(String value) {
        try { return URLDecoder.decode(value, "UTF-8"); } catch (Exception e) { return value; }
    }

    private String safeName(String name) {
        String safe = name.replaceAll("[\\\\/:*?\\\"<>|]", "_").replace("..", "_").trim();
        if (safe.isEmpty()) safe = "media_" + System.currentTimeMillis();
        if (safe.length() > 160) safe = safe.substring(safe.length() - 160);
        return safe;
    }

    private File uniqueFile(File folder, String name) {
        File f = new File(folder, name);
        if (!f.exists()) return f;
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        return new File(folder, stem + "_" + System.currentTimeMillis() + ext);
    }

    private long parseLong(String value, long fallback) {
        try { return Long.parseLong(value); } catch (Exception e) { return fallback; }
    }

    private void respond(OutputStream out, int code, String message, String body) throws Exception {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        String header = "HTTP/1.1 " + code + " " + message + "\r\n"
                + "Content-Type: application/json; charset=utf-8\r\n"
                + "Content-Length: " + bytes.length + "\r\n"
                + "Connection: close\r\n\r\n";
        out.write(header.getBytes(StandardCharsets.US_ASCII));
        out.write(bytes);
        out.flush();
    }
}
