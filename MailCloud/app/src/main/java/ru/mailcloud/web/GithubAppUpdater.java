package ru.mailcloud.web;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

final class GithubAppUpdater {
    private static final String RELEASES_API =
            "https://api.github.com/repos/p8495p-star/PhotoAlbum/releases?per_page=100";
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.MINUTES)
            .build();

    interface ProgressListener {
        void onProgress(int percent);
    }

    static final class UpdateInfo {
        final String versionName;
        final String downloadUrl;
        final String sha256;
        final long size;
        final String releaseNotes;
        final String tagName;

        UpdateInfo(String versionName, String downloadUrl, String sha256,
                   long size, String releaseNotes, String tagName) {
            this.versionName = versionName;
            this.downloadUrl = downloadUrl;
            this.sha256 = sha256;
            this.size = size;
            this.releaseNotes = releaseNotes;
            this.tagName = tagName;
        }
    }

    private GithubAppUpdater() { }

    static String currentVersion(Context context) {
        try {
            PackageInfo info = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);
            return info.versionName == null ? "0.0.0" : info.versionName;
        } catch (Exception exception) {
            return "0.0.0";
        }
    }

    static UpdateInfo findUpdate(Context context) throws IOException {
        String releaseTagPrefix = BuildConfig.IS_MOBILE
                ? "mailcloud-mobile-v" : "mailcloud-v";
        String apkAssetName = BuildConfig.IS_MOBILE
                ? "MailCloud-Mobile.apk" : "MailCloud-TV.apk";
        String userAgent = BuildConfig.IS_MOBILE
                ? "MailCloud-Mobile-Updater" : "MailCloud-TV-Updater";
        Request request = new Request.Builder()
                .url(RELEASES_API)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", userAgent)
                .get()
                .build();

        try (Response response = HTTP.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                throw new IOException("GitHub вернул HTTP " + response.code());
            }
            ResponseBody body = response.body();
            if (body == null) throw new IOException("GitHub вернул пустой ответ.");
            JSONArray releases;
            try {
                releases = new JSONArray(body.string());
            } catch (Exception exception) {
                throw new IOException("Не удалось прочитать список релизов GitHub.", exception);
            }

            String installedVersion = currentVersion(context);
            UpdateInfo best = null;
            boolean hasPublishedMailCloudRelease = false;
            for (int i = 0; i < releases.length(); i++) {
                JSONObject release = releases.optJSONObject(i);
                if (release == null || release.optBoolean("draft", true) ||
                        release.optBoolean("prerelease", true)) continue;

                String tag = release.optString("tag_name", "");
                if (!tag.startsWith(releaseTagPrefix)) continue;
                String version = tag.substring(releaseTagPrefix.length());
                if (version.isEmpty()) continue;

                JSONArray assets = release.optJSONArray("assets");
                if (assets == null) continue;
                boolean releaseHasApk = false;
                for (int a = 0; a < assets.length(); a++) {
                    JSONObject asset = assets.optJSONObject(a);
                    if (asset != null && apkAssetName.equals(asset.optString("name"))) {
                        releaseHasApk = true;
                        break;
                    }
                }
                if (!releaseHasApk) continue;
                hasPublishedMailCloudRelease = true;
                if (compareVersions(version, installedVersion) <= 0) continue;

                for (int a = 0; a < assets.length(); a++) {
                    JSONObject asset = assets.optJSONObject(a);
                    if (asset == null || !apkAssetName.equals(asset.optString("name"))) continue;
                    String url = asset.optString("browser_download_url", "");
                    if (url.isEmpty() || !url.startsWith("https://github.com/")) continue;

                    UpdateInfo candidate = new UpdateInfo(
                            version,
                            url,
                            asset.optString("digest", ""),
                            asset.optLong("size", 0L),
                            release.optString("body", ""),
                            tag);
                    if (best == null || compareVersions(candidate.versionName, best.versionName) > 0) {
                        best = candidate;
                    }
                }
            }
            if (!hasPublishedMailCloudRelease) {
                throw new IOException("На GitHub ещё не опубликован установочный релиз MailCloud. " +
                        "Проверь позже: автоматическая публикация APK пока не настроена.");
            }
            return best;
        }
    }

    static File download(Context context, UpdateInfo update, ProgressListener progress) throws IOException {
        Uri uri = Uri.parse(update.downloadUrl);
        if (!"https".equalsIgnoreCase(uri.getScheme()) ||
                !"github.com".equalsIgnoreCase(uri.getHost())) {
            throw new IOException("Адрес APK не принадлежит GitHub.");
        }

        Request request = new Request.Builder()
                .url(update.downloadUrl)
                .header("Accept", "application/octet-stream")
                .header("User-Agent", BuildConfig.IS_MOBILE
                        ? "MailCloud-Mobile-Updater" : "MailCloud-TV-Updater")
                .get()
                .build();

        File apk = new File(context.getCacheDir(), "mailcloud-update-" +
                update.versionName.replaceAll("[^A-Za-z0-9._-]", "_") + ".apk");
        if (apk.exists() && !apk.delete()) {
            throw new IOException("Не удалось очистить старый файл обновления.");
        }

        try (Response response = HTTP.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                throw new IOException("Не удалось скачать APK: HTTP " + response.code());
            }
            ResponseBody body = response.body();
            if (body == null) throw new IOException("GitHub вернул пустой APK.");
            long total = body.contentLength();
            try (InputStream input = body.byteStream();
                 FileOutputStream output = new FileOutputStream(apk)) {
                byte[] buffer = new byte[32 * 1024];
                long downloaded = 0L;
                int count;
                int lastPercent = -1;
                while ((count = input.read(buffer)) != -1) {
                    output.write(buffer, 0, count);
                    downloaded += count;
                    if (progress != null && total > 0L) {
                        int percent = (int) Math.min(100L, downloaded * 100L / total);
                        if (percent != lastPercent) {
                            lastPercent = percent;
                            progress.onProgress(percent);
                        }
                    }
                }
                output.flush();
            }

            if (update.size > 0L && apk.length() != update.size) {
                apk.delete();
                throw new IOException("Размер скачанного APK не совпадает с размером релиза.");
            }

            if (update.sha256 != null && update.sha256.startsWith("sha256:")) {
                String expected = update.sha256.substring("sha256:".length()).trim();
                String actual = sha256(apk);
                if (!expected.equalsIgnoreCase(actual)) {
                    apk.delete();
                    throw new IOException("Проверка SHA-256 не пройдена. APK удалён.");
                }
            }
            if (progress != null) progress.onProgress(100);
            return apk;
        } catch (IOException exception) {
            if (apk.exists()) apk.delete();
            throw exception;
        }
    }

    private static String sha256(File file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream input = new java.io.FileInputStream(file)) {
                byte[] buffer = new byte[32 * 1024];
                int count;
                while ((count = input.read(buffer)) != -1) digest.update(buffer, 0, count);
            }
            byte[] hash = digest.digest();
            StringBuilder result = new StringBuilder(hash.length * 2);
            for (byte value : hash) {
                result.append(String.format(java.util.Locale.US, "%02x", value & 0xff));
            }
            return result.toString();
        } catch (Exception exception) {
            if (exception instanceof IOException) throw (IOException) exception;
            throw new IOException("Не удалось проверить SHA-256 APK.", exception);
        }
    }

    private static int compareVersions(String left, String right) {
        String[] a = left.split("[^0-9]+");
        String[] b = right.split("[^0-9]+");
        int count = Math.max(a.length, b.length);
        for (int i = 0; i < count; i++) {
            long av = i < a.length ? parsePart(a[i]) : 0L;
            long bv = i < b.length ? parsePart(b[i]) : 0L;
            if (av != bv) return Long.compare(av, bv);
        }
        return 0;
    }

    private static long parsePart(String value) {
        try {
            return value == null || value.isEmpty() ? 0L : Long.parseLong(value);
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }
}
