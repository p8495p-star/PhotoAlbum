package ru.photoframe.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.database.Cursor;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.view.Gravity;
import android.os.Build;
import android.view.View;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.ArrayAdapter;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import androidx.core.content.FileProvider;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final String SERVICE_TYPE = "_photoframe._tcp.";
    private static final int PICK_FILES = 4102;
    private static final String RELEASES_API = "https://api.github.com/repos/p8495p-star/PhotoAlbum/releases?per_page=50";

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final List<TvDevice> devices = new ArrayList<>();
    private NsdManager nsd;
    private NsdManager.DiscoveryListener discovery;
    private TvDevice selected;
    private String selectedDeviceId;
    private String selectedToken;
    private Spinner deviceSelector;
    private ArrayAdapter<String> deviceAdapter;
    private Button renameButton;
    private TextView status;
    private TextView selectedLabel;
    private Button sendButton;
    private Button managePhotosButton;
    private LinearLayout uploadProgressPanel;
    private ProgressBar uploadProgressBar;
    private TextView uploadProgressText;
    private Dialog photoDialog;
    private Button deleteSelectedButton;
    private TextView selectAllAction;
    private Button photosTabButton;
    private Button videosTabButton;
    private PhotoGridAdapter photoGridAdapter;
    private String currentMediaKind = "photo";

    private static final class UploadTask {
        final Uri uri;
        final String name;
        final String mime;
        final String kind;
        final long size;
        final File stagedFile;

        UploadTask(Uri uri, String name, String mime, String kind, long size, File stagedFile) {
            this.uri = uri;
            this.name = name;
            this.mime = mime;
            this.kind = kind;
            this.size = size;
            this.stagedFile = stagedFile;
        }

        void cleanup() {
            if (stagedFile != null && stagedFile.exists()) stagedFile.delete();
        }
    }

    private interface UploadProgressListener {
        void onProgress(long bytesSent);
    }

    private static final class PhotoItem {
        final String name;
        final String kind;
        Bitmap thumbnail;
        boolean selected;
        PhotoItem(String name, String kind) {
            this.name = name;
            this.kind = kind;
        }
    }
    private File pendingPhoneUpdate;
    private boolean waitingForInstallPermission = false;
    private boolean discovering = false;

    private static final class TvDevice {
        final String name;
        final String host;
        final int port;
        TvDevice(String name, String host, int port) {
            this.name = name != null && name.startsWith("PhotoFrame-")
                    ? name.substring("PhotoFrame-".length()) : (name == null ? "Android TV" : name);
            this.host = host;
            this.port = port;
        }
        String base() { return "http://" + host + ":" + port; }
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        buildUi();
        nsd = (NsdManager) getSystemService(NSD_SERVICE);
        startDiscovery();
    }

    private void buildUi() {
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        GradientDrawable pageGradient = pageBackground();
        scroll.setBackgroundColor(Color.TRANSPARENT);
        getWindow().setBackgroundDrawable(pageBackground());
        getWindow().getDecorView().setBackground(pageBackground());
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(36), dp(20), dp(28));
        root.setBackgroundColor(Color.TRANSPARENT);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            Insets safe = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            view.setPadding(dp(20),
                    Math.max(dp(36), safe.top + dp(12)),
                    dp(20),
                    Math.max(dp(28), safe.bottom + dp(16)));
            return insets;
        });
        root.setMinimumHeight(dp(1));
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView())
                .setAppearanceLightStatusBars(false);
        scroll.addView(root);

        // Internal status is kept for background operations, but the main screen shows buttons only.
        status = new TextView(this);
        status.setVisibility(View.GONE);

        Button refresh = button("Найти телевизоры");
        refresh.setOnClickListener(v -> {
            if (!discovering) {
                devices.clear();
                deviceAdapter.clear();
                deviceAdapter.add("Поиск телевизоров…");
                deviceSelector.setSelection(0);
                startDiscovery();
            }
            status.setText("Поиск телевизоров в локальной сети…");
        });
        root.addView(refresh, phoneButtonLayout());

        deviceSelector = new Spinner(this);
        deviceAdapter = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item,
                new ArrayList<>(java.util.Collections.singletonList("Поиск телевизоров…"))) {
            @Override public View getView(int position, View convertView, android.view.ViewGroup parent) {
                TextView view = (TextView) super.getView(position, convertView, parent);
                view.setTextColor(0xFFF4F8FF);
                view.setTextSize(16);
                view.setPadding(dp(14), dp(8), dp(10), dp(8));
                android.graphics.drawable.Drawable arrow = MainActivity.this.getDrawable(android.R.drawable.arrow_down_float);
                if (arrow != null) {
                    arrow.setTint(0xFFF4F8FF);
                    view.setCompoundDrawablesWithIntrinsicBounds(null, null, arrow, null);
                    view.setCompoundDrawablePadding(dp(8));
                }
                return view;
            }
            @Override public View getDropDownView(int position, View convertView, android.view.ViewGroup parent) {
                TextView view = (TextView) super.getDropDownView(position, convertView, parent);
                view.setTextColor(0xFFF4F8FF);
                view.setBackgroundColor(0xFF173451);
                view.setPadding(dp(16), dp(14), dp(16), dp(14));
                return view;
            }
        };
        deviceAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        deviceSelector.setAdapter(deviceAdapter);
        deviceSelector.setBackgroundTintList(null);
        deviceSelector.setBackground(buttonBackground());
        deviceSelector.setMinimumHeight(dp(54));
        deviceSelector.setPadding(dp(14), 0, dp(10), 0);
        deviceSelector.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view,
                                                 int position, long id) {
                if (position > 0 && position <= devices.size()) connect(devices.get(position - 1));
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) { }
        });

        LinearLayout deviceRow = new LinearLayout(this);
        deviceRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams selectorParams = new LinearLayout.LayoutParams(0, dp(60), 1f);
        selectorParams.setMargins(0, dp(5), dp(6), dp(5));
        deviceRow.addView(deviceSelector, selectorParams);

        renameButton = button("✎");
        renameButton.setTextSize(22);
        renameButton.setEnabled(false);
        renameButton.setOnClickListener(v -> showRenameTvDialog());
        LinearLayout.LayoutParams renameParams = new LinearLayout.LayoutParams(dp(64), dp(60));
        renameParams.setMargins(0, dp(5), 0, dp(5));
        deviceRow.addView(renameButton, renameParams);
        root.addView(deviceRow, new LinearLayout.LayoutParams(-1, -2));

        selectedLabel = new TextView(this);
        selectedLabel.setText("Телевизор не выбран");
        selectedLabel.setTextColor(0xFFF4F7FC);
        selectedLabel.setTextSize(16);
        selectedLabel.setPadding(0, dp(20), 0, dp(8));
        selectedLabel.setVisibility(View.GONE);
        // Selected TV name is represented by its button in the device list.

        sendButton = button("Выбрать фото, видео или музыку");
        sendButton.setEnabled(false);
        sendButton.setOnClickListener(v -> pickFiles());
        root.addView(sendButton, phoneButtonLayout());

        uploadProgressPanel = new LinearLayout(this);
        uploadProgressPanel.setOrientation(LinearLayout.VERTICAL);
        uploadProgressPanel.setPadding(dp(14), dp(10), dp(14), dp(10));
        GradientDrawable progressBackground = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xEE203B5A, 0xEE142A43});
        progressBackground.setCornerRadius(dp(18));
        progressBackground.setStroke(dp(1), 0xFF456B91);
        uploadProgressPanel.setBackground(progressBackground);
        uploadProgressPanel.setVisibility(View.GONE);

        uploadProgressText = new TextView(this);
        uploadProgressText.setTextColor(0xFFF4F8FF);
        uploadProgressText.setTextSize(13);
        uploadProgressText.setMaxLines(2);
        uploadProgressText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        uploadProgressText.setText("Подготовка файлов…");
        uploadProgressPanel.addView(uploadProgressText,
                new LinearLayout.LayoutParams(-1, -2));

        uploadProgressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        uploadProgressBar.setMax(100);
        uploadProgressBar.setProgressTintList(ColorStateList.valueOf(0xFF36C6E8));
        uploadProgressBar.setProgressBackgroundTintList(ColorStateList.valueOf(0xFF0D1C2E));
        LinearLayout.LayoutParams progressBarParams =
                new LinearLayout.LayoutParams(-1, dp(7));
        progressBarParams.setMargins(0, dp(8), 0, 0);
        uploadProgressPanel.addView(uploadProgressBar, progressBarParams);

        root.addView(uploadProgressPanel, phoneButtonLayout());

        managePhotosButton = button("Управление медиа на ТВ");
        managePhotosButton.setEnabled(false);
        managePhotosButton.setOnClickListener(v -> showPhotoManager());
        root.addView(managePhotosButton, phoneButtonLayout());

        Button settings = button("⚙ Настройки");
        settings.setOnClickListener(v -> showSettingsDialog());
        root.addView(settings, phoneButtonLayout());

        setContentView(scroll);
        scroll.post(() -> {
            ViewCompat.requestApplyInsets(root);
            int viewportHeight = scroll.getHeight();
            if (viewportHeight > 0 && root.getHeight() < viewportHeight) {
                root.setMinimumHeight(viewportHeight);
            }
        });
    }

    private GradientDrawable pageBackground() {
        return new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFF0A1426, 0xFF10345A, 0xFF16466D, 0xFF102E4D, 0xFF081523});
    }

    private LinearLayout.LayoutParams phoneButtonLayout() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(0, dp(5), 0, dp(5));
        return params;
    }

    private GradientDrawable buttonShape(int top, int bottom, int border) {
        GradientDrawable shape = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, bottom});
        shape.setCornerRadius(dp(21));
        shape.setStroke(dp(1), border);
        return shape;
    }

    private StateListDrawable buttonBackground() {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled},
                buttonShape(0xFF202C3D, 0xFF1A2637, 0xFF27354A));
        states.addState(new int[]{android.R.attr.state_pressed},
                buttonShape(0xFF28B8A0, 0xFF147C86, 0xFF4ADAC0));
        states.addState(new int[]{android.R.attr.state_focused},
                buttonShape(0xFF398DCE, 0xFF225E9C, 0xFF77BDF2));
        states.addState(new int[]{},
                buttonShape(0xFF304E73, 0xFF203D60, 0xFF41648D));
        return states;
    }

    private Button button(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(0xFFF4F8FF);
        b.setAllCaps(false);
        b.setMinHeight(dp(54));
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(16), dp(10), dp(16), dp(10));
        b.setBackgroundTintList(null);
        b.setBackground(buttonBackground());
        b.setElevation(dp(2));
        return b;
    }

    private void showSettingsDialog() {
        String tv = selected == null ? "Телевизор не подключён" : "Телевизор: " + selected.name;
        String version = "неизвестно";
        try {
            PackageInfo p = getPackageManager().getPackageInfo(getPackageName(), 0);
            version = p.versionName;
        } catch (Exception ignored) { }
        new AlertDialog.Builder(this)
                .setTitle("Настройки")
                .setMessage("Версия телефона: " + version + "\n" + tv
                        + "\n\nТелефон скачивает обновление напрямую с GitHub. Телевизор проверяет новые версии самостоятельно в фоне — приложение ТВ и соединение с телефоном для этого не нужны.")
                .setNegativeButton("Закрыть", null)
                .setPositiveButton("Обновить всё", (dialog, which) -> performUpdate())
                .show();
    }

    private void performUpdate() {
        status.setText("Проверяем обновления телефона и телевизора на GitHub…");
        io.execute(() -> {
            File phoneApk = null;
            File tvApk = null;
            try {
                JSONObject release = findLatestPhotoFrameRelease();
                String tag = release.optString("tag_name", "");
                if (!tag.startsWith("photoframe-v")) {
                    throw new IllegalStateException("В GitHub найден некорректный релиз PhotoFrame.");
                }
                String remoteVersion = tag.substring("photoframe-v".length());
                StringBuilder report = new StringBuilder();

                PackageInfo installedPhone;
                try {
                    installedPhone = getPackageManager().getPackageInfo(getPackageName(), 0);
                } catch (Exception e) {
                    throw new IllegalStateException("Не удалось определить установленную версию телефона.", e);
                }
                String installedPhoneVersion = installedPhone.versionName == null ? "0" : installedPhone.versionName;
                long installedPhoneCode = Build.VERSION.SDK_INT >= 28
                        ? installedPhone.getLongVersionCode() : installedPhone.versionCode;

                if (compareVersions(remoteVersion, installedPhoneVersion) > 0) {
                    String asset = releaseAsset(release, "photoframe-phone.apk");
                    phoneApk = new File(getCacheDir(), "photoframe-phone-update.apk");
                    downloadToFile(asset, phoneApk);

                    PackageInfo archive = getPackageManager().getPackageArchiveInfo(phoneApk.getAbsolutePath(), 0);
                    if (archive == null || !getPackageName().equals(archive.packageName)) {
                        throw new IllegalStateException("Скачанный файл не является APK Фотоальбома для телефона.");
                    }
                    String archiveVersion = archive.versionName == null ? "0" : archive.versionName;
                    long archiveCode = Build.VERSION.SDK_INT >= 28
                            ? archive.getLongVersionCode() : archive.versionCode;
                    if (compareVersions(archiveVersion, remoteVersion) != 0
                            || archiveCode <= installedPhoneCode) {
                        throw new IllegalStateException("Версия APK телефона не совпадает с опубликованным релизом.");
                    }
                    report.append("Телефон: подготовлено обновление ").append(archiveVersion)
                            .append(" (сейчас ").append(installedPhoneVersion).append(").\n");
                } else {
                    report.append("Телефон: последняя версия ").append(installedPhoneVersion).append(".\n");
                }

                TvDevice target = selected;
                String token = selectedToken;
                if (target == null || token == null || token.isEmpty()) {
                    report.append("Телевизор: не подключён. Выбери телевизор на главном экране, чтобы передать обновление.\n");
                } else {
                    try {
                        JSONObject tvInfo = requestJson(target.base() + "/api/info", null, null);
                        String installedTvVersion = tvInfo.optString("versionName", "0");
                        long installedTvCode = tvInfo.optLong("versionCode", 0L);

                        if (compareVersions(remoteVersion, installedTvVersion) > 0) {
                            String tvAsset = releaseAsset(release, "photoframe-tv.apk");
                            tvApk = new File(getCacheDir(), "photoframe-tv-update.apk");
                            downloadToFile(tvAsset, tvApk);

                            PackageInfo tvArchive = getPackageManager()
                                    .getPackageArchiveInfo(tvApk.getAbsolutePath(), 0);
                            if (tvArchive == null || !"ru.photoframe.tv".equals(tvArchive.packageName)) {
                                throw new IllegalStateException("GitHub вернул некорректный APK телевизора.");
                            }
                            String archiveTvVersion = tvArchive.versionName == null ? "0" : tvArchive.versionName;
                            long archiveTvCode = Build.VERSION.SDK_INT >= 28
                                    ? tvArchive.getLongVersionCode() : tvArchive.versionCode;
                            if (compareVersions(archiveTvVersion, remoteVersion) != 0
                                    || archiveTvCode <= installedTvCode) {
                                throw new IllegalStateException("APK ТВ не новее установленной версии или не совпадает с релизом.");
                            }

                            uploadTvUpdate(target, token, tvApk);
                            report.append("Телевизор: отправлено обновление ").append(archiveTvVersion)
                                    .append(" на ").append(target.name)
                                    .append(". Подтверди установку в окне на экране ТВ.\n");
                        } else {
                            report.append("Телевизор: последняя версия ").append(installedTvVersion).append(".\n");
                        }
                    } catch (Exception tvError) {
                        String reason = tvError.getMessage() == null
                                ? tvError.getClass().getSimpleName() : tvError.getMessage();
                        report.append("Телевизор: ошибка проверки/передачи — ").append(reason).append(".\n");
                    }
                }

                final File finalPhoneApk = phoneApk;
                final String finalReport = report.toString().trim();
                runOnUiThread(() -> {
                    status.setText(finalReport);
                    if (finalPhoneApk != null) {
                        installPhoneUpdate(finalPhoneApk);
                    } else {
                        Toast.makeText(this, finalReport, Toast.LENGTH_LONG).show();
                    }
                });
            } catch (Exception e) {
                if (phoneApk != null) phoneApk.delete();
                final String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                runOnUiThread(() -> {
                    status.setText("Не удалось обновить: " + message);
                    Toast.makeText(this, "Ошибка обновления: " + message, Toast.LENGTH_LONG).show();
                });
            } finally {
                if (tvApk != null) tvApk.delete();
            }
        });
    }

    private JSONObject findLatestPhotoFrameRelease() throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(RELEASES_API).openConnection();
        try {
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(20000);
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
            conn.setRequestProperty("User-Agent", "PhotoFrame-Android-Updater");
            int code = conn.getResponseCode();
            InputStream in = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
            String body = new String(readAll(in), StandardCharsets.UTF_8);
            if (code < 200 || code >= 300) throw new IllegalStateException("GitHub API HTTP " + code);
            JSONArray releases = new JSONArray(body);
            JSONObject best = null;
            String bestVersion = "0";
            for (int i = 0; i < releases.length(); i++) {
                JSONObject release = releases.getJSONObject(i);
                String tag = release.optString("tag_name", "");
                if (!tag.startsWith("photoframe-v") || release.optBoolean("draft", false)
                        || release.optBoolean("prerelease", false)) continue;
                String candidateVersion = tag.substring("photoframe-v".length());
                if (best == null || compareVersions(candidateVersion, bestVersion) > 0) {
                    best = release;
                    bestVersion = candidateVersion;
                }
            }
            if (best == null) throw new IllegalStateException("Не найден опубликованный релиз PhotoFrame.");
            return best;
        } finally {
            conn.disconnect();
        }
    }

    private String releaseAsset(JSONObject release, String name) throws Exception {
        JSONArray assets = release.optJSONArray("assets");
        if (assets != null) {
            for (int i = 0; i < assets.length(); i++) {
                JSONObject asset = assets.getJSONObject(i);
                if (name.equals(asset.optString("name"))) return asset.getString("browser_download_url");
            }
        }
        throw new IllegalStateException("В релизе отсутствует файл " + name);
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

    private void downloadToFile(String url, File destination) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        try {
            conn.setConnectTimeout(20000);
            conn.setReadTimeout(120000);
            conn.setRequestProperty("User-Agent", "PhotoFrame-Android-Updater");
            conn.setRequestProperty("Accept", "application/octet-stream");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) throw new IllegalStateException("Скачивание APK: HTTP " + code);
            File parent = destination.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) throw new IllegalStateException("Нет папки для обновления");
            try (InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(destination)) {
                byte[] buffer = new byte[64 * 1024];
                int n;
                while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
                out.getFD().sync();
            }
            if (destination.length() < 4096) throw new IllegalStateException("Скачанный APK слишком маленький");
        } finally {
            conn.disconnect();
        }
    }

    private void uploadTvUpdate(TvDevice target, String token, File apk) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(target.base() + "/api/update").openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(180000);
            conn.setRequestProperty("X-Frame-Token", token);
            conn.setRequestProperty("Content-Type", "application/vnd.android.package-archive");
            conn.setFixedLengthStreamingMode(apk.length());
            try (InputStream in = new java.io.FileInputStream(apk); OutputStream out = conn.getOutputStream()) {
                byte[] buffer = new byte[64 * 1024];
                int n;
                while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
            }
            int code = conn.getResponseCode();
            InputStream response = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
            String body = new String(readAll(response), StandardCharsets.UTF_8);
            if (code < 200 || code >= 300) throw new IllegalStateException("Передача обновления на ТВ: " + body);
        } finally {
            conn.disconnect();
        }
    }

    private void installPhoneUpdate(File apk) {
        pendingPhoneUpdate = apk;
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            waitingForInstallPermission = true;
            status.setText("Разреши установку приложений из этого источника и вернись сюда.");
            Intent settings = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName()));
            startActivity(settings);
            return;
        }
        try {
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", apk);
            Intent install = new Intent(Intent.ACTION_VIEW);
            install.setDataAndType(uri, "application/vnd.android.package-archive");
            install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(install);
            pendingPhoneUpdate = null;
            status.setText("Подтверди обновление Фотоальбома в системном окне Android.");
        } catch (Exception e) {
            status.setText("Не удалось открыть установщик телефона: " + e.getMessage());
        }
    }

    @Override protected void onResume() {
        super.onResume();
        if (waitingForInstallPermission) {
            waitingForInstallPermission = false;
            if (Build.VERSION.SDK_INT < 26 || getPackageManager().canRequestPackageInstalls()) {
                if (pendingPhoneUpdate != null) installPhoneUpdate(pendingPhoneUpdate);
            } else {
                status.setText("Разрешение не выдано. Обновление не установлено.");
            }
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void startDiscovery() {
        if (nsd == null || discovering) return;
        discovery = new NsdManager.DiscoveryListener() {
            @Override public void onDiscoveryStarted(String type) { discovering = true; }
            @Override public void onServiceFound(NsdServiceInfo service) {
                if (!SERVICE_TYPE.equals(service.getServiceType())) return;
                nsd.resolveService(service, new NsdManager.ResolveListener() {
                    @Override public void onResolveFailed(NsdServiceInfo info, int error) { }
                    @Override public void onServiceResolved(NsdServiceInfo info) {
                        if (info.getHost() == null || info.getPort() <= 0) return;
                        String host = info.getHost().getHostAddress();
                        if (host == null) return;
                        TvDevice device = new TvDevice(info.getServiceName(), host, info.getPort());
                        runOnUiThread(() -> addDevice(device));
                    }
                });
            }
            @Override public void onServiceLost(NsdServiceInfo service) {
                runOnUiThread(() -> status.setText("Поиск продолжается…"));
            }
            @Override public void onDiscoveryStopped(String type) { discovering = false; }
            @Override public void onStartDiscoveryFailed(String type, int error) {
                discovering = false;
                runOnUiThread(() -> status.setText("Не удалось запустить поиск. Проверь Wi‑Fi."));
                try { nsd.stopServiceDiscovery(this); } catch (Exception ignored) { }
            }
            @Override public void onStopDiscoveryFailed(String type, int error) {
                try { nsd.stopServiceDiscovery(this); } catch (Exception ignored) { }
            }
        };
        try {
            nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discovery);
            discovering = true;
        } catch (Exception e) {
            status.setText("Ошибка поиска: " + e.getMessage());
        }
    }

    private void addDevice(TvDevice device) {
        for (TvDevice d : devices) {
            if (d.host.equals(device.host) && d.port == device.port) return;
        }
        devices.add(device);
        status.setText("Найдено телевизоров: " + devices.size());
        if (deviceAdapter.getCount() == 1
                && ("Поиск телевизоров…".contentEquals(deviceAdapter.getItem(0))
                || "Телевизоры не найдены".contentEquals(deviceAdapter.getItem(0)))) {
            deviceAdapter.clear();
            deviceAdapter.add("Выбери телевизор");
        }
        deviceAdapter.add("📺 " + device.name + "  •  " + device.host);
        if (devices.size() == 1) deviceSelector.setSelection(0);
    }

    private void connect(TvDevice device) {
        if (selected == device && selectedToken != null) return;
        status.setText("Подключаемся к " + device.name + "…");
        io.execute(() -> {
            try {
                JSONObject info = requestJson(device.base() + "/api/info", null, null);
                String deviceId = info.optString("deviceId");
                if (deviceId.isEmpty()) throw new IllegalStateException("Телевизор не вернул идентификатор");
                String remoteName = info.optString("deviceName", "").trim();
                if (!remoteName.isEmpty()) device.name = remoteName;
                String token = getPreferences(MODE_PRIVATE).getString("token_" + deviceId, null);
                if (token != null && !token.isEmpty()) {
                    runOnUiThread(() -> setSelected(device, deviceId, token));
                } else {
                    requestPairApproval(device, deviceId);
                }
            } catch (Exception e) {
                runOnUiThread(() -> status.setText("Не удалось подключиться: " + e.getMessage()));
            }
        });
    }

    private void requestPairApproval(TvDevice device, String deviceId) {
        try {
            runOnUiThread(() -> status.setText("Подтверди запрос подключения на экране телевизора…"));
            String url = device.base() + "/api/pair/request?deviceId=" + enc(androidId())
                    + "&deviceName=" + enc(android.os.Build.MODEL);
            JSONObject request = requestJson(url, null, null);
            String requestId = request.optString("requestId", "");
            if (requestId.isEmpty()) throw new IllegalStateException("Телевизор не создал запрос подключения");

            long deadline = System.currentTimeMillis() + 120000L;
            while (System.currentTimeMillis() < deadline) {
                JSONObject result = requestJson(device.base() + "/api/pair/status?requestId=" + enc(requestId), null, null);
                String state = result.optString("status", "pending");
                if ("approved".equals(state)) {
                    String token = result.optString("token", "");
                    if (token.isEmpty()) throw new IllegalStateException("Телевизор не вернул ключ доступа");
                    getPreferences(MODE_PRIVATE).edit().putString("token_" + deviceId, token).apply();
                    runOnUiThread(() -> setSelected(device, deviceId, token));
                    return;
                }
                if ("rejected".equals(state)) {
                    throw new IllegalStateException("Подключение отклонено на телевизоре");
                }
                if ("expired".equals(state)) {
                    throw new IllegalStateException("Время подтверждения истекло. Попробуй подключиться ещё раз.");
                }
                Thread.sleep(1200L);
            }
            throw new IllegalStateException("Телевизор не подтвердил подключение за 2 минуты");
        } catch (Exception e) {
            runOnUiThread(() -> status.setText("Подключение не подтверждено: " + e.getMessage()));
        }
    }

    private String androidId() {
        String id = Settings.Secure.getString(getContentResolver(), Settings.Secure.ANDROID_ID);
        return id == null ? "android-phone" : id;
    }

    private void setSelected(TvDevice device, String deviceId, String token) {
        selected = device;
        selectedDeviceId = deviceId;
        selectedToken = token;
        selectedLabel.setText("Подключено: " + device.name);
        selectedLabel.setVisibility(View.VISIBLE);
        renameButton.setEnabled(true);
        sendButton.setEnabled(true);
        managePhotosButton.setEnabled(true);
        status.setText("Готов к передаче. Выбери файлы.");
    }

    private void showRenameTvDialog() {
        final TvDevice target = selected;
        final String token = selectedToken;
        if (target == null || token == null) {
            Toast.makeText(this, "Сначала выбери и подключи телевизор.", Toast.LENGTH_LONG).show();
            return;
        }

        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(target.name);
        input.setSelection(input.getText().length());
        input.setHint("Например: Гостиная");
        new AlertDialog.Builder(this)
                .setTitle("Переименовать телевизор")
                .setMessage("Новое имя будет отображаться в списке устройств.")
                .setView(input)
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Сохранить", (dialog, which) -> {
                    String name = input.getText().toString()
                            .replaceAll("[\\p{Cntrl}]", " ").trim();
                    if (name.isEmpty()) {
                        Toast.makeText(this, "Введи название телевизора", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (name.length() > 40) name = name.substring(0, 40).trim();
                    final String newName = name;
                    status.setText("Сохраняем имя телевизора…");
                    io.execute(() -> {
                        try {
                            JSONObject result = requestJson(target.base()
                                    + "/api/device/name?name=" + enc(newName), token, "POST");
                            String savedName = result.optString("deviceName", newName);
                            runOnUiThread(() -> {
                                target.name = savedName;
                                if (selected == target) {
                                    selectedLabel.setText("Подключено: " + savedName);
                                }
                                updateDeviceSelectorLabel(target);
                                status.setText("Имя телевизора изменено: " + savedName);
                                Toast.makeText(this, "Телевизор переименован", Toast.LENGTH_SHORT).show();
                            });
                        } catch (Exception e) {
                            runOnUiThread(() -> {
                                status.setText("Не удалось переименовать ТВ: " + e.getMessage());
                                Toast.makeText(this, "Не удалось изменить имя телевизора", Toast.LENGTH_LONG).show();
                            });
                        }
                    });
                })
                .show();
    }

    private void updateDeviceSelectorLabel(TvDevice device) {
        int index = devices.indexOf(device);
        int adapterIndex = index + 1;
        if (index >= 0 && adapterIndex < deviceAdapter.getCount()) {
            deviceAdapter.remove(deviceAdapter.getItem(adapterIndex));
            deviceAdapter.insert("📺 " + device.name + "  •  " + device.host, adapterIndex);
            deviceAdapter.notifyDataSetChanged();
        }
    }

    private void showPhotoManager() {
        showPhotoManager("photo");
    }

    private void showPhotoManager(String initialKind) {
        final TvDevice target = selected;
        final String token = selectedToken;
        if (target == null || token == null) {
            Toast.makeText(this, "Сначала подключись к телевизору.", Toast.LENGTH_LONG).show();
            return;
        }
        status.setText("Загружаем фото и видео с ТВ…");
        io.execute(() -> {
            try {
                JSONObject response = requestJson(target.base() + "/api/files", token, null);
                JSONArray items = response.optJSONArray("items");
                List<PhotoItem> photos = new ArrayList<>();
                List<PhotoItem> videos = new ArrayList<>();
                if (items != null) {
                    for (int i = 0; i < items.length(); i++) {
                        JSONObject item = items.optJSONObject(i);
                        if (item == null) continue;
                        String kind = item.optString("kind", "");
                        String name = item.optString("name", "");
                        if (name.isEmpty()) continue;
                        if ("photo".equals(kind)) photos.add(new PhotoItem(name, kind));
                        else if ("video".equals(kind)) videos.add(new PhotoItem(name, kind));
                    }
                }
                java.util.Comparator<PhotoItem> order =
                        (a, b) -> a.name.compareToIgnoreCase(b.name);
                photos.sort(order);
                videos.sort(order);
                runOnUiThread(() -> {
                    showMediaSelectionGrid(target, token, photos, videos, initialKind);
                    io.execute(() -> {
                        loadMediaThumbnails(target, token, photos);
                        loadMediaThumbnails(target, token, videos);
                    });
                });
            } catch (Exception e) {
                runOnUiThread(() -> status.setText("Не удалось получить фото и видео: " + e.getMessage()));
            }
        });
    }

    private void loadMediaThumbnails(TvDevice target, String token, List<PhotoItem> items) {
        for (PhotoItem item : items) {
            try {
                byte[] bytes = requestBytes(target.base() + "/api/thumbnail?kind="
                        + enc(item.kind) + "&name=" + enc(item.name), token);
                Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                if (bitmap != null) {
                    runOnUiThread(() -> {
                        item.thumbnail = bitmap;
                        if (photoDialog != null && photoDialog.isShowing()
                                && photoGridAdapter != null) photoGridAdapter.notifyDataSetChanged();
                    });
                }
            } catch (Exception e) {
                android.util.Log.w("PhotoFramePhone", "Thumbnail unavailable: " + item.name, e);
            }
        }
    }

    private void showMediaSelectionGrid(TvDevice target, String token,
                                        List<PhotoItem> photos, List<PhotoItem> videos,
                                        String initialKind) {
        if (photos.isEmpty() && videos.isEmpty()) {
            new AlertDialog.Builder(this)
                    .setTitle("Медиатека телевизора")
                    .setMessage("На выбранном телевизоре пока нет фотографий и видео.")
                    .setPositiveButton("ОК", null)
                    .show();
            status.setText("На телевизоре пока нет фото и видео.");
            return;
        }

        Dialog dialog = new Dialog(this);
        photoDialog = dialog;
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(18), dp(12), dp(18), dp(18));
        page.setBackgroundColor(0xFF0B1220);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setOrientation(LinearLayout.HORIZONTAL);

        TextView back = new TextView(this);
        back.setText("‹");
        back.setTextSize(34);
        back.setTextColor(0xFFE6EDF7);
        back.setGravity(Gravity.CENTER);
        header.addView(back, new LinearLayout.LayoutParams(dp(44), dp(52)));
        back.setOnClickListener(v -> dialog.dismiss());

        TextView heading = new TextView(this);
        heading.setText("Медиатека телевизора");
        heading.setTextSize(19);
        heading.setTypeface(null, 1);
        heading.setTextColor(0xFFF2F5FA);
        heading.setSingleLine(true);
        heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1f));

        selectAllAction = new TextView(this);
        selectAllAction.setText("Выбрать все");
        selectAllAction.setTextSize(15);
        selectAllAction.setTypeface(null, 1);
        selectAllAction.setTextColor(0xFF20C6A7);
        selectAllAction.setGravity(Gravity.CENTER);
        header.addView(selectAllAction, new LinearLayout.LayoutParams(-2, dp(52)));
        page.addView(header);

        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setGravity(Gravity.CENTER);
        tabs.setPadding(0, dp(4), 0, dp(4));

        photosTabButton = button("Фото (" + photos.size() + ")");
        videosTabButton = button("Видео (" + videos.size() + ")");
        photosTabButton.setMinHeight(dp(42));
        videosTabButton.setMinHeight(dp(42));
        tabs.addView(photosTabButton, new LinearLayout.LayoutParams(0, dp(44), 1f));
        tabs.addView(videosTabButton, new LinearLayout.LayoutParams(0, dp(44), 1f));
        page.addView(tabs);

        GridView grid = new GridView(this);
        grid.setNumColumns(3);
        grid.setHorizontalSpacing(dp(10));
        grid.setVerticalSpacing(dp(12));
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setPadding(dp(2), dp(12), dp(2), dp(12));
        grid.setSelector(new ColorDrawable(Color.TRANSPARENT));
        grid.setClipToPadding(false);

        TextView emptyView = new TextView(this);
        emptyView.setTextColor(0xFF9AA9BE);
        emptyView.setTextSize(15);
        emptyView.setGravity(Gravity.CENTER);
        grid.setEmptyView(emptyView);
        FrameLayout gridFrame = new FrameLayout(this);
        gridFrame.addView(grid, new FrameLayout.LayoutParams(-1, -1));
        gridFrame.addView(emptyView, new FrameLayout.LayoutParams(-1, -1));
        page.addView(gridFrame, new LinearLayout.LayoutParams(-1, 0, 1f));

        deleteSelectedButton = button("Отметьте файлы, которые убрать");
        deleteSelectedButton.setEnabled(false);
        page.addView(deleteSelectedButton, new LinearLayout.LayoutParams(-1, dp(54)));

        final List<PhotoItem>[] visibleItems = new List[]{photos};
        currentMediaKind = "video".equals(initialKind) ? "video" : "photo";
        photoGridAdapter = new PhotoGridAdapter(visibleItems[0]);
        grid.setAdapter(photoGridAdapter);

        Runnable refreshTabs = () -> {
            boolean showingPhotos = "photo".equals(currentMediaKind);
            photosTabButton.setBackground(mediaTabBackground(showingPhotos));
            videosTabButton.setBackground(mediaTabBackground(!showingPhotos));
            photosTabButton.setTextColor(showingPhotos ? Color.WHITE : 0xFFB7C4D5);
            videosTabButton.setTextColor(showingPhotos ? 0xFFB7C4D5 : Color.WHITE);
            emptyView.setText(showingPhotos ? "Фотографий пока нет." : "Видеозаписей пока нет.");
            updatePhotoSelectionControls(visibleItems[0]);
        };

        photosTabButton.setOnClickListener(v -> {
            currentMediaKind = "photo";
            visibleItems[0] = photos;
            photoGridAdapter.setItems(photos);
            refreshTabs.run();
        });
        videosTabButton.setOnClickListener(v -> {
            currentMediaKind = "video";
            visibleItems[0] = videos;
            photoGridAdapter.setItems(videos);
            refreshTabs.run();
        });

        selectAllAction.setOnClickListener(v -> {
            boolean selectAll = false;
            for (PhotoItem item : visibleItems[0]) {
                if (!item.selected) { selectAll = true; break; }
            }
            for (PhotoItem item : visibleItems[0]) item.selected = selectAll;
            photoGridAdapter.notifyDataSetChanged();
            updatePhotoSelectionControls(visibleItems[0]);
        });

        deleteSelectedButton.setOnClickListener(v -> {
            List<String> selectedNames = new ArrayList<>();
            for (PhotoItem item : visibleItems[0]) if (item.selected) selectedNames.add(item.name);
            if (selectedNames.isEmpty()) return;
            String kind = currentMediaKind;
            boolean allSelected = selectedNames.size() == visibleItems[0].size();
            String type = "video".equals(kind) ? "видеозаписей" : "фотографий";
            new AlertDialog.Builder(this)
                    .setTitle(allSelected
                            ? ("video".equals(kind) ? "Удалить все видео?" : "Удалить все фотографии?")
                            : ("video".equals(kind) ? "Удалить выбранные видео?" : "Удалить выбранные фото?"))
                    .setMessage("Будет удалено " + type + ": " + selectedNames.size()
                            + ". Файлы другого типа и музыка останутся.")
                    .setNegativeButton("Отмена", null)
                    .setPositiveButton("Удалить", (d, which) -> {
                        dialog.dismiss();
                        deleteRemoteMedia(target, token, selectedNames, allSelected, kind);
                    }).show();
        });

        dialog.setContentView(page);
        dialog.setOnDismissListener(d -> {
            if (photoDialog == dialog) photoDialog = null;
            photoGridAdapter = null;
            deleteSelectedButton = null;
            selectAllAction = null;
            photosTabButton = null;
            videosTabButton = null;
        });
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            dialog.getWindow().setLayout(
                    android.view.WindowManager.LayoutParams.MATCH_PARENT,
                    android.view.WindowManager.LayoutParams.MATCH_PARENT);
        }
        refreshTabs.run();
        if ("video".equals(initialKind)) {
            currentMediaKind = "video";
            visibleItems[0] = videos;
            photoGridAdapter.setItems(videos);
            refreshTabs.run();
        }
        status.setText("На телевизоре фото: " + photos.size() + ", видео: " + videos.size());
    }

    private GradientDrawable mediaTabBackground(boolean selected) {
        GradientDrawable shape = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                selected ? new int[]{0xFF168D88, 0xFF11656C} : new int[]{0xFF26364B, 0xFF1A293D});
        shape.setCornerRadius(dp(18));
        shape.setStroke(dp(1), selected ? 0xFF4ADAC0 : 0xFF3B4D65);
        return shape;
    }

    private void updatePhotoSelectionControls(List<PhotoItem> items) {
        if (deleteSelectedButton == null || selectAllAction == null) return;
        int selectedCount = 0;
        for (PhotoItem item : items) if (item.selected) selectedCount++;
        deleteSelectedButton.setEnabled(selectedCount > 0);
        String type = "video".equals(currentMediaKind) ? "видео" : "фото";
        deleteSelectedButton.setText(selectedCount == 0
                ? ("Отметьте " + type + ", которые убрать")
                : ("Удалить выбранные (" + selectedCount + ")"));
        selectAllAction.setText(!items.isEmpty() && selectedCount == items.size()
                ? "Снять выбор" : "Выбрать все");
    }

    private final class PhotoGridAdapter extends BaseAdapter {
        private List<PhotoItem> items;
        PhotoGridAdapter(List<PhotoItem> items) { this.items = items; }
        void setItems(List<PhotoItem> next) {
            items = next;
            notifyDataSetChanged();
        }
        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int position) { return items.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View convertView, ViewGroup parent) {
            PhotoItem item = items.get(position);
            FrameLayout cell = new FrameLayout(MainActivity.this);
            cell.setLayoutParams(new android.widget.AbsListView.LayoutParams(-1, dp(112)));
            cell.setBackgroundColor(0xFF1D2A3D);
            cell.setClipToOutline(true);
            GradientDrawable rounded = new GradientDrawable();
            rounded.setColor(0xFF1D2A3D);
            rounded.setCornerRadius(dp(13));
            cell.setBackground(rounded);

            ImageView image = new ImageView(MainActivity.this);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setContentDescription(item.name);
            if (item.thumbnail != null) image.setImageBitmap(item.thumbnail);
            cell.addView(image, new FrameLayout.LayoutParams(-1, -1));

            if ("video".equals(item.kind)) {
                TextView play = new TextView(MainActivity.this);
                play.setText("▶");
                play.setTextSize(21);
                play.setTextColor(Color.WHITE);
                play.setGravity(Gravity.CENTER);
                GradientDrawable playBg = new GradientDrawable();
                playBg.setShape(GradientDrawable.OVAL);
                playBg.setColor(0x99091420);
                play.setBackground(playBg);
                FrameLayout.LayoutParams playParams = new FrameLayout.LayoutParams(dp(42), dp(42), Gravity.CENTER);
                cell.addView(play, playParams);
            }

            TextView mark = new TextView(MainActivity.this);
            mark.setGravity(Gravity.CENTER);
            mark.setText(item.selected ? "✓" : "");
            mark.setTextSize(16);
            mark.setTypeface(null, 1);
            mark.setTextColor(Color.WHITE);
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(item.selected ? 0xFF18B99D : 0x66091420);
            circle.setStroke(dp(2), Color.WHITE);
            mark.setBackground(circle);
            FrameLayout.LayoutParams badgeParams = new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.TOP | Gravity.RIGHT);
            badgeParams.setMargins(0, dp(8), dp(8), 0);
            cell.addView(mark, badgeParams);

            cell.setOnClickListener(v -> {
                item.selected = !item.selected;
                notifyDataSetChanged();
                updatePhotoSelectionControls(items);
            });
            return cell;
        }
    }

    private void deleteRemoteMedia(TvDevice target, String token, List<String> names,
                                   boolean all, String kind) {
        if (!"photo".equals(kind) && !"video".equals(kind)) return;
        if (photoDialog != null && photoDialog.isShowing()) photoDialog.dismiss();
        String type = "video".equals(kind) ? "видео" : "фото";
        status.setText(all ? "Удаляем все " + type + " на ТВ…" : "Удаляем выбранные " + type + "…");
        io.execute(() -> {
            int deleted = 0;
            List<String> errors = new ArrayList<>();
            try {
                if (all) {
                    JSONObject result = requestJson(target.base() + "/api/files?kind=" + enc(kind), token, "DELETE");
                    deleted = result.optInt("deleted", 0);
                    if (deleted == 0 && !names.isEmpty()) {
                        errors.add("Телевизор не подтвердил удаление выбранных файлов.");
                    }
                } else {
                    for (String name : names) {
                        try {
                            JSONObject result = requestJson(target.base() + "/api/files?kind="
                                    + enc(kind) + "&name=" + enc(name), token, "DELETE");
                            int count = result.optInt("deleted", 0);
                            deleted += count;
                            if (count == 0) errors.add(name + ": телевизор не удалил файл");
                        } catch (Exception e) {
                            errors.add(name + ": " + e.getMessage());
                        }
                    }
                }
                final int deletedCount = deleted;
                final String errorText = errors.isEmpty() ? "" : "\nНе удалось удалить: " + String.join("; ", errors);
                runOnUiThread(() -> {
                    status.setText("Удалено " + type + " на ТВ: " + deletedCount + errorText);
                    String toast = deletedCount > 0
                            ? "Удалено " + type + ": " + deletedCount
                            : "ТВ не удалил выбранные " + type;
                    Toast.makeText(this, toast, Toast.LENGTH_LONG).show();
                    if (deletedCount > 0 && selected == target) showPhotoManager(kind);
                });
            } catch (Exception e) {
                runOnUiThread(() -> status.setText("Ошибка удаления " + type + ": " + e.getMessage()));
            }
        });
    }

    private void pickFiles() {
        if (selected == null || selectedToken == null) return;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*", "audio/*", "application/vnd.apple.mpegurl", "audio/x-mpegurl"});
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(intent, PICK_FILES);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != PICK_FILES || resultCode != RESULT_OK || data == null || selected == null) return;
        List<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null) {
            for (int i = 0; i < data.getClipData().getItemCount(); i++) uris.add(data.getClipData().getItemAt(i).getUri());
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        if (uris.isEmpty()) return;
        TvDevice target = selected;
        String token = selectedToken;
        status.setText("Подготовка " + uris.size() + " файлов…");
        io.execute(() -> uploadAll(target, token, uris));
    }

    private void uploadAll(TvDevice target, String token, List<Uri> uris) {
        List<UploadTask> tasks = new ArrayList<>();
        List<String> errors = new ArrayList<>();

        // First prepare sizes. Content providers that cannot report a length are copied to cache,
        // so the total percentage remains accurate even for videos selected from cloud providers.
        for (int i = 0; i < uris.size(); i++) {
            Uri uri = uris.get(i);
            String name = displayNameSafe(uri);
            showUploadPreparing(i + 1, uris.size(), name);
            try {
                String mime = getContentResolver().getType(uri);
                if (mime == null) mime = "application/octet-stream";
                String kind = kindFor(mime, name);
                if (kind == null) {
                    errors.add(name + ": неподдерживаемый тип");
                    continue;
                }
                tasks.add(prepareUpload(uri, name, mime, kind));
            } catch (Exception e) {
                errors.add(name + ": " + e.getMessage());
            }
        }

        if (tasks.isEmpty()) {
            String detail = errors.isEmpty() ? "Нет файлов для отправки." : String.join("; ", errors);
            runOnUiThread(() -> {
                uploadProgressPanel.setVisibility(View.VISIBLE);
                uploadProgressBar.setIndeterminate(false);
                uploadProgressBar.setProgress(0);
                uploadProgressText.setText(detail);
                Toast.makeText(this, detail, Toast.LENGTH_LONG).show();
            });
            return;
        }

        long totalBytes = 0L;
        for (UploadTask task : tasks) totalBytes += task.size;
        final long queueBytes = Math.max(1L, totalBytes);
        runOnUiThread(() -> {
            uploadProgressPanel.setVisibility(View.VISIBLE);
            uploadProgressBar.setIndeterminate(false);
            uploadProgressBar.setProgress(0);
            uploadProgressText.setText("Передача 0 из " + tasks.size() + " · 0%");
        });

        long completedBytes = 0L;
        int uploadedCount = 0;
        for (int i = 0; i < tasks.size(); i++) {
            UploadTask task = tasks.get(i);
            final long completedBefore = completedBytes;
            try {
                uploadOne(target, token, task, completedBefore, queueBytes, i + 1, tasks.size());
                uploadedCount++;
            } catch (Exception e) {
                errors.add(task.name + ": " + e.getMessage());
            } finally {
                completedBytes += task.size;
                task.cleanup();
                updateUploadProgress(completedBytes, queueBytes, i + 1, tasks.size(), task.name);
            }
        }

        final int sentFiles = uploadedCount;
        final int totalFiles = uris.size();
        final int errorsCount = errors.size();
        final String report = "Завершено: передано " + sentFiles + " из " + totalFiles
                + " · 100%" + (errorsCount == 0 ? "" : " · ошибок: " + errorsCount)
                + (errors.isEmpty() ? "" : "\n" + String.join("; ", errors));
        runOnUiThread(() -> {
            uploadProgressPanel.setVisibility(View.VISIBLE);
            uploadProgressBar.setIndeterminate(false);
            uploadProgressBar.setProgress(100);
            uploadProgressText.setText(report);
            Toast.makeText(this,
                    "Передано файлов: " + sentFiles + " из " + totalFiles
                            + (errorsCount == 0 ? "" : ". Ошибок: " + errorsCount),
                    Toast.LENGTH_LONG).show();
        });
    }

    private UploadTask prepareUpload(Uri uri, String name, String mime, String kind) throws Exception {
        long size = -1L;
        android.content.res.AssetFileDescriptor afd = null;
        try {
            afd = getContentResolver().openAssetFileDescriptor(uri, "r");
            if (afd != null) size = afd.getLength();
        } catch (Exception ignored) {
            // Fall back to a cache copy for providers without a seekable descriptor.
        } finally {
            if (afd != null) try { afd.close(); } catch (Exception ignored) { }
        }

        File temp = null;
        if (size <= 0L) {
            temp = new File(getCacheDir(), "send_" + System.nanoTime());
            try (InputStream in = getContentResolver().openInputStream(uri);
                 OutputStream out = new FileOutputStream(temp)) {
                if (in == null) throw new IllegalStateException("Не удалось открыть файл");
                byte[] buffer = new byte[64 * 1024];
                int n;
                while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
                out.flush();
            } catch (Exception e) {
                if (temp.exists()) temp.delete();
                throw e;
            }
            size = temp.length();
        }
        if (size <= 0L) {
            if (temp != null) temp.delete();
            throw new IllegalStateException("Файл пустой или его размер неизвестен");
        }
        return new UploadTask(uri, name, mime, kind, size, temp);
    }

    private void showUploadPreparing(int index, int total, String name) {
        runOnUiThread(() -> {
            uploadProgressPanel.setVisibility(View.VISIBLE);
            uploadProgressBar.setIndeterminate(true);
            uploadProgressText.setText("Подготовка " + index + " из " + total + "\n" + name);
        });
    }

    private void updateUploadProgress(long sentBytes, long totalBytes,
                                      int fileIndex, int fileCount, String name) {
        int percent = (int) Math.min(100L, Math.max(0L,
                Math.round(sentBytes * 100.0d / Math.max(1L, totalBytes))));
        runOnUiThread(() -> {
            uploadProgressPanel.setVisibility(View.VISIBLE);
            uploadProgressBar.setIndeterminate(false);
            uploadProgressBar.setProgress(percent);
            uploadProgressText.setText("Передача " + fileIndex + " из " + fileCount
                    + " · " + percent + "%\n" + name);
        });
    }

    private String displayNameSafe(Uri uri) {
        try { return displayName(uri); } catch (Exception e) { return uri.toString(); }
    }

    private String displayName(Uri uri) throws Exception {
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (i >= 0) return c.getString(i);
            }
        }
        String last = uri.getLastPathSegment();
        return last == null ? "file_" + System.currentTimeMillis() : last;
    }

    private String kindFor(String mime, String name) {
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        // Playlist extension takes precedence because Android providers often label M3U as audio/*.
        if (lower.endsWith(".m3u") || lower.endsWith(".m3u8")) return "playlist";
        if (mime.startsWith("image/")) return "photo";
        if (mime.startsWith("video/")) return "video";
        if (mime.startsWith("audio/")) return "music";
        return null;
    }

    private void uploadOne(TvDevice target, String token, UploadTask task,
                           long completedBytes, long totalBytes,
                           int fileIndex, int fileCount) throws Exception {
        HttpURLConnection conn = null;
        long sent = 0L;
        long lastReported = 0L;
        try {
            URL url = new URL(target.base() + "/api/upload");
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(180000);
            conn.setRequestProperty("X-Frame-Token", token);
            conn.setRequestProperty("X-File-Name", enc(task.name));
            conn.setRequestProperty("X-File-Kind", task.kind);
            conn.setRequestProperty("Content-Type", task.mime);
            conn.setFixedLengthStreamingMode(task.size);

            InputStream source = task.stagedFile != null
                    ? new java.io.FileInputStream(task.stagedFile)
                    : getContentResolver().openInputStream(task.uri);
            if (source == null) throw new IllegalStateException("Не удалось открыть файл");
            try (InputStream in = source; OutputStream out = conn.getOutputStream()) {
                byte[] buffer = new byte[64 * 1024];
                int n;
                while ((n = in.read(buffer)) != -1) {
                    out.write(buffer, 0, n);
                    sent += n;
                    if (sent - lastReported >= 128 * 1024L || sent >= task.size) {
                        lastReported = sent;
                        updateUploadProgress(completedBytes + sent, totalBytes,
                                fileIndex, fileCount, task.name);
                    }
                }
                out.flush();
            }
            if (sent != task.size) {
                throw new IllegalStateException("Размер переданного файла изменился: "
                        + sent + " из " + task.size + " байт");
            }
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) throw new IllegalStateException("ТВ ответил HTTP " + code);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private byte[] requestBytes(String url, String token) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        try {
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(20000);
            if (token != null) conn.setRequestProperty("X-Frame-Token", token);
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) throw new IllegalStateException("HTTP " + code);
            return readAll(conn.getInputStream());
        } finally {
            conn.disconnect();
        }
    }

    private JSONObject requestJson(String url, String token, String method) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        try {
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            if (method != null) conn.setRequestMethod(method);
            if (token != null) conn.setRequestProperty("X-Frame-Token", token);
            int code = conn.getResponseCode();
            InputStream in = code >= 200 && code < 400 ? conn.getInputStream() : conn.getErrorStream();
            byte[] data = in == null ? new byte[0] : readAll(in);
            JSONObject json = new JSONObject(new String(data, StandardCharsets.UTF_8));
            if (code < 200 || code >= 300) throw new IllegalStateException(json.optString("error", "HTTP " + code));
            return json;
        } finally { conn.disconnect(); }
    }

    private byte[] readAll(InputStream in) throws Exception {
        try (InputStream input = in; java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            byte[] b = new byte[8192];
            int n;
            while ((n = input.read(b)) != -1) out.write(b, 0, n);
            return out.toByteArray();
        }
    }

    private String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    @Override protected void onDestroy() {
        if (discovering && nsd != null && discovery != null) {
            try { nsd.stopServiceDiscovery(discovery); } catch (Exception ignored) { }
        }
        io.shutdownNow();
        super.onDestroy();
    }
}
