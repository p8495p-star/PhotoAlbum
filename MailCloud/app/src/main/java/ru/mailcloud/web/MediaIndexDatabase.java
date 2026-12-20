package ru.mailcloud.web;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

final class MediaIndexDatabase extends SQLiteOpenHelper {
    private static final String DATABASE_NAME = "mailcloud_media_index.db";
    private static final int DATABASE_VERSION = 6;
    private static final String TABLE_MEDIA = "media";
    private static final String TABLE_META = "index_meta";
    private static final String TABLE_ROTATION = "media_rotation";

    MediaIndexDatabase(Context context) {
        super(context, DATABASE_NAME, null, DATABASE_VERSION);
        setWriteAheadLoggingEnabled(true);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE " + TABLE_MEDIA + " (" +
                "url TEXT PRIMARY KEY NOT NULL," +
                "name TEXT NOT NULL," +
                "is_video INTEGER NOT NULL," +
                "size INTEGER NOT NULL," +
                "modified_at INTEGER NOT NULL," +
                "scan_token TEXT NOT NULL DEFAULT '')");
        db.execSQL("CREATE INDEX idx_media_modified_at ON " + TABLE_MEDIA + "(modified_at)");
        db.execSQL("CREATE INDEX idx_media_modified_order ON " + TABLE_MEDIA +
                "(modified_at DESC, name COLLATE NOCASE ASC)");
        db.execSQL("CREATE INDEX idx_media_type_modified_order ON " + TABLE_MEDIA +
                "(is_video, modified_at DESC, name COLLATE NOCASE ASC)");
        db.execSQL("CREATE INDEX idx_media_modified_order_asc ON " + TABLE_MEDIA +
                "(modified_at ASC, name COLLATE NOCASE ASC, url ASC)");
        db.execSQL("CREATE INDEX idx_media_type_modified_order_asc ON " + TABLE_MEDIA +
                "(is_video, modified_at ASC, name COLLATE NOCASE ASC, url ASC)");
        db.execSQL("CREATE TABLE " + TABLE_META + " (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)");
        db.execSQL("CREATE TABLE " + TABLE_ROTATION + " (url TEXT PRIMARY KEY NOT NULL, rotation_degrees INTEGER NOT NULL)");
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
    }

    synchronized boolean isIndexComplete() {
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor cursor = db.query(TABLE_META, new String[]{"value"},
                "key = ?", new String[]{"index_complete"}, null, null, null)) {
            return cursor.moveToFirst() && "1".equals(cursor.getString(0));
        }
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
                values.put("url", item.url);
                values.put("name", item.name);
                values.put("is_video", item.video ? 1 : 0);
                values.put("size", item.size);
                values.put("modified_at", item.modifiedAt);
                values.put("scan_token", token);
                db.insertWithOnConflict(TABLE_MEDIA, null, values, SQLiteDatabase.CONFLICT_REPLACE);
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
                values.put("modified_at", item.modifiedAt);

                int updated = db.update(TABLE_MEDIA, values, "url = ?", new String[]{item.url});
                if (updated == 0) {
                    values.put("url", item.url);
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

    synchronized void finishSync(String token) {
        SQLiteDatabase db = getWritableDatabase();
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

    synchronized int getRotation(String url) {
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT rotation_degrees FROM " + TABLE_ROTATION + " WHERE url = ?",
                new String[]{url})) {
            return cursor.moveToFirst() ? cursor.getInt(0) : 0;
        }
    }

    synchronized void setRotation(String url, int degrees) {
        SQLiteDatabase db = getWritableDatabase();
        if (degrees == 0) {
            db.delete(TABLE_ROTATION, "url = ?", new String[]{url});
            return;
        }
        ContentValues values = new ContentValues();
        values.put("url", url);
        values.put("rotation_degrees", degrees);
        db.insertWithOnConflict(TABLE_ROTATION, null, values, SQLiteDatabase.CONFLICT_REPLACE);
    }

    synchronized long getLatestTimestamp(String filter) {
        return queryLong(getReadableDatabase(),
                "SELECT COALESCE(MAX(modified_at), 0) FROM " + TABLE_MEDIA +
                        " WHERE " + filterWhere(filter), null);
    }

    synchronized long getEarliestTimestamp(String filter) {
        return queryLong(getReadableDatabase(),
                "SELECT COALESCE(MIN(modified_at), 0) FROM " + TABLE_MEDIA +
                        " WHERE " + filterWhere(filter), null);
    }

    synchronized LinkedHashMap<Integer, Long> getYearCounts(String filter) {
        String expression = "CAST(strftime('%Y', modified_at / 1000, 'unixepoch', 'localtime') AS INTEGER)";
        return groupedCounts(expression, filterWhere(filter), null, "DESC");
    }

    synchronized LinkedHashMap<Integer, Long> getMonthCounts(int year, String filter) {
        String expression = "CAST(strftime('%m', modified_at / 1000, 'unixepoch', 'localtime') AS INTEGER)";
        String where = filterWhere(filter) + " AND " +
                "CAST(strftime('%Y', modified_at / 1000, 'unixepoch', 'localtime') AS INTEGER) = ?";
        return groupedCounts(expression, where, new String[]{String.valueOf(year)}, "ASC");
    }

    synchronized LinkedHashMap<Integer, Long> getDayCounts(int year, int month, String filter) {
        String expression = "CAST(strftime('%d', modified_at / 1000, 'unixepoch', 'localtime') AS INTEGER)";
        String where = filterWhere(filter) + " AND " +
                "CAST(strftime('%Y', modified_at / 1000, 'unixepoch', 'localtime') AS INTEGER) = ? AND " +
                "CAST(strftime('%m', modified_at / 1000, 'unixepoch', 'localtime') AS INTEGER) = ?";
        return groupedCounts(expression, where,
                new String[]{String.valueOf(year), String.format(java.util.Locale.US, "%02d", month)}, "ASC");
    }

    synchronized long getAdjacentDayTimestamp(long currentDayStart, long currentDayEnd,
                                                     String filter, boolean older) {
        String aggregate = older ? "MAX" : "MIN";
        String comparison = older ? "<" : ">=";
        long boundary = older ? currentDayStart : currentDayEnd;
        return queryLong(getReadableDatabase(),
                "SELECT COALESCE(" + aggregate + "(modified_at), 0) FROM " + TABLE_MEDIA +
                        " WHERE " + filterWhere(filter) + " AND modified_at " + comparison + " ?",
                new String[]{String.valueOf(boundary)});
    }

    synchronized long countFiles(long from, long to, String filter) {
        String where = filterWhere(filter) + " AND modified_at >= ? AND modified_at < ?";
        return queryLong(getReadableDatabase(),
                "SELECT COUNT(*) FROM " + TABLE_MEDIA + " WHERE " + where,
                new String[]{String.valueOf(from), String.valueOf(to)});
    }

    synchronized ArrayList<WebDavClient.MediaFile> loadFiles(long from, long to, String filter,
                                                              int limit, long offset) {
        ArrayList<WebDavClient.MediaFile> items = new ArrayList<>();
        String where = filterWhere(filter) + " AND modified_at >= ? AND modified_at < ?";
        String[] args = new String[]{String.valueOf(from), String.valueOf(to),
                String.valueOf(limit), String.valueOf(offset)};
        String sql = "SELECT url, name, is_video, size, modified_at FROM " + TABLE_MEDIA +
                " WHERE " + where + " ORDER BY modified_at ASC, name COLLATE NOCASE ASC, url ASC LIMIT ? OFFSET ?";
        try (Cursor cursor = getReadableDatabase().rawQuery(sql, args)) {
            while (cursor.moveToNext()) {
                long modifiedAt = cursor.getLong(4);
                items.add(new WebDavClient.MediaFile(
                        cursor.getString(0), cursor.getString(1), cursor.getInt(2) != 0,
                        cursor.getLong(3), modifiedAt, modifiedAt));
            }
        }
        return items;
    }

    synchronized ArrayList<WebDavClient.MediaFile> loadFilesByUrls(List<String> urls) {
        ArrayList<WebDavClient.MediaFile> items = new ArrayList<>();
        if (urls == null || urls.isEmpty()) return items;
        SQLiteDatabase db = getReadableDatabase();
        for (String url : urls) {
            try (Cursor cursor = db.rawQuery(
                    "SELECT url, name, is_video, size, modified_at FROM " + TABLE_MEDIA + " WHERE url = ?",
                    new String[]{url})) {
                if (cursor.moveToFirst()) {
                    long modifiedAt = cursor.getLong(4);
                    items.add(new WebDavClient.MediaFile(
                            cursor.getString(0), cursor.getString(1), cursor.getInt(2) != 0,
                            cursor.getLong(3), modifiedAt, modifiedAt));
                }
            }
        }
        return items;
    }

    synchronized void removeUrls(List<String> urls) {
        if (urls == null || urls.isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (String url : urls) {
                db.delete(TABLE_MEDIA, "url = ?", new String[]{url});
                db.delete(TABLE_ROTATION, "url = ?", new String[]{url});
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
                " WHERE " + where + " GROUP BY bucket ORDER BY bucket " + direction;
        try (Cursor cursor = getReadableDatabase().rawQuery(sql, args)) {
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
