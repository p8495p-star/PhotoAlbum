package ru.mailcloud.web;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Immutable, append-only change record exchanged between MailCloud devices.
 * Events are stored as unique WebDAV files; no device overwrites another
 * device's journal.
 */
final class SharedCatalogEvent {
    static final int SCHEMA_VERSION = 1;

    static final String UPSERT = "UPSERT";
    static final String DELETE = "DELETE";
    static final String ROTATION = "ROTATION";
    static final String SCREENSHOT = "SCREENSHOT";
    static final String HASH = "HASH";
    static final String DATE = "DATE";
    static final String SCREENSHOT_BATCH = "SCREENSHOT_BATCH";

    static final class ScreenshotResult {
        final String url;
        final long size;
        final long modifiedAt;
        final boolean screenshot;

        ScreenshotResult(String url, long size, long modifiedAt, boolean screenshot) {
            if (url == null || url.trim().isEmpty()) {
                throw new IllegalArgumentException("Screenshot metadata URL is required.");
            }
            this.url = url;
            this.size = Math.max(0L, size);
            this.modifiedAt = Math.max(0L, modifiedAt);
            this.screenshot = screenshot;
        }
    }

    final String deviceId;
    final long sequence;
    final long occurredAt;
    final String operation;
    final String url;
    final String name;
    final boolean video;
    final long size;
    final long modifiedAt;
    final long createdAt;
    final long dateTaken;
    final String dateSource;
    final Integer rotationDegrees;
    final Boolean screenshot;
    final String sha256;
    final List<ScreenshotResult> screenshotResults;

    private SharedCatalogEvent(
            String deviceId, long sequence, long occurredAt, String operation, String url,
            String name, boolean video, long size, long modifiedAt, long createdAt,
            long dateTaken, String dateSource, Integer rotationDegrees,
            Boolean screenshot, String sha256, List<ScreenshotResult> screenshotResults) {
        this.deviceId = deviceId == null ? "" : deviceId;
        this.sequence = sequence;
        this.occurredAt = occurredAt;
        this.operation = operation == null ? "" : operation;
        this.url = url == null ? "" : url;
        this.name = name == null ? "" : name;
        this.video = video;
        this.size = Math.max(0L, size);
        this.modifiedAt = Math.max(0L, modifiedAt);
        this.createdAt = Math.max(0L, createdAt);
        this.dateTaken = Math.max(0L, dateTaken);
        this.dateSource = dateSource == null ? "" : dateSource;
        this.rotationDegrees = rotationDegrees == null ? null
                : SharedRotationMetadata.normalizeDegrees(rotationDegrees);
        this.screenshot = screenshot;
        this.sha256 = sha256;
        this.screenshotResults = screenshotResults == null
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(screenshotResults));
    }

    static SharedCatalogEvent upsert(String deviceId, WebDavClient.MediaFile item) {
        if (item == null) throw new IllegalArgumentException("Media item is required.");
        return new SharedCatalogEvent(deviceId, 0L, System.currentTimeMillis(),
                UPSERT, item.url, item.name, item.video, item.size,
                item.modifiedAt, item.createdAt, item.dateTaken, item.dateSource,
                null, null, null, null);
    }

    static SharedCatalogEvent delete(String deviceId, String url, long size, long modifiedAt) {
        return new SharedCatalogEvent(deviceId, 0L, System.currentTimeMillis(),
                DELETE, url, "", false, size, modifiedAt, 0L, 0L, "",
                null, null, null, null);
    }

    static SharedCatalogEvent rotation(String deviceId, String url, int degrees,
                                       long size, long modifiedAt) {
        return new SharedCatalogEvent(deviceId, 0L, System.currentTimeMillis(),
                ROTATION, url, "", false, size, modifiedAt, 0L, 0L, "",
                degrees, null, null, null);
    }

    static SharedCatalogEvent screenshot(String deviceId, String url, boolean value,
                                         long size, long modifiedAt) {
        return new SharedCatalogEvent(deviceId, 0L, System.currentTimeMillis(),
                SCREENSHOT, url, "", false, size, modifiedAt, 0L, 0L, "",
                null, value, null, null);
    }

    static SharedCatalogEvent hash(String deviceId, String url, String value,
                                   long size, long modifiedAt) {
        return new SharedCatalogEvent(deviceId, 0L, System.currentTimeMillis(),
                HASH, url, "", false, size, modifiedAt, 0L, 0L, "",
                null, null, value, null);
    }

    static SharedCatalogEvent date(String deviceId, WebDavClient.MediaFile item) {
        if (item == null) throw new IllegalArgumentException("Media item is required.");
        return new SharedCatalogEvent(deviceId, 0L, System.currentTimeMillis(),
                DATE, item.url, item.name, item.video, item.size,
                item.modifiedAt, item.createdAt, item.dateTaken, item.dateSource,
                null, null, null, null);
    }

    static SharedCatalogEvent screenshotBatch(
            String deviceId, List<ScreenshotResult> results) {
        if (results == null || results.isEmpty() || results.size() > 100) {
            throw new IllegalArgumentException("A screenshot metadata batch must contain 1 to 100 records.");
        }
        return new SharedCatalogEvent(deviceId, 0L, System.currentTimeMillis(),
                SCREENSHOT_BATCH, "", "", false, 0L, 0L, 0L, 0L, "",
                null, null, null, results);
    }

    SharedCatalogEvent withDeviceId(String value) {
        return new SharedCatalogEvent(value, sequence, occurredAt, operation, url, name,
                video, size, modifiedAt, createdAt, dateTaken, dateSource,
                rotationDegrees, screenshot, sha256, screenshotResults);
    }

    SharedCatalogEvent withSequence(long value) {
        return new SharedCatalogEvent(deviceId, value, occurredAt, operation, url, name,
                video, size, modifiedAt, createdAt, dateTaken, dateSource,
                rotationDegrees, screenshot, sha256, screenshotResults);
    }

    JSONObject toJson() throws JSONException {
        JSONObject json = new JSONObject();
        json.put("schema", SCHEMA_VERSION);
        json.put("device_id", deviceId);
        json.put("sequence", sequence);
        json.put("occurred_at", occurredAt);
        json.put("operation", operation);
        if (SCREENSHOT_BATCH.equals(operation)) {
            JSONArray array = new JSONArray();
            for (ScreenshotResult item : screenshotResults) {
                JSONObject entry = new JSONObject();
                entry.put("url", item.url);
                entry.put("size", item.size);
                entry.put("modified_at", item.modifiedAt);
                entry.put("is_screenshot", item.screenshot);
                array.put(entry);
            }
            json.put("items", array);
            return json;
        }
        json.put("url", url);
        if (!name.isEmpty()) json.put("name", name);
        if (UPSERT.equals(operation) || DATE.equals(operation)) {
            json.put("is_video", video);
            json.put("size", size);
            json.put("modified_at", modifiedAt);
            json.put("created_at", createdAt);
            json.put("date_taken", dateTaken);
            json.put("date_source", dateSource);
        } else {
            json.put("size", size);
            json.put("modified_at", modifiedAt);
        }
        if (rotationDegrees != null) json.put("rotation_degrees", rotationDegrees);
        if (screenshot != null) json.put("is_screenshot", screenshot);
        if (sha256 != null) json.put("sha256", sha256);
        return json;
    }

    static SharedCatalogEvent fromJson(String source) throws JSONException {
        if (source == null || source.length() > 64 * 1024) {
            throw new JSONException("Invalid shared catalog event size.");
        }
        JSONObject json = new JSONObject(source);
        if (json.getInt("schema") != SCHEMA_VERSION) {
            throw new JSONException("Unsupported shared catalog schema.");
        }
        String deviceId = json.getString("device_id");
        long sequence = json.getLong("sequence");
        long occurredAt = json.getLong("occurred_at");
        String operation = json.getString("operation");
        String url = json.optString("url", "");
        if (deviceId.trim().isEmpty() || sequence <= 0L || occurredAt <= 0L
                || (!SCREENSHOT_BATCH.equals(operation) && url.trim().isEmpty())
                || !isSupportedOperation(operation)) {
            throw new JSONException("Incomplete shared catalog event.");
        }

        ArrayList<ScreenshotResult> batch = new ArrayList<>();
        if (SCREENSHOT_BATCH.equals(operation)) {
            JSONArray array = json.getJSONArray("items");
            if (array.length() <= 0 || array.length() > 100) {
                throw new JSONException("Invalid screenshot metadata batch size.");
            }
            for (int i = 0; i < array.length(); i++) {
                JSONObject entry = array.getJSONObject(i);
                String itemUrl = entry.getString("url");
                if (itemUrl.trim().isEmpty()) throw new JSONException("Missing screenshot item URL.");
                batch.add(new ScreenshotResult(itemUrl,
                        entry.optLong("size", 0L),
                        entry.optLong("modified_at", 0L),
                        entry.getBoolean("is_screenshot")));
            }
        }

        Integer rotation = json.has("rotation_degrees")
                ? json.getInt("rotation_degrees") : null;
        Boolean screenshot = json.has("is_screenshot")
                ? json.getBoolean("is_screenshot") : null;
        String hash = json.has("sha256") ? json.getString("sha256") : null;

        return new SharedCatalogEvent(deviceId, sequence, occurredAt, operation, url,
                json.optString("name", ""), json.optBoolean("is_video", false),
                json.optLong("size", 0L), json.optLong("modified_at", 0L),
                json.optLong("created_at", 0L), json.optLong("date_taken", 0L),
                json.optString("date_source", ""), rotation, screenshot, hash, batch);
    }

    static boolean isSupportedOperation(String operation) {
        return UPSERT.equals(operation) || DELETE.equals(operation)
                || ROTATION.equals(operation) || SCREENSHOT.equals(operation)
                || HASH.equals(operation) || DATE.equals(operation)
                || SCREENSHOT_BATCH.equals(operation);
    }

    static long bucketForSequence(long sequence) {
        if (sequence <= 0L) return 0L;
        return (sequence - 1L) / 1000L;
    }

    static String bucketName(long bucket) {
        return String.format(java.util.Locale.US, "%08d", Math.max(0L, bucket));
    }

    static String eventFileName(long sequence) {
        return String.format(java.util.Locale.US, "%020d.json", sequence);
    }
}
