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

final class MediaIndexDatabase extends SQLiteOpenHelper {
    private static final String DATABASE_NAME = "mailcloud_media_index.db";
    private static final int DATABASE_VERSION = 11;
    private static final String TABLE_MEDIA = "media";
    private static final String TABLE_META = "index_meta";
    private static final String TABLE_ROTATION = "media_rotation";
    private static final String TABLE_SCREENSHOT_METADATA = "media_screenshot_metadata";
    private static final String TABLE_HASH_CACHE = "media_hash_cache";
    private static final String DATE_EXPRESSION =
            "COALESCE(NULLIF(date_taken, 0), modified_at)";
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
                "(COALESCE(NULLIF(date_taken, 0), modified_at) ASC, name COLLATE NOCASE ASC, url ASC)");
        db.execSQL("CREATE TABLE " + TABLE_META + " (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)");
        db.execSQL("CREATE TABLE " + TABLE_ROTATION + " (url TEXT PRIMARY KEY NOT NULL, rotation_degrees INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE " + TABLE_SCREENSHOT_METADATA + " ("
                + "url TEXT PRIMARY KEY NOT NULL, size INTEGER NOT NULL, modified_at INTEGER NOT NULL, "
                + "is_screenshot INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE " + TABLE_HASH_CACHE + " ("
                + "url TEXT PRIMARY KEY NOT NULL, size INTEGER NOT NULL, modified_at INTEGER NOT NULL, "
                + "sha256 TEXT NOT NULL)");
        setMeta(db, "index_complete", "0");
        setMeta(db, "last_sync_at", "0");
        setMeta(db, "last_full_scan_at", "0");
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
                    "(COALESCE(NULLIF(date_taken, 0), modified_at) ASC, name COLLATE NOCASE ASC, url ASC)");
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
        setMeta(getWritableDatabase(), "last_full_scan_at", String.valueOf(completedAt));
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
            db.delete(TABLE_MEDIA, "scan_token <> ?", new String[]{token});
            db.delete(TABLE_ROTATION,
                    "url NOT IN (SELECT url FROM " + TABLE_MEDIA + ")", null);
            long completedAt = System.currentTimeMillis();
            setMeta(db, "index_complete", "1");
            setMeta(db, "last_sync_at", String.valueOf(completedAt));
            setMeta(db, "last_full_scan_at", String.valueOf(completedAt));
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
        if (normalized == 0) {
            db.delete(TABLE_ROTATION, "url = ?", new String[]{url});
            return;
        }
        ContentValues values = new ContentValues();
        values.put("url", url);
        values.put("rotation_degrees", normalized);
        db.insertWithOnConflict(TABLE_ROTATION, null, values, SQLiteDatabase.CONFLICT_REPLACE);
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
        String sql = "SELECT url, name, is_video, size, modified_at, date_taken, created_at, date_source FROM " +
                TABLE_MEDIA + " ORDER BY size ASC, url ASC";
        try (Cursor cursor = getReadableDatabase().rawQuery(sql, null)) {
            while (cursor.moveToNext()) items.add(mediaFileFromCursor(cursor));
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

    synchronized HashMap<String, Boolean> loadScreenshotMetadataStates() {
        HashMap<String, Boolean> states = new HashMap<>();
        String sql = "SELECT s.url, s.is_screenshot FROM " + TABLE_SCREENSHOT_METADATA + " s"
                + " INNER JOIN " + TABLE_MEDIA + " m ON m.url = s.url"
                + " AND m.size = s.size AND m.modified_at = s.modified_at";
        try (Cursor cursor = getReadableDatabase().rawQuery(sql, null)) {
            while (cursor.moveToNext()) states.put(cursor.getString(0), cursor.getInt(1) != 0);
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
        getWritableDatabase().insertWithOnConflict(
                TABLE_SCREENSHOT_METADATA, null, values, SQLiteDatabase.CONFLICT_REPLACE);
    }

    synchronized HashMap<String, String> loadCachedFileHashes() {
        HashMap<String, String> hashes = new HashMap<>();
        String sql = "SELECT h.url, h.sha256 FROM " + TABLE_HASH_CACHE + " h"
                + " INNER JOIN " + TABLE_MEDIA + " m ON m.url = h.url"
                + " AND m.size = h.size AND m.modified_at = h.modified_at";
        try (Cursor cursor = getReadableDatabase().rawQuery(sql, null)) {
            while (cursor.moveToNext()) hashes.put(cursor.getString(0), cursor.getString(1));
        }
        return hashes;
    }

    synchronized void updateFileHash(WebDavClient.MediaFile item, String hash) {
        if (item == null || item.url == null || item.url.isEmpty()
                || hash == null || hash.isEmpty()) return;
        ContentValues values = new ContentValues();
        values.put("url", item.url);
        values.put("size", item.size);
        values.put("modified_at", item.modifiedAt);
        values.put("sha256", hash);
        getWritableDatabase().insertWithOnConflict(
                TABLE_HASH_CACHE, null, values, SQLiteDatabase.CONFLICT_REPLACE);
    }

    synchronized void updateCaptureMetadata(String url, long dateTaken,
                                            long size, long modifiedAt) {
        ContentValues values = new ContentValues();
        values.put("date_taken", dateTaken);
        values.put("date_source", "MANUAL");
        values.put("size", size);
        if (modifiedAt > 0L) values.put("modified_at", modifiedAt);
        getWritableDatabase().update(TABLE_MEDIA, values, "url = ?", new String[]{url});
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
