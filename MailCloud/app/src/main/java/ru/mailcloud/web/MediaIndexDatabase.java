package ru.mailcloud.web;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

final class MediaIndexDatabase extends SQLiteOpenHelper {
    private static final String DATABASE_NAME = "mailcloud_media_index.db";
    private static final int DATABASE_VERSION = 15;
    // Keep large archive reads inside a bounded CursorWindow on Android devices.
    private static final int CURSOR_PAGE_SIZE = 400;
    private static final String TABLE_MEDIA = "media";
    private static final String TABLE_META = "index_meta";
    private static final String TABLE_ROTATION = "media_rotation";
    private static final String TABLE_SCREENSHOT_METADATA = "media_screenshot_metadata";
    private static final String TABLE_HASH_CACHE = "media_hash_cache";
    private static final String TABLE_CATALOG_OUTBOX = "shared_catalog_outbox";
    private static final String TABLE_CATALOG_CURSORS = "shared_catalog_cursors";
    private static final String TABLE_CATALOG_STATE = "shared_catalog_state";
    // Capture metadata wins; if absent, use DAV creation date, then DAV modified date.
    private static final String DATE_EXPRESSION =
            "COALESCE(NULLIF(date_taken, 0), NULLIF(created_at, 0), modified_at)";
    private static final String DATE_KEY_EXPRESSION =
            "strftime('%Y-%m-%d', (" + DATE_EXPRESSION +
                    ") / 1000, 'unixepoch', 'localtime')";

    // Empty means the complete archive. A non-empty value scopes calendar
    // queries to one WebDAV folder and all folders below it.
    private String folderScopeUrl;

    MediaIndexDatabase(Context context) {
        super(context, DATABASE_NAME, null, DATABASE_VERSION);
        setWriteAheadLoggingEnabled(true);
    }

    @Override
    public void onConfigure(SQLiteDatabase db) {
        super.onConfigure(db);
        // PRAGMA busy_timeout returns a result row. Android requires result-producing
        // statements to use query/rawQuery rather than execSQL; execSQL here crashes
        // during SQLiteOpenHelper initialization on Android 16.
        try (Cursor cursor = db.rawQuery("PRAGMA busy_timeout=15000", null)) {
            if (!cursor.moveToFirst() || cursor.getInt(0) != 15000) {
                throw new IllegalStateException("SQLite busy_timeout не установлен в 15000 мс.");
            }
        }
    }

    synchronized void setFolderScope(String folderUrl) {
        String normalized = folderUrl == null ? "" : folderUrl.trim();
        if (normalized.isEmpty()) {
            folderScopeUrl = null;
            return;
        }
        folderScopeUrl = normalized.endsWith("/") ? normalized : normalized + "/";
    }

    private String folderScopeWhere() {
        return folderScopeUrl == null ? "" : " AND substr(url, 1, ?) = ?";
    }

    private String[] withFolderScopeArgs(String[] args) {
        return withFolderScopeArgs(args, 1, args == null ? 0 : args.length);
    }

    private String[] withFolderScopeArgs(String[] args, int repetitions) {
        return withFolderScopeArgs(args, repetitions, args == null ? 0 : args.length);
    }

    // Insert the folder predicate arguments at the same position as its SQL
    // placeholders. Paginated queries place the folder predicate before LIMIT/OFFSET.
    private String[] withFolderScopeArgs(String[] args, int repetitions, int insertionIndex) {
        if (folderScopeUrl == null || repetitions <= 0) return args;
        int originalLength = args == null ? 0 : args.length;
        int prefixLength = Math.max(0, Math.min(insertionIndex, originalLength));
        String[] result = new String[originalLength + repetitions * 2];
        if (prefixLength > 0) System.arraycopy(args, 0, result, 0, prefixLength);
        for (int i = 0; i < repetitions; i++) {
            result[prefixLength + i * 2] = String.valueOf(folderScopeUrl.length());
            result[prefixLength + i * 2 + 1] = folderScopeUrl;
        }
        int suffixLength = originalLength - prefixLength;
        if (suffixLength > 0) {
            System.arraycopy(args, prefixLength, result,
                    prefixLength + repetitions * 2, suffixLength);
        }
        return result;
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE " + TABLE_MEDIA + " (" +
                "url TEXT PRIMARY KEY NOT NULL," +
                "name TEXT NOT NULL," +
                "is_video INTEGER NOT NULL," +
                "size INTEGER NOT NULL," +
                "modified_at INTEGER NOT NULL," +
                "created_at INTEGER NOT NULL DEFAULT 0," +
                "date_taken INTEGER NOT NULL DEFAULT 0," +
                "scan_token TEXT NOT NULL DEFAULT ''," +
                "date_source TEXT NOT NULL DEFAULT '')");
        db.execSQL("CREATE INDEX idx_media_modified_at ON " + TABLE_MEDIA + "(modified_at)");
        db.execSQL("CREATE INDEX idx_media_modified_order ON " + TABLE_MEDIA +
                "(modified_at DESC, name COLLATE NOCASE ASC)");
        db.execSQL("CREATE INDEX idx_media_type_modified_order ON " + TABLE_MEDIA +
                "(is_video, modified_at DESC, name COLLATE NOCASE ASC)");
        db.execSQL("CREATE INDEX idx_media_modified_order_asc ON " + TABLE_MEDIA +
                "(modified_at ASC, name COLLATE NOCASE ASC, url ASC)");
        db.execSQL("CREATE INDEX idx_media_type_modified_order_asc ON " + TABLE_MEDIA +
                "(is_video, modified_at ASC, name COLLATE NOCASE ASC, url ASC)");
        db.execSQL("CREATE INDEX idx_media_date_sort ON " + TABLE_MEDIA +
                "(" + DATE_EXPRESSION + " ASC, name COLLATE NOCASE ASC, url ASC)");
        db.execSQL("CREATE TABLE " + TABLE_META + " (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)");
        db.execSQL("CREATE TABLE " + TABLE_ROTATION + " (url TEXT PRIMARY KEY NOT NULL, rotation_degrees INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE " + TABLE_SCREENSHOT_METADATA + " ("
                + "url TEXT PRIMARY KEY NOT NULL, size INTEGER NOT NULL, modified_at INTEGER NOT NULL, "
                + "is_screenshot INTEGER NOT NULL, auto_delete_deferred INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE INDEX idx_media_screenshot_scan ON " + TABLE_MEDIA
                + "(is_video, size, url)");
        db.execSQL("CREATE TABLE " + TABLE_HASH_CACHE + " ("
                + "url TEXT PRIMARY KEY NOT NULL, size INTEGER NOT NULL, modified_at INTEGER NOT NULL, "
                + "sha256 TEXT NOT NULL, etag TEXT NOT NULL DEFAULT '')");
        setMeta(db, "index_complete", "0");
        setMeta(db, "last_sync_at", "0");
        setMeta(db, "last_full_scan_at", "0");
        setMeta(db, "shared_catalog_seeded", "0");
        setMeta(db, "shared_catalog_published_sequence", "0");
        setMeta(db, "shared_catalog_snapshot_published", "0");
        setMeta(db, "shared_catalog_snapshot_imported", "0");
        createSharedCatalogTables(db);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE " + TABLE_MEDIA +
                    " ADD COLUMN scan_token TEXT NOT NULL DEFAULT ''");
            db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE_META +
                    " (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)");
            long existingRows = queryLong(db, "SELECT COUNT(*) FROM " + TABLE_MEDIA, null);
            // Keep an already completed v1 index. Failed v1 scans never persisted partial rows.
            setMeta(db, "index_complete", existingRows > 0L ? "1" : "0");
        }
        if (oldVersion < 3) {
            db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE_ROTATION +
                    " (url TEXT PRIMARY KEY NOT NULL, rotation_degrees INTEGER NOT NULL)");
        }
        if (oldVersion < 4) {
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_media_modified_order ON " + TABLE_MEDIA +
                    "(modified_at DESC, name COLLATE NOCASE ASC)");
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_media_type_modified_order ON " + TABLE_MEDIA +
                    "(is_video, modified_at DESC, name COLLATE NOCASE ASC)");
        }
        if (oldVersion < 5) {
            long latestIndexed = queryLong(db,
                    "SELECT COALESCE(MAX(modified_at), 0) FROM " + TABLE_MEDIA, null);
            // Existing v4 libraries are already indexed. Start the delta pass on
            // the day of their newest item and schedule one safe historical backfill.
            setMeta(db, "last_sync_at", String.valueOf(latestIndexed));
            setMeta(db, "last_full_scan_at", "0");
        }
        if (oldVersion < 6) {
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_media_modified_order_asc ON " + TABLE_MEDIA +
                    "(modified_at ASC, name COLLATE NOCASE ASC, url ASC)");
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_media_type_modified_order_asc ON " + TABLE_MEDIA +
                    "(is_video, modified_at ASC, name COLLATE NOCASE ASC, url ASC)");
        }
        if (oldVersion < 7) {
            db.execSQL("ALTER TABLE " + TABLE_MEDIA +
                    " ADD COLUMN created_at INTEGER NOT NULL DEFAULT 0");
            db.execSQL("ALTER TABLE " + TABLE_MEDIA +
                    " ADD COLUMN date_taken INTEGER NOT NULL DEFAULT 0");
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_media_date_sort ON " + TABLE_MEDIA +
                    "(" + DATE_EXPRESSION + " ASC, name COLLATE NOCASE ASC, url ASC)");
            setMeta(db, "last_full_scan_at", "0");
        }
        if (oldVersion < 8) {
            // Previous full scans may have completed with incomplete historical coverage.
            // Trigger a safe, additive pass after upgrading to rebuild history.
            setMeta(db, "last_full_scan_at", "0");
        }
        if (oldVersion < 9) {
            db.execSQL("ALTER TABLE " + TABLE_MEDIA +
                    " ADD COLUMN date_source TEXT NOT NULL DEFAULT ''");
            setMeta(db, "last_full_scan_at", "0");
        }
        if (oldVersion < 10) {
            ArrayList<String> trashedUrls = new ArrayList<>();
            try (Cursor cursor = db.rawQuery(
                    "SELECT url, name FROM " + TABLE_MEDIA
                            + " WHERE LOWER(name) LIKE '.trashed-%'", null)) {
                while (cursor.moveToNext()) {
                    if (AutoUploadFileFilter.isAndroidTrashedEntry(cursor.getString(1))) {
                        trashedUrls.add(cursor.getString(0));
                    }
                }
            }
            for (String url : trashedUrls) {
                db.delete(TABLE_MEDIA, "url = ?", new String[]{url});
                db.delete(TABLE_ROTATION, "url = ?", new String[]{url});
            }
            // Force a background full scan after the upgrade; incremental scans
            // also remove trashed cloud entries as they traverse each folder.
            setMeta(db, "last_full_scan_at", "0");
        }
        if (oldVersion < 11) {
            db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE_SCREENSHOT_METADATA + " ("
                    + "url TEXT PRIMARY KEY NOT NULL, size INTEGER NOT NULL, modified_at INTEGER NOT NULL, "
                    + "is_screenshot INTEGER NOT NULL)");
            db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE_HASH_CACHE + " ("
                    + "url TEXT PRIMARY KEY NOT NULL, size INTEGER NOT NULL, modified_at INTEGER NOT NULL, "
                    + "sha256 TEXT NOT NULL)");
        }
        if (oldVersion < 12) {
            createSharedCatalogTables(db);
            long existingRows = queryLong(db, "SELECT COUNT(*) FROM " + TABLE_MEDIA, null);
            // Existing installations already hold a baseline inventory. A fresh
            // installation seeds its own index first and only then publishes deltas.
            setMeta(db, "shared_catalog_seeded", existingRows > 0L ? "1" : "0");
            setMeta(db, "shared_catalog_published_sequence", "0");
            setMeta(db, "shared_catalog_snapshot_published", "0");
            setMeta(db, "shared_catalog_snapshot_imported", "0");
        }
        if (oldVersion < 13) {
            db.execSQL("ALTER TABLE " + TABLE_SCREENSHOT_METADATA
                    + " ADD COLUMN auto_delete_deferred INTEGER NOT NULL DEFAULT 0");
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_media_screenshot_scan ON " + TABLE_MEDIA
                    + "(is_video, size, url)");
        }
        if (oldVersion < 14) {
            db.execSQL("ALTER TABLE " + TABLE_HASH_CACHE
                    + " ADD COLUMN etag TEXT NOT NULL DEFAULT ''");
        }
        if (oldVersion < 15) {
            // The calendar now falls back to DAV:creationdate before Last-Modified.
            // Rebuild the functional index because its SQL expression has changed.
            db.execSQL("DROP INDEX IF EXISTS idx_media_date_sort");
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_media_date_sort ON " + TABLE_MEDIA +
                    "(" + DATE_EXPRESSION + " ASC, name COLLATE NOCASE ASC, url ASC)");

            // Retry metadata for items that were previously finalized using only
            // DAV dates, plus fresh uploads that were inserted without a retry marker.
            // Preserve explicit/manual dates and already resolved EXIF/XMP/QuickTime.
            db.execSQL("UPDATE " + TABLE_MEDIA + " SET "
                    + "date_taken = CASE WHEN date_taken > 0 THEN date_taken "
                    + "WHEN created_at > 0 THEN created_at ELSE 0 END, "
                    + "date_source = CASE WHEN created_at > 0 "
                    + "THEN 'RETRY_METADATA_WEBDAV_CREATED' "
                    + "ELSE 'RETRY_METADATA_WEBDAV_MODIFIED' END "
                    + "WHERE date_source IN ('WEBDAV_CREATED', 'WEBDAV_MODIFIED', 'NONE') "
                    + "OR (date_source = '' AND date_taken = 0)");

            // Force one safe additive scan so legacy and pre-fix upload rows enter
            // the normal metadata worker queue. The existing media index stays usable.
            setMeta(db, "last_full_scan_at", "0");
        }
    }

    private static void createSharedCatalogTables(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE_CATALOG_OUTBOX + " ("
                + "sequence INTEGER PRIMARY KEY AUTOINCREMENT, payload TEXT NOT NULL, created_at INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE_CATALOG_CURSORS + " ("
                + "device_id TEXT PRIMARY KEY NOT NULL, sequence INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE_CATALOG_STATE + " ("
                + "url TEXT PRIMARY KEY NOT NULL, modified_at INTEGER NOT NULL, occurred_at INTEGER NOT NULL, "
                + "device_id TEXT NOT NULL, sequence INTEGER NOT NULL, is_deleted INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_shared_catalog_state_occurred "
                + "ON " + TABLE_CATALOG_STATE + "(occurred_at)");
    }

    static final class CatalogOutboxRecord {
        final long sequence;
        final String payload;

        CatalogOutboxRecord(long sequence, String payload) {
            this.sequence = sequence;
            this.payload = payload;
        }
    }

    static final class CatalogSnapshotRecord {
        final WebDavClient.MediaFile media;
        final int rotationDegrees;
        final Boolean screenshot;
        final String sha256;
        final long catalogOccurredAt;
        final String catalogDeviceId;
        final long catalogSequence;

        CatalogSnapshotRecord(WebDavClient.MediaFile media, int rotationDegrees,
                              Boolean screenshot, String sha256, long catalogOccurredAt,
                              String catalogDeviceId, long catalogSequence) {
            this.media = media;
            this.rotationDegrees = SharedRotationMetadata.normalizeDegrees(rotationDegrees);
            this.screenshot = screenshot;
            this.sha256 = sha256;
            this.catalogOccurredAt = Math.max(0L, catalogOccurredAt);
            this.catalogDeviceId = catalogDeviceId == null ? "" : catalogDeviceId;
            this.catalogSequence = Math.max(0L, catalogSequence);
        }
    }

    synchronized String getSharedCatalogDeviceId() {
        SQLiteDatabase db = getWritableDatabase();
        String id = getMetaString(db, "shared_catalog_device_id");
        if (id == null || id.trim().isEmpty()) {
            id = UUID.randomUUID().toString().replace("-", "");
            setMeta(db, "shared_catalog_device_id", id);
        }
        return id;
    }

    private static String getMetaString(SQLiteDatabase db, String key) {
        try (Cursor cursor = db.query(TABLE_META, new String[]{"value"},
                "key = ?", new String[]{key}, null, null, null)) {
            return cursor.moveToFirst() ? cursor.getString(0) : null;
        }
    }

    synchronized boolean isSharedCatalogSeeded() {
        return "1".equals(getMetaString(getReadableDatabase(), "shared_catalog_seeded"));
    }

    synchronized long getSharedCatalogPendingEventCount() {
        return queryLong(getReadableDatabase(),
                "SELECT COUNT(*) FROM " + TABLE_CATALOG_OUTBOX, null);
    }

    synchronized long getSharedCatalogLastSuccessAt() {
        String value = getMetaString(getReadableDatabase(), "shared_catalog_last_success_at");
        try { return value == null ? 0L : Math.max(0L, Long.parseLong(value)); }
        catch (NumberFormatException ignored) { return 0L; }
    }

    synchronized void markSharedCatalogSyncSuccess(long timestamp) {
        setMeta(getWritableDatabase(), "shared_catalog_last_success_at",
                String.valueOf(Math.max(0L, timestamp)));
    }

    synchronized boolean isSharedCatalogSnapshotPublished() {
        return "1".equals(getMetaString(getReadableDatabase(), "shared_catalog_snapshot_published"));
    }

    synchronized boolean isSharedCatalogSnapshotImported() {
        return "1".equals(getMetaString(getReadableDatabase(), "shared_catalog_snapshot_imported"));
    }

    synchronized String getSharedCatalogSnapshotId() {
        return getMetaString(getReadableDatabase(), "shared_catalog_snapshot_id");
    }

    synchronized long getSharedCatalogSnapshotSequence() {
        String value = getMetaString(getReadableDatabase(), "shared_catalog_snapshot_sequence");
        try { return value == null ? 0L : Math.max(0L, Long.parseLong(value)); }
        catch (NumberFormatException ignored) { return 0L; }
    }

    synchronized int getSharedCatalogSnapshotChunkCount() {
        String value = getMetaString(getReadableDatabase(), "shared_catalog_snapshot_chunks");
        try { return value == null ? 0 : Math.max(0, Integer.parseInt(value)); }
        catch (NumberFormatException ignored) { return 0; }
    }

    synchronized long getSharedCatalogSnapshotItemCount() {
        String value = getMetaString(getReadableDatabase(), "shared_catalog_snapshot_items");
        try { return value == null ? 0L : Math.max(0L, Long.parseLong(value)); }
        catch (NumberFormatException ignored) { return 0L; }
    }

    synchronized void markSharedCatalogSnapshotPublished(
            String snapshotId, long sequence, int chunks, long items) {
        SQLiteDatabase db = getWritableDatabase();
        setMeta(db, "shared_catalog_snapshot_id", snapshotId);
        setMeta(db, "shared_catalog_snapshot_sequence", String.valueOf(Math.max(0L, sequence)));
        setMeta(db, "shared_catalog_snapshot_chunks", String.valueOf(Math.max(0, chunks)));
        setMeta(db, "shared_catalog_snapshot_items", String.valueOf(Math.max(0L, items)));
        setMeta(db, "shared_catalog_snapshot_published", "1");
    }

    synchronized HashMap<String, Long> loadSharedCatalogCursors() {
        HashMap<String, Long> cursors = new HashMap<>();
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT device_id, sequence FROM " + TABLE_CATALOG_CURSORS, null)) {
            while (cursor.moveToNext()) {
                cursors.put(cursor.getString(0), Math.max(0L, cursor.getLong(1)));
            }
        }
        return cursors;
    }

    synchronized void finishSharedCatalogSnapshotImport(
            String sourceDeviceId, long sequence, HashMap<String, Long> knownCursors) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            setMeta(db, "shared_catalog_snapshot_imported", "1");
            setMeta(db, "shared_catalog_seeded", "1");
            setMeta(db, "index_complete", "1");
            long now = System.currentTimeMillis();
            setMeta(db, "last_sync_at", String.valueOf(now));
            setMeta(db, "last_full_scan_at", String.valueOf(now));
            ContentValues cursor = new ContentValues();
            cursor.put("device_id", sourceDeviceId);
            cursor.put("sequence", Math.max(0L, sequence));
            db.insertWithOnConflict(
                    TABLE_CATALOG_CURSORS, null, cursor, SQLiteDatabase.CONFLICT_REPLACE);
            if (knownCursors != null) {
                for (java.util.Map.Entry<String, Long> entry : knownCursors.entrySet()) {
                    if (entry.getKey() == null || entry.getKey().trim().isEmpty()
                            || entry.getValue() == null || entry.getValue() < 0L) continue;
                    ContentValues remoteCursor = new ContentValues();
                    remoteCursor.put("device_id", entry.getKey());
                    remoteCursor.put("sequence", entry.getValue());
                    db.insertWithOnConflict(
                            TABLE_CATALOG_CURSORS, null, remoteCursor, SQLiteDatabase.CONFLICT_REPLACE);
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    synchronized void clearPartialSharedCatalogSnapshotImport() {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete(TABLE_MEDIA, null, null);
            db.delete(TABLE_ROTATION, null, null);
            db.delete(TABLE_SCREENSHOT_METADATA, null, null);
            db.delete(TABLE_HASH_CACHE, null, null);
            db.delete(TABLE_CATALOG_STATE, null, null);
            db.delete(TABLE_CATALOG_CURSORS, null, null);
            setMeta(db, "shared_catalog_snapshot_imported", "0");
            setMeta(db, "shared_catalog_seeded", "0");
            setMeta(db, "index_complete", "0");
            setMeta(db, "last_sync_at", "0");
            setMeta(db, "last_full_scan_at", "0");
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    synchronized long getSharedCatalogPublishedSequence() {
        String value = getMetaString(getReadableDatabase(), "shared_catalog_published_sequence");
        try { return value == null ? 0L : Math.max(0L, Long.parseLong(value)); }
        catch (NumberFormatException ignored) { return 0L; }
    }

    synchronized ArrayList<CatalogSnapshotRecord> loadCatalogSnapshotPage(
            String afterUrl, int limit) {
        ArrayList<CatalogSnapshotRecord> records = new ArrayList<>();
        if (limit <= 0) return records;
        String sql = "SELECT m.url, m.name, m.is_video, m.size, m.modified_at, "
                + "m.date_taken, m.created_at, m.date_source, "
                + "COALESCE(r.rotation_degrees, 0), s.is_screenshot, h.sha256, "
                + "COALESCE(c.occurred_at, 0) AS catalog_occurred_at, "
                + "c.device_id AS catalog_device_id, "
                + "COALESCE(c.sequence, 0) AS catalog_sequence "
                + "FROM " + TABLE_MEDIA + " m "
                + "LEFT JOIN " + TABLE_ROTATION + " r ON r.url = m.url "
                + "LEFT JOIN " + TABLE_SCREENSHOT_METADATA + " s ON s.url = m.url "
                + "AND s.size = m.size AND s.modified_at = m.modified_at "
                + "LEFT JOIN " + TABLE_HASH_CACHE + " h ON h.url = m.url "
                + "AND h.size = m.size AND h.modified_at = m.modified_at "
                + "LEFT JOIN " + TABLE_CATALOG_STATE + " c ON c.url = m.url "
                + "WHERE m.url > ? ORDER BY m.url ASC LIMIT ?";
        try (Cursor cursor = getReadableDatabase().rawQuery(
                sql, new String[]{afterUrl == null ? "" : afterUrl, String.valueOf(limit)})) {
            int catalogOccurredAtColumn = cursor.getColumnIndexOrThrow("catalog_occurred_at");
            int catalogDeviceIdColumn = cursor.getColumnIndexOrThrow("catalog_device_id");
            int catalogSequenceColumn = cursor.getColumnIndexOrThrow("catalog_sequence");
            while (cursor.moveToNext()) {
                WebDavClient.MediaFile media = mediaFileFromCursor(cursor);
                Boolean screenshot = cursor.isNull(9) ? null : cursor.getInt(9) != 0;
                records.add(new CatalogSnapshotRecord(
                        media, cursor.getInt(8), screenshot, cursor.getString(10),
                        cursor.getLong(catalogOccurredAtColumn),
                        cursor.getString(catalogDeviceIdColumn),
                        cursor.getLong(catalogSequenceColumn)));
            }
        }
        return records;
    }

    synchronized void applySharedCatalogSnapshotBatch(List<CatalogSnapshotRecord> records) {
        if (records == null || records.isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (CatalogSnapshotRecord record : records) {
                if (record == null || record.media == null || record.media.url == null
                        || record.media.url.trim().isEmpty()) continue;
                long existingModifiedAt = queryLong(db,
                        "SELECT COALESCE(modified_at, 0) FROM " + TABLE_MEDIA + " WHERE url = ?",
                        new String[]{record.media.url});
                if (existingModifiedAt > record.media.modifiedAt) continue;

                ContentValues media = new ContentValues();
                media.put("url", record.media.url);
                media.put("name", record.media.name);
                media.put("is_video", record.media.video ? 1 : 0);
                media.put("size", record.media.size);
                media.put("modified_at", record.media.modifiedAt);
                media.put("created_at", record.media.createdAt);
                media.put("date_taken", record.media.dateTaken);
                media.put("date_source", record.media.dateSource);
                media.put("scan_token", "");
                db.insertWithOnConflict(TABLE_MEDIA, null, media, SQLiteDatabase.CONFLICT_REPLACE);

                putRotation(db, record.media.url, record.rotationDegrees);

                if (record.screenshot != null) {
                    ContentValues screenshot = new ContentValues();
                    screenshot.put("url", record.media.url);
                    screenshot.put("size", record.media.size);
                    screenshot.put("modified_at", record.media.modifiedAt);
                    screenshot.put("is_screenshot", record.screenshot ? 1 : 0);
                    db.insertWithOnConflict(
                            TABLE_SCREENSHOT_METADATA, null, screenshot, SQLiteDatabase.CONFLICT_REPLACE);
                }
                if (record.sha256 != null && !record.sha256.trim().isEmpty()) {
                    ContentValues hash = new ContentValues();
                    hash.put("url", record.media.url);
                    hash.put("size", record.media.size);
                    hash.put("modified_at", record.media.modifiedAt);
                    hash.put("sha256", record.sha256);
                    db.insertWithOnConflict(
                            TABLE_HASH_CACHE, null, hash, SQLiteDatabase.CONFLICT_REPLACE);
                }
                if (record.catalogOccurredAt > 0L && !record.catalogDeviceId.isEmpty()
                        && record.catalogSequence > 0L) {
                    ContentValues state = new ContentValues();
                    state.put("url", record.media.url);
                    state.put("modified_at", record.media.modifiedAt);
                    state.put("occurred_at", record.catalogOccurredAt);
                    state.put("device_id", record.catalogDeviceId);
                    state.put("sequence", record.catalogSequence);
                    state.put("is_deleted", 0);
                    db.insertWithOnConflict(
                            TABLE_CATALOG_STATE, null, state, SQLiteDatabase.CONFLICT_REPLACE);
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    synchronized ArrayList<CatalogOutboxRecord> loadSharedCatalogOutbox(int limit) {
        ArrayList<CatalogOutboxRecord> records = new ArrayList<>();
        if (limit <= 0) return records;
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT sequence, payload FROM " + TABLE_CATALOG_OUTBOX
                        + " ORDER BY sequence ASC LIMIT ?",
                new String[]{String.valueOf(limit)})) {
            while (cursor.moveToNext()) {
                records.add(new CatalogOutboxRecord(cursor.getLong(0), cursor.getString(1)));
            }
        }
        return records;
    }

    synchronized void enqueueSharedCatalogEvent(SharedCatalogEvent event) {
        if (event == null
                || (!SharedCatalogEvent.SCREENSHOT_BATCH.equals(event.operation)
                    && (event.url == null || event.url.trim().isEmpty()))) return;
        SQLiteDatabase db = getWritableDatabase();
        if (!isCatalogSeeded(db)) return;
        queueSharedCatalogEvent(db, event);
    }

    private static long queueSharedCatalogEvent(SQLiteDatabase db, SharedCatalogEvent event) {
        ContentValues placeholder = new ContentValues();
        placeholder.put("payload", "");
        placeholder.put("created_at", System.currentTimeMillis());
        long sequence = db.insert(TABLE_CATALOG_OUTBOX, null, placeholder);
        if (sequence <= 0L) {
            throw new IllegalStateException("Не удалось поставить событие в очередь каталога.");
        }
        String deviceId = catalogDeviceId(db);
        SharedCatalogEvent sequencedEvent = event.withDeviceId(deviceId).withSequence(sequence);
        try {
            String payload = sequencedEvent.toJson().toString();
            ContentValues values = new ContentValues();
            values.put("payload", payload);
            db.update(TABLE_CATALOG_OUTBOX, values, "sequence = ?",
                    new String[]{String.valueOf(sequence)});
            if (SharedCatalogEvent.SCREENSHOT_BATCH.equals(sequencedEvent.operation)) {
                for (SharedCatalogEvent.ScreenshotResult item : sequencedEvent.screenshotResults) {
                    updateCatalogState(db, sequencedEvent, item.url, item.modifiedAt, false);
                }
            } else {
                updateCatalogState(db, sequencedEvent, sequencedEvent.url, sequencedEvent.modifiedAt,
                        SharedCatalogEvent.DELETE.equals(sequencedEvent.operation));
            }
        } catch (org.json.JSONException exception) {
            db.delete(TABLE_CATALOG_OUTBOX, "sequence = ?",
                    new String[]{String.valueOf(sequence)});
            throw new IllegalStateException("Не удалось сериализовать событие каталога.", exception);
        }
        return sequence;
    }

    private static void updateCatalogState(
            SQLiteDatabase db, SharedCatalogEvent event,
            String url, long modifiedAt, boolean deleted) {
        if (url == null || url.trim().isEmpty()
                || !isRemoteCatalogEventNewer(db, event, url, modifiedAt)) return;
        ContentValues state = new ContentValues();
        state.put("url", url);
        state.put("modified_at", Math.max(0L, modifiedAt));
        state.put("occurred_at", event.occurredAt);
        state.put("device_id", event.deviceId);
        state.put("sequence", event.sequence);
        state.put("is_deleted", deleted ? 1 : 0);
        db.insertWithOnConflict(
                TABLE_CATALOG_STATE, null, state, SQLiteDatabase.CONFLICT_REPLACE);
    }

    private static String catalogDeviceId(SQLiteDatabase db) {
        String deviceId = getMetaString(db, "shared_catalog_device_id");
        if (deviceId == null || deviceId.trim().isEmpty()) {
            deviceId = UUID.randomUUID().toString().replace("-", "");
            setMeta(db, "shared_catalog_device_id", deviceId);
        }
        return deviceId;
    }

    private static boolean hasDifferentCatalogMediaVersion(
            SQLiteDatabase db, WebDavClient.MediaFile item) {
        try (Cursor cursor = db.rawQuery(
                "SELECT size, modified_at, name, is_video FROM " + TABLE_MEDIA + " WHERE url = ?",
                new String[]{item.url})) {
            if (!cursor.moveToFirst()) return true;
            return cursor.getLong(0) != item.size
                    || cursor.getLong(1) != item.modifiedAt
                    || !item.name.equals(cursor.getString(2))
                    || (cursor.getInt(3) != 0) != item.video;
        }
    }

    private static boolean isCatalogSeeded(SQLiteDatabase db) {
        return "1".equals(getMetaString(db, "shared_catalog_seeded"));
    }

    synchronized void markSharedCatalogEventPublished(long sequence) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete(TABLE_CATALOG_OUTBOX, "sequence = ?",
                    new String[]{String.valueOf(sequence)});
            long published = getMetaLong("shared_catalog_published_sequence");
            if (sequence > published) {
                setMeta(db, "shared_catalog_published_sequence", String.valueOf(sequence));
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    synchronized long getSharedCatalogCursor(String deviceId) {
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT sequence FROM " + TABLE_CATALOG_CURSORS + " WHERE device_id = ?",
                new String[]{deviceId})) {
            return cursor.moveToFirst() ? Math.max(0L, cursor.getLong(0)) : 0L;
        }
    }

    synchronized void setSharedCatalogCursor(String deviceId, long sequence) {
        if (deviceId == null || deviceId.trim().isEmpty() || sequence < 0L) return;
        ContentValues values = new ContentValues();
        values.put("device_id", deviceId);
        values.put("sequence", sequence);
        getWritableDatabase().insertWithOnConflict(
                TABLE_CATALOG_CURSORS, null, values, SQLiteDatabase.CONFLICT_REPLACE);
    }

    synchronized boolean applyRemoteSharedCatalogEvent(SharedCatalogEvent event) {
        if (event == null || event.deviceId.trim().isEmpty()
                || event.sequence <= 0L
                || (!SharedCatalogEvent.SCREENSHOT_BATCH.equals(event.operation)
                    && event.url.trim().isEmpty())) return false;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            if (!SharedCatalogEvent.SCREENSHOT_BATCH.equals(event.operation)
                    && !isRemoteCatalogEventNewer(db, event)) {
                db.setTransactionSuccessful();
                return false;
            }

            boolean applied = false;
            if (SharedCatalogEvent.SCREENSHOT_BATCH.equals(event.operation)) {
                for (SharedCatalogEvent.ScreenshotResult item : event.screenshotResults) {
                    if (!isRemoteCatalogEventNewer(db, event, item.url, item.modifiedAt)) continue;
                    boolean matchingVersion = false;
                    try (Cursor cursor = db.rawQuery(
                            "SELECT size, modified_at FROM " + TABLE_MEDIA + " WHERE url = ?",
                            new String[]{item.url})) {
                        matchingVersion = cursor.moveToFirst()
                                && cursor.getLong(0) == item.size
                                && cursor.getLong(1) == item.modifiedAt;
                    }
                    if (!matchingVersion) continue;
                    ContentValues values = new ContentValues();
                    values.put("url", item.url);
                    values.put("size", item.size);
                    values.put("modified_at", item.modifiedAt);
                    values.put("is_screenshot", item.screenshot ? 1 : 0);
                    db.insertWithOnConflict(
                            TABLE_SCREENSHOT_METADATA, null, values, SQLiteDatabase.CONFLICT_REPLACE);
                    updateCatalogState(db, event, item.url, item.modifiedAt, false);
                    applied = true;
                }
                db.setTransactionSuccessful();
                return applied;
            }

            if (SharedCatalogEvent.UPSERT.equals(event.operation)
                    || SharedCatalogEvent.DATE.equals(event.operation)) {
                long localModifiedAt = queryLong(db,
                        "SELECT COALESCE(modified_at, 0) FROM " + TABLE_MEDIA + " WHERE url = ?",
                        new String[]{event.url});
                if (event.modifiedAt > 0L && localModifiedAt > event.modifiedAt) {
                    db.setTransactionSuccessful();
                    return false;
                }
                ContentValues values = new ContentValues();
                values.put("name", event.name);
                values.put("is_video", event.video ? 1 : 0);
                values.put("size", event.size);
                values.put("modified_at", event.modifiedAt);
                values.put("created_at", event.createdAt);
                values.put("date_taken", event.dateTaken);
                values.put("date_source", event.dateSource);
                values.put("scan_token", "");
                values.put("url", event.url);
                db.insertWithOnConflict(TABLE_MEDIA, null, values, SQLiteDatabase.CONFLICT_REPLACE);
                applied = true;
            } else if (SharedCatalogEvent.DELETE.equals(event.operation)) {
                long localModifiedAt = queryLong(db,
                        "SELECT COALESCE(modified_at, 0) FROM " + TABLE_MEDIA + " WHERE url = ?",
                        new String[]{event.url});
                if (event.modifiedAt > 0L && localModifiedAt > event.modifiedAt) {
                    db.setTransactionSuccessful();
                    return false;
                }
                db.delete(TABLE_MEDIA, "url = ?", new String[]{event.url});
                db.delete(TABLE_ROTATION, "url = ?", new String[]{event.url});
                db.delete(TABLE_SCREENSHOT_METADATA, "url = ?", new String[]{event.url});
                db.delete(TABLE_HASH_CACHE, "url = ?", new String[]{event.url});
                applied = true;
            } else {
                long currentSize = -1L;
                long currentModifiedAt = -1L;
                try (Cursor cursor = db.rawQuery(
                        "SELECT size, modified_at FROM " + TABLE_MEDIA + " WHERE url = ?",
                        new String[]{event.url})) {
                    if (cursor.moveToFirst()) {
                        currentSize = cursor.getLong(0);
                        currentModifiedAt = cursor.getLong(1);
                    }
                }
                if (currentSize < 0L || currentSize != event.size
                        || currentModifiedAt != event.modifiedAt) {
                    db.setTransactionSuccessful();
                    return false;
                }

                if (SharedCatalogEvent.ROTATION.equals(event.operation)
                        && event.rotationDegrees != null) {
                    putRotation(db, event.url, event.rotationDegrees);
                    applied = true;
                } else if (SharedCatalogEvent.SCREENSHOT.equals(event.operation)
                        && event.screenshot != null) {
                    ContentValues values = new ContentValues();
                    values.put("url", event.url);
                    values.put("size", event.size);
                    values.put("modified_at", event.modifiedAt);
                    values.put("is_screenshot", event.screenshot ? 1 : 0);
                    db.insertWithOnConflict(
                            TABLE_SCREENSHOT_METADATA, null, values, SQLiteDatabase.CONFLICT_REPLACE);
                    applied = true;
                } else if (SharedCatalogEvent.HASH.equals(event.operation)
                        && event.sha256 != null && !event.sha256.isEmpty()) {
                    ContentValues values = new ContentValues();
                    values.put("url", event.url);
                    values.put("size", event.size);
                    values.put("modified_at", event.modifiedAt);
                    values.put("sha256", event.sha256);
                    db.insertWithOnConflict(TABLE_HASH_CACHE, null, values, SQLiteDatabase.CONFLICT_REPLACE);
                    applied = true;
                }
            }

            if (applied) {
                updateCatalogState(db, event, event.url, event.modifiedAt,
                        SharedCatalogEvent.DELETE.equals(event.operation));
            }
            db.setTransactionSuccessful();
            return applied;
        } finally {
            db.endTransaction();
        }
    }

    private static boolean isRemoteCatalogEventNewer(SQLiteDatabase db, SharedCatalogEvent event) {
        return isRemoteCatalogEventNewer(db, event, event.url, event.modifiedAt);
    }

    private static boolean isRemoteCatalogEventNewer(
            SQLiteDatabase db, SharedCatalogEvent event, String url, long modifiedAt) {
        try (Cursor cursor = db.rawQuery(
                "SELECT modified_at, occurred_at, device_id, sequence FROM "
                        + TABLE_CATALOG_STATE + " WHERE url = ?",
                new String[]{url})) {
            if (!cursor.moveToFirst()) return true;
            long oldModifiedAt = cursor.getLong(0);
            long oldOccurredAt = cursor.getLong(1);
            String oldDevice = cursor.getString(2);
            long oldSequence = cursor.getLong(3);

            if ((SharedCatalogEvent.UPSERT.equals(event.operation)
                    || SharedCatalogEvent.DATE.equals(event.operation)
                    || SharedCatalogEvent.DELETE.equals(event.operation))
                    && modifiedAt > 0L && oldModifiedAt > modifiedAt) return false;
            if (modifiedAt > 0L && modifiedAt > oldModifiedAt) return true;
            if (event.occurredAt != oldOccurredAt) return event.occurredAt > oldOccurredAt;
            int deviceCompare = event.deviceId.compareTo(oldDevice == null ? "" : oldDevice);
            if (deviceCompare != 0) return deviceCompare > 0;
            return event.sequence > oldSequence;
        }
    }

    synchronized boolean applyRemoteCatalogRotation(String url, int degrees) {
        if (url == null || url.isEmpty()) return false;
        putRotation(getWritableDatabase(), url, degrees);
        return true;
    }

    private static void putRotation(SQLiteDatabase db, String url, int degrees) {
        int normalized = SharedRotationMetadata.normalizeDegrees(degrees);
        if (normalized == 0) {
            db.delete(TABLE_ROTATION, "url = ?", new String[]{url});
            return;
        }
        ContentValues values = new ContentValues();
        values.put("url", url);
        values.put("rotation_degrees", normalized);
        db.insertWithOnConflict(TABLE_ROTATION, null, values, SQLiteDatabase.CONFLICT_REPLACE);
    }

    synchronized boolean isIndexComplete() {
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor cursor = db.query(TABLE_META, new String[]{"value"},
                "key = ?", new String[]{"index_complete"}, null, null, null)) {
            return cursor.moveToFirst() && "1".equals(cursor.getString(0));
        }
    }

    synchronized long getFileCount() {
        return queryLong(getReadableDatabase(),
                "SELECT COUNT(*) FROM " + TABLE_MEDIA, null);
    }

    synchronized long getLastSyncTimestamp() {
        return getMetaLong("last_sync_at");
    }

    synchronized long getLastFullScanTimestamp() {
        return getMetaLong("last_full_scan_at");
    }

    synchronized void finishIncrementalSync(long completedAt) {
        setMeta(getWritableDatabase(), "last_sync_at", String.valueOf(completedAt));
    }

    synchronized void finishBackgroundScan(long completedAt) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            setMeta(db, "last_full_scan_at", String.valueOf(completedAt));
            setMeta(db, "index_complete", "1");
            setMeta(db, "shared_catalog_seeded", "1");
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private long getMetaLong(String key) {
        try (Cursor cursor = getReadableDatabase().query(TABLE_META, new String[]{"value"},
                "key = ?", new String[]{key}, null, null, null)) {
            if (!cursor.moveToFirst()) return 0L;
            try {
                return Long.parseLong(cursor.getString(0));
            } catch (NumberFormatException ignored) {
                return 0L;
            }
        }
    }

    synchronized void beginSync(String token) {
        setMeta(getWritableDatabase(), "index_complete", "0");
    }

    synchronized void upsertBatch(List<WebDavClient.MediaFile> items, String token) {
        if (items == null || items.isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (WebDavClient.MediaFile item : items) {
                boolean catalogChanged = isCatalogSeeded(db)
                        && hasDifferentCatalogMediaVersion(db, item);
                ContentValues values = new ContentValues();
                values.put("name", item.name);
                values.put("is_video", item.video ? 1 : 0);
                values.put("size", item.size);
                if (item.modifiedAt > 0L) values.put("modified_at", item.modifiedAt);
                values.put("scan_token", token);
                if (item.createdAt > 0L) values.put("created_at", item.createdAt);
                if (!item.dateSource.isEmpty()) {
                    values.put("date_taken", Math.max(0L, item.dateTaken));
                    values.put("date_source", item.dateSource);
                }

                int updated = db.update(TABLE_MEDIA, values, "url = ?", new String[]{item.url});
                if (updated == 0) {
                    values.put("url", item.url);
                    values.put("modified_at", Math.max(0L, item.modifiedAt));
                    values.put("created_at", Math.max(0L, item.createdAt));
                    if (item.dateSource.isEmpty()) {
                        values.put("date_taken", 0L);
                        values.put("date_source", "");
                    }
                    db.insertWithOnConflict(TABLE_MEDIA, null, values, SQLiteDatabase.CONFLICT_REPLACE);
                }
                if (catalogChanged) {
                    queueSharedCatalogEvent(db, SharedCatalogEvent.upsert(catalogDeviceId(db), item));
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    synchronized void upsertBatchPreservingScanToken(List<WebDavClient.MediaFile> items) {
        if (items == null || items.isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (WebDavClient.MediaFile item : items) {
                boolean catalogChanged = isCatalogSeeded(db)
                        && hasDifferentCatalogMediaVersion(db, item);
                ContentValues values = new ContentValues();
                values.put("name", item.name);
                values.put("is_video", item.video ? 1 : 0);
                values.put("size", item.size);
                if (item.modifiedAt > 0L) values.put("modified_at", item.modifiedAt);
                if (item.createdAt > 0L) values.put("created_at", item.createdAt);
                if (!item.dateSource.isEmpty()) {
                    values.put("date_taken", Math.max(0L, item.dateTaken));
                    values.put("date_source", item.dateSource);
                }

                int updated = db.update(TABLE_MEDIA, values, "url = ?", new String[]{item.url});
                if (updated == 0) {
                    values.put("url", item.url);
                    values.put("modified_at", Math.max(0L, item.modifiedAt));
                    values.put("created_at", Math.max(0L, item.createdAt));
                    if (item.dateSource.isEmpty()) {
                        values.put("date_taken", 0L);
                        values.put("date_source", "");
                    }
                    values.put("scan_token", "");
                    db.insertWithOnConflict(
                            TABLE_MEDIA, null, values, SQLiteDatabase.CONFLICT_IGNORE);
                }
                if (catalogChanged) {
                    queueSharedCatalogEvent(db, SharedCatalogEvent.upsert(catalogDeviceId(db), item));
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    synchronized void finishSync(String token, long scannedCount) {
        SQLiteDatabase db = getWritableDatabase();
        long existingRows = queryLong(db, "SELECT COUNT(*) FROM " + TABLE_MEDIA, null);
        if (scannedCount <= 0L && existingRows > 0L) {
            throw new IllegalStateException(
                    "Полное сканирование Mail.ru вернуло 0 фото и видео. "
                    + "Прежний индекс сохранён — повтори обновление после проверки облака.");
        }
        db.beginTransaction();
        try {
            if (isCatalogSeeded(db)) {
                try (Cursor cursor = db.rawQuery(
                        "SELECT url, size, modified_at FROM " + TABLE_MEDIA + " WHERE scan_token <> ?",
                        new String[]{token})) {
                    while (cursor.moveToNext()) {
                        queueSharedCatalogEvent(db, SharedCatalogEvent.delete(
                                catalogDeviceId(db), cursor.getString(0),
                                cursor.getLong(1), cursor.getLong(2)));
                    }
                }
            }
            db.delete(TABLE_MEDIA, "scan_token <> ?", new String[]{token});
            db.delete(TABLE_ROTATION,
                    "url NOT IN (SELECT url FROM " + TABLE_MEDIA + ")", null);
            long completedAt = System.currentTimeMillis();
            setMeta(db, "index_complete", "1");
            setMeta(db, "last_sync_at", String.valueOf(completedAt));
            setMeta(db, "last_full_scan_at", String.valueOf(completedAt));
            setMeta(db, "shared_catalog_seeded", "1");
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    synchronized WebDavClient.MediaFile getCachedDateFor(WebDavClient.MediaFile incoming) {
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT modified_at, size, date_taken, date_source FROM " + TABLE_MEDIA +
                        " WHERE url = ?",
                new String[]{incoming.url})) {
            if (!cursor.moveToFirst()) return null;
            long oldModifiedAt = cursor.getLong(0);
            long oldSize = cursor.getLong(1);
            long oldDateTaken = cursor.getLong(2);
            String source = cursor.getString(3);
            if (source == null) source = "";
            if ("MANUAL".equals(source)) return incoming.withDate(oldDateTaken, source);
            if (source.isEmpty() && oldDateTaken > 0L) {
                return incoming.withDate(oldDateTaken, "LEGACY_DATE_TAKEN");
            }
            if (source.startsWith("RETRY_METADATA")) return null;
            if (source.isEmpty() || oldModifiedAt != incoming.modifiedAt
                    || oldSize != incoming.size) return null;
            return incoming.withDate(oldDateTaken, source);
        }
    }

    synchronized int getRotation(String url) {
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT rotation_degrees FROM " + TABLE_ROTATION + " WHERE url = ?",
                new String[]{url})) {
            if (!cursor.moveToFirst()) return 0;
            return SharedRotationMetadata.normalizeDegrees(cursor.getInt(0));
        }
    }

    synchronized void setRotation(String url, int degrees) {
        SQLiteDatabase db = getWritableDatabase();
        int normalized = SharedRotationMetadata.normalizeDegrees(degrees);
        putRotation(db, url, normalized);
        try (Cursor cursor = db.rawQuery(
                "SELECT size, modified_at FROM " + TABLE_MEDIA + " WHERE url = ?",
                new String[]{url})) {
            if (cursor.moveToFirst() && isCatalogSeeded(db)) {
                queueSharedCatalogEvent(db, SharedCatalogEvent.rotation(
                        catalogDeviceId(db), url, normalized, cursor.getLong(0), cursor.getLong(1)));
            }
        }
    }

    synchronized long countUndatedFiles(String filter) {
        return queryLong(getReadableDatabase(),
                "SELECT COUNT(*) FROM " + TABLE_MEDIA + " WHERE " +
                        filterWhere(filter) + " AND " + DATE_EXPRESSION + " <= 0"
                        + folderScopeWhere(), withFolderScopeArgs(null));
    }

    synchronized ArrayList<WebDavClient.MediaFile> loadUndatedFiles(
            String filter, int limit, long offset) {
        ArrayList<WebDavClient.MediaFile> items = new ArrayList<>();
        String sql = "SELECT url, name, is_video, size, modified_at, date_taken, created_at, date_source FROM " +
                TABLE_MEDIA + " WHERE " + filterWhere(filter) + " AND " + DATE_EXPRESSION +
                " <= 0" + folderScopeWhere()
                + " ORDER BY name COLLATE NOCASE ASC, url ASC LIMIT ? OFFSET ?";
        try (Cursor cursor = getReadableDatabase().rawQuery(sql,
                withFolderScopeArgs(new String[]{String.valueOf(limit), String.valueOf(offset)}, 1, 0))) {
            while (cursor.moveToNext()) items.add(mediaFileFromCursor(cursor));
        }
        return items;
    }

    synchronized long getLatestTimestamp(String filter) {
        return queryLong(getReadableDatabase(),
                "SELECT COALESCE(MAX(" + DATE_EXPRESSION + "), 0) FROM " + TABLE_MEDIA +
                        " WHERE " + filterWhere(filter) + folderScopeWhere(),
                withFolderScopeArgs(null));
    }

    synchronized long getLatestModifiedTimestamp(String filter) {
        return queryLong(getReadableDatabase(),
                "SELECT COALESCE(MAX(modified_at), 0) FROM " + TABLE_MEDIA +
                        " WHERE " + filterWhere(filter), null);
    }

    synchronized long getEarliestTimestamp(String filter) {
        return queryLong(getReadableDatabase(),
                "SELECT COALESCE(MIN(" + DATE_EXPRESSION + "), 0) FROM " + TABLE_MEDIA +
                        " WHERE " + filterWhere(filter) + " AND " + DATE_EXPRESSION + " > 0"
                        + folderScopeWhere(), withFolderScopeArgs(null));
    }

    synchronized LinkedHashMap<Integer, Long> getYearCounts(String filter) {
        String expression = "CAST(strftime('%Y', (" + DATE_EXPRESSION + ") / 1000, 'unixepoch', 'localtime') AS INTEGER)";
        return groupedCounts(expression, filterWhere(filter), null, "DESC");
    }

    synchronized LinkedHashMap<Integer, Long> getMonthCounts(int year, String filter) {
        String expression = "CAST(strftime('%m', (" + DATE_EXPRESSION + ") / 1000, 'unixepoch', 'localtime') AS INTEGER)";
        String where = filterWhere(filter) + " AND " +
                "CAST(strftime('%Y', (" + DATE_EXPRESSION + ") / 1000, 'unixepoch', 'localtime') AS INTEGER) = ?";
        return groupedCounts(expression, where, new String[]{String.valueOf(year)}, "ASC");
    }

    synchronized LinkedHashMap<Integer, Long> getDayCounts(int year, int month, String filter) {
        String expression = "CAST(strftime('%d', (" + DATE_EXPRESSION + ") / 1000, 'unixepoch', 'localtime') AS INTEGER)";
        String where = filterWhere(filter) + " AND " +
                "CAST(strftime('%Y', (" + DATE_EXPRESSION + ") / 1000, 'unixepoch', 'localtime') AS INTEGER) = ? AND " +
                "CAST(strftime('%m', (" + DATE_EXPRESSION + ") / 1000, 'unixepoch', 'localtime') AS INTEGER) = ?";
        return groupedCounts(expression, where,
                new String[]{String.valueOf(year), String.format(java.util.Locale.US, "%02d", month)}, "ASC");
    }

    synchronized LinkedHashMap<Integer, Long> getSameDayYearCounts(
            int month, int day, String filter) {
        String yearExpression =
                "CAST(strftime('%Y', (" + DATE_EXPRESSION + ") / 1000, 'unixepoch', 'localtime') AS INTEGER)";
        String monthExpression =
                "CAST(strftime('%m', (" + DATE_EXPRESSION + ") / 1000, 'unixepoch', 'localtime') AS INTEGER)";
        String dayExpression =
                "CAST(strftime('%d', (" + DATE_EXPRESSION + ") / 1000, 'unixepoch', 'localtime') AS INTEGER)";
        String where = filterWhere(filter) + " AND " + monthExpression + " = ? AND "
                + dayExpression + " = ?";
        String[] args = new String[]{
                String.format(java.util.Locale.US, "%02d", month),
                String.format(java.util.Locale.US, "%02d", day)
        };
        return groupedCounts(yearExpression, where, args, "DESC");
    }

    synchronized int getAdjacentSameDayYear(int month, int day, int year,
                                             String filter, boolean older) {
        String yearExpression =
                "CAST(strftime('%Y', (" + DATE_EXPRESSION + ") / 1000, 'unixepoch', 'localtime') AS INTEGER)";
        String monthExpression =
                "CAST(strftime('%m', (" + DATE_EXPRESSION + ") / 1000, 'unixepoch', 'localtime') AS INTEGER)";
        String dayExpression =
                "CAST(strftime('%d', (" + DATE_EXPRESSION + ") / 1000, 'unixepoch', 'localtime') AS INTEGER)";
        String comparison = older ? "<" : ">";
        String aggregate = older ? "MAX" : "MIN";
        String where = filterWhere(filter) + " AND " + DATE_EXPRESSION + " > 0 AND "
                + monthExpression + " = ? AND " + dayExpression + " = ? AND "
                + yearExpression + " " + comparison + " ?" + folderScopeWhere();
        String sql = "SELECT COALESCE(" + aggregate + "(" + yearExpression + "), 0) FROM "
                + TABLE_MEDIA + " WHERE " + where;
        String[] args = new String[]{
                String.format(java.util.Locale.US, "%02d", month),
                String.format(java.util.Locale.US, "%02d", day),
                String.valueOf(year)
        };
        return (int) queryLong(getReadableDatabase(), sql, withFolderScopeArgs(args));
    }

    synchronized long getAdjacentDayTimestamp(int year, int month, int day,
                                               String filter, boolean older) {
        String dayAggregate = older ? "MAX" : "MIN";
        String timestampAggregate = older ? "MAX" : "MIN";
        String comparison = older ? "<" : ">";
        String currentDate = dateKey(year, month, day);

        // Compare local YYYY-MM-DD keys, exactly as the year/month/day calendar
        // does. This avoids mixing Java midnight bounds with SQLite localtime.
        String sql = "SELECT COALESCE(" + timestampAggregate + "(" + DATE_EXPRESSION + "), 0) " +
                "FROM " + TABLE_MEDIA + " WHERE " + filterWhere(filter) + " AND " +
                DATE_EXPRESSION + " > 0 AND " + DATE_KEY_EXPRESSION + " = (" +
                "SELECT " + dayAggregate + "(" + DATE_KEY_EXPRESSION + ") FROM " + TABLE_MEDIA +
                " WHERE " + filterWhere(filter) + " AND " + DATE_EXPRESSION + " > 0 AND " +
                DATE_KEY_EXPRESSION + " " + comparison + " ?"
                + folderScopeWhere() + ")" + folderScopeWhere();
        return queryLong(getReadableDatabase(), sql,
                withFolderScopeArgs(new String[]{currentDate}, 2));
    }

    private static String dateKey(int year, int month, int day) {
        return String.format(java.util.Locale.US, "%04d-%02d-%02d", year, month, day);
    }

    synchronized long countFilesForDay(int year, int month, int day, String filter) {
        String where = filterWhere(filter) + " AND " + DATE_EXPRESSION +
                " > 0 AND " + DATE_KEY_EXPRESSION + " = ?" + folderScopeWhere();
        return queryLong(getReadableDatabase(),
                "SELECT COUNT(*) FROM " + TABLE_MEDIA + " WHERE " + where,
                withFolderScopeArgs(new String[]{dateKey(year, month, day)}));
    }

    synchronized ArrayList<WebDavClient.MediaFile> loadFilesForDay(
            int year, int month, int day, String filter, int limit, long offset) {
        ArrayList<WebDavClient.MediaFile> items = new ArrayList<>();
        String where = filterWhere(filter) + " AND " + DATE_EXPRESSION +
                " > 0 AND " + DATE_KEY_EXPRESSION + " = ?" + folderScopeWhere();
        String[] args = withFolderScopeArgs(new String[]{dateKey(year, month, day),
                String.valueOf(limit), String.valueOf(offset)}, 1, 1);
        String sql = "SELECT url, name, is_video, size, modified_at, date_taken, created_at, date_source FROM " +
                TABLE_MEDIA + " WHERE " + where + " ORDER BY " + DATE_EXPRESSION +
                " ASC, name COLLATE NOCASE ASC, url ASC LIMIT ? OFFSET ?";
        try (Cursor cursor = getReadableDatabase().rawQuery(sql, args)) {
            while (cursor.moveToNext()) items.add(mediaFileFromCursor(cursor));
        }
        return items;
    }

    synchronized ArrayList<WebDavClient.MediaFile> loadAllFilesForDay(
            int year, int month, int day, String filter) {
        ArrayList<WebDavClient.MediaFile> items = new ArrayList<>();
        String where = filterWhere(filter) + " AND " + DATE_EXPRESSION
                + " > 0 AND " + DATE_KEY_EXPRESSION + " = ?" + folderScopeWhere();
        String[] args = withFolderScopeArgs(new String[]{dateKey(year, month, day)}, 1);
        String sql = "SELECT url, name, is_video, size, modified_at, date_taken, created_at, date_source FROM "
                + TABLE_MEDIA + " WHERE " + where + " ORDER BY " + DATE_EXPRESSION
                + " ASC, name COLLATE NOCASE ASC, url ASC";
        try (Cursor cursor = getReadableDatabase().rawQuery(sql, args)) {
            while (cursor.moveToNext()) items.add(mediaFileFromCursor(cursor));
        }
        return items;
    }

    synchronized long countFiles(long from, long to, String filter) {
        String where = filterWhere(filter) + " AND " + DATE_EXPRESSION + " >= ? AND " +
                DATE_EXPRESSION + " < ?" + folderScopeWhere();
        return queryLong(getReadableDatabase(),
                "SELECT COUNT(*) FROM " + TABLE_MEDIA + " WHERE " + where,
                withFolderScopeArgs(new String[]{String.valueOf(from), String.valueOf(to)}));
    }

    synchronized ArrayList<WebDavClient.MediaFile> loadFiles(long from, long to, String filter,
                                                              int limit, long offset) {
        ArrayList<WebDavClient.MediaFile> items = new ArrayList<>();
        String where = filterWhere(filter) + " AND " + DATE_EXPRESSION + " >= ? AND " +
                DATE_EXPRESSION + " < ?" + folderScopeWhere();
        String[] args = withFolderScopeArgs(new String[]{String.valueOf(from), String.valueOf(to),
                String.valueOf(limit), String.valueOf(offset)}, 1, 2);
        String sql = "SELECT url, name, is_video, size, modified_at, date_taken, created_at, date_source FROM " + TABLE_MEDIA +
                " WHERE " + where + " ORDER BY " + DATE_EXPRESSION +
                " ASC, name COLLATE NOCASE ASC, url ASC LIMIT ? OFFSET ?";
        try (Cursor cursor = getReadableDatabase().rawQuery(sql, args)) {
            while (cursor.moveToNext()) items.add(mediaFileFromCursor(cursor));
        }
        return items;
    }

    synchronized ArrayList<WebDavClient.MediaFile> loadFilesByUrls(List<String> urls) {
        ArrayList<WebDavClient.MediaFile> items = new ArrayList<>();
        if (urls == null || urls.isEmpty()) return items;
        SQLiteDatabase db = getReadableDatabase();
        for (String url : urls) {
            try (Cursor cursor = db.rawQuery(
                    "SELECT url, name, is_video, size, modified_at, date_taken, created_at, date_source FROM " +
                            TABLE_MEDIA + " WHERE url = ?" + folderScopeWhere(),
                    withFolderScopeArgs(new String[]{url}))) {
                if (cursor.moveToFirst()) items.add(mediaFileFromCursor(cursor));
            }
        }
        return items;
    }

    synchronized ArrayList<WebDavClient.MediaFile> loadAllFiles() {
        ArrayList<WebDavClient.MediaFile> items = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        long lastSize = 0L;
        String lastUrl = "";
        boolean firstPage = true;
        while (true) {
            String sql = "SELECT url, name, is_video, size, modified_at, date_taken, created_at, date_source FROM "
                    + TABLE_MEDIA
                    + (firstPage ? "" : " WHERE (size > ? OR (size = ? AND url > ?))")
                    + " ORDER BY size ASC, url ASC LIMIT ?";
            String[] args = firstPage
                    ? new String[]{String.valueOf(CURSOR_PAGE_SIZE)}
                    : new String[]{String.valueOf(lastSize), String.valueOf(lastSize),
                            lastUrl, String.valueOf(CURSOR_PAGE_SIZE)};
            int pageCount = 0;
            WebDavClient.MediaFile lastItem = null;
            try (Cursor cursor = db.rawQuery(sql, args)) {
                while (cursor.moveToNext()) {
                    lastItem = mediaFileFromCursor(cursor);
                    items.add(lastItem);
                    pageCount++;
                }
            }
            if (pageCount < CURSOR_PAGE_SIZE || lastItem == null) break;
            lastSize = lastItem.size;
            lastUrl = lastItem.url;
            firstPage = false;
        }
        return items;
    }

    synchronized int countScreenshotFiles() {
        return (int) Math.min(Integer.MAX_VALUE, queryLong(getReadableDatabase(),
                "SELECT COUNT(*) FROM " + TABLE_SCREENSHOT_METADATA + " s"
                        + " INNER JOIN " + TABLE_MEDIA + " m ON m.url = s.url"
                        + " AND m.size = s.size AND m.modified_at = s.modified_at"
                        + " WHERE m.is_video = 0 AND s.is_screenshot = 1", null));
    }

    /** Total indexed images, excluding videos, for authoritative cleanup progress. */
    synchronized int countImageFiles() {
        return (int) Math.min(Integer.MAX_VALUE, queryLong(getReadableDatabase(),
                "SELECT COUNT(*) FROM " + TABLE_MEDIA + " WHERE is_video = 0", null));
    }

    /** Number of images whose screenshot metadata has not yet been classified. */
    synchronized int countUnclassifiedScreenshotCandidates() {
        return (int) Math.min(Integer.MAX_VALUE, queryLong(getReadableDatabase(),
                "SELECT COUNT(*) FROM " + TABLE_MEDIA + " m"
                        + " LEFT JOIN " + TABLE_SCREENSHOT_METADATA + " s ON s.url = m.url"
                        + " AND s.size = m.size AND s.modified_at = m.modified_at"
                        + " WHERE m.is_video = 0 AND s.url IS NULL", null));
    }

    synchronized String getScreenshotScanCursor() {
        return getMetaString(getReadableDatabase(), "screenshot_scan_cursor");
    }

    synchronized void setScreenshotScanCursor(String cursor) {
        SQLiteDatabase db = getWritableDatabase();
        if (cursor == null || cursor.isEmpty()) {
            db.delete(TABLE_META, "key = ?", new String[]{"screenshot_scan_cursor"});
        } else {
            setMeta(db, "screenshot_scan_cursor", cursor);
        }
    }

    synchronized ArrayList<WebDavClient.MediaFile> loadScreenshotFiles(int limit) {
        ArrayList<WebDavClient.MediaFile> items = new ArrayList<>();
        if (limit <= 0) return items;
        String sql = "SELECT m.url, m.name, m.is_video, m.size, m.modified_at, "
                + "m.date_taken, m.created_at, m.date_source FROM " + TABLE_MEDIA + " m"
                + " INNER JOIN " + TABLE_SCREENSHOT_METADATA + " s ON s.url = m.url"
                + " AND s.size = m.size AND s.modified_at = m.modified_at"
                + " WHERE m.is_video = 0 AND s.is_screenshot = 1"
                + " ORDER BY COALESCE(NULLIF(m.date_taken, 0), m.modified_at) DESC, m.url ASC LIMIT ?";
        try (Cursor cursor = getReadableDatabase().rawQuery(sql, new String[]{String.valueOf(limit)})) {
            while (cursor.moveToNext()) items.add(mediaFileFromCursor(cursor));
        }
        return items;
    }

    /** Returns the next stable page of images not yet classified for screenshot detection. */
    synchronized ArrayList<WebDavClient.MediaFile> loadUnclassifiedScreenshotBatch(
            int limit, String cursorKey) {
        ArrayList<WebDavClient.MediaFile> items = new ArrayList<>();
        if (limit <= 0) return items;
        String sql = "SELECT m.url, m.name, m.is_video, m.size, m.modified_at, "
                + "m.date_taken, m.created_at, m.date_source FROM " + TABLE_MEDIA + " m"
                + " LEFT JOIN " + TABLE_SCREENSHOT_METADATA + " s ON s.url = m.url"
                + " AND s.size = m.size AND s.modified_at = m.modified_at"
                + " WHERE m.is_video = 0 AND s.url IS NULL";
        ArrayList<String> args = new ArrayList<>();
        if (cursorKey != null && !cursorKey.isEmpty()) {
            int separator = cursorKey.indexOf('\t');
            if (separator > 0 && separator < cursorKey.length() - 1) {
                try {
                    long cursorSize = Long.parseLong(cursorKey.substring(0, separator));
                    String cursorUrl = cursorKey.substring(separator + 1);
                    sql += " AND (m.size > ? OR (m.size = ? AND m.url > ?))";
                    args.add(String.valueOf(cursorSize));
                    args.add(String.valueOf(cursorSize));
                    args.add(cursorUrl);
                } catch (NumberFormatException ignored) {
                    // A damaged cursor safely falls back to the beginning.
                }
            }
        }
        sql += " ORDER BY m.size ASC, m.url ASC LIMIT ?";
        args.add(String.valueOf(limit));
        try (Cursor cursor = getReadableDatabase().rawQuery(sql, args.toArray(new String[0]))) {
            while (cursor.moveToNext()) items.add(mediaFileFromCursor(cursor));
        }
        return items;
    }

    synchronized int countAutoDeleteScreenshotFiles() {
        return (int) Math.min(Integer.MAX_VALUE, queryLong(getReadableDatabase(),
                "SELECT COUNT(*) FROM " + TABLE_SCREENSHOT_METADATA + " s"
                        + " INNER JOIN " + TABLE_MEDIA + " m ON m.url = s.url"
                        + " AND m.size = s.size AND m.modified_at = s.modified_at"
                        + " WHERE m.is_video = 0 AND s.is_screenshot = 1"
                        + " AND s.auto_delete_deferred = 0", null));
    }

    /** Only confirmed screenshots that have not been deferred are eligible for automatic deletion. */
    synchronized ArrayList<WebDavClient.MediaFile> loadAutoDeleteScreenshotFiles(int limit) {
        ArrayList<WebDavClient.MediaFile> items = new ArrayList<>();
        if (limit <= 0) return items;
        String sql = "SELECT m.url, m.name, m.is_video, m.size, m.modified_at, "
                + "m.date_taken, m.created_at, m.date_source FROM " + TABLE_MEDIA + " m"
                + " INNER JOIN " + TABLE_SCREENSHOT_METADATA + " s ON s.url = m.url"
                + " AND s.size = m.size AND s.modified_at = m.modified_at"
                + " WHERE m.is_video = 0 AND s.is_screenshot = 1"
                + " AND s.auto_delete_deferred = 0"
                + " ORDER BY COALESCE(NULLIF(m.date_taken, 0), m.modified_at) DESC, m.url ASC LIMIT ?";
        try (Cursor cursor = getReadableDatabase().rawQuery(sql, new String[]{String.valueOf(limit)})) {
            while (cursor.moveToNext()) items.add(mediaFileFromCursor(cursor));
        }
        return items;
    }

    synchronized void markScreenshotAutoDeleteDeferred(WebDavClient.MediaFile item) {
        if (item == null || item.url == null || item.url.isEmpty()) return;
        ContentValues values = new ContentValues();
        values.put("auto_delete_deferred", 1);
        getWritableDatabase().update(TABLE_SCREENSHOT_METADATA, values,
                "url = ? AND size = ? AND modified_at = ?",
                new String[]{item.url, String.valueOf(item.size), String.valueOf(item.modifiedAt)});
    }

    /**
     * Refreshes the indexed remote version after a concurrent cloud change and
     * invalidates its screenshot/hash caches so the new bytes must be inspected.
     */
    synchronized void refreshMediaVersionAndInvalidateScreenshotMetadata(
            WebDavClient.MediaFile refreshedItem) {
        if (refreshedItem == null || refreshedItem.url == null || refreshedItem.url.isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            long previousSize = -1L;
            long previousModifiedAt = -1L;
            try (Cursor cursor = db.rawQuery(
                    "SELECT size, modified_at FROM " + TABLE_MEDIA + " WHERE url = ?",
                    new String[]{refreshedItem.url})) {
                if (cursor.moveToFirst()) {
                    previousSize = cursor.getLong(0);
                    previousModifiedAt = cursor.getLong(1);
                }
            }
            if (previousSize < 0L) {
                db.setTransactionSuccessful();
                return;
            }
            ContentValues values = new ContentValues();
            values.put("size", refreshedItem.size);
            values.put("modified_at", Math.max(0L, refreshedItem.modifiedAt));
            values.put("created_at", Math.max(0L, refreshedItem.createdAt));
            db.update(TABLE_MEDIA, values, "url = ?", new String[]{refreshedItem.url});
            db.delete(TABLE_SCREENSHOT_METADATA, "url = ?", new String[]{refreshedItem.url});
            db.delete(TABLE_HASH_CACHE, "url = ?", new String[]{refreshedItem.url});
            if (isCatalogSeeded(db)
                    && (previousSize != refreshedItem.size
                        || previousModifiedAt != refreshedItem.modifiedAt)) {
                queueSharedCatalogEvent(db, SharedCatalogEvent.upsert(
                        catalogDeviceId(db), refreshedItem));
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    synchronized HashMap<String, Boolean> loadScreenshotMetadataStates() {
        HashMap<String, Boolean> states = new HashMap<>();
        SQLiteDatabase db = getReadableDatabase();
        String lastUrl = null;
        while (true) {
            String sql = "SELECT s.url, s.is_screenshot FROM " + TABLE_SCREENSHOT_METADATA + " s"
                    + " INNER JOIN " + TABLE_MEDIA + " m ON m.url = s.url"
                    + " AND m.size = s.size AND m.modified_at = s.modified_at"
                    + (lastUrl == null ? "" : " WHERE s.url > ?")
                    + " ORDER BY s.url ASC LIMIT ?";
            String[] args = lastUrl == null
                    ? new String[]{String.valueOf(CURSOR_PAGE_SIZE)}
                    : new String[]{lastUrl, String.valueOf(CURSOR_PAGE_SIZE)};
            int pageCount = 0;
            try (Cursor cursor = db.rawQuery(sql, args)) {
                while (cursor.moveToNext()) {
                    lastUrl = cursor.getString(0);
                    states.put(lastUrl, cursor.getInt(1) != 0);
                    pageCount++;
                }
            }
            if (pageCount < CURSOR_PAGE_SIZE) break;
        }
        return states;
    }

    synchronized void updateScreenshotMetadata(WebDavClient.MediaFile item, boolean isScreenshot) {
        if (item == null || item.url == null || item.url.isEmpty()) return;
        ContentValues values = new ContentValues();
        values.put("url", item.url);
        values.put("size", item.size);
        values.put("modified_at", item.modifiedAt);
        values.put("is_screenshot", isScreenshot ? 1 : 0);
        values.put("auto_delete_deferred", 0);
        SQLiteDatabase db = getWritableDatabase();
        db.insertWithOnConflict(
                TABLE_SCREENSHOT_METADATA, null, values, SQLiteDatabase.CONFLICT_REPLACE);
    }

    synchronized HashMap<String, String> loadCachedFileHashes() {
        HashMap<String, String> hashes = new HashMap<>();
        SQLiteDatabase db = getReadableDatabase();
        String lastUrl = null;
        while (true) {
            String sql = "SELECT h.url, h.sha256 FROM " + TABLE_HASH_CACHE + " h"
                    + " INNER JOIN " + TABLE_MEDIA + " m ON m.url = h.url"
                    + " AND m.size = h.size AND m.modified_at = h.modified_at"
                    + " WHERE h.sha256 != ?"
                    + (lastUrl == null ? "" : " AND h.url > ?")
                    + " ORDER BY h.url ASC LIMIT ?";
            String[] args = lastUrl == null
                    ? new String[]{"!UNVERIFIABLE!", String.valueOf(CURSOR_PAGE_SIZE)}
                    : new String[]{"!UNVERIFIABLE!", lastUrl, String.valueOf(CURSOR_PAGE_SIZE)};
            int pageCount = 0;
            try (Cursor cursor = db.rawQuery(sql, args)) {
                while (cursor.moveToNext()) {
                    lastUrl = cursor.getString(0);
                    hashes.put(lastUrl, cursor.getString(1));
                    pageCount++;
                }
            }
            if (pageCount < CURSOR_PAGE_SIZE) break;
        }
        return hashes;
    }

    /** Returns the remote ETag captured while each local SHA-256 was calculated. */
    synchronized HashMap<String, String> loadCachedFileHashEtags() {
        HashMap<String, String> etags = new HashMap<>();
        SQLiteDatabase db = getReadableDatabase();
        String lastUrl = null;
        while (true) {
            String sql = "SELECT h.url, h.etag FROM " + TABLE_HASH_CACHE + " h"
                    + " INNER JOIN " + TABLE_MEDIA + " m ON m.url = h.url"
                    + " AND m.size = h.size AND m.modified_at = h.modified_at"
                    + (lastUrl == null ? "" : " WHERE h.url > ?")
                    + " ORDER BY h.url ASC LIMIT ?";
            String[] args = lastUrl == null
                    ? new String[]{String.valueOf(CURSOR_PAGE_SIZE)}
                    : new String[]{lastUrl, String.valueOf(CURSOR_PAGE_SIZE)};
            int pageCount = 0;
            try (Cursor cursor = db.rawQuery(sql, args)) {
                while (cursor.moveToNext()) {
                    lastUrl = cursor.getString(0);
                    etags.put(lastUrl, cursor.getString(1));
                    pageCount++;
                }
            }
            if (pageCount < CURSOR_PAGE_SIZE) break;
        }
        return etags;
    }

    /** Remembers that the provider has no strong ETag, so this version cannot be auto-deleted. */
    synchronized void markFileHashUnverifiable(WebDavClient.MediaFile item) {
        if (item == null || item.url == null || item.url.isEmpty() || item.size <= 0L) return;
        ContentValues values = new ContentValues();
        values.put("url", item.url);
        values.put("size", item.size);
        values.put("modified_at", item.modifiedAt);
        values.put("sha256", "!UNVERIFIABLE!");
        values.put("etag", DuplicateDeletionSafety.UNSAFE_ETAG_MARKER);
        getWritableDatabase().insertWithOnConflict(
                TABLE_HASH_CACHE, null, values, SQLiteDatabase.CONFLICT_REPLACE);
    }

    synchronized void updateFileHash(WebDavClient.MediaFile item, String hash) {
        if (item == null || item.url == null || item.url.isEmpty()
                || hash == null || hash.isEmpty()) return;
        String previousHash = null;
        String previousEtag = "";
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT sha256, etag FROM " + TABLE_HASH_CACHE
                        + " WHERE url = ? AND size = ? AND modified_at = ?",
                new String[]{item.url, String.valueOf(item.size), String.valueOf(item.modifiedAt)})) {
            if (cursor.moveToFirst()) {
                previousHash = cursor.getString(0);
                previousEtag = cursor.getString(1);
            }
        }
        // Shared-catalog hash events may arrive without an ETag. Preserve a local
        // version token only when the imported SHA-256 is exactly the same.
        updateFileHash(item, hash, hash.equals(previousHash) ? previousEtag : "");
    }

    synchronized void updateFileHash(WebDavClient.MediaFile item, String hash, String etag) {
        if (item == null || item.url == null || item.url.isEmpty()
                || hash == null || hash.isEmpty()) return;
        ContentValues values = new ContentValues();
        values.put("url", item.url);
        values.put("size", item.size);
        values.put("modified_at", item.modifiedAt);
        values.put("sha256", hash);
        values.put("etag", etag == null ? "" : etag.trim());
        SQLiteDatabase db = getWritableDatabase();
        String previousHash = null;
        try (Cursor cursor = db.rawQuery(
                "SELECT sha256 FROM " + TABLE_HASH_CACHE + " WHERE url = ? AND size = ? AND modified_at = ?",
                new String[]{item.url, String.valueOf(item.size), String.valueOf(item.modifiedAt)})) {
            if (cursor.moveToFirst()) previousHash = cursor.getString(0);
        }
        db.insertWithOnConflict(
                TABLE_HASH_CACHE, null, values, SQLiteDatabase.CONFLICT_REPLACE);
        if (!hash.equals(previousHash) && isCatalogSeeded(db)) {
            queueSharedCatalogEvent(db, SharedCatalogEvent.hash(
                    catalogDeviceId(db), item.url, hash, item.size, item.modifiedAt));
        }
    }

    synchronized void updateCaptureMetadata(String url, long dateTaken,
                                            long size, long modifiedAt) {
        ContentValues values = new ContentValues();
        values.put("date_taken", dateTaken);
        values.put("date_source", "MANUAL");
        values.put("size", size);
        if (modifiedAt > 0L) values.put("modified_at", modifiedAt);
        SQLiteDatabase db = getWritableDatabase();
        db.update(TABLE_MEDIA, values, "url = ?", new String[]{url});
        try (Cursor cursor = db.rawQuery(
                "SELECT name, is_video, size, modified_at, created_at FROM "
                        + TABLE_MEDIA + " WHERE url = ?", new String[]{url})) {
            if (cursor.moveToFirst() && isCatalogSeeded(db)) {
                WebDavClient.MediaFile item = new WebDavClient.MediaFile(
                        url, cursor.getString(0), cursor.getInt(1) != 0,
                        cursor.getLong(2), cursor.getLong(3), dateTaken,
                        cursor.getLong(4), "MANUAL");
                queueSharedCatalogEvent(db, SharedCatalogEvent.date(catalogDeviceId(db), item));
            }
        }
    }

    synchronized boolean isMetadataEnrichmentPending(WebDavClient.MediaFile item) {
        return queryLong(getReadableDatabase(),
                "SELECT COUNT(*) FROM " + TABLE_MEDIA +
                        " WHERE url = ? AND size = ? AND (modified_at = ? OR ? = '0')" +
                        " AND date_source LIKE 'RETRY_METADATA%'",
                new String[]{item.url, String.valueOf(item.size),
                        String.valueOf(item.modifiedAt), String.valueOf(item.modifiedAt)}) > 0L;
    }

    synchronized boolean updateResolvedMetadataDate(WebDavClient.MediaFile item,
                                                     long dateTaken, String source) {
        ContentValues values = new ContentValues();
        values.put("date_taken", Math.max(0L, dateTaken));
        values.put("date_source", source == null || source.isEmpty() ? "NONE" : source);
        int updated = getWritableDatabase().update(
                TABLE_MEDIA,
                values,
                "url = ? AND size = ? AND (modified_at = ? OR ? = '0')" +
                        " AND date_source LIKE 'RETRY_METADATA%'",
                new String[]{item.url, String.valueOf(item.size),
                        String.valueOf(item.modifiedAt), String.valueOf(item.modifiedAt)});
        // EXIF dates can be independently resolved by the other device from
        // the same media file. Only explicit user date edits are journaled by
        // updateCaptureMetadata(), avoiding tens of thousands of one-time events.
        return updated > 0;
    }

    private static WebDavClient.MediaFile mediaFileFromCursor(Cursor cursor) {
        long modifiedAt = cursor.getLong(4);
        long dateTaken = cursor.getLong(5);
        long createdAt = cursor.getLong(6);
        String dateSource = cursor.getString(7);
        return new WebDavClient.MediaFile(
                cursor.getString(0), cursor.getString(1), cursor.getInt(2) != 0,
                cursor.getLong(3), modifiedAt, dateTaken, createdAt, dateSource);
    }

    synchronized void removeUrls(List<String> urls) {
        if (urls == null || urls.isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (String url : urls) {
                if (isCatalogSeeded(db)) {
                    try (Cursor cursor = db.rawQuery(
                            "SELECT size, modified_at FROM " + TABLE_MEDIA + " WHERE url = ?",
                            new String[]{url})) {
                        if (cursor.moveToFirst()) {
                            queueSharedCatalogEvent(db, SharedCatalogEvent.delete(
                                    catalogDeviceId(db), url, cursor.getLong(0), cursor.getLong(1)));
                        }
                    }
                }
                db.delete(TABLE_MEDIA, "url = ?", new String[]{url});
                db.delete(TABLE_ROTATION, "url = ?", new String[]{url});
                db.delete(TABLE_SCREENSHOT_METADATA, "url = ?", new String[]{url});
                db.delete(TABLE_HASH_CACHE, "url = ?", new String[]{url});
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }



    private LinkedHashMap<Integer, Long> groupedCounts(String expression, String where,
                                                       String[] args, String direction) {
        LinkedHashMap<Integer, Long> counts = new LinkedHashMap<>();
        String sql = "SELECT " + expression + " AS bucket, COUNT(*) FROM " + TABLE_MEDIA +
                " WHERE " + where + folderScopeWhere() + " AND " + DATE_EXPRESSION + " > 0" +
                " GROUP BY bucket ORDER BY bucket " + direction;
        try (Cursor cursor = getReadableDatabase().rawQuery(sql, withFolderScopeArgs(args))) {
            while (cursor.moveToNext()) {
                int bucket = cursor.getInt(0);
                long count = cursor.getLong(1);
                if (bucket > 0) counts.put(bucket, count);
            }
        }
        return counts;
    }

    private static String filterWhere(String filter) {
        if ("photos".equals(filter)) return "is_video = 0";
        if ("videos".equals(filter)) return "is_video = 1";
        return "1 = 1";
    }

    private static void setMeta(SQLiteDatabase db, String key, String value) {
        ContentValues values = new ContentValues();
        values.put("key", key);
        values.put("value", value);
        db.insertWithOnConflict(TABLE_META, null, values, SQLiteDatabase.CONFLICT_REPLACE);
    }

    private static long queryLong(SQLiteDatabase db, String sql, String[] args) {
        try (Cursor cursor = db.rawQuery(sql, args)) {
            return cursor.moveToFirst() ? cursor.getLong(0) : 0L;
        }
    }
}
