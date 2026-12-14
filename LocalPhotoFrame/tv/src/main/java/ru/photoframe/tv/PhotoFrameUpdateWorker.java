package ru.photoframe.tv;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.Intent;
import android.app.PendingIntent;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.work.Constraints;
import androidx.work.Data;
import androidx.work.NetworkType;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

public final class PhotoFrameUpdateWorker extends Worker {
    private static final String RELEASES_API =
            "https://api.github.com/repos/p8495p-star/PhotoAlbum/releases?per_page=50";
    private static final String TAG_PREFIX = "photoframe-v";
    public static final String INPUT_MANUAL_CHECK = "manual_check";
    public static final String OUTPUT_RESULT = "update_result";
    public static final String OUTPUT_VERSION = "update_version";
    public static final String RESULT_UPDATE_READY = "update_ready";
    public static final String RESULT_UP_TO_DATE = "up_to_date";
    public static final String RESULT_ERROR = "error";
    private static final long MAX_APK_BYTES = 180L * 1024L * 1024L;

    public PhotoFrameUpdateWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    @NonNull
    @Override
    public Result doWork() {
        boolean manualCheck = getInputData().getBoolean(INPUT_MANUAL_CHECK, false);
        File apk = new File(getApplicationContext().getCacheDir(), "photoframe-tv-auto-update.apk");
        try {
            JSONObject release = findLatestRelease();
            String tag = release.optString("tag_name", "");
            if (!tag.startsWith(TAG_PREFIX)) {
                return manualCheck
                        ? Result.failure(resultData(RESULT_ERROR, "", "В GitHub не найден релиз PhotoFrame."))
                        : Result.success();
            }

            long installedCode = installedVersionCode();
            String assetUrl = findTvApkUrl(release);
            if (assetUrl == null) {
                return manualCheck
                        ? Result.failure(resultData(RESULT_ERROR, "", "В релизе отсутствует photoframe-tv.apk."))
                        : Result.success();
            }

            download(assetUrl, apk);
            PackageInfo archived = getApplicationContext().getPackageManager()
                    .getPackageArchiveInfo(apk.getAbsolutePath(), 0);
            if (archived == null || !getApplicationContext().getPackageName().equals(archived.packageName)) {
                apk.delete();
                return manualCheck
                        ? Result.failure(resultData(RESULT_ERROR, "", "Скачанный файл не является APK Фотоальбома ТВ."))
                        : Result.failure();
            }

            long newCode = versionCode(archived);
            if (newCode <= installedCode) {
                apk.delete();
                if (manualCheck) {
                    String installedVersion = installedVersionName();
                    return Result.success(resultData(RESULT_UP_TO_DATE, installedVersion,
                            "На телевизоре уже установлена последняя версия " + installedVersion + "."));
                }
                return Result.success();
            }

            android.content.SharedPreferences prefs = getApplicationContext()
                    .getSharedPreferences("photoframe_updates", Context.MODE_PRIVATE);
            long pendingCode = prefs.getLong("pending_version_code", 0L);
            if (!manualCheck && pendingCode >= newCode && pendingCode > installedCode) {
                return Result.success();
            }

            if (manualCheck) {
                prefs.edit().putLong("pending_version_code", newCode)
                        .putBoolean("pending_install_permission", true).apply();
                return Result.success(resultData(RESULT_UPDATE_READY,
                        archived.versionName == null ? "новая версия" : archived.versionName,
                        "Найдено обновление Фотоальбома ТВ."));
            }

            if (Build.VERSION.SDK_INT >= 26
                    && !getApplicationContext().getPackageManager().canRequestPackageInstalls()) {
                prefs.edit().putLong("pending_version_code", newCode)
                        .putBoolean("pending_install_permission", true).apply();
                UpdateInstallReceiver.showInstallPermissionNotification(getApplicationContext());
                return Result.success();
            }

            installUpdate(apk, newCode);
            return Result.success();
        } catch (java.io.IOException e) {
            android.util.Log.w("PhotoFrameUpdater", "Background update check/download failed", e);
            apk.delete();
            if (manualCheck) {
                String message = e.getMessage() == null ? "Ошибка сети или GitHub." : e.getMessage();
                return Result.failure(resultData(RESULT_ERROR, "", message));
            }
            return Result.retry();
        } catch (Exception e) {
            android.util.Log.e("PhotoFrameUpdater", "Background update failed", e);
            apk.delete();
            if (manualCheck) {
                String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                return Result.failure(resultData(RESULT_ERROR, "", message));
            }
            return Result.failure();
        }
    }

    private Data resultData(String result, String version, String message) {
        return new Data.Builder()
                .putString(OUTPUT_RESULT, result)
                .putString(OUTPUT_VERSION, version)
                .putString("message", message)
                .build();
    }

    private String installedVersionName() throws Exception {
        PackageInfo info = getApplicationContext().getPackageManager()
                .getPackageInfo(getApplicationContext().getPackageName(), 0);
        return info.versionName == null ? "неизвестно" : info.versionName;
    }

    private JSONObject findLatestRelease() throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(RELEASES_API).openConnection();
        try {
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(20000);
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
            conn.setRequestProperty("User-Agent", "PhotoFrame-Android-TV-Updater");
            int code = conn.getResponseCode();
            InputStream in = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
            String body = new String(readAll(in, 8 * 1024 * 1024), StandardCharsets.UTF_8);
            if (code < 200 || code >= 300) throw new java.io.IOException("GitHub API HTTP " + code);
            JSONArray releases = new JSONArray(body);
            JSONObject best = null;
            for (int i = 0; i < releases.length(); i++) {
                JSONObject item = releases.optJSONObject(i);
                if (item == null || item.optBoolean("draft", false) || item.optBoolean("prerelease", false)) continue;
                String tag = item.optString("tag_name", "");
                if (!tag.startsWith(TAG_PREFIX)) continue;
                if (best == null || compareVersions(tag.substring(TAG_PREFIX.length()),
                        best.optString("tag_name").substring(TAG_PREFIX.length())) > 0) {
                    best = item;
                }
            }
            if (best == null) throw new java.io.IOException("Не найден опубликованный релиз PhotoFrame.");
            return best;
        } finally {
            conn.disconnect();
        }
    }

    private String findTvApkUrl(JSONObject release) throws Exception {
        JSONArray assets = release.optJSONArray("assets");
        if (assets == null) return null;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset == null || !"photoframe-tv.apk".equals(asset.optString("name"))) continue;
            String url = asset.optString("browser_download_url", "");
            if (url.startsWith("https://github.com/") && url.contains("/releases/download/")) return url;
        }
        return null;
    }

    private void download(String url, File destination) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        try {
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(20000);
            conn.setReadTimeout(120000);
            conn.setRequestProperty("User-Agent", "PhotoFrame-Android-TV-Updater");
            conn.setRequestProperty("Accept", "application/octet-stream");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) throw new java.io.IOException("APK download HTTP " + code);
            long declared = conn.getContentLength();
            if (declared > MAX_APK_BYTES) throw new java.io.IOException("APK is too large");
            File parent = destination.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                throw new java.io.IOException("Cannot create update cache directory");
            }
            try (InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(destination)) {
                byte[] buffer = new byte[64 * 1024];
                long total = 0;
                int n;
                while ((n = in.read(buffer)) != -1) {
                    total += n;
                    if (total > MAX_APK_BYTES) throw new java.io.IOException("APK is too large");
                    out.write(buffer, 0, n);
                }
                out.getFD().sync();
            }
            if (destination.length() < 4096) throw new java.io.IOException("Downloaded APK is incomplete");
        } finally {
            conn.disconnect();
        }
    }

    private void installUpdate(File apk, long newCode) throws Exception {
        Context context = getApplicationContext();
        PackageInstaller installer = context.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(context.getPackageName());
        params.setSize(apk.length());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        }

        int sessionId = installer.createSession(params);
        android.content.SharedPreferences prefs = context.getSharedPreferences("photoframe_updates", Context.MODE_PRIVATE);
        prefs.edit().putLong("pending_version_code", newCode).apply();
        try (PackageInstaller.Session session = installer.openSession(sessionId);
             InputStream in = new FileInputStream(apk);
             OutputStream out = session.openWrite("base.apk", 0, apk.length())) {
            byte[] buffer = new byte[64 * 1024];
            int n;
            while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
            session.fsync(out);

            Intent callback = new Intent(context, UpdateInstallReceiver.class);
            callback.setAction(UpdateInstallReceiver.ACTION_INSTALL_STATUS);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) flags |= PendingIntent.FLAG_MUTABLE;
            PendingIntent status = PendingIntent.getBroadcast(context, sessionId, callback, flags);
            session.commit(status.getIntentSender());
        } catch (Exception e) {
            try { installer.abandonSession(sessionId); } catch (Exception ignored) { }
            prefs.edit().remove("pending_version_code").apply();
            throw e;
        }
    }

    private long installedVersionCode() throws Exception {
        PackageInfo info = getApplicationContext().getPackageManager()
                .getPackageInfo(getApplicationContext().getPackageName(), 0);
        return versionCode(info);
    }

    private long versionCode(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
    }

    private int compareVersions(String a, String b) {
        String[] x = a.split("[^0-9]+");
        String[] y = b.split("[^0-9]+");
        int length = Math.max(x.length, y.length);
        for (int i = 0; i < length; i++) {
            int xi = i < x.length && !x[i].isEmpty() ? Integer.parseInt(x[i]) : 0;
            int yi = i < y.length && !y[i].isEmpty() ? Integer.parseInt(y[i]) : 0;
            if (xi != yi) return Integer.compare(xi, yi);
        }
        return 0;
    }

    private byte[] readAll(InputStream input, int maxBytes) throws Exception {
        if (input == null) return new byte[0];
        try (InputStream in = input; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int total = 0;
            int n;
            while ((n = in.read(buffer)) != -1) {
                total += n;
                if (total > maxBytes) throw new java.io.IOException("Response too large");
                out.write(buffer, 0, n);
            }
            return out.toByteArray();
        }
    }
}
