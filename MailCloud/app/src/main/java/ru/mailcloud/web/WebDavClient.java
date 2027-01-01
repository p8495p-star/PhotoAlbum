package ru.mailcloud.web;

import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okio.BufferedSink;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import javax.xml.parsers.SAXParserFactory;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InterruptedIOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Locale;
import java.util.List;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.function.BooleanSupplier;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

final class WebDavClient {
    static final String DEFAULT_URL = "https://webdav.cloud.mail.ru/";
    private static final int TIMEOUT_MS = 25000;
    private static final int READ_TIMEOUT_MS = 120000;
    private static final int DATABASE_BATCH_SIZE = 300;
    private static final MediaType XML = MediaType.parse("application/xml; charset=utf-8");
    private static final Pattern CONTENT_RANGE_PATTERN =
            Pattern.compile("(?i)^bytes\\s+(\\d+)-(\\d+)/(\\d+)$");

    private final String baseUrl;
    private final String authorization;
    private volatile boolean metadataSuffixRangeUnsupported;
    private final OkHttpClient http = new OkHttpClient.Builder()
            .connectTimeout(TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .readTimeout(READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .writeTimeout(READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .followRedirects(false)
            .build();

    interface Progress {
        void onProgress(int folders, long files, String currentFolder);
    }

    interface MediaSink {
        void onBatch(List<MediaFile> batch) throws IOException;
    }

    interface TransferProgress {
        void onProgress(long downloadedBytes, long totalBytes);
    }

    interface UploadSource {
        InputStream openStream() throws IOException;
        long length();
    }

    static final class CancellationToken {
        private volatile boolean cancelled;
        private final Set<Call> activeCalls = ConcurrentHashMap.newKeySet();

        boolean isCancelled() { return cancelled; }

        void cancel() {
            cancelled = true;
            for (Call call : activeCalls) call.cancel();
            activeCalls.clear();
        }

        void attach(Call call) {
            activeCalls.add(call);
            if (cancelled) call.cancel();
        }

        void detach(Call call) {
            activeCalls.remove(call);
        }
    }

    static final class RemoteMetadata {
        final long createdAt;
        final long modifiedAt;
        final long size;
        final String etag;

        RemoteMetadata(long createdAt, long modifiedAt, long size, String etag) {
            this.createdAt = createdAt;
            this.modifiedAt = modifiedAt;
            this.size = size;
            this.etag = etag;
        }
    }

    private interface EntryConsumer {
        void onEntry(Entry entry) throws IOException;
    }

    static final class RemoteResourceNotFoundException extends IOException {
        RemoteResourceNotFoundException(String resourceUrl) {
            super("WebDAV-ресурс не найден (404): " + resourceUrl);
        }
    }

    static final class RemoteResourceChangedException extends IOException {
        RemoteResourceChangedException(String resourceUrl) {
            super("Файл изменился во время проверки удаления (HTTP 412): " + resourceUrl);
        }
    }

    private static final class ProgressUploadRequestBody extends RequestBody {
        private static final int BUFFER_SIZE = 256 * 1024;

        private final UploadSource source;
        private final MediaType mediaType;
        private final TransferProgress progress;

        ProgressUploadRequestBody(
                UploadSource source, MediaType mediaType, TransferProgress progress) {
            this.source = source;
            this.mediaType = mediaType;
            this.progress = progress;
        }

        @Override
        public MediaType contentType() {
            return mediaType;
        }

        @Override
        public long contentLength() {
            return source.length();
        }

        @Override
        public void writeTo(BufferedSink sink) throws IOException {
            long totalBytes = source.length();
            long sentBytes = 0L;
            InputStream opened = source.openStream();
            if (opened == null) throw new IOException("Не удалось открыть источник загрузки.");
            try (InputStream input = opened) {
                byte[] buffer = new byte[BUFFER_SIZE];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (Thread.currentThread().isInterrupted()) {
                        throw new InterruptedIOException("Загрузка файла прервана.");
                    }
                    sink.write(buffer, 0, count);
                    sentBytes += count;
                    if (progress != null) progress.onProgress(sentBytes, totalBytes);
                }
            }
            if (totalBytes >= 0L && sentBytes != totalBytes) {
                throw new IOException("Размер файла изменился во время загрузки.");
            }
        }
    }

    static final class MediaFile {
        final String url;
        final String name;
        final boolean video;
        final long size;
        final long modifiedAt;
        final long dateTaken;
        final long createdAt;
        final String dateSource;

        MediaFile(String url, String name, boolean video, long size,
                  long modifiedAt, long dateTaken) {
            this(url, name, video, size, modifiedAt, dateTaken, 0L, "");
        }

        MediaFile(String url, String name, boolean video, long size,
                  long modifiedAt, long dateTaken, long createdAt) {
            this(url, name, video, size, modifiedAt, dateTaken, createdAt, "");
        }

        MediaFile(String url, String name, boolean video, long size,
                  long modifiedAt, long dateTaken, long createdAt, String dateSource) {
            this.url = url;
            this.name = name;
            this.video = video;
            this.size = size;
            this.modifiedAt = modifiedAt;
            this.dateTaken = dateTaken;
            this.createdAt = createdAt;
            this.dateSource = dateSource == null ? "" : dateSource;
        }

        MediaFile withDate(long resolvedDate, String source) {
            return new MediaFile(url, name, video, size, modifiedAt, resolvedDate,
                    createdAt, source);
        }
    }

    static final class CloudEntry {
        final String url;
        final String name;
        final boolean directory;
        final boolean video;
        final long size;
        final long modifiedAt;
        final long createdAt;

        CloudEntry(String url, String name, boolean directory, boolean video,
                   long size, long modifiedAt, long createdAt) {
            this.url = url;
            this.name = name == null ? "" : name;
            this.directory = directory;
            this.video = video;
            this.size = size;
            this.modifiedAt = modifiedAt;
            this.createdAt = createdAt;
        }
    }

    private static final class Entry {
        String url;
        String href;
        String name;
        boolean directory;
        long size;
        long modifiedAt;
        long createdAt;
        String etag;
    }

    WebDavClient(String email, String password) {
        baseUrl = DEFAULT_URL;
        String token = email + ":" + password;
        authorization = "Basic " + android.util.Base64.encodeToString(
                token.getBytes(StandardCharsets.UTF_8), android.util.Base64.NO_WRAP);
    }

    void testConnection() throws IOException {
        propfind(baseUrl, "0", entry -> { });
    }

    String rootUrl() {
        return baseUrl;
    }

    ArrayList<CloudEntry> listFolderIfExists(String folderUrl) throws IOException {
        return listFolderIfExists(folderUrl, 0L);
    }

    ArrayList<CloudEntry> listFolderIfExists(String folderUrl, long timeoutMs) throws IOException {
        try {
            return listFolder(folderUrl, timeoutMs);
        } catch (RemoteResourceNotFoundException missingFolder) {
            return null;
        }
    }

    String parentFolderUrl(String mediaUrl) throws IOException {
        return DaySyncPlanner.parentFolderUrl(mediaUrl, baseUrl);
    }

    ArrayList<CloudEntry> listFolder(String folderUrl) throws IOException {
        return listFolder(folderUrl, 0L);
    }

    private ArrayList<CloudEntry> listFolder(String folderUrl, long timeoutMs) throws IOException {
        String target = folderUrl == null || folderUrl.trim().isEmpty()
                ? baseUrl : folderUrl.trim();
        if (!isInsideRoot(target)) {
            throw new IOException("Отклонён адрес папки вне корня Mail.ru.");
        }
        if (!target.endsWith("/")) target += "/";

        final String normalizedTarget = withoutTrailingSlash(target);
        ArrayList<CloudEntry> entries = new ArrayList<>();
        propfind(target, "1", entry -> {
            if (entry.url == null || !isInsideRoot(entry.url)
                    || withoutTrailingSlash(entry.url).equals(normalizedTarget)) {
                return;
            }

            if (entry.directory) {
                if (".mailcloud-catalog".equalsIgnoreCase(entry.name)) return;
                entries.add(new CloudEntry(entry.url, entry.name, true, false,
                        entry.size, entry.modifiedAt, entry.createdAt));
                return;
            }

            String name = entry.name == null ? "" : entry.name;
            String lower = name.toLowerCase(Locale.ROOT);
            boolean video = isVideo(lower);
            if (video || isImage(lower)) {
                if (AutoUploadFileFilter.isAndroidTrashedEntry(name)) return;
                entries.add(new CloudEntry(entry.url, name, false, video,
                        entry.size, entry.modifiedAt, entry.createdAt));
            }
        }, timeoutMs);

        entries.sort((left, right) -> {
            if (left.directory != right.directory) return left.directory ? -1 : 1;
            if (left.directory) return left.name.compareToIgnoreCase(right.name);

            long leftTime = left.modifiedAt > 0L ? left.modifiedAt : left.createdAt;
            long rightTime = right.modifiedAt > 0L ? right.modifiedAt : right.createdAt;
            int byDate = Long.compare(rightTime, leftTime);
            return byDate != 0 ? byDate : left.name.compareToIgnoreCase(right.name);
        });
        return entries;
    }

    /**
     * Lists every direct child of a WebDAV collection, including JSON and
     * other non-media files. Normal gallery listing intentionally filters
     * these out, while the shared catalogue needs raw collection entries.
     */
    ArrayList<CloudEntry> listRawChildren(String folderUrl) throws IOException {
        String target = folderUrl == null || folderUrl.trim().isEmpty()
                ? baseUrl : folderUrl.trim();
        if (!isInsideRoot(target)) throw new IOException("Отклонён адрес коллекции WebDAV.");
        if (!target.endsWith("/")) target += "/";
        final String normalizedTarget = withoutTrailingSlash(target);
        ArrayList<CloudEntry> entries = new ArrayList<>();
        propfind(target, "1", entry -> {
            if (entry.url == null || !isInsideRoot(entry.url)
                    || withoutTrailingSlash(entry.url).equals(normalizedTarget)) return;
            entries.add(new CloudEntry(entry.url, entry.name, entry.directory,
                    false, entry.size, entry.modifiedAt, entry.createdAt));
        });
        return entries;
    }

    String readTextFile(String fileUrl, int maxBytes) throws IOException {
        if (!isInsideRoot(fileUrl) || maxBytes <= 0) {
            throw new IOException("Некорректный адрес или размер файла каталога.");
        }
        Request request = request(fileUrl).get().build();
        try (Response response = http.newCall(request).execute()) {
            int code = response.code();
            if (code != 200 && code != 206) throw new IOException(httpError(code));
            if (response.body() == null) throw new IOException("Пустой файл общего каталога.");
            long length = response.body().contentLength();
            if (length > maxBytes) throw new IOException("Файл общего каталога превышает допустимый размер.");
            try (InputStream input = response.body().byteStream();
                 ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[4096];
                int total = 0;
                int count;
                while ((count = input.read(buffer)) != -1) {
                    total += count;
                    if (total > maxBytes) {
                        throw new IOException("Файл общего каталога превышает допустимый размер.");
                    }
                    output.write(buffer, 0, count);
                }
                return output.toString(StandardCharsets.UTF_8.name());
            }
        }
    }

    void putTextFile(String fileUrl, String text, boolean createOnly) throws IOException {
        if (!isInsideRoot(fileUrl) || text == null) {
            throw new IOException("Некорректный адрес или содержимое файла каталога.");
        }
        RequestBody body = RequestBody.create(
                MediaType.parse("application/json; charset=utf-8"), text);
        Request.Builder builder = request(fileUrl).put(body);
        if (createOnly) builder.header("If-None-Match", "*");
        try (Response response = http.newCall(builder.build()).execute()) {
            int code = response.code();
            if (code == 200 || code == 201 || code == 202 || code == 204) return;
            if (createOnly && code == 412) {
                // A retry after a lost response must be idempotent. Never silently
                // accept another payload at the same immutable event sequence.
                String existing = readTextFile(fileUrl, 64 * 1024);
                if (existing.equals(text)) return;
                throw new IOException("Конфликт неизменяемого события общего каталога.");
            }
            throw new IOException(httpError(code));
        }
    }

    Integer getSharedRotation(String mediaUrl) throws IOException {
        String metadataUrl = SharedRotationMetadata.sidecarUrl(mediaUrl, baseUrl);
        Request request = request(metadataUrl).get().build();
        Call call = http.newCall(request);
        call.timeout().timeout(8, TimeUnit.SECONDS);
        try (Response response = call.execute()) {
            if (response.code() == 404) return null;
            if (response.code() != 200) throw new IOException(httpError(response.code()));
            if (response.body() == null) return null;
            long length = response.body().contentLength();
            if (length > 32L) throw new IOException("Повреждены метаданные поворота фотографии.");
            String body = response.body().string();
            if (body.length() > 32) throw new IOException("Повреждены метаданные поворота фотографии.");
            Integer degrees = SharedRotationMetadata.parseDegrees(body);
            if (degrees == null) {
                throw new IOException("Не удалось прочитать общий угол поворота фотографии.");
            }
            return degrees;
        }
    }

    void setSharedRotation(String mediaUrl, int degrees) throws IOException {
        String metadataUrl = SharedRotationMetadata.sidecarUrl(mediaUrl, baseUrl);
        int normalized = SharedRotationMetadata.normalizeDegrees(degrees);
        MediaType type = MediaType.parse("text/plain; charset=utf-8");
        RequestBody body = RequestBody.create(type, Integer.toString(normalized));
        Request request = request(metadataUrl).put(body).build();
        Call call = http.newCall(request);
        call.timeout().timeout(8, TimeUnit.SECONDS);
        try (Response response = call.execute()) {
            int code = response.code();
            if (code != 200 && code != 201 && code != 202 && code != 204) {
                throw new IOException(httpError(code));
            }
        }
    }

    void createFolder(String parentFolderUrl, String folderName) throws IOException {
        String destination = childResourceUrl(parentFolderUrl, folderName, true);
        Request request = request(destination).method("MKCOL", null).build();
        try (Response response = http.newCall(request).execute()) {
            int code = response.code();
            if (code == 201 || code == 200 || code == 204) return;
            if (code == 405 || code == 409 || code == 412) {
                throw new IOException("Папка с таким именем уже существует или не может быть создана.");
            }
            throw new IOException(httpError(code));
        }
    }

    void renameFolder(String parentFolderUrl, String sourceFolderUrl,
                      String newFolderName) throws IOException {
        if (!isInsideRoot(sourceFolderUrl) || !isDirectChild(sourceFolderUrl, parentFolderUrl)) {
            throw new IOException("Переименовать можно только папку текущего уровня.");
        }
        String destination = childResourceUrl(parentFolderUrl, newFolderName, true);
        if (withoutTrailingSlash(sourceFolderUrl).equals(withoutTrailingSlash(destination))) return;

        Request request = request(sourceFolderUrl)
                .header("Destination", destination)
                .header("Overwrite", "F")
                .method("MOVE", null)
                .build();
        try (Response response = http.newCall(request).execute()) {
            int code = response.code();
            if (code == 200 || code == 201 || code == 204) return;
            if (code == 404) throw new IOException("Исходная папка больше не существует.");
            if (code == 409) throw new IOException("Не удалось переименовать папку: конфликт пути.");
            if (code == 412) throw new IOException("Папка с таким именем уже существует.");
            throw new IOException(httpError(code));
        }
    }

    void deleteEmptyFolder(String parentFolderUrl, String folderUrl) throws IOException {
        if (!isInsideRoot(folderUrl) || !isDirectChild(folderUrl, parentFolderUrl)
                || withoutTrailingSlash(folderUrl).equals(withoutTrailingSlash(baseUrl))) {
            throw new IOException("Удалить можно только вложенную папку облака, не корень.");
        }
        String target = folderUrl.endsWith("/") ? folderUrl : folderUrl + "/";
        String normalizedTarget = withoutTrailingSlash(target);
        final boolean[] containsChildren = {false};
        propfind(target, "1", entry -> {
            if (entry.url != null
                    && !withoutTrailingSlash(entry.url).equals(normalizedTarget)) {
                containsChildren[0] = true;
            }
        });
        if (containsChildren[0]) {
            throw new IOException("Папка не пустая. Сначала удали или перемести её содержимое.");
        }

        Request request = request(target).delete().build();
        try (Response response = http.newCall(request).execute()) {
            int code = response.code();
            if (code == 404) return;
            if (code != 200 && code != 202 && code != 204) {
                throw new IOException(httpError(code));
            }
        }

        for (int attempt = 0; attempt < 12; attempt++) {
            if (!resourceExists(target)) return;
            if (attempt < 11) {
                try {
                    Thread.sleep(500L);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Проверка удаления папки была прервана.", interrupted);
                }
            }
        }
        throw new IOException("Mail.ru подтвердил удаление, но папка всё ещё существует.");
    }

    void uploadFile(String parentFolderUrl, String fileName, File source,
                    String mimeType, TransferProgress progress) throws IOException {
        if (source == null || !source.isFile() || !source.canRead()) {
            throw new IOException("Выбранный файл недоступен для чтения.");
        }
        uploadFile(parentFolderUrl, fileName, new UploadSource() {
            @Override
            public InputStream openStream() throws IOException {
                return new FileInputStream(source);
            }

            @Override
            public long length() {
                return source.length();
            }
        }, mimeType, progress);
    }

    void uploadFile(String parentFolderUrl, String fileName, UploadSource source,
                    String mimeType, TransferProgress progress) throws IOException {
        if (source == null || source.length() < -1L) {
            throw new IOException("Источник загрузки недоступен.");
        }
        if (!isSupportedMediaFile(fileName)) {
            throw new IOException("Поддерживаются только фотографии и видео.");
        }

        String destination = childResourceUrl(parentFolderUrl, fileName, false);
        MediaType type = MediaType.parse(
                mimeType == null || mimeType.trim().isEmpty()
                        ? "application/octet-stream" : mimeType.trim());
        RequestBody body = new ProgressUploadRequestBody(source, type, progress);
        Request request = request(destination)
                .header("If-None-Match", "*")
                .put(body)
                .build();
        try (Response response = http.newCall(request).execute()) {
            int code = response.code();
            if (code == 200 || code == 201 || code == 202 || code == 204) return;
            if (code == 412 || code == 409) {
                throw new IOException("Файл «" + fileName
                        + "» уже существует. Перезапись запрещена.");
            }
            throw new IOException(httpError(code));
        }
    }

    private String childResourceUrl(String parentFolderUrl, String name,
                                    boolean collection) throws IOException {
        validateResourceName(name);
        if (!isInsideRoot(parentFolderUrl)) {
            throw new IOException("Отклонён адрес папки вне корня Mail.ru.");
        }
        String parent = parentFolderUrl.trim();
        if (!parent.endsWith("/")) parent += "/";
        String destination = parent + Uri.encode(name.trim()) + (collection ? "/" : "");
        if (!isInsideRoot(destination)) {
            throw new IOException("Отклонён адрес назначения вне корня Mail.ru.");
        }
        return destination;
    }

    private static void validateResourceName(String value) throws IOException {
        String name = value == null ? "" : value.trim();
        if (name.isEmpty() || ".".equals(name) || "..".equals(name)
                || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0) {
            throw new IOException("Укажи корректное имя без символов / и \\.");
        }
        for (int i = 0; i < name.length(); i++) {
            if (Character.isISOControl(name.charAt(i))) {
                throw new IOException("Имя не должно содержать управляющие символы.");
            }
        }
    }

    private boolean isDirectChild(String resourceUrl, String parentFolderUrl) {
        try {
            URL resource = new URL(resourceUrl);
            URL parent = new URL(parentFolderUrl.endsWith("/")
                    ? parentFolderUrl : parentFolderUrl + "/");
            if (!resource.getHost().equalsIgnoreCase(parent.getHost())) return false;
            String parentPath = parent.getPath();
            String resourcePath = resource.getPath();
            if (!parentPath.endsWith("/")) parentPath += "/";
            while (resourcePath.length() > 1 && resourcePath.endsWith("/")) {
                resourcePath = resourcePath.substring(0, resourcePath.length() - 1);
            }
            if (!resourcePath.startsWith(parentPath)) return false;
            String child = resourcePath.substring(parentPath.length());
            return !child.isEmpty() && child.indexOf('/') < 0;
        } catch (Exception ignored) {
            return false;
        }
    }

    private static String withoutTrailingSlash(String value) {
        String normalized = value == null ? "" : value;
        while (normalized.length() > 1 && normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    long scanIndex(MediaSink sink, Progress progress) throws IOException {
        return scanIndexInternal(0L, 0L, sink, progress, null);
    }

    long scanIndexSince(long modifiedAtInclusive, MediaSink sink, Progress progress)
            throws IOException {
        return scanIndexInternal(Math.max(0L, modifiedAtInclusive), 0L, sink, progress, null);
    }

    long scanIndexInBackground(MediaSink sink) throws IOException {
        return scanIndexInBackground(sink, () -> false);
    }

    long scanIndexInBackground(MediaSink sink, BooleanSupplier pauseRequested) throws IOException {
        // Low-priority historical backfill yields whenever the viewer or slideshow is active.
        return scanIndexInternal(0L, 180L, sink, null, pauseRequested);
    }

    private long scanIndexInternal(long modifiedAtInclusive, long folderDelayMs,
                                   MediaSink sink, Progress progress) throws IOException {
        return scanIndexInternal(modifiedAtInclusive, folderDelayMs, sink, progress, null);
    }

    private long scanIndexInternal(long modifiedAtInclusive, long folderDelayMs,
                                   MediaSink sink, Progress progress,
                                   BooleanSupplier pauseRequested) throws IOException {
        ArrayDeque<String> folders = new ArrayDeque<>();
        Set<String> visited = new HashSet<>();
        ArrayList<MediaFile> batch = new ArrayList<>(DATABASE_BATCH_SIZE);
        final long[] mediaCount = new long[]{0L};
        folders.add(baseUrl);
        int folderCount = 0;

        while (!folders.isEmpty()) {
            while (pauseRequested != null && pauseRequested.getAsBoolean()) {
                try {
                    Thread.sleep(TimeUnit.SECONDS.toMillis(30));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Фоновая индексация прервана", interrupted);
                }
            }
            String folder = folders.removeFirst();
            if (!visited.add(folder)) continue;
            folderCount++;

            if (folderDelayMs > 0L && folderCount > 1) {
                try {
                    Thread.sleep(folderDelayMs);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Фоновая индексация прервана", interrupted);
                }
            }

            final int currentFolderCount = folderCount;
            if (progress != null) progress.onProgress(currentFolderCount, mediaCount[0], folder);

            propfind(folder, "1", entry -> {
                if (entry.directory) {
                    if (!".mailcloud-catalog".equalsIgnoreCase(entry.name)
                            && !entry.url.equals(folder) && isInsideRoot(entry.url)) {
                        folders.addLast(entry.url);
                    }
                    return;
                }

                String name = entry.name == null ? "" : entry.name;
                String lower = name.toLowerCase(Locale.ROOT);
                boolean video = isVideo(lower);
                if (!video && !isImage(lower)) return;

                // Android's MediaProvider exposes trashed media through SAF as
                // .trashed-<timestamp>-<original-name>. Remove only these marked
                // trash copies from cloud storage; never touch the original IMG_* file.
                // Check this before the incremental timestamp cutoff so old trash is
                // also cleaned during the next ordinary sync.
                if (AutoUploadFileFilter.isAndroidTrashedEntry(name)) {
                    if (entry.url != null && isInsideRoot(entry.url)) {
                        try {
                            delete(entry.url);
                        } catch (IOException cleanupFailure) {
                            android.util.Log.w("WebDavClient",
                                    "Не удалось удалить Android trash-файл из Mail.ru: " + name,
                                    cleanupFailure);
                        }
                    }
                    return;
                }

                // Some WebDAV responses expose DAV:creationdate but omit or
                // change the format of DAV:getlastmodified. Keep these media
                // items visible; only apply the incremental cutoff to a real
                // Last-Modified value so older creation dates are not skipped.
                long effectiveModifiedAt = entry.modifiedAt > 0L
                        ? entry.modifiedAt : entry.createdAt;
                // Retain zero as an explicit "undated" value. Never fabricate
                // a capture date from the current time.
                if (modifiedAtInclusive > 0L && entry.modifiedAt > 0L
                        && entry.modifiedAt < modifiedAtInclusive) return;

                batch.add(new MediaFile(entry.url, entry.name, video, entry.size,
                        entry.modifiedAt, 0L, entry.createdAt, ""));
                mediaCount[0]++;
                // Report discovery before any batch write or downstream processing.
                if (progress != null && mediaCount[0] % 100L == 0L) {
                    progress.onProgress(currentFolderCount, mediaCount[0], folder);
                }
                if (batch.size() >= DATABASE_BATCH_SIZE) {
                    sink.onBatch(new ArrayList<>(batch));
                    batch.clear();
                }
            });
        }

        if (!batch.isEmpty()) sink.onBatch(new ArrayList<>(batch));
        return mediaCount[0];
    }

    void delete(String fileUrl) throws IOException {
        deleteInternal(fileUrl, null);
    }

    /**
     * Deletes only the exact remote version that was just inspected. Strong ETags
     * are preferred; Last-Modified is the fallback supported by WebDAV servers.
     */
    void deleteIfUnchanged(String fileUrl, RemoteMetadata expected) throws IOException {
        boolean hasStrongEtag = expected != null
                && expected.etag != null
                && !expected.etag.trim().isEmpty()
                && !expected.etag.trim().startsWith("W/");
        if (expected == null || expected.size <= 0L
                || (!hasStrongEtag && expected.modifiedAt <= 0L)) {
            throw new IOException("Нельзя удалить файл без подтверждённого размера и ETag/даты изменения.");
        }
        deleteInternal(fileUrl, expected);
    }

    private void deleteInternal(String fileUrl, RemoteMetadata expected) throws IOException {
        Request.Builder builder = request(fileUrl);
        if (expected != null) {
            if (expected.etag != null && !expected.etag.trim().isEmpty()
                    && !expected.etag.trim().startsWith("W/")) {
                builder.header("If-Match", expected.etag.trim());
            } else {
                builder.header("If-Unmodified-Since", formatHttpDate(expected.modifiedAt));
            }
        }
        Request request = builder.delete().build();
        try (Response response = http.newCall(request).execute()) {
            int code = response.code();
            if (code == 404) {
                deleteSharedRotationBestEffort(fileUrl);
                return; // It was already removed from the cloud.
            }
            if (code == 412 && expected != null) {
                throw new RemoteResourceChangedException(fileUrl);
            }
            if (code != 200 && code != 202 && code != 204) {
                throw new IOException(httpError(code));
            }
        }

        // Do not report a successful deletion merely because the server returned 2xx.
        // Mail.ru can acknowledge a WebDAV request before the index is updated.
        for (int attempt = 0; attempt < 12; attempt++) {
            if (!resourceExists(fileUrl)) {
                deleteSharedRotationBestEffort(fileUrl);
                return;
            }
            if (attempt < 11) {
                try {
                    Thread.sleep(500L);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Проверка удаления была прервана", interrupted);
                }
            }
        }
        throw new IOException("Mail.ru подтвердил запрос DELETE, но файл всё ещё находится в облаке.");
    }

    private void deleteSharedRotationBestEffort(String mediaUrl) {
        try {
            String metadataUrl = SharedRotationMetadata.sidecarUrl(mediaUrl, baseUrl);
            Request request = request(metadataUrl).delete().build();
            try (Response ignored = http.newCall(request).execute()) {
                // Sidecar cleanup is best effort; deleting the original remains authoritative.
            }
        } catch (IOException ignored) {
            // Orphaned hidden metadata is harmless and does not affect the media index.
        }
    }

    boolean resourceExists(String fileUrl) throws IOException {
        Request head = request(fileUrl).head().build();
        try (Response response = http.newCall(head).execute()) {
            int code = response.code();
            if (code == 404) return false;
            if (code == 200 || code == 204) return true;
            if (code != 405 && code != 501) throw new IOException(httpError(code));
        }

        // Some WebDAV endpoints do not implement HEAD; fall back to Depth: 0 PROPFIND.
        final boolean[] found = {false};
        propfind(fileUrl, "0", entry -> found[0] = true);
        return found[0];
    }

    RemoteMetadata getRemoteMetadata(String fileUrl) throws IOException {
        final RemoteMetadata[] metadata = new RemoteMetadata[1];
        propfind(fileUrl, "0", entry -> {
            if (entry.url != null) {
                metadata[0] = new RemoteMetadata(
                        entry.createdAt, entry.modifiedAt, entry.size, entry.etag);
            }
        });
        if (metadata[0] == null) {
            throw new IOException("Не удалось получить свойства файла из Mail.ru.");
        }
        return metadata[0];
    }

    String sha256(String fileUrl, CancellationToken cancellation) throws IOException {
        if (cancellation != null && cancellation.isCancelled()) {
            throw new InterruptedIOException("Поиск дублей отменён.");
        }
        final MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IOException("SHA-256 недоступен на устройстве.", impossible);
        }

        Call call = http.newCall(request(fileUrl).get().build());
        if (cancellation != null) cancellation.attach(call);
        try (Response response = call.execute()) {
            int code = response.code();
            if (code != 200 && code != 206) throw new IOException(httpError(code));
            if (response.body() == null) throw new IOException("Пустой ответ при проверке дубля.");
            try (InputStream input = response.body().byteStream()) {
                byte[] buffer = new byte[64 * 1024];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (cancellation != null && cancellation.isCancelled()) {
                        throw new InterruptedIOException("Поиск дублей отменён.");
                    }
                    if (Thread.currentThread().isInterrupted()) {
                        throw new InterruptedIOException("Поиск дублей прерван.");
                    }
                    digest.update(buffer, 0, count);
                }
            }
        } finally {
            if (cancellation != null) cancellation.detach(call);
        }

        StringBuilder hex = new StringBuilder(64);
        for (byte value : digest.digest()) {
            hex.append(String.format(Locale.US, "%02x", value & 0xFF));
        }
        return hex.toString();
    }

    void replaceFile(String fileUrl, File source, RemoteMetadata expected) throws IOException {
        if (source == null || !source.isFile() || source.length() <= 0L) {
            throw new IOException("Подготовленный файл пуст или недоступен.");
        }
        if (expected == null || ((expected.etag == null || expected.etag.trim().isEmpty())
                && expected.modifiedAt <= 0L)) {
            throw new IOException("Сервер не предоставил ETag или Last-Modified. "
                    + "Без проверки версии файла перезапись небезопасна.");
        }

        RequestBody body = RequestBody.create(
                MediaType.parse("application/octet-stream"), source);
        Request.Builder builder = request(fileUrl).put(body);
        if (expected.etag != null && !expected.etag.trim().isEmpty()
                && !expected.etag.trim().startsWith("W/")) {
            builder.header("If-Match", expected.etag.trim());
        } else {
            builder.header("If-Unmodified-Since", formatHttpDate(expected.modifiedAt));
        }

        try (Response response = http.newCall(builder.build()).execute()) {
            int code = response.code();
            if (code == 412) {
                throw new IOException("Файл изменился в облаке во время обработки. "
                        + "Изменение не применено — повтори операцию.");
            }
            if (code != 200 && code != 201 && code != 202 && code != 204) {
                throw new IOException(httpError(code));
            }
        }
    }

    void downloadTo(String fileUrl, OutputStream output, TransferProgress progress) throws IOException {
        Request request = request(fileUrl).get().build();
        try (Response response = http.newCall(request).execute()) {
            int code = response.code();
            if (code != 200 && code != 206) throw new IOException(httpError(code));
            if (response.body() == null) throw new IOException("Пустой ответ при скачивании файла");

            long totalBytes = response.body().contentLength();
            long downloadedBytes = 0L;
            try (InputStream input = response.body().byteStream()) {
                byte[] buffer = new byte[32 * 1024];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    output.write(buffer, 0, count);
                    downloadedBytes += count;
                    if (progress != null) progress.onProgress(downloadedBytes, totalBytes);
                }
                output.flush();
            }
        }
    }

    byte[] download(String fileUrl, int maxBytes) throws IOException {
        return downloadRange(fileUrl, maxBytes, 0L, null);
    }

    byte[] download(String fileUrl, int maxBytes, CancellationToken cancellation) throws IOException {
        return downloadRange(fileUrl, maxBytes, 0L, cancellation);
    }

    /**
     * Fetches a bounded image prefix in the background. The cancellation token
     * is shared by the parallel metadata workers, so Cancel closes every active
     * WebDAV request instead of waiting for each read timeout.
     */
    byte[] downloadMetadataPrefix(String fileUrl, int maxBytes) throws IOException {
        return downloadRange(fileUrl, maxBytes, 20L, null);
    }

    byte[] downloadMetadataPrefix(String fileUrl, int maxBytes,
                                  CancellationToken cancellation) throws IOException {
        return downloadRange(fileUrl, maxBytes, 20L, cancellation);
    }

    /**
     * Fetches a bounded suffix of a media file. iPhone MOV files may place the
     * QuickTime moov atom after mdat, so their capture metadata is not always in
     * the first range. A non-zero range is accepted only when the server confirms
     * the requested Content-Range; a full 200 response must not be mistaken for
     * the tail of the file.
     */
    byte[] downloadMetadataSuffix(String fileUrl, long totalBytes, int maxBytes)
            throws IOException {
        if (maxBytes <= 0) throw new IOException("Некорректный размер диапазона WebDAV.");
        if (totalBytes <= 0L || metadataSuffixRangeUnsupported) return new byte[0];
        try {
            // RFC 7233 suffix byte-range form. Some WebDAV gateways return the
            // first chunk for an explicit non-zero offset; "bytes=-N" asks for
            // the actual end of the representation without downloading the file.
            return downloadRange(fileUrl, 0L, maxBytes, 20L, null, true, totalBytes);
        } catch (UnsupportedMetadataSuffixRangeException unsupported) {
            metadataSuffixRangeUnsupported = true;
            throw unsupported;
        }
    }

    static boolean isValidMetadataSuffixContentRange(String value,
                                                      long expectedTotalBytes,
                                                      int maxBytes) {
        if (value == null || expectedTotalBytes <= 0L || maxBytes <= 0) return false;
        Matcher matcher = CONTENT_RANGE_PATTERN.matcher(value.trim());
        if (!matcher.matches()) return false;
        try {
            long start = Long.parseLong(matcher.group(1));
            long end = Long.parseLong(matcher.group(2));
            long total = Long.parseLong(matcher.group(3));
            return start >= 0L && end >= start && total == expectedTotalBytes
                    && end == expectedTotalBytes - 1L
                    && end - start + 1L <= maxBytes;
        } catch (NumberFormatException ignored) {
            return false;
        }
    }

    private static final class UnsupportedMetadataSuffixRangeException extends IOException {
        UnsupportedMetadataSuffixRangeException(String message) { super(message); }
    }

    private byte[] downloadRange(String fileUrl, int maxBytes, long timeoutSeconds)
            throws IOException {
        return downloadRange(fileUrl, 0L, maxBytes, timeoutSeconds, null);
    }

    private byte[] downloadRange(String fileUrl, int maxBytes, long timeoutSeconds,
                                 CancellationToken cancellation) throws IOException {
        return downloadRange(fileUrl, 0L, maxBytes, timeoutSeconds, cancellation);
    }

    private byte[] downloadRange(String fileUrl, long startOffset, int maxBytes,
                                 long timeoutSeconds, CancellationToken cancellation)
            throws IOException {
        return downloadRange(fileUrl, startOffset, maxBytes, timeoutSeconds,
                cancellation, false, 0L);
    }

    private byte[] downloadRange(String fileUrl, long startOffset, int maxBytes,
                                 long timeoutSeconds, CancellationToken cancellation,
                                 boolean suffixRange, long expectedTotalBytes)
            throws IOException {
        if (startOffset < 0L || maxBytes <= 0) {
            throw new IOException("Некорректный размер диапазона WebDAV.");
        }
        if (cancellation != null && cancellation.isCancelled()) {
            throw new InterruptedIOException("Загрузка метаданных отменена.");
        }
        long endOffset = startOffset + maxBytes - 1L;
        String rangeHeader = suffixRange ? "bytes=-" + maxBytes
                : "bytes=" + startOffset + "-" + endOffset;
        Request request = request(fileUrl)
                .header("Accept-Encoding", "identity")
                .header("Range", rangeHeader)
                .get()
                .build();
        Call call = http.newCall(request);
        if (timeoutSeconds > 0L) call.timeout().timeout(timeoutSeconds, TimeUnit.SECONDS);
        if (cancellation != null) cancellation.attach(call);
        try {
            try (Response response = call.execute()) {
                int code = response.code();
                if (code == 404) throw new RemoteResourceNotFoundException(fileUrl);
                if (suffixRange) {
                    if (code != 206) {
                        if (code == 200) {
                            throw new UnsupportedMetadataSuffixRangeException(
                                    "Mail.ru проигнорировал suffix Range-запрос (HTTP 200); "
                                            + "полное скачивание видео отключено.");
                        }
                        throw new IOException(httpError(code));
                    }
                    String contentRange = response.header("Content-Range");
                    if (!isValidMetadataSuffixContentRange(
                            contentRange, expectedTotalBytes, maxBytes)) {
                        String actual = contentRange == null ? "(отсутствует)" : contentRange.trim();
                        if (actual.length() > 160) actual = actual.substring(0, 160);
                        throw new UnsupportedMetadataSuffixRangeException(
                                "Mail.ru вернул неверный Content-Range для хвоста видео: "
                                        + actual + "; ожидался конец файла размером "
                                        + expectedTotalBytes + " байт.");
                    }
                } else {
                    if (code != 200 && code != 206) throw new IOException(httpError(code));
                    if (startOffset > 0L) {
                        if (code != 206) {
                            throw new IOException("Mail.ru не поддержал Range-запрос для чтения хвоста видео.");
                        }
                        String contentRange = response.header("Content-Range");
                        if (contentRange == null
                                || !contentRange.startsWith("bytes " + startOffset + "-")) {
                            throw new IOException("Mail.ru вернул неверный Content-Range для видео.");
                        }
                    }
                }
                if (response.body() == null) return new byte[0];
                try (InputStream input = response.body().byteStream();
                     ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                    byte[] buffer = new byte[8192];
                    int total = 0;
                    int count;
                    while ((count = input.read(buffer)) != -1) {
                        if (cancellation != null && cancellation.isCancelled()) {
                            throw new InterruptedIOException("Загрузка метаданных отменена.");
                        }
                        if (Thread.currentThread().isInterrupted()) {
                            throw new InterruptedIOException("Загрузка метаданных прервана.");
                        }
                        int remaining = maxBytes - total;
                        if (remaining <= 0) break;
                        int write = Math.min(count, remaining);
                        output.write(buffer, 0, write);
                        total += write;
                        if (total >= maxBytes) break;
                    }
                    if (suffixRange) {
                        Matcher rangeMatcher = CONTENT_RANGE_PATTERN.matcher(
                                response.header("Content-Range", "").trim());
                        if (rangeMatcher.matches()) {
                            long expectedLength = Long.parseLong(rangeMatcher.group(2))
                                    - Long.parseLong(rangeMatcher.group(1)) + 1L;
                            if (total != expectedLength) {
                                throw new IOException("Mail.ru вернул неполный хвост видео: "
                                        + total + " из " + expectedLength + " байт.");
                            }
                        }
                    }
                    return output.toByteArray();
                }
            }
        } finally {
            if (cancellation != null) cancellation.detach(call);
        }
    }

    

    String authorizationHeader() {
        return authorization;
    }

    String readVideoCreationDate(String fileUrl) throws IOException {
        if (!isInsideRoot(fileUrl)) {
            throw new IOException("Видео находится вне корня WebDAV.");
        }
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        Map<String, String> headers = new HashMap<>();
        headers.put("Authorization", authorization);
        headers.put("User-Agent", BuildConfig.IS_MOBILE
                ? "MailCloud-Mobile/1.0.34" : "MailCloud-TV/1.5.42");
        try {
            retriever.setDataSource(fileUrl, headers);
            return retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE);
        } catch (Exception exception) {
            throw new IOException("Не удалось получить метаданные видео из Mail.ru.", exception);
        } finally {
            try {
                retriever.release();
            } catch (Exception ignored) { }
        }
    }

    private void propfind(String target, String depth, EntryConsumer consumer) throws IOException {
        propfind(target, depth, consumer, 0L);
    }

    private void propfind(String target, String depth, EntryConsumer consumer,
                          long timeoutMs) throws IOException {
        String body = "<?xml version=\"1.0\" encoding=\"utf-8\"?>" +
                "<d:propfind xmlns:d=\"DAV:\"><d:prop>" +
                "<d:displayname/><d:getcontentlength/><d:getlastmodified/>" +
                "<d:creationdate/><d:getetag/>" +
                "<d:getcontenttype/><d:resourcetype/>" +
                "</d:prop></d:propfind>";
        Request request = request(target)
                .header("Depth", depth)
                .header("Content-Type", "application/xml; charset=utf-8")
                .method("PROPFIND", RequestBody.create(XML, body))
                .build();
        Call call = http.newCall(request);
        if (timeoutMs > 0L) call.timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS);
        try (Response response = call.execute()) {
            int code = response.code();
            if (code == 404) throw new RemoteResourceNotFoundException(target);
            if (code != 207 && code != 200) throw new IOException(httpError(code));
            if (response.body() == null) throw new IOException("Пустой ответ WebDAV");

            SAXParserFactory factory = SAXParserFactory.newInstance();
            factory.setNamespaceAware(true);
            try {
                factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
                factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
                factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
                factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            } catch (Exception ignored) { }

            try (InputStream input = response.body().byteStream()) {
                factory.newSAXParser().parse(input, new DefaultHandler() {
                    private Entry current;
                    private String activeField;
                    private final StringBuilder fieldText = new StringBuilder();

                    @Override
                    public void startElement(String uri, String localName, String qName,
                                             org.xml.sax.Attributes attributes) {
                        String tag = localName == null || localName.isEmpty()
                                ? stripPrefix(qName) : localName;
                        if ("response".equals(tag)) {
                            current = new Entry();
                            activeField = null;
                        } else if (current != null) {
                            if ("collection".equals(tag)) current.directory = true;
                            if ("href".equals(tag) || "displayname".equals(tag) ||
                                    "getcontentlength".equals(tag) || "getlastmodified".equals(tag)
                                    || "creationdate".equals(tag) || "getetag".equals(tag)) {
                                activeField = tag;
                                fieldText.setLength(0);
                            }
                        }
                    }

                    @Override
                    public void characters(char[] ch, int start, int length) {
                        if (current != null && activeField != null) {
                            fieldText.append(ch, start, length);
                        }
                    }

                    @Override
                    public void endElement(String uri, String localName, String qName) throws SAXException {
                        String tag = localName == null || localName.isEmpty()
                                ? stripPrefix(qName) : localName;
                        if (current == null) return;

                        if (activeField != null && tag.equals(activeField)) {
                            String value = fieldText.toString().trim();
                            if ("href".equals(activeField)) current.href = value;
                            else if ("displayname".equals(activeField)) current.name = value;
                            else if ("getcontentlength".equals(activeField)) {
                                try { current.size = Long.parseLong(value); }
                                catch (NumberFormatException ignored) { current.size = 0L; }
                            } else if ("getlastmodified".equals(activeField)) {
                                current.modifiedAt = parseHttpDate(value);
                            } else if ("creationdate".equals(activeField)) {
                                current.createdAt = parseIsoDate(value);
                            } else if ("getetag".equals(activeField)) {
                                current.etag = value;
                            }
                            activeField = null;
                            fieldText.setLength(0);
                        }

                        if ("response".equals(tag)) {
                            if (current.href != null && !current.href.isEmpty()) {
                                current.url = resolveHref(current.href);
                                if (current.url != null) {
                                    if (current.name == null || current.name.isEmpty()) {
                                        try {
                                            String path = new URL(current.url).getPath();
                                            while (path.length() > 1 && path.endsWith("/")) {
                                                path = path.substring(0, path.length() - 1);
                                            }
                                            current.name = path.substring(path.lastIndexOf('/') + 1);
                                        } catch (Exception ignored) {
                                            current.name = "";
                                        }
                                    }
                                    if (!current.name.isEmpty()) {
                                        try {
                                            consumer.onEntry(current);
                                        } catch (IOException exception) {
                                            throw new SAXException(exception);
                                        }
                                    }
                                }
                            }
                            current = null;
                            activeField = null;
                        }
                    }
                });
            } catch (SAXException exception) {
                Exception nested = exception.getException();
                if (nested instanceof IOException) throw (IOException) nested;
                throw new IOException("Не удалось разобрать ответ WebDAV", exception);
            } catch (Exception exception) {
                if (exception instanceof IOException) throw (IOException) exception;
                throw new IOException("Не удалось разобрать ответ WebDAV", exception);
            }
        }
    }

    private static String stripPrefix(String name) {
        if (name == null) return "";
        int colon = name.indexOf(':');
        return colon >= 0 ? name.substring(colon + 1) : name;
    }

    private Request.Builder request(String target) throws IOException {
        URL url = new URL(target);
        URL base = new URL(baseUrl);
        if (!url.getHost().equalsIgnoreCase(base.getHost()) ||
                !url.getProtocol().equalsIgnoreCase("https")) {
            throw new IOException("Отклонён адрес вне сервера WebDAV");
        }
        return new Request.Builder().url(target)
                .header("Authorization", authorization)
                .header("User-Agent", BuildConfig.IS_MOBILE
                        ? "MailCloud-Mobile/" + BuildConfig.VERSION_NAME
                        : "MailCloud-TV/" + BuildConfig.VERSION_NAME);
    }

    private String resolveHref(String href) {
        try {
            URL resolved = new URL(new URL(baseUrl), href);
            URL base = new URL(baseUrl);
            if (!resolved.getHost().equalsIgnoreCase(base.getHost()) ||
                    !resolved.getProtocol().equalsIgnoreCase("https")) return null;
            return resolved.toExternalForm();
        } catch (Exception ignored) {
            return null;
        }
    }

    boolean isInsideRootResource(String value) {
        return isInsideRoot(value);
    }

    boolean collectionExists(String collectionUrl) throws IOException {
        if (!isInsideRoot(collectionUrl)) {
            throw new IOException("Отклонён адрес коллекции WebDAV.");
        }
        final boolean[] found = {false};
        try {
            propfind(collectionUrl, "0", entry -> found[0] = true);
        } catch (RemoteResourceNotFoundException missing) {
            return false;
        }
        return found[0];
    }

    private boolean isInsideRoot(String value) {
        try {
            URL url = new URL(value);
            URL root = new URL(baseUrl);
            return url.getHost().equalsIgnoreCase(root.getHost()) &&
                    url.getPath().startsWith(root.getPath());
        } catch (Exception ignored) {
            return false;
        }
    }

    private static long parseIsoDate(String value) {
        if (value == null || value.trim().isEmpty()) return 0L;
        String normalized = value.trim();
        try {
            return OffsetDateTime.parse(normalized).toInstant().toEpochMilli();
        } catch (Exception ignored) { }
        try {
            return LocalDateTime.parse(normalized).toInstant(ZoneOffset.UTC).toEpochMilli();
        } catch (Exception ignored) { }
        return 0L;
    }

    private static String formatHttpDate(long timestamp) {
        SimpleDateFormat format = new SimpleDateFormat(
                "EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US);
        format.setTimeZone(TimeZone.getTimeZone("GMT"));
        return format.format(new Date(timestamp));
    }

    private static long parseHttpDate(String value) {
        if (value == null || value.trim().isEmpty()) return 0;
        String normalized = value.trim();
        try {
            return java.time.ZonedDateTime.parse(normalized,
                    java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME)
                    .toInstant().toEpochMilli();
        } catch (Exception ignored) { }
        long isoTimestamp = parseIsoDate(normalized);
        if (isoTimestamp > 0L) return isoTimestamp;

        String[] formats = {
                "EEE, dd MMM yyyy HH:mm:ss zzz",
                "EEEE, dd-MMM-yy HH:mm:ss zzz",
                "EEE MMM dd HH:mm:ss yyyy"
        };
        for (String pattern : formats) {
            try {
                SimpleDateFormat format = new SimpleDateFormat(pattern, Locale.US);
                format.setTimeZone(TimeZone.getTimeZone("GMT"));
                format.setLenient(false);
                Date date = format.parse(normalized);
                if (date != null) return date.getTime();
            } catch (ParseException ignored) { }
        }
        return 0;
    }

    static boolean isSupportedMediaFile(String name) {
        if (name == null) return false;
        String lower = name.toLowerCase(Locale.ROOT);
        return isImage(lower) || isVideo(lower);
    }

    private static boolean isImage(String name) {
        return endsWithAny(name, ".jpg", ".jpeg", ".png", ".webp", ".gif", ".bmp", ".heic", ".heif", ".tif", ".tiff");
    }

    private static boolean isVideo(String name) {
        return endsWithAny(name, ".mp4", ".m4v", ".mkv", ".mov", ".webm", ".avi", ".3gp", ".ts", ".mpeg", ".mpg");
    }

    private static boolean endsWithAny(String value, String... suffixes) {
        for (String suffix : suffixes) if (value.endsWith(suffix)) return true;
        return false;
    }

    private static String httpError(int code) {
        if (code == 401 || code == 403) {
            return "Mail.ru отклонил вход. Проверь почту и пароль внешнего приложения.";
        }
        if (code == 404) return "WebDAV-ресурс не найден (404).";
        return "Ошибка WebDAV: HTTP " + code;
    }
}
