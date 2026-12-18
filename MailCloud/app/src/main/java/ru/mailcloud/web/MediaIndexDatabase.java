package ru.mailcloud.web;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

/**
 * Local metadata index for the Mail.ru WebDAV gallery.
 * Only file metadata is stored; image and video bytes remain in the cloud.
 */
final class MediaIndexDatabase extends SQLiteOpenHelper {
    private static final String DATABASE_NAME = "mailcloud_media_index.db";
    private static final int DATABASE_VERSION = 1;
    private static final String TABLE_MEDIA = "media";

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
                "modified_at INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX idx_media_modified_at ON " + TABLE_MEDIA + "(modified_at)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // The metadata index can be safely rebuilt after a schema upgrade.
        db.execSQL("DROP TABLE IF EXISTS " + TABLE_MEDIA);
        onCreate(db);
    }

    synchronized ArrayList<WebDavClient.MediaFile> loadAll() {
        ArrayList<WebDavClient.MediaFile> items = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor cursor = db.query(TABLE_MEDIA,
                new String[]{"url", "name", "is_video", "size", "modified_at"},
                null, null, null, null, "modified_at DESC, name COLLATE NOCASE ASC")) {
            int urlIndex = cursor.getColumnIndexOrThrow("url");
            int nameIndex = cursor.getColumnIndexOrThrow("name");
            int videoIndex = cursor.getColumnIndexOrThrow("is_video");
            int sizeIndex = cursor.getColumnIndexOrThrow("size");
            int modifiedIndex = cursor.getColumnIndexOrThrow("modified_at");
            while (cursor.moveToNext()) {
                long modifiedAt = cursor.getLong(modifiedIndex);
                items.add(new WebDavClient.MediaFile(
                        cursor.getString(urlIndex),
                        cursor.getString(nameIndex),
                        cursor.getInt(videoIndex) != 0,
                        cursor.getLong(sizeIndex),
                        modifiedAt,
                        modifiedAt));
            }
        }
        return items;
    }

    synchronized void replaceAll(List<WebDavClient.MediaFile> items) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete(TABLE_MEDIA, null, null);
            for (WebDavClient.MediaFile item : items) {
                ContentValues values = new ContentValues();
                values.put("url", item.url);
                values.put("name", item.name);
                values.put("is_video", item.video ? 1 : 0);
                values.put("size", item.size);
                values.put("modified_at", item.modifiedAt);
                db.insertWithOnConflict(TABLE_MEDIA, null, values, SQLiteDatabase.CONFLICT_REPLACE);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    synchronized void removeUrls(List<String> urls) {
        if (urls == null || urls.isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (String url : urls) {
                db.delete(TABLE_MEDIA, "url = ?", new String[]{url});
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }
}
