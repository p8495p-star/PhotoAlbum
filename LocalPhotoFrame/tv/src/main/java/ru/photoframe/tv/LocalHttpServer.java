package ru.photoframe.tv;

import android.content.Context;
import android.content.SharedPreferences;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.media.ThumbnailUtils;
import android.os.Build;
import android.os.CancellationSignal;
import android.util.Size;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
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
import java.util.concurrent.ConcurrentHashMap;
import java.util.UUID;

final class LocalHttpServer {
    static final int PORT = 8765;
    private final Context context;
    private final SharedPreferences prefs;
    private final String deviceId;
    private final String pin;
    private final Map<String, PairRequest> pendingPairRequests = new ConcurrentHashMap<>();
    private volatile boolean running;
    private ServerSocket server;
    private Thread acceptThread;
    private int pinFailures = 0;
    private long pinLockUntil = 0L;
    interface UpdateListener {
        void onUpdateReady(File apk);
    }
    interface PairRequestListener {
        void onPairRequest(String requestId, String phoneId, String phoneName);
    }
    private static final class PairRequest {
        final String requestId;
        final String phoneId;
        final String phoneName;
        final long expiresAt;
        volatile String status = "pending";
        volatile String token;
        PairRequest(String requestId, String phoneId, String phoneName, long expiresAt) {
            this.requestId = requestId;
            this.phoneId = phoneId;
            this.phoneName = phoneName;
            this.expiresAt = expiresAt;
        }
    }

    private final Runnable onPaired;
    private final PairRequestListener onPairRequest;
    private final UpdateListener onUpdateReady;
    private final Runnable onDeviceNameChanged;

    LocalHttpServer(Context context, String deviceId, String pin, Runnable onPaired,
                    PairRequestListener onPairRequest, UpdateListener onUpdateReady,
                    Runnable onDeviceNameChanged) {
        this.context = context.getApplicationContext();
        this.prefs = this.context.getSharedPreferences("photo_frame_pairing", Context.MODE_PRIVATE);
        this.deviceId = deviceId;
        this.pin = pin;
        this.onPaired = onPaired;
        this.onPairRequest = onPairRequest;
        this.onUpdateReady = onUpdateReady;
        this.onDeviceNameChanged = onDeviceNameChanged;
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
                String customName = context.getSharedPreferences("photoframe_device", Context.MODE_PRIVATE)
                        .getString("device_name", "").trim();
                String modelName = android.os.Build.MODEL == null ? "Android TV" : android.os.Build.MODEL;
                info.put("deviceName", customName.isEmpty() ? modelName : customName);
                info.put("pinRequired", prefs.getAll().isEmpty());
                try {
                    android.content.pm.PackageInfo app = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
                    info.put("versionName", app.versionName == null ? "0" : app.versionName);
                    info.put("versionCode", android.os.Build.VERSION.SDK_INT >= 28 ? app.getLongVersionCode() : app.versionCode);
                } catch (Exception ignored) {
                    info.put("versionName", "0");
                }
                respond(out, 200, "OK", info.toString());
                return;
            }
            if ("GET".equals(method) && "/api/pair/request".equals(route)) {
                String phoneId = query.get("deviceId");
                String phoneName = query.get("deviceName");
                if (phoneId == null || phoneId.trim().isEmpty() || phoneId.length() > 128) {
                    respond(out, 400, "Bad Request", "{\"error\":\"Не указан идентификатор телефона\"}");
                    return;
                }
                if (phoneName == null) phoneName = "Новый телефон";
                phoneName = phoneName.replaceAll("[\\p{Cntrl}]", " ").trim();
                if (phoneName.length() > 80) phoneName = phoneName.substring(0, 80);
                long now = System.currentTimeMillis();
                PairRequest existing = null;
                int activeCount = 0;
                for (PairRequest request : pendingPairRequests.values()) {
                    if (request.expiresAt <= now) {
                        pendingPairRequests.remove(request.requestId);
                        continue;
                    }
                    if ("pending".equals(request.status)) {
                        activeCount++;
                        if (request.phoneId.equals(phoneId)) existing = request;
                    }
                }
                if (existing != null) {
                    JSONObject result = new JSONObject();
                    result.put("requestId", existing.requestId);
                    result.put("status", "pending");
                    respond(out, 200, "OK", result.toString());
                    return;
                }
                if (activeCount >= 3) {
                    respond(out, 429, "Too Many Requests", "{\"error\":\"На телевизоре уже ожидают подтверждения другие телефоны\"}");
                    return;
                }
                String requestId = UUID.randomUUID().toString().replace("-", "")
                        + UUID.randomUUID().toString().replace("-", "");
                PairRequest request = new PairRequest(requestId, phoneId, phoneName, now + 120000L);
                pendingPairRequests.put(requestId, request);
                if (onPairRequest != null) {
                    final String callbackId = requestId;
                    final String callbackPhoneId = phoneId;
                    final String callbackPhoneName = phoneName;
                    new android.os.Handler(android.os.Looper.getMainLooper()).post(
                            () -> onPairRequest.onPairRequest(callbackId, callbackPhoneId, callbackPhoneName));
                }
                JSONObject result = new JSONObject();
                result.put("requestId", requestId);
                result.put("status", "pending");
                respond(out, 200, "OK", result.toString());
                return;
            }
            if ("GET".equals(method) && "/api/pair/status".equals(route)) {
                String requestId = query.get("requestId");
                PairRequest request = requestId == null ? null : pendingPairRequests.get(requestId);
                if (request == null || request.expiresAt <= System.currentTimeMillis()) {
                    if (request != null) pendingPairRequests.remove(requestId);
                    respond(out, 410, "Gone", "{\"status\":\"expired\",\"error\":\"Время подтверждения истекло\"}");
                    return;
                }
                JSONObject result = new JSONObject();
                result.put("status", request.status);
                if ("approved".equals(request.status)) {
                    result.put("token", request.token);
                    result.put("deviceId", deviceId);
                }
                respond(out, 200, "OK", result.toString());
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
            if ("POST".equals(method) && "/api/device/name".equals(route)) {
                String name = query.get("name");
                name = name == null ? "" : name.replaceAll("[\\p{Cntrl}]", " ").trim();
                if (name.isEmpty()) {
                    JSONObject error = new JSONObject();
                    error.put("error", "Укажи название телевизора");
                    respond(out, 400, "Bad Request", error.toString());
                    return;
                }
                if (name.length() > 40) {
                    JSONObject error = new JSONObject();
                    error.put("error", "Название не должно быть длиннее 40 символов");
                    respond(out, 400, "Bad Request", error.toString());
                    return;
                }
                context.getSharedPreferences("photoframe_device", Context.MODE_PRIVATE)
                        .edit().putString("device_name", name).apply();
                if (onDeviceNameChanged != null) {
                    new android.os.Handler(android.os.Looper.getMainLooper()).post(onDeviceNameChanged);
                }
                JSONObject result = new JSONObject();
                result.put("ok", true);
                result.put("deviceName", name);
                respond(out, 200, "OK", result.toString());
                return;
            }
            if ("POST".equals(method) && "/api/update".equals(route)) {
                long length = parseLong(headers.get("content-length"), -1);
                if (length < 4096 || length > 180L * 1024 * 1024) {
                    respond(out, 413, "Payload Too Large", "{\"error\":\"Некорректный размер APK\"}");
                    return;
                }
                File destination = new File(context.getCacheDir(), "photoframe-tv-update.apk");
                File temporary = new File(context.getCacheDir(), "photoframe-tv-update.tmp");
                try (FileOutputStream file = new FileOutputStream(temporary)) {
                    byte[] buffer = new byte[64 * 1024];
                    long remaining = length;
                    while (remaining > 0) {
                        int n = in.read(buffer, 0, (int) Math.min(buffer.length, remaining));
                        if (n < 0) throw new java.io.EOFException("Передача APK оборвалась");
                        file.write(buffer, 0, n);
                        remaining -= n;
                    }
                    file.getFD().sync();
                } catch (Exception e) {
                    temporary.delete();
                    throw e;
                }
                android.content.pm.PackageInfo archive = context.getPackageManager()
                        .getPackageArchiveInfo(temporary.getAbsolutePath(), 0);
                if (archive == null || !context.getPackageName().equals(archive.packageName)) {
                    temporary.delete();
                    respond(out, 400, "Bad Request", "{\"error\":\"Это не APK Фотоальбома ТВ\"}");
                    return;
                }
                android.content.pm.PackageInfo installed = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
                long newCode = android.os.Build.VERSION.SDK_INT >= 28 ? archive.getLongVersionCode() : archive.versionCode;
                long oldCode = android.os.Build.VERSION.SDK_INT >= 28 ? installed.getLongVersionCode() : installed.versionCode;
                if (newCode <= oldCode) {
                    temporary.delete();
                    respond(out, 409, "Conflict", "{\"error\":\"На ТВ уже установлена эта или более новая версия\"}");
                    return;
                }
                if (destination.exists()) destination.delete();
                if (!temporary.renameTo(destination)) {
                    temporary.delete();
                    respond(out, 500, "Internal Server Error", "{\"error\":\"Не удалось сохранить APK\"}");
                    return;
                }
                JSONObject result = new JSONObject();
                result.put("ok", true);
                result.put("versionName", archive.versionName);
                result.put("versionCode", newCode);
                respond(out, 202, "Accepted", result.toString());
                if (onUpdateReady != null) {
                    new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> onUpdateReady.onUpdateReady(destination));
                }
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
            if ("GET".equals(method) && "/api/thumbnail".equals(route)) {
                String kind = query.get("kind");
                String requestedName = query.get("name");
                if (!"photo".equals(kind) && !"video".equals(kind)) {
                    respond(out, 400, "Bad Request", "{\"error\":\"Не указан тип медиафайла\"}");
                    return;
                }
                if (requestedName == null || requestedName.isEmpty()
                        || !safeName(requestedName).equals(requestedName)) {
                    respond(out, 400, "Bad Request", "{\"error\":\"Некорректное имя файла\"}");
                    return;
                }
                File folder = new File(new File(context.getFilesDir(), "media"), kind);
                File canonicalFolder = folder.getCanonicalFile();
                File mediaFile = new File(folder, requestedName).getCanonicalFile();
                if (!canonicalFolder.equals(mediaFile.getParentFile()) || !mediaFile.isFile()) {
                    respond(out, 404, "Not Found", "{\"error\":\"Файл не найден\"}");
                    return;
                }

                if ("video".equals(kind)) {
                    byte[] videoThumbnail = getOrCreateVideoThumbnail(mediaFile, requestedName);
                    if (videoThumbnail == null || videoThumbnail.length == 0) {
                        respond(out, 415, "Unsupported Media Type",
                                "{\"error\":\"Не удалось извлечь кадр из видео на ТВ\"}");
                        return;
                    }
                    respondBinary(out, 200, "OK", "image/jpeg", videoThumbnail);
                    return;
                }

                Bitmap decoded = null;
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(mediaFile.getAbsolutePath(), bounds);
                if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                    int sample = 1;
                    while (bounds.outWidth / (sample * 2) >= 480
                            && bounds.outHeight / (sample * 2) >= 320) sample *= 2;
                    BitmapFactory.Options options = new BitmapFactory.Options();
                    options.inSampleSize = sample;
                    options.inPreferredConfig = Bitmap.Config.RGB_565;
                    decoded = BitmapFactory.decodeFile(mediaFile.getAbsolutePath(), options);
                }
                if (decoded == null) {
                    respond(out, 415, "Unsupported Media Type",
                            "{\"error\":\"Не удалось создать миниатюру фотографии\"}");
                    return;
                }
                byte[] jpeg = encodeThumbnail(decoded);
                if (jpeg == null || jpeg.length == 0) {
                    respond(out, 415, "Unsupported Media Type",
                            "{\"error\":\"Не удалось создать JPEG миниатюру\"}");
                    return;
                }
                respondBinary(out, 200, "OK", "image/jpeg", jpeg);
                return;
            }
            if ("DELETE".equals(method) && "/api/files".equals(route)) {
                String kind = query.get("kind");
                if (!"photo".equals(kind) && !"video".equals(kind)) {
                    respond(out, 400, "Bad Request", "{\"error\":\"Можно удалять только фото или видео\"}");
                    return;
                }
                File folder = new File(new File(context.getFilesDir(), "media"), kind);
                if (!folder.exists() && !folder.mkdirs()) {
                    respond(out, 200, "OK", "{\"ok\":true,\"deleted\":0}");
                    return;
                }
                File canonicalFolder = folder.getCanonicalFile();
                int deleted = 0;
                String requestedName = query.get("name");
                if (requestedName == null || requestedName.trim().isEmpty()) {
                    File[] mediaFiles = folder.listFiles();
                    if (mediaFiles != null) {
                        for (File mediaFile : mediaFiles) {
                            if (!mediaFile.isFile()) continue;
                            File canonicalFile = mediaFile.getCanonicalFile();
                            if (canonicalFolder.equals(canonicalFile.getParentFile())
                                    && deleteMediaFile(canonicalFile, kind)) deleted++;
                        }
                    }
                } else {
                    String safe = safeName(requestedName);
                    if (!safe.equals(requestedName)) {
                        respond(out, 400, "Bad Request", "{\"error\":\"Некорректное имя файла\"}");
                        return;
                    }
                    File mediaFile = new File(folder, safe).getCanonicalFile();
                    if (!canonicalFolder.equals(mediaFile.getParentFile()) || !mediaFile.isFile()) {
                        respond(out, 404, "Not Found", "{\"error\":\"Файл не найден\"}");
                        return;
                    }
                    if (deleteMediaFile(mediaFile, kind)) deleted = 1;
                }
                JSONObject result = new JSONObject();
                result.put("ok", true);
                result.put("deleted", deleted);
                respond(out, 200, "OK", result.toString());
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

    boolean resolvePairRequest(String requestId, boolean approved) {
        PairRequest request = requestId == null ? null : pendingPairRequests.get(requestId);
        if (request == null || request.expiresAt <= System.currentTimeMillis()
                || !"pending".equals(request.status)) return false;
        synchronized (request) {
            if (!"pending".equals(request.status)) return false;
            if (approved) {
                String token = UUID.randomUUID().toString().replace("-", "")
                        + UUID.randomUUID().toString().replace("-", "");
                prefs.edit().putString("phone_" + request.phoneId, token).apply();
                request.token = token;
                request.status = "approved";
                if (onPaired != null) new android.os.Handler(android.os.Looper.getMainLooper()).post(onPaired);
            } else {
                request.status = "rejected";
            }
        }
        return true;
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

    private byte[] getOrCreateVideoThumbnail(File videoFile, String displayName) throws Exception {
        File cacheDir = new File(context.getFilesDir(), "media-thumbnails");
        if (!cacheDir.exists() && !cacheDir.mkdirs()) {
            android.util.Log.w("PhotoFrameTV", "Cannot create video thumbnail cache");
        }
        String cacheKey = Integer.toHexString((displayName + ":"
                + videoFile.length() + ":" + videoFile.lastModified()).hashCode()) + ".jpg";
        File cacheFile = new File(cacheDir, cacheKey);
        if (cacheFile.isFile() && cacheFile.length() > 0 && cacheFile.length() < 4L * 1024L * 1024L) {
            try {
                return readThumbnailBytes(cacheFile);
            } catch (Exception e) {
                android.util.Log.w("PhotoFrameTV", "Cached video thumbnail is invalid: " + displayName, e);
                cacheFile.delete();
            }
        }

        Bitmap frame = extractVideoFrame(videoFile, displayName);
        if (frame == null) return null;
        byte[] jpeg = encodeThumbnail(frame);
        if (jpeg == null || jpeg.length == 0) return null;

        if (cacheDir.isDirectory()) {
            try (FileOutputStream out = new FileOutputStream(cacheFile)) {
                out.write(jpeg);
                out.getFD().sync();
            } catch (Exception e) {
                android.util.Log.w("PhotoFrameTV", "Cannot cache video thumbnail: " + displayName, e);
            }
        }
        return jpeg;
    }

    private Bitmap extractVideoFrame(File videoFile, String displayName) {
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        Bitmap frame = null;
        long durationUs = 0L;
        try {
            retriever.setDataSource(videoFile.getAbsolutePath());
            try {
                String duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                if (duration != null) durationUs = Math.max(0L, Long.parseLong(duration)) * 1000L;
            } catch (Exception ignored) { }

            long quarter = durationUs > 0 ? durationUs / 4L : 0L;
            long half = durationUs > 0 ? durationUs / 2L : 0L;
            long threeQuarter = durationUs > 0 ? (durationUs * 3L) / 4L : 0L;
            long nearEnd = durationUs > 1000000L ? durationUs - 500000L : 0L;
            long[] timestamps = {0L, 100000L, 500000L, 1000000L,
                    quarter, half, threeQuarter, nearEnd};
            int[] options = {
                    MediaMetadataRetriever.OPTION_CLOSEST,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    MediaMetadataRetriever.OPTION_NEXT_SYNC,
                    MediaMetadataRetriever.OPTION_PREVIOUS_SYNC
            };
            for (long timestamp : timestamps) {
                if (frame != null) break;
                if (durationUs > 0 && timestamp > durationUs) continue;
                for (int option : options) {
                    try {
                        if (Build.VERSION.SDK_INT >= 27) {
                            frame = retriever.getScaledFrameAtTime(timestamp, option, 480, 320);
                        } else {
                            frame = retriever.getFrameAtTime(timestamp, option);
                        }
                        if (frame != null) break;
                    } catch (RuntimeException e) {
                        android.util.Log.w("PhotoFrameTV",
                                "Video frame decode attempt failed: " + displayName
                                        + " at " + timestamp + "us, option=" + option, e);
                    }
                }
            }
        } catch (Exception e) {
            android.util.Log.e("PhotoFrameTV", "MediaMetadataRetriever failed: " + displayName, e);
        } finally {
            try { retriever.release(); } catch (Exception ignored) { }
        }

        if (frame == null && Build.VERSION.SDK_INT >= 29) {
            try {
                frame = ThumbnailUtils.createVideoThumbnail(
                        videoFile, new Size(480, 320), new CancellationSignal());
            } catch (Exception e) {
                android.util.Log.e("PhotoFrameTV", "ThumbnailUtils failed: " + displayName, e);
            }
        }
        if (frame == null) {
            android.util.Log.e("PhotoFrameTV", "No decodable video frame: " + displayName);
        }
        return frame;
    }

    private byte[] encodeThumbnail(Bitmap source) throws Exception {
        if (source == null || source.getWidth() <= 0 || source.getHeight() <= 0) return null;
        float scale = Math.max(360f / source.getWidth(), 240f / source.getHeight());
        int scaledWidth = Math.max(360, Math.round(source.getWidth() * scale));
        int scaledHeight = Math.max(240, Math.round(source.getHeight() * scale));
        Bitmap scaled = Bitmap.createScaledBitmap(source, scaledWidth, scaledHeight, true);
        if (scaled != source) source.recycle();
        int left = Math.max(0, (scaledWidth - 360) / 2);
        int top = Math.max(0, (scaledHeight - 240) / 2);
        Bitmap thumbnail = Bitmap.createBitmap(scaled, left, top, 360, 240);
        if (thumbnail != scaled) scaled.recycle();
        ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
        thumbnail.compress(Bitmap.CompressFormat.JPEG, 82, jpeg);
        thumbnail.recycle();
        return jpeg.toByteArray();
    }

    private byte[] readThumbnailBytes(File file) throws Exception {
        try (java.io.FileInputStream in = new java.io.FileInputStream(file);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int total = 0;
            int n;
            while ((n = in.read(buffer)) != -1) {
                total += n;
                if (total > 4 * 1024 * 1024) throw new java.io.IOException("Thumbnail cache entry too large");
                out.write(buffer, 0, n);
            }
            return out.toByteArray();
        }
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

    private boolean deleteMediaFile(File mediaFile, String kind) {
        if (mediaFile == null || !mediaFile.isFile()) return false;

        String name = mediaFile.getName();
        long length = mediaFile.length();
        long modified = mediaFile.lastModified();

        // First try a normal unlink. If Android still has the video open, move it out
        // of the media directory so it disappears immediately from every gallery.
        boolean deleted = mediaFile.delete();
        if (!deleted) {
            File trashDirectory = new File(context.getCacheDir(), "photoframe-deleted-media");
            if (!trashDirectory.isDirectory() && !trashDirectory.mkdirs()) {
                android.util.Log.w("PhotoFrameTV", "Cannot create delete staging directory");
                return false;
            }
            File staged = new File(trashDirectory,
                    Long.toHexString(System.nanoTime()) + "-" + Integer.toHexString(name.hashCode()) + ".tmp");
            if (mediaFile.renameTo(staged)) {
                deleted = true;
                if (!staged.delete()) {
                    android.util.Log.w("PhotoFrameTV", "Deferred cleanup of deleted media: " + staged.getName());
                }
            } else {
                // A second attempt handles transient filesystem contention.
                deleted = mediaFile.delete();
            }
        }

        if (deleted && "video".equals(kind)) {
            String cacheKey = Integer.toHexString((name + ":" + length + ":" + modified).hashCode()) + ".jpg";
            File thumbnail = new File(new File(context.getFilesDir(), "media-thumbnails"), cacheKey);
            if (thumbnail.isFile() && !thumbnail.delete()) {
                android.util.Log.w("PhotoFrameTV", "Cannot remove stale video thumbnail: " + name);
            }
        }
        return deleted;
    }

    private String safeName(String name) {
        String safe = name.replaceAll("[\\\\/:*?\"<>|]", "_").replace("..", "_").trim();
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

    private void respondBinary(OutputStream out, int code, String message, String contentType, byte[] bytes) throws Exception {
        String header = "HTTP/1.1 " + code + " " + message + "\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Content-Length: " + bytes.length + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "Connection: close\r\n\r\n";
        out.write(header.getBytes(StandardCharsets.US_ASCII));
        out.write(bytes);
        out.flush();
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
