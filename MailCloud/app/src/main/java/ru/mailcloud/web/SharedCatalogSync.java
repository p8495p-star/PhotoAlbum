package ru.mailcloud.web;

import android.net.Uri;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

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
    private static final int MAX_HEAD_BYTES = 8 * 1024;
    private static final int MAX_EVENT_BYTES = 64 * 1024;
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

    static Result sync(WebDavClient client, MediaIndexDatabase database) throws IOException {
        if (client == null || database == null) {
            throw new IOException("Общий каталог недоступен без подключения к облаку.");
        }

        String deviceId = database.getSharedCatalogDeviceId();
        String root = ensureFolder(client, client.rootUrl(), CATALOG_FOLDER);
        String devicesRoot = ensureFolder(client, root, DEVICES_FOLDER);
        String eventsRoot = ensureFolder(client, root, EVENTS_FOLDER);

        ensureFolder(client, devicesRoot, deviceId);
        String ownEventsRoot = ensureFolder(client, eventsRoot, deviceId);

        int published = publishPendingEvents(client, database, deviceId, ownEventsRoot);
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

        return new Result(published, pulled, applied, hasMore);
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
                client.putTextFile(eventUrl, record.payload, true);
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
