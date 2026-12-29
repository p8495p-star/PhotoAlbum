package ru.mailcloud.web;

import android.net.Uri;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.nio.charset.StandardCharsets;

/**
 * Append-only WebDAV change journal shared by MailCloud phone and TV.
 *
 * Each installation owns a distinct device folder. Event files are immutable
 * and sequence-numbered; a small per-device head.json advertises only events
 * which were uploaded successfully. This avoids concurrent whole-file writes
 * from the phone and TV.
 */
final class SharedCatalogSync {
    static final String CATALOG_FOLDER = ".mailcloud-catalog";
    private static final String DEVICES_FOLDER = "devices";
    private static final String EVENTS_FOLDER = "events";
    private static final String SNAPSHOTS_FOLDER = "snapshots";
    private static final int MAX_HEAD_BYTES = 8 * 1024;
    private static final int MAX_EVENT_BYTES = 256 * 1024;
    private static final int MAX_SNAPSHOT_CHUNK_BYTES = 1024 * 1024;
    private static final int SNAPSHOT_ITEMS_PER_CHUNK = 200;
    private static final int MAX_OUTBOX_BATCH = 250;
    private static final int MAX_PULL_PER_DEVICE_PER_SYNC = 500;

    static final class Result {
        final int published;
        final int pulled;
        final int applied;
        final boolean hasMore;

        Result(int published, int pulled, int applied, boolean hasMore) {
            this.published = published;
            this.pulled = pulled;
            this.applied = applied;
            this.hasMore = hasMore;
        }
    }

    private SharedCatalogSync() {
    }

    /**
     * Only one sync may publish a device head at a time. Screenshot and duplicate
     * WorkManager jobs can run concurrently, but they share the same local device
     * ID and append-only outbox sequence.
     */
    static synchronized Result sync(WebDavClient client, MediaIndexDatabase database) throws IOException {
        if (client == null || database == null) {
            throw new IOException("Общий каталог недоступен без подключения к облаку.");
        }

        String deviceId = database.getSharedCatalogDeviceId();
        String root = ensureFolder(client, client.rootUrl(), CATALOG_FOLDER);
        String devicesRoot = ensureFolder(client, root, DEVICES_FOLDER);
        String eventsRoot = ensureFolder(client, root, EVENTS_FOLDER);
        String snapshotsRoot = ensureFolder(client, root, SNAPSHOTS_FOLDER);

        ensureFolder(client, devicesRoot, deviceId);
        String ownEventsRoot = ensureFolder(client, eventsRoot, deviceId);

        int published = publishPendingEvents(client, database, deviceId, ownEventsRoot);
        ensureOwnSnapshot(client, database, snapshotsRoot, deviceId);
        // Changes can arrive while a one-time snapshot is being serialized/uploaded.
        // They are sequenced after snapshot_sequence and remain replayable by new devices.
        published += publishPendingEvents(client, database, deviceId, ownEventsRoot);

        long headSequence = database.getSharedCatalogPublishedSequence();
        publishHead(client, database, devicesRoot, deviceId, headSequence);

        int pulled = 0;
        int applied = 0;
        boolean hasMore = false;
        ArrayList<WebDavClient.CloudEntry> deviceEntries =
                client.listRawChildren(devicesRoot);

        for (WebDavClient.CloudEntry entry : deviceEntries) {
            if (!entry.directory || entry.name == null
                    || entry.name.equals(deviceId) || !isValidDeviceId(entry.name)) {
                continue;
            }
            PullResult result = pullDeviceEvents(
                    client, database, entry.name, eventsRoot, devicesRoot);
            pulled += result.pulled;
            applied += result.applied;
            hasMore |= result.hasMore;
        }

        database.markSharedCatalogSyncSuccess(System.currentTimeMillis());
        return new Result(published, pulled, applied, hasMore);
    }

    /**
     * Hydrates an empty installation from an already-published device snapshot.
     * If no complete snapshot exists (or a chunk is damaged), the caller falls
     * back to a normal full WebDAV scan. A partial import is always cleared.
     */
    static boolean bootstrapFromAnySnapshot(
            WebDavClient client, MediaIndexDatabase database) {
        if (client == null || database == null || database.getFileCount() > 0L) return false;

        final String catalogRoot = childFolderUrl(client.rootUrl(), CATALOG_FOLDER);
        final String devicesRoot;
        final String snapshotsRoot;
        final ArrayList<WebDavClient.CloudEntry> devices;
        try {
            if (!client.collectionExists(catalogRoot)) return false;
            devicesRoot = childFolderUrl(catalogRoot, DEVICES_FOLDER);
            if (!client.collectionExists(devicesRoot)) return false;
            snapshotsRoot = childFolderUrl(catalogRoot, SNAPSHOTS_FOLDER);
            devices = client.listRawChildren(devicesRoot);
        } catch (Exception catalogUnavailable) {
            AppErrorLog.record("SHARED_CATALOG_BOOTSTRAP_UNAVAILABLE",
                    ".mailcloud-catalog", catalogUnavailable);
            android.util.Log.w("SharedCatalogSync",
                    "Общий каталог пока недоступен; будет выполнено обычное сканирование.",
                    catalogUnavailable);
            return false;
        }

        String localDeviceId = database.getSharedCatalogDeviceId();
        for (WebDavClient.CloudEntry device : devices) {
            if (!device.directory || device.name == null
                    || !isValidDeviceId(device.name) || device.name.equals(localDeviceId)) continue;

            try {
                String remoteHeadUrl = childFileUrl(
                        childFolderUrl(devicesRoot, device.name), "head.json");
                if (!client.resourceExists(remoteHeadUrl)) continue;

                JSONObject head = new JSONObject(client.readTextFile(remoteHeadUrl, MAX_HEAD_BYTES));
                if (head.optInt("schema", -1) != SharedCatalogEvent.SCHEMA_VERSION
                        || !device.name.equals(head.optString("device_id", ""))
                        || !head.optBoolean("snapshot_ready", false)) continue;

                String snapshotId = head.optString("snapshot_id", "");
                long snapshotSequence = head.optLong("snapshot_sequence", -1L);
                int chunkCount = head.optInt("snapshot_chunks", 0);
                long expectedItems = head.optLong("snapshot_items", -1L);
                long latestSequence = head.optLong("latest_sequence", -1L);
                if (!isValidDeviceId(snapshotId) || snapshotSequence < 0L
                        || latestSequence < snapshotSequence
                        || chunkCount <= 0 || chunkCount > 10000
                        || expectedItems <= 0L || expectedItems > 1_000_000L) continue;

                String deviceSnapshotsRoot = childFolderUrl(snapshotsRoot, device.name);
                String snapshotFolder = childFolderUrl(deviceSnapshotsRoot, snapshotId);
                long importedItems = 0L;

                for (int chunkIndex = 0; chunkIndex < chunkCount; chunkIndex++) {
                    String chunkName = String.format(java.util.Locale.US, "%06d.json", chunkIndex);
                    String chunkUrl = childFileUrl(snapshotFolder, chunkName);
                    JSONObject chunk = new JSONObject(
                            client.readTextFile(chunkUrl, MAX_SNAPSHOT_CHUNK_BYTES));
                    if (chunk.optInt("schema", -1) != SharedCatalogEvent.SCHEMA_VERSION
                            || !device.name.equals(chunk.optString("device_id", ""))
                            || !snapshotId.equals(chunk.optString("snapshot_id", ""))
                            || chunk.optInt("chunk_index", -1) != chunkIndex) {
                        throw new IOException("Фрагмент снимка общего каталога не прошёл проверку.");
                    }

                    org.json.JSONArray array = chunk.getJSONArray("items");
                    if (array.length() <= 0 || array.length() > SNAPSHOT_ITEMS_PER_CHUNK) {
                        throw new IOException("Некорректный размер фрагмента снимка каталога.");
                    }
                    ArrayList<MediaIndexDatabase.CatalogSnapshotRecord> records =
                            new ArrayList<>(array.length());
                    for (int i = 0; i < array.length(); i++) {
                        JSONObject item = array.getJSONObject(i);
                        String url = item.getString("url");
                        if (!client.isInsideRootResource(url)) {
                            throw new IOException("Снимок каталога содержит адрес вне облака.");
                        }
                        WebDavClient.MediaFile media = new WebDavClient.MediaFile(
                                url, item.getString("name"), item.optBoolean("is_video", false),
                                item.optLong("size", 0L), item.optLong("modified_at", 0L),
                                item.optLong("date_taken", 0L), item.optLong("created_at", 0L),
                                item.optString("date_source", ""));
                        int rotation = item.optInt("rotation_degrees", 0);
                        Boolean screenshot = item.has("is_screenshot")
                                ? item.getBoolean("is_screenshot") : null;
                        String hash = item.has("sha256") ? item.getString("sha256") : null;
                        records.add(new MediaIndexDatabase.CatalogSnapshotRecord(
                                media, rotation, screenshot, hash,
                                item.optLong("catalog_occurred_at", 0L),
                                item.optString("catalog_device_id", ""),
                                item.optLong("catalog_sequence", 0L)));
                    }
                    database.applySharedCatalogSnapshotBatch(records);
                    importedItems += records.size();
                }

                if (importedItems != expectedItems) {
                    throw new IOException("Количество файлов в снимке общего каталога не совпало.");
                }
                HashMap<String, Long> knownCursors = new HashMap<>();
                JSONObject cursorsJson = head.optJSONObject("catalog_cursors");
                if (cursorsJson != null) {
                    java.util.Iterator<String> cursorKeys = cursorsJson.keys();
                    while (cursorKeys.hasNext()) {
                        String cursorDeviceId = cursorKeys.next();
                        if (!isValidDeviceId(cursorDeviceId)) continue;
                        long cursorSequence = cursorsJson.optLong(cursorDeviceId, -1L);
                        if (cursorSequence >= 0L) knownCursors.put(cursorDeviceId, cursorSequence);
                    }
                }
                database.finishSharedCatalogSnapshotImport(
                        device.name, snapshotSequence, knownCursors);
                return true;
            } catch (Exception snapshotFailure) {
                database.clearPartialSharedCatalogSnapshotImport();
                AppErrorLog.record("SHARED_CATALOG_SNAPSHOT_IMPORT",
                        "device_id=" + device.name, snapshotFailure);
                android.util.Log.w("SharedCatalogSync",
                        "Не удалось загрузить снимок устройства " + device.name
                                + "; выполняется резервное полное сканирование.",
                        snapshotFailure);
            }
        }
        return false;
    }



    private static void ensureOwnSnapshot(
            WebDavClient client,
            MediaIndexDatabase database,
            String snapshotsRoot,
            String deviceId) throws IOException {
        if (!database.isSharedCatalogSeeded()
                || !database.isIndexComplete()
                || database.getLastFullScanTimestamp() <= 0L
                || database.isSharedCatalogSnapshotPublished()) return;

        String snapshotId = UUID.randomUUID().toString().replace("-", "");
        long snapshotSequence = database.getSharedCatalogPublishedSequence();
        String deviceSnapshotsRoot = ensureFolder(client, snapshotsRoot, deviceId);
        String snapshotFolder = ensureFolder(client, deviceSnapshotsRoot, snapshotId);
        String afterUrl = "";
        int chunkIndex = 0;
        long itemCount = 0L;

        while (true) {
            List<MediaIndexDatabase.CatalogSnapshotRecord> records =
                    database.loadCatalogSnapshotPage(afterUrl, SNAPSHOT_ITEMS_PER_CHUNK);
            if (records.isEmpty()) break;

            JSONObject chunk = new JSONObject();
            try {
                chunk.put("schema", SharedCatalogEvent.SCHEMA_VERSION);
                chunk.put("device_id", deviceId);
                chunk.put("snapshot_id", snapshotId);
                chunk.put("chunk_index", chunkIndex);
                org.json.JSONArray array = new org.json.JSONArray();
                for (MediaIndexDatabase.CatalogSnapshotRecord record : records) {
                    WebDavClient.MediaFile media = record.media;
                    JSONObject item = new JSONObject();
                    item.put("url", media.url);
                    item.put("name", media.name);
                    item.put("is_video", media.video);
                    item.put("size", media.size);
                    item.put("modified_at", media.modifiedAt);
                    item.put("created_at", media.createdAt);
                    item.put("date_taken", media.dateTaken);
                    item.put("date_source", media.dateSource);
                    if (record.rotationDegrees != 0) item.put("rotation_degrees", record.rotationDegrees);
                    if (record.screenshot != null) item.put("is_screenshot", record.screenshot);
                    if (record.sha256 != null && !record.sha256.isEmpty()) item.put("sha256", record.sha256);
                    if (record.catalogOccurredAt > 0L && !record.catalogDeviceId.isEmpty()
                            && record.catalogSequence > 0L) {
                        item.put("catalog_occurred_at", record.catalogOccurredAt);
                        item.put("catalog_device_id", record.catalogDeviceId);
                        item.put("catalog_sequence", record.catalogSequence);
                    }
                    array.put(item);
                }
                chunk.put("items", array);
            } catch (JSONException exception) {
                throw new IOException("Не удалось сформировать фрагмент снимка общего каталога.", exception);
            }

            String payload = chunk.toString();
            if (payload.getBytes(StandardCharsets.UTF_8).length > MAX_SNAPSHOT_CHUNK_BYTES) {
                throw new IOException("Фрагмент снимка общего каталога превысил допустимый размер.");
            }
            String chunkName = String.format(java.util.Locale.US, "%06d.json", chunkIndex);
            client.putTextFile(childFileUrl(snapshotFolder, chunkName), payload, false);
            chunkIndex++;
            itemCount += records.size();
            afterUrl = records.get(records.size() - 1).media.url;
        }

        if (itemCount <= 0L || chunkIndex <= 0) return;
        database.markSharedCatalogSnapshotPublished(
                snapshotId, snapshotSequence, chunkIndex, itemCount);
    }



    private static final class PullResult {
        final int pulled;
        final int applied;
        final boolean hasMore;

        PullResult(int pulled, int applied, boolean hasMore) {
            this.pulled = pulled;
            this.applied = applied;
            this.hasMore = hasMore;
        }
    }

    private static int publishPendingEvents(
            WebDavClient client,
            MediaIndexDatabase database,
            String deviceId,
            String ownEventsRoot) throws IOException {
        int published = 0;
        Map<Long, String> bucketUrls = new HashMap<>();

        while (true) {
            List<MediaIndexDatabase.CatalogOutboxRecord> batch =
                    database.loadSharedCatalogOutbox(MAX_OUTBOX_BATCH);
            if (batch.isEmpty()) break;

            for (MediaIndexDatabase.CatalogOutboxRecord record : batch) {
                final SharedCatalogEvent event;
                try {
                    event = SharedCatalogEvent.fromJson(record.payload);
                } catch (JSONException exception) {
                    throw new IOException("Повреждено событие в локальной очереди общего каталога.",
                            exception);
                }
                if (!deviceId.equals(event.deviceId) || event.sequence != record.sequence) {
                    throw new IOException("Нарушена последовательность локального журнала каталога.");
                }

                long bucket = SharedCatalogEvent.bucketForSequence(record.sequence);
                String bucketUrl = bucketUrls.get(bucket);
                if (bucketUrl == null) {
                    bucketUrl = ensureFolder(client, ownEventsRoot,
                            SharedCatalogEvent.bucketName(bucket));
                    bucketUrls.put(bucket, bucketUrl);
                }

                String eventUrl = childFileUrl(
                        bucketUrl, SharedCatalogEvent.eventFileName(record.sequence));
                client.putTextFile(eventUrl, record.payload, false);
                database.markSharedCatalogEventPublished(record.sequence);
                published++;
            }
        }
        return published;
    }

    private static void publishHead(
            WebDavClient client,
            MediaIndexDatabase database,
            String devicesRoot,
            String deviceId,
            long latestSequence) throws IOException {
        JSONObject head = new JSONObject();
        try {
            head.put("schema", SharedCatalogEvent.SCHEMA_VERSION);
            head.put("device_id", deviceId);
            head.put("latest_sequence", Math.max(0L, latestSequence));
            boolean snapshotReady = database.isSharedCatalogSnapshotPublished();
            head.put("snapshot_ready", snapshotReady);
            if (snapshotReady) {
                head.put("snapshot_id", database.getSharedCatalogSnapshotId());
                head.put("snapshot_sequence", database.getSharedCatalogSnapshotSequence());
                head.put("snapshot_chunks", database.getSharedCatalogSnapshotChunkCount());
                head.put("snapshot_items", database.getSharedCatalogSnapshotItemCount());
            }
            JSONObject cursors = new JSONObject();
            for (Map.Entry<String, Long> entry : database.loadSharedCatalogCursors().entrySet()) {
                cursors.put(entry.getKey(), entry.getValue());
            }
            head.put("catalog_cursors", cursors);
            head.put("updated_at", System.currentTimeMillis());
        } catch (JSONException impossible) {
            throw new IOException("Не удалось сформировать заголовок общего каталога.", impossible);
        }
        String deviceFolder = childFolderUrl(devicesRoot, deviceId);
        String headUrl = childFileUrl(deviceFolder, "head.json");
        // Only this installation writes its own head file. Event payloads are
        // immutable and protected by If-None-Match: *.
        client.putTextFile(headUrl, head.toString(), false);
    }

    private static PullResult pullDeviceEvents(
            WebDavClient client,
            MediaIndexDatabase database,
            String remoteDeviceId,
            String eventsRoot,
            String devicesRoot) throws IOException {
        String remoteDeviceFolder = childFolderUrl(devicesRoot, remoteDeviceId);
        String headUrl = childFileUrl(remoteDeviceFolder, "head.json");
        // A device folder can be visible before its first head.json write.
        // This is an incomplete registration, not a broken catalogue.
        if (!client.resourceExists(headUrl)) return new PullResult(0, 0, false);
        final JSONObject head;
        try {
            head = new JSONObject(client.readTextFile(headUrl, MAX_HEAD_BYTES));
        } catch (JSONException exception) {
            throw new IOException("Повреждён заголовок каталога устройства " + remoteDeviceId + ".",
                    exception);
        }

        if (head.optInt("schema", -1) != SharedCatalogEvent.SCHEMA_VERSION
                || !remoteDeviceId.equals(head.optString("device_id", ""))) {
            throw new IOException("Неизвестный формат общего каталога устройства " + remoteDeviceId + ".");
        }
        long latestSequence = head.optLong("latest_sequence", -1L);
        if (latestSequence < 0L) {
            throw new IOException("Некорректный номер события в каталоге устройства " + remoteDeviceId + ".");
        }

        long cursor = database.getSharedCatalogCursor(remoteDeviceId);
        if (latestSequence <= cursor) return new PullResult(0, 0, false);

        String deviceEventsRoot = childFolderUrl(eventsRoot, remoteDeviceId);
        Map<Long, Map<String, String>> bucketEntries = new HashMap<>();
        int pulled = 0;
        int applied = 0;

        while (cursor < latestSequence && pulled < MAX_PULL_PER_DEVICE_PER_SYNC) {
            long sequence = cursor + 1L;
            long bucketNumber = SharedCatalogEvent.bucketForSequence(sequence);
            Map<String, String> bucket = bucketEntries.get(bucketNumber);
            if (bucket == null) {
                String bucketUrl = childFolderUrl(
                        deviceEventsRoot, SharedCatalogEvent.bucketName(bucketNumber));
                ArrayList<WebDavClient.CloudEntry> children = client.listRawChildren(bucketUrl);
                bucket = new HashMap<>();
                for (WebDavClient.CloudEntry child : children) {
                    if (!child.directory && child.name != null && child.url != null) {
                        bucket.put(child.name, child.url);
                    }
                }
                bucketEntries.put(bucketNumber, bucket);
            }

            String fileName = SharedCatalogEvent.eventFileName(sequence);
            String eventUrl = bucket.get(fileName);
            if (eventUrl == null) {
                // A head is advanced only after an immutable event upload has
                // succeeded. Do not skip a gap; retry the same cursor next time.
                throw new IOException("В журнале устройства " + remoteDeviceId
                        + " отсутствует событие " + sequence + ". Повторю синхронизацию позже.");
            }

            String json = client.readTextFile(eventUrl, MAX_EVENT_BYTES);
            final SharedCatalogEvent event;
            try {
                event = SharedCatalogEvent.fromJson(json);
            } catch (JSONException exception) {
                throw new IOException("Не удалось прочитать событие " + sequence
                        + " устройства " + remoteDeviceId + ".", exception);
            }
            if (!remoteDeviceId.equals(event.deviceId) || event.sequence != sequence) {
                throw new IOException("Событие общего каталога не прошло проверку источника или адреса.");
            }
            if (SharedCatalogEvent.SCREENSHOT_BATCH.equals(event.operation)) {
                for (SharedCatalogEvent.ScreenshotResult item : event.screenshotResults) {
                    if (!client.isInsideRootResource(item.url)) {
                        throw new IOException("Пакет скриншотных метаданных содержит адрес вне облака.");
                    }
                }
            } else if (!client.isInsideRootResource(event.url)) {
                throw new IOException("Событие общего каталога содержит адрес вне облака.");
            }

            boolean resourceAvailable = true;
            if (SharedCatalogEvent.UPSERT.equals(event.operation)
                    || SharedCatalogEvent.DATE.equals(event.operation)) {
                // The journal can contain a delayed observation from just before
                // another device deleted the original file. Never resurrect it
                // solely from an old metadata record.
                resourceAvailable = client.resourceExists(event.url);
            }
            if (resourceAvailable && database.applyRemoteSharedCatalogEvent(event)) {
                applied++;
            }

            cursor = sequence;
            database.setSharedCatalogCursor(remoteDeviceId, cursor);
            pulled++;
        }

        return new PullResult(pulled, applied, cursor < latestSequence);
    }

    private static String ensureFolder(
            WebDavClient client, String parentUrl, String folderName) throws IOException {
        String folderUrl = childFolderUrl(parentUrl, folderName);
        if (client.collectionExists(folderUrl)) return folderUrl;
        try {
            client.createFolder(parentUrl, folderName);
        } catch (IOException createFailure) {
            // Another request from the same account may have created it.
            if (!client.collectionExists(folderUrl)) throw createFailure;
        }
        if (!client.collectionExists(folderUrl)) {
            throw new IOException("Не удалось создать папку общего каталога: " + folderName);
        }
        return folderUrl;
    }

    private static String childFolderUrl(String parentUrl, String name) {
        String parent = parentUrl.endsWith("/") ? parentUrl : parentUrl + "/";
        return parent + Uri.encode(name) + "/";
    }

    private static String childFileUrl(String parentUrl, String name) {
        String parent = parentUrl.endsWith("/") ? parentUrl : parentUrl + "/";
        return parent + Uri.encode(name);
    }

    private static boolean isValidDeviceId(String deviceId) {
        if (deviceId == null || deviceId.length() < 16 || deviceId.length() > 64) return false;
        for (int i = 0; i < deviceId.length(); i++) {
            char c = deviceId.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) return false;
        }
        return true;
    }
}
