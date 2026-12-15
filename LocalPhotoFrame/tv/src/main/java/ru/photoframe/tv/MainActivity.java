package ru.photoframe.tv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.graphics.Color;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.provider.Settings;

import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.PlayerView;
import androidx.core.content.FileProvider;
import androidx.lifecycle.Observer;
import androidx.work.WorkInfo;
import androidx.work.WorkManager;

import java.io.File;
import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

public class MainActivity extends Activity {
    private static final String SERVICE_TYPE = "_photoframe._tcp.";
    private static final String AUDIO_PREFS = "photoframe_last_audio";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<File> slideshow = new ArrayList<>();
    private int slideshowIndex = 0;
    private boolean slideshowRunning = false;
    private ImageView image;
    private LinearLayout controlPanel;
    private Button musicMenuButton;
    private Button settingsMenuButton;
    private boolean menuOpen = false;
    private int openSubmenuDialogs = 0;
    private int slideshowIntervalSeconds = 3;
    private int currentStationIndex = 0;
    private List<Station> stationCatalog = new ArrayList<>();
    private PlayerView videoView;
    private ExoPlayer videoPlayer;
    private ExoPlayer musicPlayer;
    private LocalHttpServer server;
    private NsdManager nsd;
    private WifiManager.MulticastLock multicastLock;
    private NsdManager.RegistrationListener registration;
    private String deviceId;
    private String pin;
    private boolean radioPlaying = false;
    private AudioSource audioSource = AudioSource.NONE;
    private final List<File> currentMusicQueue = new ArrayList<>();
    private int currentMusicTrackIndex = -1;
    private File pendingUpdateFile;
    private boolean waitingForInstallPermission = false;

    private enum AudioSource {
        NONE,
        RADIO,
        LOCAL_QUEUE
    }

    private static final class Station {
        final String name;
        final String url;
        Station(String name, String url) { this.name = name; this.url = url; }
    }

    private final List<Station> stations = Arrays.asList(
            new Station("Radio Monte Carlo — основной эфир, 128 кбит/с", "https://montecarlo.hostingradio.ru/montecarlo128.mp3"),
            new Station("Monte Carlo — Bossa Nova", "https://montecarlo.hostingradio.ru/mcbossa96.aacp"),
            new Station("Monte Carlo — Gold Collection", "https://mc-mcgold.hostingradio.ru/mcgold96.aacp")
    );

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        deviceId = getPreferences(MODE_PRIVATE).getString("device_id", null);
        if (deviceId == null) {
            deviceId = UUID.randomUUID().toString();
            getPreferences(MODE_PRIVATE).edit().putString("device_id", deviceId).apply();
        }
        int savedInterval = getPreferences(MODE_PRIVATE).getInt("slideshow_interval", 3);
        slideshowIntervalSeconds = (savedInterval == 3 || savedInterval == 5
                || savedInterval == 10 || savedInterval == 15) ? savedInterval : 3;
        getPreferences(MODE_PRIVATE).edit()
                .putInt("slideshow_interval", slideshowIntervalSeconds).apply();
        currentStationIndex = getPreferences(MODE_PRIVATE).getInt("station_index", 0);
        pin = getPreferences(MODE_PRIVATE).getString("pair_pin", null);
        if (pin == null) {
            pin = String.format(java.util.Locale.US, "%06d", new java.security.SecureRandom().nextInt(1000000));
            getPreferences(MODE_PRIVATE).edit().putString("pair_pin", pin).apply();
        }
        buildUi();
        startPlayers();
        restoreLastAudio();
        startReceiver();
        PhotoFrameAutoUpdateScheduler.schedule(getApplicationContext());
        android.content.SharedPreferences updatePrefs = getSharedPreferences("photoframe_updates", MODE_PRIVATE);
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED
                && !updatePrefs.getBoolean("notification_permission_asked", false)) {
            updatePrefs.edit().putBoolean("notification_permission_asked", true).apply();
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 5104);
        }
    }

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        image = new ImageView(this);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setBackgroundColor(Color.BLACK);
        root.addView(image, new FrameLayout.LayoutParams(-1, -1));

        videoView = new PlayerView(this);
        videoView.setUseController(false);
        videoView.setVisibility(View.GONE);
        root.addView(videoView, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout panel = new LinearLayout(this);
        controlPanel = panel;
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(12), dp(8), dp(12), dp(8));
        GradientDrawable panelGradient = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xE6101B2C, 0xE61B3555, 0xE6101B2C});
        panelGradient.setCornerRadius(dp(18));
        panel.setBackground(panelGradient);
        FrameLayout.LayoutParams panelParams = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        // Keep controls inside the TV overscan-safe area; many panels crop the first/last pixels.
        panelParams.setMargins(dp(36), dp(12), dp(36), 0);
        panel.setClipChildren(false);
        panel.setClipToPadding(false);
        root.addView(panel, panelParams);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        panel.addView(row);

        Button start = button("▶ Слайд");
        start.setOnClickListener(v -> startSlideshow());
        row.addView(start, compactMenuButtonLayout());

        Button stop = button("■ Стоп");
        stop.setOnClickListener(v -> stopAllPlayback());
        row.addView(stop, compactMenuButtonLayout());

        Button music = button("♫ Моя музыка");
        musicMenuButton = music;
        music.setOnClickListener(v -> showLocalMusic());
        row.addView(music, compactMenuButtonLayout());

        Button gallery = button("▦ Галерея");
        gallery.setOnClickListener(v -> showGallery());
        row.addView(gallery, compactMenuButtonLayout());

        Button settings = button("⚙");
        settingsMenuButton = settings;
        settings.setOnClickListener(v -> showSettings());
        settings.setOnLongClickListener(v -> {
            showRenameTvDialog();
            return true;
        });
        row.addView(settings, compactMenuButtonLayout());

        setContentView(root);
        start.requestFocus();
    }

    private LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0, -2, 1f);
    }

    private LinearLayout.LayoutParams submenuButtonLayout() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(46));
        params.setMargins(dp(6), dp(4), dp(6), dp(4));
        return params;
    }

    private LinearLayout.LayoutParams submenuHalfButtonLayout() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(46), 1f);
        params.setMargins(dp(6), dp(4), dp(6), dp(4));
        return params;
    }

    private void trackSubmenuDialog(AlertDialog dialog, Runnable onShow, Runnable onDismiss) {
        final boolean[] counted = {false};
        dialog.setOnShowListener(ignored -> {
            if (!counted[0]) {
                openSubmenuDialogs++;
                counted[0] = true;
            }
            if (onShow != null) onShow.run();
        });
        dialog.setOnDismissListener(ignored -> {
            if (counted[0]) {
                openSubmenuDialogs = Math.max(0, openSubmenuDialogs - 1);
                counted[0] = false;
            }
            if (onDismiss != null) onDismiss.run();
        });
    }

    private LinearLayout.LayoutParams compactMenuButtonLayout() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(42), 1f);
        params.setMargins(dp(3), 0, dp(3), 0);
        return params;
    }

    private GradientDrawable buttonShape(int top, int bottom, int border) {
        GradientDrawable shape = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, bottom});
        shape.setCornerRadius(dp(18));
        shape.setStroke(dp(2), border);
        return shape;
    }

    private StateListDrawable buttonBackground() {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled},
                buttonShape(0xFF26344A, 0xFF1E293B, 0xFF34435B));
        states.addState(new int[]{android.R.attr.state_pressed},
                buttonShape(0xFF2BC5AD, 0xFF147F8D, 0xFF80F0D8));
        states.addState(new int[]{android.R.attr.state_focused},
                buttonShape(0xFF70B7F1, 0xFF347EC3, 0xFFFFD36E));
        states.addState(new int[]{},
                buttonShape(0xFF6D96C7, 0xFF426A9A, 0xFF86B5E5));
        return states;
    }

    private Button button(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setAllCaps(false);
        b.setTextSize(13);
        b.setPadding(dp(8), 0, dp(8), 0);
        b.setFocusable(true);
        b.setFocusableInTouchMode(true);
        b.setBackgroundTintList(null);
        b.setBackground(buttonBackground());
        b.setOnFocusChangeListener((v, focused) -> {
            b.setTextColor(focused ? Color.BLACK : Color.WHITE);
            // Keep the focus outline inside the dialog bounds on TVs with narrow overscan.
            b.setScaleX(1f);
            b.setScaleY(1f);
            b.setElevation(focused ? dp(3) : 0);
        });
        return b;
    }

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    private void showGallery() {
        // Avoid keeping a slideshow player attached to a file while the user manages the library.
        stopSlideshow();
        new TvGalleryDialog(this, videoPlayer, videoView, controlPanel).show();
    }

    private void startPlayers() {
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build();
        musicPlayer = new ExoPlayer.Builder(this).build();
        musicPlayer.setAudioAttributes(attrs, true);
        musicPlayer.setRepeatMode(Player.REPEAT_MODE_ONE);
        musicPlayer.addListener(new Player.Listener() {
            @Override public void onMediaItemTransition(MediaItem mediaItem, int reason) {
                if (audioSource == AudioSource.LOCAL_QUEUE && musicPlayer != null) {
                    currentMusicTrackIndex = musicPlayer.getCurrentMediaItemIndex();
                    saveCurrentLocalTrack();
                }
            }

            @Override public void onPlayerError(androidx.media3.common.PlaybackException error) {
                android.util.Log.e("PhotoFrameAudio",
                        "Ошибка воспроизведения фонового аудио: " + error.getErrorCodeName(), error);
            }
        });

        videoPlayer = new ExoPlayer.Builder(this).build();
        videoPlayer.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), false);
        videoPlayer.setVolume(0f); // Video sound is muted so the selected background music continues.
        videoPlayer.addListener(new Player.Listener() {
            @Override public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_ENDED && slideshowRunning) nextSlide();
            }
            @Override public void onPlayerError(androidx.media3.common.PlaybackException error) {
                if (slideshowRunning) nextSlide();
            }
        });
        videoView.setPlayer(videoPlayer);
    }

    private String getTvDisplayName() {
        String saved = getSharedPreferences("photoframe_device", MODE_PRIVATE)
                .getString("device_name", "").trim();
        if (!saved.isEmpty()) return saved;
        String model = Build.MODEL == null ? "Android TV" : Build.MODEL.trim();
        return model.isEmpty() ? "Android TV" : model;
    }

    private void showRenameTvDialog() {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(getTvDisplayName());
        input.setSelection(input.getText().length());
        input.setHint("Например: Гостиная");
        new AlertDialog.Builder(this)
                .setTitle("Имя телевизора")
                .setMessage("Это имя будет отображаться в приложении на телефоне.")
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
                    getSharedPreferences("photoframe_device", MODE_PRIVATE).edit()
                            .putString("device_name", name).apply();
                    registerTvService();
                    Toast.makeText(this, "Имя телевизора сохранено: " + name,
                            Toast.LENGTH_LONG).show();
                })
                .show();
    }

    private void registerTvService() {
        if (nsd == null) return;
        try {
            if (registration != null) {
                try { nsd.unregisterService(registration); } catch (Exception ignored) { }
                registration = null;
            }
            NsdServiceInfo service = new NsdServiceInfo();
            service.setServiceName("PhotoFrame-" + getTvDisplayName());
            service.setServiceType(SERVICE_TYPE);
            service.setPort(LocalHttpServer.PORT);
            registration = new NsdManager.RegistrationListener() {
                @Override public void onRegistrationFailed(NsdServiceInfo s, int error) {
                    runOnUiThread(() -> android.util.Log.i("PhotoFrameTV",
                            String.valueOf("Ошибка объявления имени ТВ в сети: " + error)));
                }
                @Override public void onServiceRegistered(NsdServiceInfo s) {
                    runOnUiThread(() -> android.util.Log.i("PhotoFrameTV",
                            String.valueOf("Телевизор доступен в сети как: " + getTvDisplayName())));
                }
                @Override public void onServiceUnregistered(NsdServiceInfo s) { }
                @Override public void onUnregistrationFailed(NsdServiceInfo s, int error) { }
            };
            nsd.registerService(service, NsdManager.PROTOCOL_DNS_SD, registration);
        } catch (Exception e) {
            android.util.Log.i("PhotoFrameTV",
                    String.valueOf("Не удалось зарегистрировать имя ТВ: " + e.getMessage()));
        }
    }

    private void startReceiver() {
        try {
            server = new LocalHttpServer(this, deviceId, pin,
                    () -> runOnUiThread(() -> android.util.Log.i("PhotoFrameTV", "Телефон успешно подключён.")),
                    this::onPhonePairRequest,
                    this::onRemoteUpdateReceived,
                    this::registerTvService);
            server.start();
            nsd = (NsdManager) getSystemService(NSD_SERVICE);
            WifiManager wifi = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
            if (wifi != null) {
                multicastLock = wifi.createMulticastLock("PhotoFrame-mDNS");
                multicastLock.setReferenceCounted(false);
                multicastLock.acquire();
            }
            registerTvService();
        } catch (Exception e) {
            android.util.Log.i("PhotoFrameTV", String.valueOf("Не удалось запустить Wi‑Fi-приёмник: " + e.getMessage()));
        }
    }

    private void onPhonePairRequest(String requestId, String phoneId, String phoneName) {
        if (isFinishing()) {
            server.resolvePairRequest(requestId, false);
            return;
        }
        String displayName = phoneName == null || phoneName.trim().isEmpty() ? "Новый телефон" : phoneName.trim();
        new AlertDialog.Builder(this)
                .setTitle("Подключение нового телефона")
                .setMessage(displayName + " хочет подключиться к Фотоальбому ТВ.\n\nРазрешить этому телефону отправлять и удалять фотографии?")
                .setNegativeButton("Отклонить", (dialog, which) -> server.resolvePairRequest(requestId, false))
                .setPositiveButton("Разрешить", (dialog, which) -> {
                    if (server.resolvePairRequest(requestId, true)) {
                        android.util.Log.i("PhotoFrameTV", String.valueOf("Телефон подключён: " + displayName));
                    } else {
                        android.util.Log.i("PhotoFrameTV", String.valueOf("Запрос подключения уже истёк. Попробуй ещё раз."));
                    }
                })
                .setOnCancelListener(dialog -> server.resolvePairRequest(requestId, false))
                .show();
    }

    private void onRemoteUpdateReceived(File apk) {
        pendingUpdateFile = apk;
        new AlertDialog.Builder(this)
                .setTitle("Обновление Фотоальбома ТВ")
                .setMessage("Новая версия загружена с GitHub. Для установки Android покажет системное подтверждение на телевизоре.")
                .setNegativeButton("Позже", null)
                .setPositiveButton("Установить", (dialog, which) -> launchTvInstaller())
                .show();
    }

    private void launchTvInstaller() {
        if (pendingUpdateFile == null || !pendingUpdateFile.exists()) return;
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            waitingForInstallPermission = true;
            Intent settings = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName()));
            startActivity(settings);
            return;
        }
        try {
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", pendingUpdateFile);
            Intent install = new Intent(Intent.ACTION_VIEW);
            install.setDataAndType(uri, "application/vnd.android.package-archive");
            install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(install);
            if ("photoframe-tv-auto-update.apk".equals(pendingUpdateFile.getName())) {
                getSharedPreferences("photoframe_updates", MODE_PRIVATE).edit()
                        .remove("pending_version_code").remove("pending_install_permission").apply();
            }
            pendingUpdateFile = null;
        } catch (Exception e) {
            android.util.Log.i("PhotoFrameTV", String.valueOf("Не удалось открыть установщик ТВ: " + e.getMessage()));
        }
    }

    @Override protected void onResume() {
        super.onResume();
        boolean returnedFromInstallSettings = waitingForInstallPermission;
        if (waitingForInstallPermission) {
            waitingForInstallPermission = false;
            if (Build.VERSION.SDK_INT < 26 || getPackageManager().canRequestPackageInstalls()) {
                new AlertDialog.Builder(this)
                        .setTitle("Установка обновления")
                        .setMessage("Разрешение получено. Установить новую версию Фотоальбома ТВ?")
                        .setNegativeButton("Позже", (dialog, which) -> {
                            if (hasPendingBackgroundApk()) {
                                getSharedPreferences("photoframe_updates", MODE_PRIVATE).edit()
                                        .putBoolean("pending_install_permission", true).apply();
                            }
                        })
                        .setPositiveButton("Установить", (dialog, which) -> launchTvInstaller())
                        .show();
            } else {
                if (hasPendingBackgroundApk()) {
                    getSharedPreferences("photoframe_updates", MODE_PRIVATE).edit()
                            .putBoolean("pending_install_permission", true).apply();
                }
                android.util.Log.i("PhotoFrameTV", String.valueOf("Разрешение на установку не выдано. APK сохранён в памяти ТВ."));
            }
        }
        if (!returnedFromInstallSettings) handler.post(this::showPendingBackgroundUpdateConfirmation);
    }

    private boolean hasPendingBackgroundApk() {
        return new File(getCacheDir(), "photoframe-tv-auto-update.apk").exists();
    }

    private void showPendingBackgroundUpdateConfirmation() {
        if (isFinishing() || Build.VERSION.SDK_INT >= 17 && isDestroyed()) return;
        android.content.SharedPreferences prefs = getSharedPreferences("photoframe_updates", MODE_PRIVATE);
        if (prefs.getBoolean("pending_install_permission", false)) {
            pendingUpdateFile = new File(getCacheDir(), "photoframe-tv-auto-update.apk");
            if (pendingUpdateFile.exists()) {
                boolean installAllowed = Build.VERSION.SDK_INT < 26 || getPackageManager().canRequestPackageInstalls();
                String message = installAllowed
                        ? "APK скачан в фоне. Подтверди установку новой версии Фотоальбома ТВ."
                        : "APK скачан, но Android ещё не разрешил Фотоальбому устанавливать приложения. Открой разрешение для установки.";
                String action = installAllowed ? "Установить" : "Разрешить установку";
                new AlertDialog.Builder(this)
                        .setTitle("Фоновое обновление готово")
                        .setMessage(message)
                        .setNegativeButton("Позже", null)
                        .setPositiveButton(action, (dialog, which) -> {
                            prefs.edit().remove("pending_install_permission").apply();
                            launchTvInstaller();
                        })
                        .show();
                return;
            }
        }
        String encoded = prefs.getString("pending_install_confirmation", null);
        if (encoded == null || encoded.isEmpty()) return;
        try {
            Intent confirmation = Intent.parseUri(encoded, Intent.URI_INTENT_SCHEME);
            new AlertDialog.Builder(this)
                    .setTitle("Обновление Фотоальбома ТВ")
                    .setMessage("Обновление скачано в фоновом режиме. Android просит подтвердить установку.")
                    .setNegativeButton("Позже", null)
                    .setPositiveButton("Открыть установку", (dialog, which) -> {
                        prefs.edit().remove("pending_install_confirmation").apply();
                        try {
                            startActivity(confirmation);
                        } catch (Exception e) {
                            android.util.Log.i("PhotoFrameTV", String.valueOf("Не удалось открыть подтверждение установки: " + e.getMessage()));
                        }
                    })
                    .show();
        } catch (Exception e) {
            prefs.edit().remove("pending_install_confirmation").apply();
            android.util.Log.e("PhotoFrameUpdater", "Cannot restore pending installer confirmation", e);
        }
    }

    private void startSlideshow() {
        stopSlideshow();
        slideshow.clear();
        File media = new File(getFilesDir(), "media");
        for (String kind : new String[]{"photo", "video"}) {
            File folder = new File(media, kind);
            File[] files = folder.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (f.isFile() && isSupported(f, kind)) slideshow.add(f);
                }
            }
        }
        slideshow.sort(Comparator.comparingLong(File::lastModified));
        if (slideshow.isEmpty()) {
            android.util.Log.i("PhotoFrameTV", String.valueOf("Пока нет фото и видео. Отправь их с телефона."));
            return;
        }
        slideshowRunning = true;
        slideshowIndex = 0;
        menuOpen = false;
        controlPanel.setVisibility(View.GONE);
        if (audioSource == AudioSource.NONE) restoreLastAudio();
        showCurrent();
    }

    private boolean isSupported(File f, String kind) {
        String n = f.getName().toLowerCase(java.util.Locale.ROOT);
        if ("photo".equals(kind)) return n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".webp") || n.endsWith(".bmp") || n.endsWith(".gif");
        return n.endsWith(".mp4") || n.endsWith(".m4v") || n.endsWith(".mkv") || n.endsWith(".webm") || n.endsWith(".mov") || n.endsWith(".3gp");
    }

    private void showCurrent() {
        handler.removeCallbacks(nextRunnable);
        if (!slideshowRunning || slideshow.isEmpty()) return;
        if (slideshowIndex >= slideshow.size()) slideshowIndex = 0;
        File file = slideshow.get(slideshowIndex);
        String n = file.getName().toLowerCase(java.util.Locale.ROOT);
        boolean video = n.endsWith(".mp4") || n.endsWith(".m4v") || n.endsWith(".mkv") || n.endsWith(".webm") || n.endsWith(".mov") || n.endsWith(".3gp");
        if (video) {
            image.setVisibility(View.GONE);
            videoView.setVisibility(View.VISIBLE);
            videoPlayer.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)));
            videoPlayer.prepare();
            videoPlayer.play();
        } else {
            videoPlayer.stop();
            videoView.setVisibility(View.GONE);
            image.setVisibility(View.VISIBLE);
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = 1;
            image.setImageBitmap(loadScaledBitmap(file));
            applyRandomTransition();
            handler.postDelayed(nextRunnable, slideshowIntervalSeconds * 1000L);
        }
    }

    private android.graphics.Bitmap loadScaledBitmap(File file) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
        int targetW = Math.max(1280, getResources().getDisplayMetrics().widthPixels);
        int targetH = Math.max(720, getResources().getDisplayMetrics().heightPixels);
        int sample = 1;
        while (bounds.outWidth / sample > targetW * 2 || bounds.outHeight / sample > targetH * 2) sample *= 2;
        BitmapFactory.Options scaled = new BitmapFactory.Options();
        scaled.inSampleSize = sample;
        scaled.inPreferredConfig = android.graphics.Bitmap.Config.RGB_565;
        return BitmapFactory.decodeFile(file.getAbsolutePath(), scaled);
    }

    private final Runnable nextRunnable = this::nextSlide;

    private void nextSlide() {
        if (!slideshowRunning || slideshow.isEmpty()) return;
        slideshowIndex = (slideshowIndex + 1) % slideshow.size();
        showCurrent();
    }

    private void previousSlide() {
        if (!slideshowRunning || slideshow.isEmpty()) return;
        slideshowIndex = (slideshowIndex - 1 + slideshow.size()) % slideshow.size();
        showCurrent();
    }

    private void stopSlideshow() {
        slideshowRunning = false;
        handler.removeCallbacks(nextRunnable);
        menuOpen = false;
        if (controlPanel != null) controlPanel.setVisibility(View.VISIBLE);
        if (videoPlayer != null) videoPlayer.stop();
        if (videoView != null) videoView.setVisibility(View.GONE);
        if (image != null) image.setVisibility(View.VISIBLE);
        android.util.Log.i("PhotoFrameTV", "Слайдшоу остановлено.");
    }

    /** Stops slideshow and all background audio (local music or internet radio). */
    private void stopAllPlayback() {
        stopSlideshow();
        if (musicPlayer != null) {
            musicPlayer.pause();
            musicPlayer.stop();
            musicPlayer.clearMediaItems();
        }
        audioSource = AudioSource.NONE;
        currentMusicQueue.clear();
        currentMusicTrackIndex = -1;
        radioPlaying = false;
        android.util.Log.i("PhotoFrameTV", "Фоновая музыка и интернет-радио остановлены.");
    }

    private void showStations() {
        List<Station> all = getStationCatalog();
        if (all.isEmpty()) { addCustomStation(); return; }
        currentStationIndex = Math.floorMod(currentStationIndex, all.size());
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(12), dp(20), dp(8));
        TextView current = new TextView(this);
        current.setTextSize(17);
        current.setTextColor(Color.WHITE);
        current.setGravity(Gravity.CENTER);
        content.addView(current, new LinearLayout.LayoutParams(-1, dp(58)));
        LinearLayout controls = new LinearLayout(this);
        controls.setGravity(Gravity.CENTER);
        Button previous = button("◀ Назад");
        Button next = button("Вперёд ▶");
        controls.addView(previous, submenuHalfButtonLayout());
        controls.addView(next, submenuHalfButtonLayout());
        content.addView(controls);
        Button choose = button("Выбрать станцию из списка");
        content.addView(choose, submenuButtonLayout());
        Button custom = button("Добавить поток вручную");
        content.addView(custom, submenuButtonLayout());
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Интернет-радио")
                .setView(content)
                .setNegativeButton("Закрыть", null)
                .create();
        Runnable refresh = () -> {
            Station station = all.get(currentStationIndex);
            current.setText((currentStationIndex + 1) + " / " + all.size() + "\n" + station.name);
        };
        previous.setOnClickListener(v -> {
            currentStationIndex = Math.floorMod(currentStationIndex - 1, all.size());
            getPreferences(MODE_PRIVATE).edit().putInt("station_index", currentStationIndex).apply();
            Station station = all.get(currentStationIndex);
            playMusic(station.url, station.name);
            refresh.run();
        });
        next.setOnClickListener(v -> {
            currentStationIndex = (currentStationIndex + 1) % all.size();
            getPreferences(MODE_PRIVATE).edit().putInt("station_index", currentStationIndex).apply();
            Station station = all.get(currentStationIndex);
            playMusic(station.url, station.name);
            refresh.run();
        });
        choose.setOnClickListener(v -> {
            String[] names = new String[all.size()];
            for (int i = 0; i < all.size(); i++) names[i] = all.get(i).name;
            AlertDialog chooser = new AlertDialog.Builder(this)
                    .setTitle("Выбери радиостанцию")
                    .setSingleChoiceItems(names, currentStationIndex, (d, which) -> {
                        currentStationIndex = which;
                        getPreferences(MODE_PRIVATE).edit().putInt("station_index", which).apply();
                        Station station = all.get(which);
                        playMusic(station.url, station.name);
                        // Close only the station list. Keep the radio screen alive so
                        // dismissing nested dialogs cannot interrupt background playback.
                        d.dismiss();
                        refresh.run();
                    })
                    .setNegativeButton("Отмена", null)
                    .create();
            trackSubmenuDialog(chooser, null, null);
            chooser.show();
        });
        custom.setOnClickListener(v -> { dialog.dismiss(); addCustomStation(); });
        trackSubmenuDialog(dialog, previous::requestFocus, this::closeMainMenuAfterDialog);
        refresh.run();
        dialog.show();
    }

    private void appendM3uStations(BufferedReader reader, String fallbackTitle,
                                   List<Station> result) throws Exception {
        String title = null;
        String line;
        while ((line = reader.readLine()) != null) {
            line = line.trim();
            if (line.isEmpty()) continue;
            if (line.startsWith("#EXTINF")) {
                int comma = line.indexOf(',');
                title = comma >= 0 ? line.substring(comma + 1).trim() : fallbackTitle;
            } else if (!line.startsWith("#")
                    && (line.startsWith("http://") || line.startsWith("https://"))) {
                String stream = line.trim();
                boolean duplicate = false;
                for (Station existing : result) {
                    if (existing.url.equalsIgnoreCase(stream)) {
                        duplicate = true;
                        break;
                    }
                }
                if (!duplicate) {
                    String stationName = title == null || title.isEmpty() ? fallbackTitle : title;
                    result.add(new Station(stationName, stream));
                }
                title = null;
            }
        }
    }

    private List<Station> loadM3uStations() {
        List<Station> result = new ArrayList<>();

        // User playlists uploaded from the phone remain supported.
        File folder = new File(new File(getFilesDir(), "media"), "playlist");
        File[] playlists = folder.listFiles();
        if (playlists != null) {
            for (File playlist : playlists) {
                if (!playlist.isFile()) continue;
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                        new FileInputStream(playlist), StandardCharsets.UTF_8))) {
                    appendM3uStations(reader, playlist.getName(), result);
                } catch (Exception e) {
                    android.util.Log.w("PhotoFrame", "Cannot read playlist " + playlist.getName(), e);
                }
            }
        }

        // Load bundled stations after user playlists so existing saved station indexes stay stable.
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                getAssets().open("monte-carlo.m3u"), StandardCharsets.UTF_8))) {
            appendM3uStations(reader, "Monte Carlo", result);
        } catch (Exception e) {
            android.util.Log.w("PhotoFrame", "Cannot read built-in Monte Carlo playlist", e);
        }

        return result;
    }

    private void addCustomStation() {
        EditText url = new EditText(this);
        url.setHint("https://адрес-потока");
        url.setSingleLine(true);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Добавить интернет-радио")
                .setMessage("Вставь прямой URL аудиопотока (MP3, AAC или HLS).")
                .setView(url)
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Слушать", (d, w) -> {
                    String stream = url.getText().toString().trim();
                    if (stream.startsWith("http://") || stream.startsWith("https://")) playMusic(stream, "Пользовательский поток");
                    else android.util.Log.i("PhotoFrameTV", String.valueOf("Нужен прямой адрес потока http или https."));
                }).create();
        trackSubmenuDialog(dialog, null, this::closeMainMenuAfterDialog);
        dialog.show();
    }

    private List<File> getLocalMusicTracks() {
        File folder = new File(new File(getFilesDir(), "media"), "music");
        File[] files = folder.listFiles();
        List<File> tracks = new ArrayList<>();
        if (files != null) {
            for (File file : files) {
                if (file.isFile()) tracks.add(file);
            }
        }
        tracks.sort(Comparator.comparing(File::getName, String.CASE_INSENSITIVE_ORDER));
        return tracks;
    }

    private void showLocalMusic() {
        List<File> tracks = getLocalMusicTracks();

        // Use an explicit custom layout instead of combining AlertDialog message and items:
        // on some Android TV builds that combination hides the item list completely.
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(24), dp(12), dp(24), dp(8));

        Button radio = button("♫ Интернет-радио");
        radio.setOnClickListener(v -> {
            AlertDialog current = (AlertDialog) v.getTag();
            if (current != null) current.dismiss();
            showStations();
        });
        content.addView(radio, submenuButtonLayout());

        TextView heading = new TextView(this);
        heading.setText("Локальная музыка");
        heading.setTextColor(Color.WHITE);
        heading.setTextSize(16);
        heading.setPadding(0, dp(14), 0, dp(8));
        content.addView(heading);

        if (tracks.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("Музыка ещё не загружена. Добавь аудиофайлы с телефона.");
            empty.setTextColor(0xFFCCD6E3);
            empty.setTextSize(14);
            empty.setPadding(0, dp(4), 0, dp(8));
            content.addView(empty);
        } else {
            for (int i = 0; i < tracks.size(); i++) {
                final int trackIndex = i;
                Button track = button("▶ " + tracks.get(i).getName());
                track.setOnClickListener(v -> playMusicQueue(tracks, trackIndex));
                content.addView(track, submenuButtonLayout());
            }
        }

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        scroll.addView(content);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Моя музыка")
                .setView(scroll)
                .setNegativeButton("Закрыть", null)
                .create();
        radio.setTag(dialog);
        trackSubmenuDialog(dialog, null, this::closeMainMenuAfterDialog);
        dialog.show();
    }

    private void playMusicQueue(List<File> tracks, int selectedIndex) {
        try {
            if (tracks == null || tracks.isEmpty()) return;
            currentMusicQueue.clear();
            currentMusicQueue.addAll(tracks);
            currentMusicTrackIndex = Math.floorMod(selectedIndex, currentMusicQueue.size());
            audioSource = AudioSource.LOCAL_QUEUE;
            radioPlaying = false;
            saveCurrentLocalTrack();

            List<MediaItem> queue = new ArrayList<>();
            for (File track : currentMusicQueue) queue.add(MediaItem.fromUri(Uri.fromFile(track)));
            musicPlayer.setMediaItems(queue, currentMusicTrackIndex, 0);
            musicPlayer.setRepeatMode(Player.REPEAT_MODE_ALL);
            musicPlayer.prepare();
            musicPlayer.play();
            android.util.Log.i("PhotoFrameTV", String.valueOf("♫ Моя музыка: " + currentMusicQueue.size() + " трек(ов) в очереди. Повтор плейлиста включён."));
        } catch (Exception e) {
            android.util.Log.i("PhotoFrameTV", String.valueOf("Не удалось запустить музыку: " + e.getMessage()));
        }
    }

    private List<Station> getStationCatalog() {
        List<Station> all = new ArrayList<>(stations);
        all.addAll(loadM3uStations());
        stationCatalog = all;
        return all;
    }

    private void restoreLastAudio() {
        android.content.SharedPreferences prefs = getSharedPreferences(AUDIO_PREFS, MODE_PRIVATE);
        String source = prefs.getString("source", "radio");

        if ("local".equals(source)) {
            List<File> tracks = getLocalMusicTracks();
            String lastTrack = prefs.getString("local_track", "");
            int selectedIndex = -1;
            for (int i = 0; i < tracks.size(); i++) {
                if (tracks.get(i).getName().equals(lastTrack)) {
                    selectedIndex = i;
                    break;
                }
            }
            if (selectedIndex >= 0) {
                playMusicQueue(tracks, selectedIndex);
                android.util.Log.i("PhotoFrameAudio",
                        "Восстановлен последний локальный трек: " + lastTrack);
                return;
            }
        }

        String lastUrl = prefs.getString("radio_url", "");
        String lastTitle = prefs.getString("radio_title", "Интернет-радио");
        if (!lastUrl.isEmpty()) {
            List<Station> all = getStationCatalog();
            for (int i = 0; i < all.size(); i++) {
                if (all.get(i).url.equalsIgnoreCase(lastUrl)) {
                    currentStationIndex = i;
                    break;
                }
            }
            playMusic(lastUrl, lastTitle);
            android.util.Log.i("PhotoFrameAudio", "Восстановлено последнее радио: " + lastTitle);
            return;
        }

        // First launch or a deleted local track: use the last selected/default station.
        playSelectedStation();
    }

    private void saveCurrentLocalTrack() {
        if (audioSource != AudioSource.LOCAL_QUEUE || currentMusicQueue.isEmpty()
                || currentMusicTrackIndex < 0 || currentMusicTrackIndex >= currentMusicQueue.size()) {
            return;
        }
        String trackName = currentMusicQueue.get(currentMusicTrackIndex).getName();
        getSharedPreferences(AUDIO_PREFS, MODE_PRIVATE).edit()
                .putString("source", "local")
                .putString("local_track", trackName)
                .apply();
    }

    private void playSelectedStation() {
        List<Station> all = getStationCatalog();
        if (all.isEmpty()) return;
        currentStationIndex = Math.floorMod(currentStationIndex, all.size());
        Station station = all.get(currentStationIndex);
        playMusic(station.url, station.name);
    }

    private void changeStation(int delta) {
        List<Station> all = getStationCatalog();
        if (all.isEmpty()) { android.util.Log.i("PhotoFrameTV", String.valueOf("Сначала добавь радиостанции или M3U-плейлист.")); return; }
        currentStationIndex = Math.floorMod(currentStationIndex + delta, all.size());
        getPreferences(MODE_PRIVATE).edit().putInt("station_index", currentStationIndex).apply();
        Station station = all.get(currentStationIndex);
        playMusic(station.url, station.name);
    }

    private void changeLocalMusicTrack(int delta) {
        if (currentMusicQueue.isEmpty()) return;
        int base = currentMusicTrackIndex;
        if (musicPlayer != null) {
            int playingIndex = musicPlayer.getCurrentMediaItemIndex();
            if (playingIndex >= 0 && playingIndex < currentMusicQueue.size()) base = playingIndex;
        }
        currentMusicTrackIndex = Math.floorMod(base + delta, currentMusicQueue.size());
        playMusicQueue(new ArrayList<>(currentMusicQueue), currentMusicTrackIndex);
    }

    private void changeAudioItem(int delta) {
        if (audioSource == AudioSource.RADIO) {
            changeStation(delta);
        } else if (audioSource == AudioSource.LOCAL_QUEUE) {
            changeLocalMusicTrack(delta);
        }
    }

    private void showSettings() {
        String version = "неизвестно";
        try {
            android.content.pm.PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            version = info.versionName == null ? "неизвестно" : info.versionName;
        } catch (Exception ignored) { }

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(24), dp(10), dp(24), dp(8));

        TextView intervalTitle = new TextView(this);
        intervalTitle.setText("Интервал слайд-шоу");
        intervalTitle.setTextColor(Color.WHITE);
        intervalTitle.setTextSize(18);
        intervalTitle.setTypeface(null, 1);
        content.addView(intervalTitle, new LinearLayout.LayoutParams(-1, dp(38)));

        TextView selectedInterval = new TextView(this);
        selectedInterval.setTextColor(0xFFB7C4D5);
        selectedInterval.setTextSize(15);
        selectedInterval.setPadding(0, 0, 0, dp(8));
        content.addView(selectedInterval, new LinearLayout.LayoutParams(-1, dp(32)));

        LinearLayout options = new LinearLayout(this);
        options.setOrientation(LinearLayout.HORIZONTAL);
        options.setGravity(Gravity.CENTER);
        Button[] optionButtons = new Button[4];
        int[] intervals = {3, 5, 10, 15};
        Runnable refreshIntervals = () -> {
            selectedInterval.setText("Выбрано: " + slideshowIntervalSeconds + " сек.");
            for (int i = 0; i < intervals.length; i++) {
                optionButtons[i].setText((slideshowIntervalSeconds == intervals[i] ? "✓ " : "")
                        + intervals[i] + " сек.");
            }
        };
        for (int i = 0; i < intervals.length; i++) {
            final int seconds = intervals[i];
            Button option = button("");
            optionButtons[i] = option;
            LinearLayout.LayoutParams optionParams =
                    new LinearLayout.LayoutParams(0, dp(46), 1f);
            optionParams.setMargins(dp(5), dp(3), dp(5), dp(3));
            options.addView(option, optionParams);
            option.setOnClickListener(v -> {
                slideshowIntervalSeconds = seconds;
                getPreferences(MODE_PRIVATE).edit()
                        .putInt("slideshow_interval", slideshowIntervalSeconds).apply();
                refreshIntervals.run();
                android.util.Log.i("PhotoFrameTV",
                        "Интервал слайд-шоу установлен: " + slideshowIntervalSeconds + " сек.");
            });
        }
        content.addView(options);
        refreshIntervals.run();

        TextView versionText = new TextView(this);
        versionText.setText("Версия: " + version
                + "\nАвтоматическая проверка GitHub выполняется в фоне. "
                + "Можно также проверить обновление вручную.");
        versionText.setTextColor(0xFFB7C4D5);
        versionText.setTextSize(13);
        versionText.setPadding(0, dp(14), 0, 0);
        content.addView(versionText, new LinearLayout.LayoutParams(-1, -2));

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Настройки ТВ")
                .setView(content)
                .setPositiveButton("Проверить обновления", (d, which) -> checkForUpdatesManually())
                .setNegativeButton("Закрыть", null)
                .create();
        int selectedOption = slideshowIntervalSeconds == 5 ? 1
                : slideshowIntervalSeconds == 10 ? 2
                : slideshowIntervalSeconds == 15 ? 3 : 0;
        trackSubmenuDialog(dialog, () -> optionButtons[selectedOption].requestFocus(),
                this::closeMainMenuAfterDialog);
        dialog.show();
    }

    private void checkForUpdatesManually() {
        java.util.UUID workId = PhotoFrameAutoUpdateScheduler.checkNow(getApplicationContext());
        WorkManager workManager = WorkManager.getInstance(getApplicationContext());

        AlertDialog progress = new AlertDialog.Builder(this)
                .setTitle("Проверка обновлений")
                .setMessage("Подключаемся к GitHub и проверяем версию телевизора…")
                .setNegativeButton("Скрыть", null)
                .create();
        progress.show();

        Observer<WorkInfo> observer = new Observer<WorkInfo>() {
            @Override public void onChanged(WorkInfo info) {
                if (info == null || !info.getState().isFinished()) return;
                workManager.getWorkInfoByIdLiveData(workId).removeObserver(this);
                if (progress.isShowing()) progress.dismiss();
                if (isFinishing() || Build.VERSION.SDK_INT >= 17 && isDestroyed()) return;

                String result = info.getOutputData().getString(PhotoFrameUpdateWorker.OUTPUT_RESULT);
                String version = info.getOutputData().getString(PhotoFrameUpdateWorker.OUTPUT_VERSION);
                String message = info.getOutputData().getString("message");

                if (info.getState() == WorkInfo.State.SUCCEEDED
                        && PhotoFrameUpdateWorker.RESULT_UPDATE_READY.equals(result)) {
                    pendingUpdateFile = new File(getCacheDir(), "photoframe-tv-auto-update.apk");
                    if (!pendingUpdateFile.isFile() || pendingUpdateFile.length() < 4096) {
                        new AlertDialog.Builder(MainActivity.this)
                                .setTitle("Ошибка обновления")
                                .setMessage("GitHub сообщил об обновлении, но APK не найден в памяти телевизора. Повтори проверку.")
                                .setPositiveButton("ОК", null)
                                .show();
                        return;
                    }
                    new AlertDialog.Builder(MainActivity.this)
                            .setTitle("Найдено обновление " + (version == null ? "" : version))
                            .setMessage("Новая версия Фотоальбома ТВ скачана. Сейчас установлена версия "
                                    + getInstalledVersionLabel() + ". Установить обновление?")
                            .setNegativeButton("Позже", (d, which) -> {
                                getSharedPreferences("photoframe_updates", MODE_PRIVATE).edit()
                                        .putBoolean("pending_install_permission", true).apply();
                            })
                            .setPositiveButton("Установить", (d, which) -> {
                                getSharedPreferences("photoframe_updates", MODE_PRIVATE).edit()
                                        .remove("pending_install_permission").apply();
                                launchTvInstaller();
                            })
                            .show();
                    return;
                }

                String finalMessage;
                if (info.getState() == WorkInfo.State.SUCCEEDED
                        && PhotoFrameUpdateWorker.RESULT_UP_TO_DATE.equals(result)) {
                    finalMessage = message == null || message.isEmpty()
                            ? "На телевизоре установлена последняя версия " + getInstalledVersionLabel() + "."
                            : message;
                } else if (info.getState() == WorkInfo.State.SUCCEEDED) {
                    finalMessage = message == null || message.isEmpty()
                            ? "Проверка завершена. Новых обновлений нет."
                            : message;
                } else {
                    finalMessage = message == null || message.isEmpty()
                            ? "Не удалось проверить обновления. Проверь подключение к интернету и повтори попытку."
                            : "Ошибка проверки обновлений: " + message;
                }
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("Результат проверки")
                        .setMessage(finalMessage)
                        .setPositiveButton("ОК", null)
                        .show();
            }
        };
        workManager.getWorkInfoByIdLiveData(workId).observeForever(observer);
    }

    private String getInstalledVersionLabel() {
        try {
            android.content.pm.PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            return info.versionName == null ? "неизвестно" : info.versionName;
        } catch (Exception ignored) {
            return "неизвестно";
        }
    }

    private void applyRandomTransition() {
        if (image == null) return;
        image.animate().cancel();
        image.setAlpha(0f);
        image.setScaleX(1f);
        image.setScaleY(1f);
        image.setTranslationX(0f);
        image.setTranslationY(0f);
        int effect = new java.util.Random().nextInt(4);
        if (effect == 1) image.setTranslationX(dp(70));
        else if (effect == 2) { image.setScaleX(1.12f); image.setScaleY(1.12f); }
        else if (effect == 3) image.setTranslationY(dp(55));
        image.animate().alpha(1f).translationX(0f).translationY(0f).scaleX(1f).scaleY(1f)
                .setDuration(650).start();
    }

    private void playMusic(String url, String title) {
        try {
            audioSource = AudioSource.RADIO;
            currentMusicQueue.clear();
            currentMusicTrackIndex = -1;
            radioPlaying = true;
            getSharedPreferences(AUDIO_PREFS, MODE_PRIVATE).edit()
                    .putString("source", "radio")
                    .putString("radio_url", url)
                    .putString("radio_title", title)
                    .apply();
            musicPlayer.setMediaItem(MediaItem.fromUri(url));
            musicPlayer.setRepeatMode(Player.REPEAT_MODE_ONE);
            musicPlayer.prepare();
            musicPlayer.play();
            android.util.Log.i("PhotoFrameTV", String.valueOf("♫ Играет: " + title + "  •  звук остаётся фоном при смене фото"));
        } catch (Exception e) {
            android.util.Log.i("PhotoFrameTV", String.valueOf("Не удалось запустить поток: " + e.getMessage()));
        }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_DOWN
                && audioSource != AudioSource.NONE
                && openSubmenuDialogs == 0 && !menuOpen) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                changeAudioItem(1);
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_MEDIA_NEXT || keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
            changeAudioItem(1);
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_MEDIA_PREVIOUS || keyCode == KeyEvent.KEYCODE_MEDIA_REWIND) {
            changeAudioItem(-1);
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN && audioSource != AudioSource.NONE
                && openSubmenuDialogs == 0 && !menuOpen) {
            if (event.getRepeatCount() == 0) changeAudioItem(1);
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT && slideshowRunning && !menuOpen) {
            previousSlide();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && slideshowRunning && !menuOpen) {
            nextSlide();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP && slideshowRunning) {
            if (menuOpen) closeMainMenu();
            else {
                menuOpen = true;
                controlPanel.setVisibility(View.VISIBLE);
                if (musicMenuButton != null) musicMenuButton.requestFocus();
            }
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
            toggleMusic();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_INFO) {
            if (slideshowRunning) {
                if (menuOpen) closeMainMenu();
                else {
                    menuOpen = true;
                    controlPanel.setVisibility(View.VISIBLE);
                    if (musicMenuButton != null) musicMenuButton.requestFocus();
                }
            } else if (controlPanel != null) {
                controlPanel.setVisibility(controlPanel.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
            }
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_BACK && slideshowRunning) {
            if (menuOpen) closeMainMenu();
            else stopSlideshow();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    private void closeMainMenu() {
        menuOpen = false;
        if (controlPanel != null) controlPanel.setVisibility(View.GONE);
        if (image != null) image.requestFocus();
    }

    private void closeMainMenuAfterDialog() {
        if (slideshowRunning) closeMainMenu();
    }

    private void toggleMusic() {
        if (musicPlayer == null) return;
        if (musicPlayer.isPlaying()) musicPlayer.pause(); else musicPlayer.play();
    }

    @Override protected void onDestroy() {
        stopSlideshow();
        if (musicPlayer != null) { musicPlayer.release(); musicPlayer = null; }
        if (videoView != null) videoView.setPlayer(null);
        if (videoPlayer != null) { videoPlayer.release(); videoPlayer = null; }
        if (nsd != null && registration != null) {
            try { nsd.unregisterService(registration); } catch (Exception ignored) { }
        }
        if (multicastLock != null && multicastLock.isHeld()) multicastLock.release();
        if (server != null) server.stop();
        super.onDestroy();
    }
}
