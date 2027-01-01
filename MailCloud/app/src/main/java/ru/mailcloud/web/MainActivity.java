package ru.mailcloud.web;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.ProgressDialog;
import android.content.Context;
import android.content.ClipData;
import android.content.ContentValues;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.MediaMetadataRetriever;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.text.InputType;
import android.util.LruCache;
import android.webkit.MimeTypeMap;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.PixelCopy;
import android.view.ViewConfiguration;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.documentfile.provider.DocumentFile;
import androidx.exifinterface.media.ExifInterface;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.okhttp.OkHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.PlayerView;
import androidx.work.WorkInfo;
import androidx.work.WorkManager;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.DateFormatSymbols;
import java.text.SimpleDateFormat;
import java.text.ParseException;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.ConcurrentHashMap;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

@UnstableApi
public class MainActivity extends Activity {
    private static final int BG = Color.rgb(13, 17, 26);
    private static final int PANEL = Color.rgb(27, 35, 49);
    private static final int ACCENT = Color.rgb(72, 143, 255);
    private static final int TEXT = Color.WHITE;
    private static final int MUTED = Color.rgb(177, 190, 210);
    private static final String KEY_ALIAS = "mailcloud_tv_key";
    private static final int MEDIA_PAGE_SIZE = 60;
    private static final int MAX_DUPLICATE_HASH_FILES = 50;
    private static final int MAX_DUPLICATE_REVIEW_ITEMS = 50;
    private static final int MAX_PARALLEL_SCREENSHOT_METADATA_CHECKS = 3;
    private static final int SCREENSHOT_METADATA_BATCH_SIZE = 50;
    private static final int SCREENSHOT_NETWORK_FAILURE_LIMIT = 3;
    private static final int MAX_FULL_HEIF_METADATA_BYTES = 12 * 1024 * 1024;
    private static final int MAX_MAINTENANCE_REVIEW_ITEMS = 100;
    private static final int METADATA_PREFIX_BYTES = 1024 * 1024;
    private static final int QUICKTIME_METADATA_TAIL_BYTES = 2 * 1024 * 1024;
    private static final int SCREENSHOT_METADATA_PREFIX_BYTES = 256 * 1024;
    private static final int THUMBNAIL_DOWNLOAD_LIMIT = 8 * 1024 * 1024;
    private static final int THUMBNAIL_CACHE_BYTES = 12 * 1024 * 1024;
    private static final long VIDEO_THUMBNAIL_IDLE_DELAY_MS = 1800L;
    private static final String DUPLICATE_CLEANUP_STATE_PREFS = "mailcloud_cleanup_state";
    private static final String KEY_DUPLICATE_CLEANUP_PENDING_FOREGROUND =
            "duplicate_cleanup_pending_foreground";
    private static final AtomicBoolean DUPLICATE_CLEANUP_PENDING_FOREGROUND =
            new AtomicBoolean(false);
    private static final int UPDATE_PERMISSION_REQUEST = 9301;
    private static final int FOLDER_UPLOAD_REQUEST = 9302;
    private static final int AUTO_UPLOAD_TREE_REQUEST = 9303;
    private static final int ERROR_LOG_EXPORT_REQUEST = 9304;
    private static final int CRASH_LOG_EXPORT_REQUEST = 9305;
    private static final int DUPLICATE_NOTIFICATION_PERMISSION_REQUEST = 9306;
    private boolean pendingDuplicateSearchPermission;

    private static final class DuplicateGroup {
        final long size;
        final String hash;
        final ArrayList<WebDavClient.MediaFile> files;

        DuplicateGroup(long size, String hash, ArrayList<WebDavClient.MediaFile> files) {
            this.size = size;
            this.hash = hash;
            this.files = files;
        }
    }

    private static final class ScreenshotMetadataCheck {
        final WebDavClient.MediaFile item;
        final Boolean screenshot;
        final String errorType;
        final String errorMessage;

        ScreenshotMetadataCheck(WebDavClient.MediaFile item, Boolean screenshot) {
            this(item, screenshot, null, null);
        }

        ScreenshotMetadataCheck(WebDavClient.MediaFile item, Boolean screenshot,
                                String errorType, String errorMessage) {
            this.item = item;
            this.screenshot = screenshot;
            this.errorType = errorType;
            this.errorMessage = errorMessage;
        }
    }

    private static final class AutoUploadSummary {
        int uploaded;
        int alreadyPresent;
        int deletedFromPhone;
        int failed;
        String firstError;

        void failure(String message) {
            failed++;
            if (firstError == null && message != null && !message.trim().isEmpty()) {
                firstError = message;
            }
        }
    }

    private static final class DateUpdateOutcome {
        final boolean changed;
        final boolean skipped;
        final String error;

        DateUpdateOutcome(boolean changed, boolean skipped, String error) {
            this.changed = changed;
            this.skipped = skipped;
            this.error = error;
        }
    }

    private static final int DEFAULT_SLIDESHOW_INTERVAL_SECONDS = 3;
    private static final int[] SLIDESHOW_INTERVAL_OPTIONS_SECONDS = {3, 5, 7, 10, 15};
    private static final String PREF_SLIDESHOW_INTERVAL_SECONDS = "slideshow_interval_seconds";
    private static final long RADIO_LONG_PRESS_MS = 550L;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    // Full-size viewer loads never wait behind gallery thumbnail requests.
    private final ExecutorService viewerLoader = Executors.newSingleThreadExecutor();
    private final ExecutorService rotationSyncWorker = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            task.run();
        }, "mailcloud-shared-rotation");
        thread.setDaemon(true);
        return thread;
    });
    private final ExecutorService thumbnails = Executors.newFixedThreadPool(2);
    private final ExecutorService radioWorker = Executors.newSingleThreadExecutor();
    private final ExecutorService updateChecker = Executors.newSingleThreadExecutor();
    private final ExecutorService mediaMaintenanceWorker = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            task.run();
        }, "mailcloud-maintenance");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicBoolean maintenanceActive = new AtomicBoolean(false);
    private final AtomicBoolean autoUploadInProgress = new AtomicBoolean(false);
    private volatile boolean maintenanceCancelRequested;
    private volatile WebDavClient.CancellationToken maintenanceCancellation;
    private ProgressDialog maintenanceProgressDialog;
    private volatile boolean screenshotSearchRunning;
    private boolean screenshotSearchFinished;
    private boolean screenshotSearchFailed;
    private int screenshotSearchProgress;
    private int screenshotSearchProgressMax;
    private int screenshotSearchFound;
    private int screenshotSearchRemainingCandidates;
    private String screenshotSearchStatus = "";
    private String screenshotSearchError = "";
    private ArrayList<WebDavClient.MediaFile> screenshotSearchResults = new ArrayList<>();
    private TextView screenshotSearchStatusView;
    private ProgressBar screenshotSearchProgressBar;
    private TextView screenshotSearchAction;
    private TextView screenshotSearchNextAction;
    private TextView screenshotSearchDismissAction;
    private final AtomicBoolean screenshotDeferredMediaMetadata = new AtomicBoolean(false);
    private final AtomicBoolean automaticAppUpdateCheckStarted = new AtomicBoolean(false);
    private AlertDialog availableUpdateDialog;
    private final Object sharedCatalogSyncLock = new Object();
    private final AtomicBoolean sharedCatalogSyncScheduled = new AtomicBoolean(false);
    private final AtomicBoolean sharedCatalogSyncRequested = new AtomicBoolean(false);
    private final ExecutorService sharedCatalogWorker = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            task.run();
        }, "mailcloud-shared-catalog");
        thread.setDaemon(true);
        return thread;
    });
    private final ExecutorService backgroundIndexer = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            task.run();
        }, "mailcloud-background-index");
        thread.setDaemon(true);
        return thread;
    });
    private final ExecutorService selectedDaySyncWorker = Executors.newFixedThreadPool(2, task -> {
        Thread thread = new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            task.run();
        }, "mailcloud-selected-day-sync");
        thread.setDaemon(true);
        return thread;
    });
    private final Set<String> selectedDaySyncQueued = ConcurrentHashMap.newKeySet();
    private static final int MAX_PARALLEL_SELECTED_DAY_FOLDERS = 3;
    private final ExecutorService selectedDayFolderSyncWorker =
            Executors.newFixedThreadPool(MAX_PARALLEL_SELECTED_DAY_FOLDERS, task -> {
                Thread thread = new Thread(() -> {
                    android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
                    task.run();
                }, "mailcloud-day-folder-sync");
                thread.setDaemon(true);
                return thread;
            });
    private String lastCompletedSelectedDaySyncKey;
    private String renderedGalleryDayKey;
    private final ExecutorService mediaMetadataIndexer = Executors.newFixedThreadPool(2, task -> {
        Thread thread = new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            task.run();
        }, "mailcloud-media-metadata");
        thread.setDaemon(true);
        return thread;
    });
    private final Set<String> metadataEnrichmentQueued = ConcurrentHashMap.newKeySet();
    private final MediaMetadataRetryGate mediaMetadataRetryGate =
            new MediaMetadataRetryGate(TimeUnit.MINUTES.toMillis(10));
    private final ExecutorService screenshotMetadataIndexer =
            Executors.newFixedThreadPool(MAX_PARALLEL_SCREENSHOT_METADATA_CHECKS, task -> {
                Thread thread = new Thread(() -> {
                    android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
                    task.run();
                }, "mailcloud-screenshot-metadata");
                thread.setDaemon(true);
                return thread;
            });
    private volatile boolean foregroundIndexScanInProgress;
    private final AtomicBoolean metadataRefreshPending = new AtomicBoolean(false);
    private final AtomicBoolean automaticIndexSyncScheduled = new AtomicBoolean(false);
    private final Set<String> deletedUrlsDuringBackgroundSync = ConcurrentHashMap.newKeySet();
    private static final long FULL_BACKGROUND_SCAN_INTERVAL_MS = TimeUnit.DAYS.toMillis(7);
    private long userInteractionVersion;
    private final ArrayList<WebDavClient.MediaFile> media = new ArrayList<>();
    private final Set<String> selected = new HashSet<>();
    private final Map<String, View> mediaCardViews = new HashMap<>();
    private final Map<String, TextView> mediaSelectionCheckViews = new HashMap<>();
    private final Map<String, ImageView> mediaThumbnailViews = new HashMap<>();
    private TextView selectionDownloadAction;
    private TextView selectionDeleteAction;
    private TextView selectionAllAction;
    private final Map<String, WebDavClient.MediaFile> mediaItemsByUrl = new HashMap<>();
    private final Set<String> thumbnailLoadsRequested = new HashSet<>();
    private final Map<String, Future<?>> thumbnailTasks = new HashMap<>();
    private final LruCache<String, Bitmap> thumbnailCache =
            new LruCache<String, Bitmap>(THUMBNAIL_CACHE_BYTES) {
                @Override
                protected int sizeOf(String key, Bitmap bitmap) {
                    return bitmap == null ? 1 : Math.max(1, bitmap.getByteCount());
                }
            };
    private final ArrayList<RadioStation> radioStations = new ArrayList<>();
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Runnable deferredDuplicateCleanupRetryRunnable = new Runnable() {
        @Override public void run() {
            if (!activityResumed || isFinishing() || isDestroyed()) return;
            if (!isDuplicateCleanupPendingForeground(getApplicationContext())) return;
            if (client != null) scheduleAutomaticDuplicateCleanup();
            if (isDuplicateCleanupPendingForeground(getApplicationContext())) {
                uiHandler.postDelayed(this, 3000L);
            }
        }
    };
    private final ExecutorService cleanupStatusReader = Executors.newSingleThreadExecutor();
    private final AtomicBoolean cleanupStatusRefreshInFlight = new AtomicBoolean(false);
    private AlertDialog cleanupStatusDialog;
    private TextView cleanupStatusText;
    private final Runnable cleanupStatusRefreshRunnable = this::refreshCleanupStatusDialog;
    private final Runnable slideshowAdvanceRunnable = this::advanceSlideshow;
    private final Runnable radioLongPressRunnable = this::handleRadioLongPress;
    private final Runnable radioReconnectRunnable = this::attemptRadioReconnect;
    private final Runnable slideshowLongPressRunnable = this::handleSlideshowLongPress;
    private final Runnable downLongPressRunnable = this::handleDownLongPress;
    private final Runnable delayedVideoThumbnailRunnable = this::loadNextVisibleVideoThumbnail;
    private final OkHttpClient radioHttpClient = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build();
    private WebDavClient client;
    private MediaIndexDatabase indexDatabase;
    private File pendingUpdateFile;
    private LinearLayout root;
    private LinearLayout content;
    private ScrollView galleryScrollView;
    private int galleryScrollY;
    private String galleryFocusUrl;
    private volatile boolean slideshowActive;
    private boolean slideshowTransitionPending;
    private boolean currentViewerNeedsTransition;
    private volatile boolean activityResumed;
    private boolean radioPlayRequested;
    private boolean radioLoading;
    private boolean radioPaused;
    private boolean radioStationsLoaded;
    private boolean radioKeyPressed;
    private boolean downKeyPressed;
    private boolean downLongPressTriggered;
    private boolean radioLongPressTriggered;
    private boolean slideshowKeyPressed;
    private boolean slideshowLongPressTriggered;
    private boolean downloadInProgress;
    private boolean currentViewerMediaReady;
    private String slideshowScheduledMediaUrl;
    private int radioStationIndex;
    private long radioRequestToken;
    private int radioReconnectAttempts;
    private boolean radioReconnectPending;
    private boolean radioRecovering;
    private ConnectivityManager radioConnectivityManager;
    private ConnectivityManager.NetworkCallback radioNetworkCallback;
    private boolean radioNetworkCallbackRegistered;
    private ExoPlayer radioPlayer;
    private String email = "";
    private String password = "";
    private String filter = "all";
    private boolean folderNavigationMode;
    private String currentFolderUrl;
    private String currentFolderName = "Облако Mail.ru";
    private final ArrayList<String> folderUrlHistory = new ArrayList<>();
    private final ArrayList<String> folderNameHistory = new ArrayList<>();
    private final ArrayList<String> autoUploadPickerUrlHistory = new ArrayList<>();
    private final ArrayList<String> autoUploadPickerPathHistory = new ArrayList<>();
    private String galleryFolderUrl = "";
    private String galleryFolderName = "Все папки";
    private final ArrayList<String> galleryFolderPickerUrlHistory = new ArrayList<>();
    private final ArrayList<String> galleryFolderPickerPathHistory = new ArrayList<>();
    private final ArrayList<WebDavClient.CloudEntry> cloudFolderEntries = new ArrayList<>();
    private final ArrayList<WebDavClient.MediaFile> cloudFolderMedia = new ArrayList<>();
    private String loadedCloudFolderUrl;
    private boolean cloudFolderLoading;
    private long cloudFolderRequestToken;
    private int level = 0;
    private boolean sameDayYearsMode;
    private int sameDayMonth;
    private int sameDayDay;
    private int selectedYear;
    private int selectedMonth;
    private int selectedDay;
    private volatile boolean showingViewer;
    private WebDavClient.MediaFile currentViewer;
    private int currentViewerIndex = -1;
    private LinearLayout viewerToolbar;
    private View viewerContent;
    private TextView viewerBackAction;
    private TextView viewerRotateAction;
    private TextView viewerSlideshowAction;
    private TextView viewerRadioPreviousAction;
    private TextView viewerRadioToggleAction;
    private TextView viewerRadioNextAction;
    private TextView viewerDownloadAction;
    private TextView viewerDeleteAction;
    private FrameLayout viewerMediaContainer;
    private ImageView viewerTransitionOverlay;
    private long viewerOpenRequestToken;
    private int currentViewerRotation;
    private volatile long viewerRotationRevision;
    private boolean viewerToolbarVisible;
    private AlertDialog viewerDeleteDialog;
    private AlertDialog radioStationDialog;
    private AlertDialog slideshowSpeedDialog;
    private TextView pageTitle;
    private int mediaPage;
    private boolean hasMoreMedia;
    private boolean maintenanceGalleryMode;
    private String maintenanceGalleryTitle = "";
    private final ArrayList<WebDavClient.MediaFile> maintenanceGalleryItems = new ArrayList<>();
    private int maintenanceGalleryPreviousLevel;
    private int maintenanceGalleryPreviousPage;
    private int maintenanceGalleryPreviousYear;
    private int maintenanceGalleryPreviousMonth;
    private int maintenanceGalleryPreviousDay;
    private String maintenanceGalleryPreviousFilter = "all";
    private boolean maintenanceGalleryPreviousFolderMode;
    private boolean maintenanceGalleryPreviousSameDayMode;
    private Set<String> maintenanceGalleryPreviousSelection = Collections.emptySet();
    private int maintenanceGalleryScrollY;
    private String maintenanceGalleryFocusUrl;
    private long thumbnailGeneration;
    private boolean videoThumbnailInFlight;
    private String activeVideoThumbnailUrl;
    private Future<?> viewerImageLoad;
    private ExoPlayer videoPlayer;
    private PlayerView videoPlayerView;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        AppErrorLog.initialize(getApplicationContext());
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (BuildConfig.IS_MOBILE) {
            WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE |
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION |
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION |
                    View.SYSTEM_UI_FLAG_FULLSCREEN |
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
        indexDatabase = new MediaIndexDatabase(this);
        galleryFolderUrl = getPreferences(Context.MODE_PRIVATE)
                .getString("gallery_folder_url", "");
        galleryFolderName = getPreferences(Context.MODE_PRIVATE)
                .getString("gallery_folder_name", "Все папки");
        indexDatabase.setFolderScope(galleryFolderUrl);
        folderNavigationMode = getPreferences(Context.MODE_PRIVATE)
                .getBoolean("folder_navigation_mode", false);
        radioStationIndex = getPreferences(Context.MODE_PRIVATE).getInt("radio_index", 0);
        loadRadioStations();
        registerRadioNetworkCallback();
        email = getPreferences(Context.MODE_PRIVATE).getString("email", "");
        password = decryptCredential(getPreferences(Context.MODE_PRIVATE).getString("password", ""));
        scheduleAutomaticAppUpdateCheck();

        if (!email.isEmpty() && !password.isEmpty()) {
            connectAndScan();
        } else if (indexDatabase.getFileCount() > 0L) {
            // Cached media remains available even when credentials were removed
            // or the device starts offline.
            showLatestDay();
        } else {
            showLogin(null);
        }
    }

    private void showLogin(String error) {
        showingViewer = false;
        root = newRoot();
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(28), dp(28), dp(28), dp(28));
        form.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView title = text("Облако Mail.ru", 28, TEXT, true);
        title.setGravity(Gravity.CENTER);
        form.addView(title, matchWrap());
        String subtitle = BuildConfig.IS_MOBILE
                ? "Фото и видео • календарь • сенсорное управление"
                : "Фото и видео • календарь • управление с пульта";
        TextView sub = text(subtitle, 15, MUTED, false);
        sub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams subLp = matchWrap();
        subLp.topMargin = dp(8);
        form.addView(sub, subLp);

        EditText emailInput = new EditText(this);
        emailInput.setSingleLine(true);
        emailInput.setText(email);
        emailInput.setHint("Почта Mail.ru");
        emailInput.setTextColor(TEXT);
        emailInput.setHintTextColor(MUTED);
        emailInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        styleInput(emailInput);
        LinearLayout.LayoutParams fieldLp = matchWrap();
        fieldLp.topMargin = dp(28);
        form.addView(emailInput, fieldLp);

        EditText passwordInput = new EditText(this);
        passwordInput.setSingleLine(true);
        passwordInput.setHint("Пароль внешнего приложения");
        passwordInput.setTextColor(TEXT);
        passwordInput.setHintTextColor(MUTED);
        passwordInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        styleInput(passwordInput);
        LinearLayout.LayoutParams passLp = matchWrap();
        passLp.topMargin = dp(12);
        form.addView(passwordInput, passLp);

        TextView hint = text("Сервер: " + WebDavClient.DEFAULT_URL, 13, MUTED, false);
        LinearLayout.LayoutParams hintLp = matchWrap();
        hintLp.topMargin = dp(12);
        form.addView(hint, hintLp);

        if (error != null) {
            TextView errorText = text(error, 14, Color.rgb(255, 120, 120), false);
            LinearLayout.LayoutParams errLp = matchWrap();
            errLp.topMargin = dp(12);
            form.addView(errorText, errLp);
        }

        Button connectButton = button("Подключить облако");
        LinearLayout.LayoutParams buttonLp = matchWrap();
        buttonLp.topMargin = dp(20);
        form.addView(connectButton, buttonLp);
        connectButton.setOnClickListener(v -> {
            String enteredEmail = emailInput.getText().toString().trim();
            String enteredPassword = passwordInput.getText().toString();
            if (enteredEmail.isEmpty() || enteredPassword.isEmpty()) {
                Toast.makeText(this, "Введи адрес почты и пароль внешнего приложения.", Toast.LENGTH_LONG).show();
                return;
            }
            email = enteredEmail;
            password = enteredPassword;
            getPreferences(Context.MODE_PRIVATE).edit()
                    .putString("email", email)
                    .putString("password", encrypt(password))
                    .apply();
            connectAndScan();
        });

        TextView note = text("Пароль хранится локально в зашифрованном виде на этом устройстве. Сервер не используется.", 12, MUTED, false);
        LinearLayout.LayoutParams noteLp = matchWrap();
        noteLp.topMargin = dp(22);
        form.addView(note, noteLp);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(form);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, -1));
        emailInput.requestFocus();
    }

    private void connectAndScan() {
        // Always recreate the client so credentials entered on the login screen
        // replace a previously rejected session.
        client = new WebDavClient(email, password);
        final long cachedFileCount = indexDatabase.getFileCount();
        if (cachedFileCount > 0L) {
            // A warm start must not wait for WebDAV authentication or automatic
            // phone uploads before showing the local index.
            selected.clear();
            filter = "all";
            mediaPage = 0;
            showLatestDay();
            long previousLatestTimestamp = indexDatabase.getLatestModifiedTimestamp("all");
            scheduleAutomaticIndexSync(previousLatestTimestamp);
            if (BuildConfig.IS_MOBILE) {
                worker.execute(this::runAutomaticUploadIfConfigured);
            }
            return;
        }

        showProgress("Подключение к Mail.ru…");
        worker.execute(() -> {
            try {
                client.testConnection();

                // A clean installation can hydrate its local SQLite index from
                // another device's completed catalogue snapshot. Only fall back
                // to a full WebDAV scan when no valid snapshot is available.
                if (SharedCatalogSync.bootstrapFromAnySnapshot(client, indexDatabase)) {
                    if (BuildConfig.IS_MOBILE) runAutomaticUploadIfConfigured();
                    long snapshotLatestTimestamp = indexDatabase.getLatestTimestamp("all");
                    runOnUiThread(() -> {
                        if (isFinishing()) return;
                        selected.clear();
                        filter = "all";
                        mediaPage = 0;
                        showLatestDay();
                    });
                    scheduleAutomaticIndexSync(snapshotLatestTimestamp);
                    return;
                }

                if (BuildConfig.IS_MOBILE) runAutomaticUploadIfConfigured();

                final String syncToken = java.util.UUID.randomUUID().toString();
                final long metadataInteractionVersion = userInteractionVersion;
                indexDatabase.beginSync(syncToken);
                foregroundIndexScanInProgress = true;
                metadataRefreshPending.set(false);
                runOnUiThread(() -> showProgress("Сканирование файлов облака…"));
                long scannedCount = client.scanIndex(
                        batch -> indexAndEnqueueMetadata(batch, syncToken, metadataInteractionVersion),
                        (folders, files, folder) ->
                                runOnUiThread(() -> {
                                    if (!isFinishing() && !showingViewer) {
                                        setProgressLabel("Папок: " + folders + " • медиа: " + files);
                                    }
                                }));
                indexDatabase.finishSync(syncToken, scannedCount);
                foregroundIndexScanInProgress = false;
                runOnUiThread(() -> {
                    if (!isFinishing()) {
                        selected.clear();
                        filter = "all";
                        mediaPage = 0;
                        media.clear();
                        showLatestDay();
                        if (metadataRefreshPending.getAndSet(false)) {
                            refreshCalendarAfterAutomaticSync(metadataInteractionVersion);
                        }
                    }
                });
                // Snapshot creation can upload hundreds of compact chunks. Start
                // it only after the first gallery is visible.
                requestSharedCatalogSync();
                scheduleAutomaticScreenshotCleanup();
                scheduleAutomaticDuplicateCleanup();
            } catch (Exception exception) {
                foregroundIndexScanInProgress = false;
                AppErrorLog.record("CONNECT_AND_SCAN", "Подключение и первичное сканирование", exception);
                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    Toast.makeText(this,
                            "Не удалось подключиться к облаку: " + exception.getMessage(),
                            Toast.LENGTH_LONG).show();
                    showLogin(exception.getMessage());
                });
            }
        });
    }

    private SharedCatalogSync.Result runSharedCatalogSync() throws IOException {
        synchronized (sharedCatalogSyncLock) {
            if (client == null || indexDatabase == null) {
                throw new IOException("Облако не подключено.");
            }
            return SharedCatalogSync.sync(client, indexDatabase);
        }
    }

    private SharedCatalogSync.Result syncSharedCatalogWithLog(boolean refreshUi) {
        long startedAt = System.currentTimeMillis();
        long pendingBefore = indexDatabase == null
                ? -1L : indexDatabase.getSharedCatalogPendingEventCount();
        AppErrorLog.note("SHARED_CATALOG_SYNC_START",
                "trigger=automatic_or_background; pending_before=" + pendingBefore
                        + "; refresh_ui=" + refreshUi);
        try {
            SharedCatalogSync.Result result = runSharedCatalogSync();
            long pendingAfter = indexDatabase.getSharedCatalogPendingEventCount();
            AppErrorLog.note("SHARED_CATALOG_SYNC_SUCCESS",
                    "duration_ms=" + (System.currentTimeMillis() - startedAt)
                            + "; published=" + result.published
                            + "; pulled=" + result.pulled
                            + "; applied=" + result.applied
                            + "; has_more=" + result.hasMore
                            + "; pending_after=" + pendingAfter);
            if (refreshUi && result.applied > 0) refreshAfterSharedCatalogChanges();
            if (result.hasMore) requestSharedCatalogSync();
            return result;
        } catch (Exception exception) {
            AppErrorLog.note("SHARED_CATALOG_SYNC_FAILURE_CONTEXT",
                    "duration_ms=" + (System.currentTimeMillis() - startedAt)
                            + "; pending_before=" + pendingBefore);
            AppErrorLog.record("SHARED_CATALOG_SYNC", ".mailcloud-catalog", exception);
            android.util.Log.w("MailCloud", "Синхронизация общего каталога отложена: "
                    + exception.getMessage());
            return null;
        }
    }

    private void refreshAfterSharedCatalogChanges() {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed() || showingViewer || maintenanceGalleryMode) return;
            if (folderNavigationMode) {
                loadedCloudFolderUrl = null;
                cloudFolderEntries.clear();
                cloudFolderMedia.clear();
                cloudFolderLoading = false;
            }
            showCalendar();
        });
    }

    private void requestSharedCatalogSync() {
        if (client == null || indexDatabase == null || sharedCatalogWorker.isShutdown()) return;
        sharedCatalogSyncRequested.set(true);
        if (!sharedCatalogSyncScheduled.compareAndSet(false, true)) return;
        try {
            sharedCatalogWorker.execute(() -> {
                try {
                    while (sharedCatalogSyncRequested.getAndSet(false)) {
                        SharedCatalogSync.Result result = syncSharedCatalogWithLog(true);
                        if (result != null && result.hasMore) {
                            sharedCatalogSyncRequested.set(true);
                        }
                        if (result == null) break;
                    }
                } finally {
                    sharedCatalogSyncScheduled.set(false);
                    if (sharedCatalogSyncRequested.get()) requestSharedCatalogSync();
                }
            });
        } catch (RuntimeException rejected) {
            sharedCatalogSyncScheduled.set(false);
            AppErrorLog.record("SHARED_CATALOG_QUEUE_REJECTED",
                    "Постановка синхронизации общего каталога в очередь", rejected);
        }
    }

    /**
     * Starts the persistent screenshot worker only after the current index pass
     * has finished, so it cannot race the WebDAV indexer.
     */
    private boolean scheduleAutomaticScreenshotCleanup() {
        if (client == null || email == null || email.trim().isEmpty()
                || automaticIndexSyncScheduled.get() || foregroundIndexScanInProgress) {
            return false;
        }
        String encryptedPassword = getPreferences(Context.MODE_PRIVATE)
                .getString("password", "");
        if (encryptedPassword == null || encryptedPassword.trim().isEmpty()) return false;
        ScreenshotAutoCleanupWorker.enqueue(
                getApplicationContext(), email, encryptedPassword);
        return true;
    }

    /**
     * Uses unmetered connectivity because duplicate detection reads each complete file
     * to calculate SHA-256. Deletion is limited to exact matches with a current strong ETag.
     */
    static void markDuplicateCleanupPendingForeground(Context context) {
        if (context == null) return;
        DUPLICATE_CLEANUP_PENDING_FOREGROUND.set(true);
        context.getApplicationContext().getSharedPreferences(
                DUPLICATE_CLEANUP_STATE_PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_DUPLICATE_CLEANUP_PENDING_FOREGROUND, true).apply();
    }

    static boolean isDuplicateCleanupPendingForeground(Context context) {
        if (DUPLICATE_CLEANUP_PENDING_FOREGROUND.get()) return true;
        if (context == null) return false;
        boolean pending = context.getApplicationContext().getSharedPreferences(
                DUPLICATE_CLEANUP_STATE_PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_DUPLICATE_CLEANUP_PENDING_FOREGROUND, false);
        if (pending) DUPLICATE_CLEANUP_PENDING_FOREGROUND.set(true);
        return pending;
    }

    static void clearDuplicateCleanupPendingForeground(Context context) {
        DUPLICATE_CLEANUP_PENDING_FOREGROUND.set(false);
        if (context == null) return;
        context.getApplicationContext().getSharedPreferences(
                DUPLICATE_CLEANUP_STATE_PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_DUPLICATE_CLEANUP_PENDING_FOREGROUND, false).apply();
    }

    private boolean scheduleAutomaticDuplicateCleanup() {
        if (client == null || email == null || email.trim().isEmpty()
                || automaticIndexSyncScheduled.get() || foregroundIndexScanInProgress) {
            return false;
        }
        if (!activityResumed) {
            markDuplicateCleanupPendingForeground(getApplicationContext());
            AppErrorLog.note("DUPLICATE_AUTO_CLEANUP_DEFERRED_FOREGROUND",
                    "Android запустит поиск после возвращения приложения на передний план.");
            return false;
        }
        String encryptedPassword = getPreferences(Context.MODE_PRIVATE)
                .getString("password", "");
        if (encryptedPassword == null || encryptedPassword.trim().isEmpty()) return false;
        DuplicateAutoCleanupWorker.enqueue(
                getApplicationContext(), email, encryptedPassword);
        // Keep this flag until the Worker successfully enters foreground.
        // KEEP can ignore this enqueue while an old attempt is still exiting.
        return true;
    }

    private void scheduleAutomaticIndexSync(long previousLatestTimestamp) {
        if (!automaticIndexSyncScheduled.compareAndSet(false, true)) return;
        final long interactionVersionAtStart = userInteractionVersion;
        AppErrorLog.note("AUTO_INDEX_SYNC_SCHEDULED",
                "trigger=app_start; previous_latest_timestamp=" + previousLatestTimestamp);

        backgroundIndexer.execute(() -> {
            long startedAt = System.currentTimeMillis();
            boolean incrementalCompleted = false;
            try {
                // Pull remote deletes and metadata before the regular delta scan.
                syncSharedCatalogWithLog(true);

                long lastSync = indexDatabase.getLastSyncTimestamp();
                if (lastSync <= 0L) lastSync = previousLatestTimestamp;
                if (lastSync <= 0L) lastSync = System.currentTimeMillis();

                long scanFrom = startOfLocalDay(lastSync);
                client.scanIndexSince(scanFrom,
                        batch -> upsertAutomaticScanBatch(batch, interactionVersionAtStart), null);
                indexDatabase.finishIncrementalSync(System.currentTimeMillis());
                incrementalCompleted = true;
                AppErrorLog.note("AUTO_INDEX_DELTA_SCAN_SUCCESS",
                        "duration_ms=" + (System.currentTimeMillis() - startedAt)
                                + "; scan_from=" + scanFrom
                                + "; indexed_files=" + indexDatabase.getFileCount());

                // Publish additions/updates found by the delta scan.
                syncSharedCatalogWithLog(true);
                runOnUiThread(() -> refreshCalendarAfterAutomaticSync(interactionVersionAtStart));

                long lastFullScan = indexDatabase.getLastFullScanTimestamp();
                long now = System.currentTimeMillis();
                if (lastFullScan <= 0L || now - lastFullScan >= FULL_BACKGROUND_SCAN_INTERVAL_MS) {
                    try {
                        Thread.sleep(TimeUnit.MINUTES.toMillis(5));
                        while (!isFinishing() && (showingViewer || slideshowActive)) {
                            Thread.sleep(TimeUnit.SECONDS.toMillis(30));
                        }
                        if (isFinishing()) return;
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                    long historicalCount = client.scanIndexInBackground(
                            batch -> upsertBackgroundScanBatch(batch, interactionVersionAtStart),
                            () -> isFinishing() || showingViewer || slideshowActive);
                    if (historicalCount <= 0L && indexDatabase.getFileCount() > 0L) {
                        throw new IOException("Историческое сканирование не вернуло медиафайлы. "
                                + "Прежний индекс сохранён; повторю проверку при следующем запуске.");
                    }
                    indexDatabase.finishBackgroundScan(System.currentTimeMillis());
                    syncSharedCatalogWithLog(true);
                    runOnUiThread(() -> refreshCalendarAfterAutomaticSync(interactionVersionAtStart));
                }
            } catch (Exception exception) {
                AppErrorLog.note("AUTO_INDEX_SYNC_FAILURE_CONTEXT",
                        "duration_ms=" + (System.currentTimeMillis() - startedAt)
                                + "; incremental_completed=" + incrementalCompleted
                                + "; indexed_files=" + (indexDatabase == null
                                    ? -1L : indexDatabase.getFileCount()));
                AppErrorLog.record("BACKGROUND_INDEX_SYNC", "Инкрементальная синхронизация облака", exception);
                if (!incrementalCompleted) {
                    runOnUiThread(() -> {
                        if (!isFinishing()) {
                            Toast.makeText(this,
                                    "Автопроверка облака не завершена. Повторю при следующем запуске.",
                                    Toast.LENGTH_LONG).show();
                        }
                    });
                }
            } finally {
                AppErrorLog.note("AUTO_INDEX_SYNC_FINISHED",
                        "duration_ms=" + (System.currentTimeMillis() - startedAt)
                                + "; incremental_completed=" + incrementalCompleted);
                synchronized (deletedUrlsDuringBackgroundSync) {
                    deletedUrlsDuringBackgroundSync.clear();
                }
                automaticIndexSyncScheduled.set(false);
                if (incrementalCompleted) {
                    scheduleAutomaticScreenshotCleanup();
                    scheduleAutomaticDuplicateCleanup();
                }
            }
        });
    }

    private void indexAndEnqueueMetadata(
            List<WebDavClient.MediaFile> batch,
            String syncToken,
            long interactionVersionAtStart) throws IOException {
        indexDatabase.upsertBatch(resolveDateBatch(batch), syncToken);
        enqueueMediaDateEnrichment(batch, interactionVersionAtStart);
    }

    private void upsertAutomaticScanBatch(
            List<WebDavClient.MediaFile> batch, long interactionVersionAtStart) throws IOException {
        upsertBackgroundBatchSafely(resolveDateBatch(batch));
        enqueueMediaDateEnrichment(batch, interactionVersionAtStart);
    }

    private void upsertBackgroundScanBatch(
            List<WebDavClient.MediaFile> batch, long interactionVersionAtStart) throws IOException {
        upsertBackgroundBatchSafely(resolveDateBatch(batch));
        enqueueMediaDateEnrichment(batch, interactionVersionAtStart);
    }

    /**
     * Fast indexing path: cached dates and filename/DAV dates are written now.
     * Embedded EXIF/video metadata is resolved later by mediaMetadataIndexer so
     * remote requests cannot hold the WebDAV directory scan open.
     */
    private ArrayList<WebDavClient.MediaFile> resolveDateBatch(
            List<WebDavClient.MediaFile> batch) throws IOException {
        ArrayList<WebDavClient.MediaFile> resolved = new ArrayList<>(batch.size());
        for (WebDavClient.MediaFile item : batch) {
            if (Thread.currentThread().isInterrupted()) {
                throw new IOException("Индексация облака прервана.");
            }
            WebDavClient.MediaFile cached = indexDatabase.getCachedDateFor(item);
            if (cached != null) {
                resolved.add(cached);
                continue;
            }

            MediaDateResolver.DateInfo info = MediaDateResolver.fromFilename(item.name);
            if (info == null && item.createdAt > 0L) {
                info = new MediaDateResolver.DateInfo(item.createdAt, "WEBDAV_CREATED");
            }
            if (info == null && item.modifiedAt > 0L) {
                info = new MediaDateResolver.DateInfo(0L, "WEBDAV_MODIFIED");
            }
            if (info == null) info = new MediaDateResolver.DateInfo(0L, "NONE");

            // The marker makes the provisional value retryable until EXIF or
            // video-container metadata has been checked in the background.
            resolved.add(item.withDate(info.timestamp, "RETRY_METADATA_" + info.source));
        }
        return resolved;
    }

    /**
     * Uploads were previously inserted with an empty date source, while the
     * enrichment queue only accepts RETRY_METADATA rows. Route fresh uploads
     * through the same date resolver as a cloud scan before queuing EXIF/QuickTime.
     */
    private void indexUploadedMediaAndEnrich(WebDavClient.MediaFile uploadedItem)
            throws IOException {
        ArrayList<WebDavClient.MediaFile> resolved =
                resolveDateBatch(Collections.singletonList(uploadedItem));
        indexDatabase.upsertBatchPreservingScanToken(resolved);
        enqueueMediaDateEnrichment(resolved, userInteractionVersion);
    }

    private void enqueueMediaDateEnrichment(
            List<WebDavClient.MediaFile> batch, long interactionVersionAtStart) {
        enqueueMediaDateEnrichment(batch, interactionVersionAtStart, null);
    }

    private void enqueueMediaDateEnrichment(
            List<WebDavClient.MediaFile> batch, long interactionVersionAtStart,
            String selectedDayKeyForRefresh) {
        if (batch == null || batch.isEmpty() || mediaMetadataIndexer.isShutdown()) return;

        ArrayList<WebDavClient.MediaFile> pending = new ArrayList<>();
        for (WebDavClient.MediaFile item : batch) {
            if (item == null || item.url == null || item.url.isEmpty()) continue;
            if (!indexDatabase.isMetadataEnrichmentPending(item)) continue;
            if (metadataEnrichmentQueued.add(item.url)) pending.add(item);
        }
        if (pending.isEmpty()) return;

        try {
            mediaMetadataIndexer.execute(() -> {
                boolean anyDateUpdated = false;
                for (int i = 0; i < pending.size(); i++) {
                    WebDavClient.MediaFile item = pending.get(i);
                    try {
                        if (Thread.currentThread().isInterrupted()) {
                            break;
                        }
                        anyDateUpdated |= enrichMediaDate(item);
                    } finally {
                        metadataEnrichmentQueued.remove(item.url);
                    }
                }
                // Release deduplication markers for work left in the queue if shutdown interrupted this batch.
                for (WebDavClient.MediaFile item : pending) {
                    metadataEnrichmentQueued.remove(item.url);
                }
                if (anyDateUpdated) {
                    if (selectedDayKeyForRefresh != null) {
                        requestSelectedDayMetadataCalendarRefresh(selectedDayKeyForRefresh);
                    } else {
                        requestMetadataCalendarRefresh(interactionVersionAtStart);
                    }
                }
            });
        } catch (RuntimeException rejected) {
            for (WebDavClient.MediaFile item : pending) metadataEnrichmentQueued.remove(item.url);
        }
    }

    private boolean hasValidatedInternetForMetadata() {
        try {
            ConnectivityManager manager = (ConnectivityManager)
                    getSystemService(Context.CONNECTIVITY_SERVICE);
            if (manager == null) return false;
            Network active = manager.getActiveNetwork();
            NetworkCapabilities capabilities = active == null
                    ? null : manager.getNetworkCapabilities(active);
            return capabilities != null
                    && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        } catch (Exception ignored) {
            return false;
        }
    }

    private boolean enrichMediaDate(WebDavClient.MediaFile item) {
        // Screenshot scanning performs its own bounded metadata reads. Pause
        // opportunistic date enrichment so both workers do not download the same
        // cloud files at the same time.
        if (screenshotSearchRunning) {
            screenshotDeferredMediaMetadata.set(true);
            // Close the small race where the search finishes immediately after
            // this worker observes the running flag.
            if (!screenshotSearchRunning
                    && screenshotDeferredMediaMetadata.compareAndSet(true, false)) {
                requestMetadataCalendarRefresh(userInteractionVersion);
            }
            return false;
        }
        // Allow one probe when connectivity is unavailable, then suppress the
        // queued metadata requests for ten minutes after a transport failure.
        // A validated-network transition releases the gate sooner.
        if (!mediaMetadataRetryGate.shouldAttempt(
                System.currentTimeMillis(), hasValidatedInternetForMetadata())) {
            return false;
        }
        try {
            MediaDateResolver.DateInfo info;
            if (item.video) {
                // Compact iPhone clips are read in one bounded request. Larger
                // MOV/MP4 files are probed at the head and tail because moov may
                // follow mdat; the tail reader validates HTTP Content-Range.
                if (item.size > 0L && item.size <= QUICKTIME_METADATA_TAIL_BYTES) {
                    info = MediaDateResolver.fromQuickTimeMetadata(
                            client.downloadMetadataPrefix(item.url, (int) item.size));
                } else {
                    byte[] prefix = client.downloadMetadataPrefix(
                            item.url, METADATA_PREFIX_BYTES);
                    info = MediaDateResolver.fromQuickTimeMetadata(prefix);
                    if (info == null && item.size > prefix.length) {
                        try {
                            byte[] suffix = client.downloadMetadataSuffix(
                                    item.url, item.size, QUICKTIME_METADATA_TAIL_BYTES);
                            info = MediaDateResolver.fromQuickTimeMetadata(suffix);
                        } catch (IOException suffixFailure) {
                            if (ScreenshotNetworkFailureClassifier
                                    .isTransportUnavailableFailure(suffixFailure)) {
                                throw suffixFailure;
                            }
                            String suffixReason = suffixFailure.getMessage();
                            if (suffixReason == null || suffixReason.trim().isEmpty()) {
                                suffixReason = suffixFailure.getClass().getSimpleName();
                            }
                            suffixReason = suffixReason.replace('\n', ' ').replace('\r', ' ');
                            if (suffixReason.length() > 180) suffixReason = suffixReason.substring(0, 180);
                            AppErrorLog.note("QUICKTIME_METADATA_SUFFIX_FALLBACK",
                                    "file=" + item.name + "; error="
                                            + suffixFailure.getClass().getSimpleName()
                                            + "; reason=" + suffixReason);
                        }
                    }
                }
                // Android's generic DATE field can be a container modification
                // timestamp, so Apple QuickTime creationdate is checked first.
                if (info == null) {
                    info = MediaDateResolver.fromVideoMetadata(
                            client.readVideoCreationDate(item.url));
                }
            } else {
                info = MediaDateResolver.fromImage(
                        client.downloadMetadataPrefix(item.url, METADATA_PREFIX_BYTES));
            }

            if (info == null) {
                info = MediaDateResolver.fromAvailableFallback(
                        item.name, item.createdAt, item.modifiedAt);
            }
            if (info == null) info = new MediaDateResolver.DateInfo(0L, "NONE");

            return indexDatabase.updateResolvedMetadataDate(
                    item, info.timestamp, info.source);
        } catch (Exception failure) {
            if (ScreenshotNetworkFailureClassifier.isTransportUnavailableFailure(failure)) {
                // Keep the item retryable, but do not flood the journal or WebDAV
                // with one failed request for every queued file while offline.
                if (mediaMetadataRetryGate.recordTransportFailure(System.currentTimeMillis())) {
                    AppErrorLog.record("MEDIA_METADATA_NETWORK_UNAVAILABLE",
                            item == null ? "background media metadata" : item.name, failure);
                }
                return false;
            }
            // A remote video reader can fail on an otherwise valid file. Preserve a
            // usable date from the filename/WebDAV entry; the retry gate above keeps
            // actual transport failures retryable without hiding them.
            if (item != null && item.video
                    && !ScreenshotNetworkFailureClassifier.isTransportUnavailableFailure(failure)) {
                MediaDateResolver.DateInfo fallback = MediaDateResolver.fromAvailableFallback(
                        item.name, item.createdAt, item.modifiedAt);
                if (fallback != null) {
                    try {
                        boolean updated = indexDatabase.updateResolvedMetadataDate(
                                item, fallback.timestamp, fallback.source);
                        if (updated) {
                            AppErrorLog.note("MEDIA_METADATA_FALLBACK",
                                    "file=" + item.name + "; source=" + fallback.source
                                            + "; metadata_reader_error="
                                            + failure.getClass().getSimpleName());
                        }
                        return updated;
                    } catch (Exception fallbackFailure) {
                        failure.addSuppressed(fallbackFailure);
                    }
                }
            }
            // Keep the RETRY_METADATA marker when no safe fallback exists.
            AppErrorLog.record("MEDIA_METADATA_ENRICHMENT",
                    item == null ? "unknown media" : item.name, failure);
            return false;
        }
    }

    private void requestMetadataCalendarRefresh(long interactionVersionAtStart) {
        runOnUiThread(() -> {
            if (isFinishing() || userInteractionVersion != interactionVersionAtStart) return;
            if (foregroundIndexScanInProgress) {
                metadataRefreshPending.set(true);
            } else {
                refreshCalendarAfterAutomaticSync(interactionVersionAtStart);
            }
        });
    }

    private void requestSelectedDayMetadataCalendarRefresh(String dayKey) {
        runOnUiThread(() -> {
            if (isFinishing() || showingViewer || folderNavigationMode || level != 3
                    || !dayKey.equals(selectedDaySyncKey(selectedYear, selectedMonth, selectedDay))) {
                return;
            }
            // Metadata can move a newly discovered photo to its actual EXIF date.
            // Refresh only while that same day is still open; the position is saved
            // by showCalendar() before rebuilding the gallery.
            showCalendar();
        });
    }

    private void upsertBackgroundBatchSafely(List<WebDavClient.MediaFile> batch) {
        synchronized (deletedUrlsDuringBackgroundSync) {
            ArrayList<WebDavClient.MediaFile> safeItems = new ArrayList<>(batch.size());
            for (WebDavClient.MediaFile item : batch) {
                if (!deletedUrlsDuringBackgroundSync.contains(item.url)) safeItems.add(item);
            }
            if (!safeItems.isEmpty()) indexDatabase.upsertBatchPreservingScanToken(safeItems);
        }
    }

    private static final class SelectedDayFolderSyncResult {
        boolean failed;
        final ArrayList<String> staleUrls = new ArrayList<>();
        final ArrayList<WebDavClient.MediaFile> changedRemoteItems = new ArrayList<>();
        int addedOrUpdated;
    }

    private static final class SelectedDaySyncResult {
        int addedOrUpdated;
        int removed;
        int failedFolders;
        final ArrayList<String> staleUrls = new ArrayList<>();
        final ArrayList<String> changedUrls = new ArrayList<>();

        boolean changed() {
            return addedOrUpdated > 0 || removed > 0;
        }
    }

    private void refreshCalendarAfterAutomaticSync(long interactionVersionAtStart) {
        if (!isFinishing() && !showingViewer
                && userInteractionVersion == interactionVersionAtStart) {
            showCalendar();
        }
    }

    private long startOfLocalDay(long timestamp) {
        java.util.Calendar calendar = java.util.Calendar.getInstance();
        calendar.setTimeInMillis(timestamp);
        calendar.set(java.util.Calendar.HOUR_OF_DAY, 0);
        calendar.set(java.util.Calendar.MINUTE, 0);
        calendar.set(java.util.Calendar.SECOND, 0);
        calendar.set(java.util.Calendar.MILLISECOND, 0);
        return calendar.getTimeInMillis();
    }

    private void showLatestDay() {
        sameDayYearsMode = false;
        if (folderNavigationMode && client != null) {
            currentFolderUrl = client.rootUrl();
            currentFolderName = "Облако Mail.ru";
            folderUrlHistory.clear();
            folderNameHistory.clear();
            cloudFolderEntries.clear();
            cloudFolderMedia.clear();
            loadedCloudFolderUrl = null;
            cloudFolderLoading = false;
            level = 0;
            mediaPage = 0;
            showCalendar();
            return;
        }
        if (restoreSavedGalleryPosition()) {
            showCalendar();
            return;
        }
        filter = "all";
        long latestTimestamp = indexDatabase.getLatestTimestamp(filter);
        if (latestTimestamp > 0L) {
            Calendar latest = Calendar.getInstance();
            latest.setTimeInMillis(latestTimestamp);
            selectedYear = latest.get(Calendar.YEAR);
            selectedMonth = latest.get(Calendar.MONTH) + 1;
            selectedDay = latest.get(Calendar.DAY_OF_MONTH);
            if (indexDatabase.countFilesForDay(
                    selectedYear, selectedMonth, selectedDay, filter) > 0L) {
                level = 3;
            } else if (indexDatabase.countUndatedFiles(filter) > 0L) {
                level = 4;
            } else {
                level = 0;
            }
            mediaPage = 0;
        } else if (indexDatabase.countUndatedFiles(filter) > 0L) {
            level = 4;
            mediaPage = 0;
        } else {
            level = 0;
            media.clear();
        }
        showCalendar();
    }

    private void showProgress(String message) {
        root = newRoot();
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER);
        panel.setPadding(dp(24), dp(24), dp(24), dp(24));
        panel.addView(new ProgressBar(this), new LinearLayout.LayoutParams(dp(54), dp(54)));
        TextView label = text(message, 18, TEXT, true);
        label.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp = matchWrap();
        lp.topMargin = dp(20);
        panel.addView(label, lp);
        pageTitle = label;
        root.addView(panel, new LinearLayout.LayoutParams(-1, -1));
    }

    private void setProgressLabel(String message) {
        if (pageTitle != null) pageTitle.setText(message);
    }

    private View makeScreenshotSearchBanner() {
        screenshotSearchAction = null;
        screenshotSearchNextAction = null;
        screenshotSearchDismissAction = null;
        screenshotSearchStatusView = null;
        screenshotSearchProgressBar = null;
        if (!screenshotSearchRunning && !screenshotSearchFinished && !screenshotSearchFailed) {
            return null;
        }
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(10), dp(7), dp(10), dp(7));
        panel.setBackground(round(0xFF243247, 12));
        LinearLayout.LayoutParams panelLp = matchWrap();
        panelLp.leftMargin = dp(10);
        panelLp.rightMargin = dp(10);
        panelLp.topMargin = dp(6);
        panelLp.bottomMargin = dp(2);

        screenshotSearchStatusView = text(screenshotSearchStatus, 12, TEXT, true);
        panel.addView(screenshotSearchStatusView, matchWrap());

        if (screenshotSearchRunning) {
            screenshotSearchProgressBar = new ProgressBar(
                    this, null, android.R.attr.progressBarStyleHorizontal);
            screenshotSearchProgressBar.setMax(Math.max(1, screenshotSearchProgressMax));
            screenshotSearchProgressBar.setProgress(Math.min(
                    screenshotSearchProgress, Math.max(1, screenshotSearchProgressMax)));
            LinearLayout.LayoutParams progressLp = new LinearLayout.LayoutParams(-1, dp(5));
            progressLp.topMargin = dp(5);
            panel.addView(screenshotSearchProgressBar, progressLp);
            LinearLayout actions = new LinearLayout(this);
            actions.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
            screenshotSearchAction = toolbarAction("Отмена");
            screenshotSearchAction.setTextSize(12);
            actions.addView(screenshotSearchAction, new LinearLayout.LayoutParams(-2, dp(32)));
            screenshotSearchAction.setOnClickListener(v -> cancelScreenshotSearch());
            LinearLayout.LayoutParams actionsLp = matchWrap();
            actionsLp.topMargin = dp(2);
            panel.addView(actions, actionsLp);
        } else {
            LinearLayout actions = new LinearLayout(this);
            actions.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
            if (!screenshotSearchResults.isEmpty()) {
                screenshotSearchAction = toolbarAction(
                        "Открыть найденные (" + screenshotSearchResults.size() + ")");
                screenshotSearchAction.setTextSize(12);
                actions.addView(screenshotSearchAction,
                        new LinearLayout.LayoutParams(-2, dp(32)));
                screenshotSearchAction.setOnClickListener(v -> openScreenshotSearchResults());
            }
            if (screenshotSearchRemainingCandidates > 0 || screenshotSearchFailed) {
                screenshotSearchNextAction = toolbarAction(
                        screenshotSearchFailed ? "Повторить" : "Следующая партия");
                screenshotSearchNextAction.setTextSize(12);
                LinearLayout.LayoutParams nextLp = new LinearLayout.LayoutParams(-2, dp(32));
                nextLp.leftMargin = dp(8);
                actions.addView(screenshotSearchNextAction, nextLp);
                screenshotSearchNextAction.setOnClickListener(v -> startScreenshotSearch());
            }
            screenshotSearchDismissAction = toolbarAction("Скрыть");
            screenshotSearchDismissAction.setTextSize(12);
            LinearLayout.LayoutParams dismissLp = new LinearLayout.LayoutParams(-2, dp(32));
            dismissLp.leftMargin = dp(8);
            actions.addView(screenshotSearchDismissAction, dismissLp);
            screenshotSearchDismissAction.setOnClickListener(v -> dismissScreenshotSearchBanner());
            LinearLayout.LayoutParams actionsLp = matchWrap();
            actionsLp.topMargin = dp(2);
            panel.addView(actions, actionsLp);
        }
        return panel;
    }

    private void updateScreenshotSearchBanner() {
        if (screenshotSearchStatusView != null) {
            screenshotSearchStatusView.setText(screenshotSearchStatus);
        }
        if (screenshotSearchProgressBar != null && screenshotSearchRunning) {
            screenshotSearchProgressBar.setMax(Math.max(1, screenshotSearchProgressMax));
            screenshotSearchProgressBar.setProgress(Math.min(
                    screenshotSearchProgress, Math.max(1, screenshotSearchProgressMax)));
        }
        if (screenshotSearchAction != null && !screenshotSearchRunning) {
            if (!screenshotSearchResults.isEmpty()) {
                screenshotSearchAction.setText(
                        "Открыть найденные (" + screenshotSearchResults.size() + ")");
                screenshotSearchAction.setOnClickListener(v -> openScreenshotSearchResults());
            }
        }
        if (screenshotSearchNextAction != null && !screenshotSearchRunning) {
            screenshotSearchNextAction.setVisibility(
                    screenshotSearchRemainingCandidates > 0 || screenshotSearchFailed
                            ? View.VISIBLE : View.GONE);
            screenshotSearchNextAction.setText(
                    screenshotSearchFailed ? "Повторить" : "Следующая партия");
            screenshotSearchNextAction.setOnClickListener(v -> startScreenshotSearch());
        }
    }

    private void setScreenshotSearchProgress(int current, int max, int found, String message) {
        runOnUiThread(() -> {
            screenshotSearchProgress = Math.max(0, current);
            screenshotSearchProgressMax = Math.max(1, max);
            screenshotSearchFound = Math.max(0, found);
            screenshotSearchStatus = message;
            updateScreenshotSearchBanner();
        });
    }

    private void cancelScreenshotSearch() {
        if (!screenshotSearchRunning) return;
        maintenanceCancelRequested = true;
        screenshotSearchStatus = "Останавливаю поиск…";
        WebDavClient.CancellationToken cancellation = maintenanceCancellation;
        if (cancellation != null) cancellation.cancel();
        updateScreenshotSearchBanner();
    }

    private void dismissScreenshotSearchBanner() {
        screenshotSearchRunning = false;
        screenshotSearchFinished = false;
        screenshotSearchFailed = false;
        screenshotSearchRemainingCandidates = 0;
        screenshotSearchResults.clear();
        screenshotSearchStatus = "";
        screenshotSearchError = "";
        showCalendar();
    }

    private void openScreenshotSearchResults() {
        if (screenshotSearchResults.isEmpty()) return;
        ArrayList<WebDavClient.MediaFile> results = new ArrayList<>(screenshotSearchResults);
        screenshotSearchRunning = false;
        screenshotSearchFinished = false;
        screenshotSearchFailed = false;
        screenshotSearchStatus = "";
        openMaintenanceResultsGallery("Скриншоты", results);
    }

    private void showCalendar() {
        // Only persist the position when the current view actually belongs to the
        // selected day. Date-selection handlers reset the position before changing
        // selectedDay, so the previous day's scroll must not leak into a new date.
        if (!maintenanceGalleryMode && level == 3 && renderedGalleryDayKey != null
                && renderedGalleryDayKey.equals(
                        selectedDaySyncKey(selectedYear, selectedMonth, selectedDay))) {
            persistGalleryPosition();
        }
        viewerOpenRequestToken++;
        clearViewerTransitionOverlay();
        releaseVideoPlayer();
        cancelViewerImageLoad();
        uiHandler.removeCallbacks(delayedVideoThumbnailRunnable);
        thumbnailGeneration++;
        for (Future<?> task : thumbnailTasks.values()) task.cancel(true);
        thumbnailTasks.clear();
        thumbnailLoadsRequested.clear();
        videoThumbnailInFlight = false;
        activeVideoThumbnailUrl = null;
        showingViewer = false;
        clearViewerReferences();
        mediaCardViews.clear();
        mediaSelectionCheckViews.clear();
        mediaThumbnailViews.clear();
        mediaItemsByUrl.clear();
        galleryScrollView = null;
        if (folderNavigationMode || level != 3) {
            lastCompletedSelectedDaySyncKey = null;
        }
        if (level == 3 || level == 4) loadMediaPage();
        else media.clear();
        root = newRoot();
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        screenshotSearchStatusView = null;
        screenshotSearchProgressBar = null;
        screenshotSearchAction = null;
        screenshotSearchDismissAction = null;
        page.addView(makeToolbar());
        View screenshotBanner = makeScreenshotSearchBanner();
        if (screenshotBanner != null) page.addView(screenshotBanner);
        if (!maintenanceGalleryMode) page.addView(makeFilters());
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(
                dp(BuildConfig.IS_MOBILE ? 10 : 18),
                dp(BuildConfig.IS_MOBILE ? 10 : 12),
                dp(BuildConfig.IS_MOBILE ? 10 : 18),
                dp(BuildConfig.IS_MOBILE ? 20 : 28));
        ScrollView scroll = new ScrollView(this);
        galleryScrollView = scroll;
        scroll.setFillViewport(false);
        scroll.setOnScrollChangeListener((View view, int scrollX, int scrollY,
                                          int oldScrollX, int oldScrollY) ->
                scheduleVisibleThumbnailLoads());
        scroll.addView(content);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(page, new LinearLayout.LayoutParams(-1, -1));
        renderCalendarLevel();
        restoreGalleryPosition();
        // On mobile, the newly created ScrollView is still at Y=0 here.
        // Persisting now would overwrite the saved offset before the restore runs.
        // The restored offset is persisted from the first layout callback instead.
        if (!maintenanceGalleryMode && (!BuildConfig.IS_MOBILE || level != 3)) {
            persistGalleryPosition();
        }
        renderedGalleryDayKey = level == 3
                ? selectedDaySyncKey(selectedYear, selectedMonth, selectedDay) : null;
        scheduleVisibleThumbnailLoads();
        // The gallery is already visible from SQLite. Reconcile this day without
        // keeping the user on a synchronization/progress screen.
        if (!maintenanceGalleryMode) scheduleSelectedDaySync();
    }

    private boolean restoreSavedGalleryPosition() {
        SharedPreferences preferences = getPreferences(Context.MODE_PRIVATE);
        int year = preferences.getInt("last_gallery_year", 0);
        int month = preferences.getInt("last_gallery_month", 0);
        int day = preferences.getInt("last_gallery_day", 0);
        if (year <= 0 || month < 1 || month > 12 || day < 1 || day > 31) return false;

        filter = preferences.getString("last_gallery_filter", "all");
        selectedYear = year;
        selectedMonth = month;
        selectedDay = day;
        level = 3;
        mediaPage = Math.max(0, preferences.getInt("last_gallery_page", 0));
        galleryScrollY = Math.max(0, preferences.getInt("last_gallery_scroll_y", 0));
        galleryFocusUrl = preferences.getString("last_gallery_focus_url", null);

        if (indexDatabase.countFilesForDay(
                selectedYear, selectedMonth, selectedDay, filter) <= 0L) {
            galleryFocusUrl = null;
            mediaPage = 0;
            galleryScrollY = 0;
            return false;
        }
        return true;
    }

    private void persistGalleryPosition() {
        if (maintenanceGalleryMode) {
            if (galleryScrollView != null) maintenanceGalleryScrollY = galleryScrollView.getScrollY();
            return;
        }
        if (folderNavigationMode || level == 6) return;
        if (galleryScrollView != null && level == 3) {
            galleryScrollY = galleryScrollView.getScrollY();
        }
        if (selectedYear <= 0 || selectedMonth <= 0 || selectedDay <= 0) return;

        String focusUrl = showingViewer && currentViewer != null
                ? currentViewer.url : galleryFocusUrl;
        SharedPreferences.Editor editor = getPreferences(Context.MODE_PRIVATE).edit()
                .putInt("last_gallery_year", selectedYear)
                .putInt("last_gallery_month", selectedMonth)
                .putInt("last_gallery_day", selectedDay)
                .putString("last_gallery_filter", filter)
                .putInt("last_gallery_page", mediaPage)
                .putInt("last_gallery_scroll_y", galleryScrollY);
        if (focusUrl != null) editor.putString("last_gallery_focus_url", focusUrl);
        editor.apply();
    }

    private void rememberGalleryState(String url) {
        if (maintenanceGalleryMode) {
            if (galleryScrollView != null) maintenanceGalleryScrollY = galleryScrollView.getScrollY();
            if (url != null) maintenanceGalleryFocusUrl = url;
            return;
        }
        if (galleryScrollView != null && level == 3) {
            galleryScrollY = galleryScrollView.getScrollY();
        }
        if (url != null) galleryFocusUrl = url;
        persistGalleryPosition();
    }

    private void restoreGalleryPosition() {
        if (galleryScrollView == null || (!maintenanceGalleryMode && level != 3)
                || (maintenanceGalleryMode && level != 4)) return;
        ScrollView expectedScroll = galleryScrollView;
        expectedScroll.getViewTreeObserver().addOnGlobalLayoutListener(
                new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
                    @Override public void onGlobalLayout() {
                        android.view.ViewTreeObserver observer = expectedScroll.getViewTreeObserver();
                        if (observer.isAlive()) observer.removeOnGlobalLayoutListener(this);
                        if (galleryScrollView != expectedScroll || content == null) return;
                        int maxScroll = Math.max(0, content.getHeight() - expectedScroll.getHeight());
                        int savedScroll = maintenanceGalleryMode ? maintenanceGalleryScrollY : galleryScrollY;
                        expectedScroll.scrollTo(0, Math.min(savedScroll, maxScroll));
                        String focusUrl = maintenanceGalleryMode ? maintenanceGalleryFocusUrl : galleryFocusUrl;
                        View target = focusUrl == null ? null : mediaCardViews.get(focusUrl);
                        if (target == null && !media.isEmpty()) target = mediaCardViews.get(media.get(0).url);
                        if (target != null) target.requestFocus();
                        if (maintenanceGalleryMode) maintenanceGalleryScrollY = expectedScroll.getScrollY();
                        else if (BuildConfig.IS_MOBILE) persistGalleryPosition();
                    }
                });
    }

    private void openMaintenanceResultsGallery(String title, List<WebDavClient.MediaFile> results) {
        if (results == null || results.isEmpty()) return;
        if (!folderNavigationMode && level == 3 && galleryScrollView != null) {
            galleryScrollY = galleryScrollView.getScrollY();
        }
        maintenanceGalleryPreviousLevel = level;
        maintenanceGalleryPreviousPage = mediaPage;
        maintenanceGalleryPreviousYear = selectedYear;
        maintenanceGalleryPreviousMonth = selectedMonth;
        maintenanceGalleryPreviousDay = selectedDay;
        maintenanceGalleryPreviousFilter = filter;
        maintenanceGalleryPreviousFolderMode = folderNavigationMode;
        maintenanceGalleryPreviousSameDayMode = sameDayYearsMode;
        maintenanceGalleryPreviousSelection = new HashSet<>(selected);
        maintenanceGalleryItems.clear();
        HashSet<String> seen = new HashSet<>();
        for (WebDavClient.MediaFile item : results) {
            if (item == null || item.url == null || !seen.add(item.url)) continue;
            maintenanceGalleryItems.add(item);
            if (maintenanceGalleryItems.size() >= MAX_MAINTENANCE_REVIEW_ITEMS) break;
        }
        if (maintenanceGalleryItems.isEmpty()) return;
        maintenanceGalleryMode = true;
        maintenanceGalleryTitle = title + " (" + maintenanceGalleryItems.size() + ")";
        maintenanceGalleryScrollY = 0;
        maintenanceGalleryFocusUrl = null;
        folderNavigationMode = false;
        sameDayYearsMode = false;
        level = 4;
        mediaPage = 0;
        filter = "all";
        selected.clear();
        showCalendar();
    }

    private void exitMaintenanceResultsGallery() {
        if (!maintenanceGalleryMode) return;
        maintenanceGalleryMode = false;
        maintenanceGalleryTitle = "";
        maintenanceGalleryItems.clear();
        selected.clear();
        selected.addAll(maintenanceGalleryPreviousSelection);
        folderNavigationMode = maintenanceGalleryPreviousFolderMode;
        sameDayYearsMode = maintenanceGalleryPreviousSameDayMode;
        level = maintenanceGalleryPreviousLevel;
        mediaPage = maintenanceGalleryPreviousPage;
        selectedYear = maintenanceGalleryPreviousYear;
        selectedMonth = maintenanceGalleryPreviousMonth;
        selectedDay = maintenanceGalleryPreviousDay;
        filter = maintenanceGalleryPreviousFilter;
        maintenanceGalleryScrollY = 0;
        maintenanceGalleryFocusUrl = null;
        showCalendar();
    }



    private void returnToGallery() {
        if (currentViewer != null) rememberGalleryState(currentViewer.url);
        stopSlideshow();
        showCalendar();
    }

    private LinearLayout makeToolbar() {
        selectionDownloadAction = null;
        selectionDeleteAction = null;
        selectionAllAction = null;
        if (BuildConfig.IS_MOBILE) return makeMobileToolbar();

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(16), dp(8), dp(16), dp(8));
        bar.setBackgroundColor(PANEL);
        if (level > 0) {
            TextView back = text("‹", 34, TEXT, true);
            back.setGravity(Gravity.CENTER);
            back.setFocusable(true);
            applyFocusStyle(back, PANEL, 0xFF315783, 10);
            bar.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
            back.setOnClickListener(v -> navigateCalendarBack());
        }
        TextView title = text(levelTitle(), 21, TEXT, true);
        title.setSingleLine(true);
        title.setGravity(Gravity.CENTER_VERTICAL);
        bar.addView(title, new LinearLayout.LayoutParams(0, dp(48), 1));

        selectionDownloadAction = toolbarAction("↓ Скачать");
        selectionDownloadAction.setTextSize(12);
        bar.addView(selectionDownloadAction);
        selectionDownloadAction.setOnClickListener(v -> downloadSelectedMedia());

        selectionDeleteAction = toolbarAction("Удалить (0)");
        bar.addView(selectionDeleteAction);
        selectionDeleteAction.setOnClickListener(v -> confirmDelete(new ArrayList<>(selected)));
        if (maintenanceGalleryMode) {
            selectionAllAction = toolbarAction("Выбрать все");
            selectionAllAction.setTextSize(12);
            bar.addView(selectionAllAction);
            selectionAllAction.setOnClickListener(v -> toggleSelectAllMaintenanceResults());
        }
        updateSelectionToolbar();

        if (!maintenanceGalleryMode) {
        TextView navigationMode = toolbarIconAction(
                folderNavigationMode ? "▦" : "📁",
                folderNavigationMode ? "Перейти к годам" : "Перейти к папкам",
                22, false);
        LinearLayout.LayoutParams modeLp = new LinearLayout.LayoutParams(dp(42), dp(40));
        modeLp.leftMargin = dp(6);
        bar.addView(navigationMode, modeLp);
        navigationMode.setOnClickListener(v -> toggleNavigationMode());

        if (folderNavigationMode) {
            TextView createFolder = toolbarIconAction("＋", "Создать папку", 20, false);
            LinearLayout.LayoutParams createLp = new LinearLayout.LayoutParams(dp(42), dp(40));
            createLp.leftMargin = dp(4);
            bar.addView(createFolder, createLp);
            createFolder.setOnClickListener(v -> showCreateFolderDialog());

            TextView uploadFiles = toolbarIconAction("↑", "Загрузить фото и видео", 20, false);
            LinearLayout.LayoutParams uploadLp = new LinearLayout.LayoutParams(dp(42), dp(40));
            uploadLp.leftMargin = dp(4);
            bar.addView(uploadFiles, uploadLp);
            uploadFiles.setOnClickListener(v -> chooseFilesForUpload());
        }

        if (!folderNavigationMode) {
            TextView sameDay = toolbarIconAction("📅",
                    sameDayYearsMode ? "Выбрать другую дату" : "В этот день", 18, false);
            LinearLayout.LayoutParams sameDayLp = new LinearLayout.LayoutParams(dp(42), dp(40));
            sameDayLp.leftMargin = dp(6);
            bar.addView(sameDay, sameDayLp);
            sameDay.setOnClickListener(v -> {
                if (sameDayYearsMode) showSameDayDatePicker();
                else openSameDay();
            });
        }

        TextView settings = toolbarIconAction("⚙", "Настройки", 18, false);
        LinearLayout.LayoutParams settingsLp = new LinearLayout.LayoutParams(dp(42), dp(40));
        settingsLp.leftMargin = dp(6);
        bar.addView(settings, settingsLp);
        settings.setOnClickListener(v -> showSettingsDialog());
        }

        return bar;
    }

    private LinearLayout makeMobileToolbar() {
        selectionDownloadAction = null;
        selectionDeleteAction = null;
        selectionAllAction = null;
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setPadding(dp(12), dp(7), dp(12), dp(8));
        bar.setBackgroundColor(PANEL);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        if (level > 0) {
            TextView back = toolbarAction("‹");
            back.setTextSize(27);
            back.setPadding(0, 0, 0, dp(2));
            back.setContentDescription("Назад");
            header.addView(back, new LinearLayout.LayoutParams(dp(40), dp(40)));
            back.setOnClickListener(v -> navigateCalendarBack());
        }

        TextView title = text(level == 0 && !folderNavigationMode
                        ? galleryFolderName : levelTitle(),
                18, TEXT, true);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setPadding(dp(4), 0, dp(4), 0);
        header.addView(title, new LinearLayout.LayoutParams(0, dp(40), 1f));
        bar.addView(header, new LinearLayout.LayoutParams(-1, dp(40)));

        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams actionsLp = new LinearLayout.LayoutParams(-1, dp(38));
        actionsLp.topMargin = dp(5);
        selectionDownloadAction = mobileToolbarAction("↓ Скачать");
        addMobileToolbarAction(actions, selectionDownloadAction, 0.9f);
        selectionDownloadAction.setOnClickListener(v -> downloadSelectedMedia());

        selectionDeleteAction = mobileToolbarAction("Удалить (0)");
        addMobileToolbarAction(actions, selectionDeleteAction, 1.1f);
        selectionDeleteAction.setOnClickListener(v -> confirmDelete(new ArrayList<>(selected)));
        if (maintenanceGalleryMode) {
            selectionAllAction = mobileToolbarAction("Выбрать все");
            addMobileToolbarAction(actions, selectionAllAction, 0.9f);
            selectionAllAction.setOnClickListener(v -> toggleSelectAllMaintenanceResults());
        }
        updateSelectionToolbar();

        if (!maintenanceGalleryMode) {
        TextView navigationMode = mobileToolbarIcon(
                folderNavigationMode ? "▦" : "📁",
                folderNavigationMode ? "Перейти к годам" : "Перейти к папкам", false);
        addMobileToolbarIcon(actions, navigationMode, false);
        navigationMode.setOnClickListener(v -> toggleNavigationMode());

        if (folderNavigationMode) {
            TextView createFolder = mobileToolbarIcon("＋", "Создать папку", false);
            addMobileToolbarIcon(actions, createFolder, false);
            createFolder.setOnClickListener(v -> showCreateFolderDialog());

            TextView uploadFiles = mobileToolbarIcon("↑", "Загрузить фото и видео", false);
            addMobileToolbarIcon(actions, uploadFiles, false);
            uploadFiles.setOnClickListener(v -> chooseFilesForUpload());
        }

        if (!folderNavigationMode) {
            TextView sameDay = mobileToolbarIcon("📅",
                    sameDayYearsMode ? "Выбрать другую дату" : "В этот день", false);
            addMobileToolbarIcon(actions, sameDay, false);
            sameDay.setOnClickListener(v -> {
                if (sameDayYearsMode) showSameDayDatePicker();
                else openSameDay();
            });
        }

        TextView settings = mobileToolbarIcon("⚙", "Настройки", false);
        addMobileToolbarIcon(actions, settings, false);
        settings.setOnClickListener(v -> showSettingsDialog());
        }

        bar.addView(actions, actionsLp);
        return bar;
    }

    private void updateSelectionToolbar() {
        boolean hasSelection = !selected.isEmpty();
        boolean showDownload = !maintenanceGalleryMode && hasSelection &&
                (level == 3 || level == 4 ||
                        (folderNavigationMode && (level == 0 || level == 5)));

        if (selectionDownloadAction != null) {
            selectionDownloadAction.setVisibility(showDownload ? View.VISIBLE : View.GONE);
        }
        if (selectionDeleteAction != null) {
            selectionDeleteAction.setText("Удалить (" + selected.size() + ")");
            selectionDeleteAction.setVisibility(hasSelection ? View.VISIBLE : View.GONE);
        }
        if (selectionAllAction != null) {
            boolean allSelected = maintenanceGalleryMode && !maintenanceGalleryItems.isEmpty()
                    && selected.containsAll(maintenanceGalleryUrls());
            selectionAllAction.setText(allSelected ? "Снять все" : "Выбрать все");
            selectionAllAction.setVisibility(maintenanceGalleryMode ? View.VISIBLE : View.GONE);
        }
    }

    private ArrayList<String> maintenanceGalleryUrls() {
        ArrayList<String> urls = new ArrayList<>(maintenanceGalleryItems.size());
        for (WebDavClient.MediaFile item : maintenanceGalleryItems) urls.add(item.url);
        return urls;
    }

    private void toggleSelectAllMaintenanceResults() {
        if (!maintenanceGalleryMode || maintenanceGalleryItems.isEmpty()) return;
        if (selected.containsAll(maintenanceGalleryUrls())) selected.clear();
        else selected.addAll(maintenanceGalleryUrls());
        for (WebDavClient.MediaFile item : media) updateMediaCardSelectionUi(item);
        updateSelectionToolbar();
    }

    private TextView mobileToolbarIcon(String glyph, String description, boolean circular) {
        TextView view = toolbarAction(glyph);
        view.setTextSize(circular ? 21 : 18);
        view.setGravity(Gravity.CENTER);
        view.setPadding(0, 0, 0, 0);
        view.setContentDescription(description);
        if (circular) {
            GradientDrawable circle = round(0xFF35465F, 99);
            circle.setStroke(dp(1), 0xFF60728B);
            view.setBackground(circle);
        }
        return view;
    }

    private void addMobileToolbarIcon(LinearLayout row, TextView action, boolean circular) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(38), dp(38));
        params.leftMargin = dp(2);
        params.rightMargin = dp(2);
        row.addView(action, params);
    }

    private TextView mobileToolbarAction(String value) {
        TextView view = toolbarAction(value);
        view.setTextSize(11);
        view.setSingleLine(true);
        view.setEllipsize(android.text.TextUtils.TruncateAt.END);
        view.setMinWidth(0);
        view.setPadding(dp(4), dp(6), dp(4), dp(6));
        return view;
    }

    private void addMobileToolbarAction(LinearLayout row, TextView action, float weight) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(38), weight);
        params.leftMargin = dp(2);
        params.rightMargin = dp(2);
        row.addView(action, params);
    }

    private TextView toolbarIconAction(String glyph, String description,
                                       int textSize, boolean circular) {
        TextView view = toolbarAction(glyph);
        view.setTextSize(textSize);
        view.setGravity(Gravity.CENTER);
        view.setPadding(0, 0, 0, 0);
        view.setContentDescription(description);
        if (circular) {
            GradientDrawable circle = round(0xFF35465F, 99);
            circle.setStroke(dp(1), 0xFF60728B);
            view.setBackground(circle);
        }
        return view;
    }

    private LinearLayout makeFilters() {
        LinearLayout row = new LinearLayout(this);
        row.setPadding(
                dp(BuildConfig.IS_MOBILE ? 12 : 14),
                dp(BuildConfig.IS_MOBILE ? 8 : 10),
                dp(BuildConfig.IS_MOBILE ? 12 : 14),
                dp(BuildConfig.IS_MOBILE ? 5 : 6));
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(filterButton("Все", "all"));
        row.addView(filterButton("Фото", "photos"));
        row.addView(filterButton("Видео", "videos"));
        return row;
    }

    private TextView filterButton(String label, String value) {
        TextView view = text(label, BuildConfig.IS_MOBILE ? 14 : 15,
                filter.equals(value) ? TEXT : MUTED, true);
        view.setGravity(Gravity.CENTER);
        view.setPadding(
                dp(BuildConfig.IS_MOBILE ? 15 : 18),
                dp(BuildConfig.IS_MOBILE ? 8 : 10),
                dp(BuildConfig.IS_MOBILE ? 15 : 18),
                dp(BuildConfig.IS_MOBILE ? 8 : 10));
        if (BuildConfig.IS_MOBILE) view.setMinHeight(dp(38));
        view.setBackground(round(filter.equals(value) ? ACCENT : PANEL, 18));
        view.setFocusable(true);
        applyFocusStyle(view,
                filter.equals(value) ? ACCENT : PANEL,
                filter.equals(value) ? 0xFF347DD0 : 0xFF315783,
                18);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = dp(9);
        view.setLayoutParams(lp);
        view.setOnClickListener(v -> {
            filter = value;
            selected.clear();
            mediaPage = 0;
            galleryFocusUrl = null;
            galleryScrollY = 0;
            showCalendar();
        });
        return view;
    }

    private void openSameDay() {
        Calendar today = Calendar.getInstance();
        sameDayMonth = today.get(Calendar.MONTH) + 1;
        sameDayDay = today.get(Calendar.DAY_OF_MONTH);
        selectedMonth = sameDayMonth;
        selectedDay = sameDayDay;
        sameDayYearsMode = true;
        selected.clear();
        mediaPage = 0;
        galleryFocusUrl = null;
        galleryScrollY = 0;
        level = 6;
        showCalendar();
    }

    private Calendar createSameDayPickerInitialDate() {
        Calendar initial = Calendar.getInstance();
        int month = sameDayMonth >= 1 && sameDayMonth <= 12
                ? sameDayMonth - 1 : initial.get(Calendar.MONTH);
        int desiredDay = sameDayDay > 0 ? sameDayDay : initial.get(Calendar.DAY_OF_MONTH);
        int year = initial.get(Calendar.YEAR);

        Calendar candidate = Calendar.getInstance();
        candidate.clear();
        candidate.set(year, month, 1, 12, 0, 0);
        while (desiredDay > candidate.getActualMaximum(Calendar.DAY_OF_MONTH) && year > 1900) {
            year--;
            candidate.clear();
            candidate.set(year, month, 1, 12, 0, 0);
        }
        candidate.set(Calendar.DAY_OF_MONTH,
                Math.min(desiredDay, candidate.getActualMaximum(Calendar.DAY_OF_MONTH)));
        candidate.set(Calendar.MILLISECOND, 0);
        return candidate;
    }

    private void showSameDayDatePicker() {
        if (!sameDayYearsMode || folderNavigationMode) {
            openSameDay();
            return;
        }

        Calendar initial = createSameDayPickerInitialDate();
        if (BuildConfig.IS_MOBILE) {
            DatePickerDialog picker = new DatePickerDialog(this,
                    (view, year, month, dayOfMonth) ->
                            applySameDayDate(month + 1, dayOfMonth),
                    initial.get(Calendar.YEAR),
                    initial.get(Calendar.MONTH),
                    initial.get(Calendar.DAY_OF_MONTH));
            picker.setTitle("Выбрать дату для просмотра по годам");
            picker.show();
            return;
        }

        // Android TV gets a remote-friendly month grid with large focusable day
        // cells. Separate month/year controls avoid the tiny spinner targets
        // commonly used by the platform date picker.
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        Calendar displayedMonth = (Calendar) initial.clone();
        displayedMonth.set(Calendar.DAY_OF_MONTH, 1);
        ScrollView pickerScroll = new ScrollView(this);
        pickerScroll.setFillViewport(true);
        pickerScroll.setVerticalScrollBarEnabled(true);
        pickerScroll.addView(panel);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Выбрать дату")
                .setView(pickerScroll)
                .setNegativeButton("Отмена", null)
                .create();
        // Populate before showing so the dialog measures its full calendar grid
        // on the first frame and the remote can focus a real day cell immediately.
        renderTvSameDayDatePicker(panel, displayedMonth, dialog);
        dialog.show();
        if (dialog.getWindow() != null) {
            int screenWidth = getResources().getDisplayMetrics().widthPixels;
            int screenHeight = getResources().getDisplayMetrics().heightPixels;
            int dialogWidth = Math.min(screenWidth - dp(80), dp(900));
            int dialogHeight = Math.min(screenHeight - dp(120), dp(660));
            dialog.getWindow().setLayout(dialogWidth, dialogHeight);
        }
    }

    private void applySameDayDate(int month, int day) {
        if (month < 1 || month > 12 || day < 1 || day > 31) return;
        sameDayMonth = month;
        sameDayDay = day;
        selectedMonth = month;
        selectedDay = day;
        selectedYear = 0;
        sameDayYearsMode = true;
        selected.clear();
        mediaPage = 0;
        galleryFocusUrl = null;
        galleryScrollY = 0;
        level = 6;
        showCalendar();
    }

    private void renderTvSameDayDatePicker(LinearLayout panel,
                                           Calendar displayedMonth,
                                           AlertDialog dialog) {
        panel.removeAllViews();
        panel.setPadding(dp(12), dp(8), dp(12), dp(12));

        LinearLayout monthRow = new LinearLayout(this);
        monthRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView previousMonth = toolbarAction("‹ МЕСЯЦ");
        previousMonth.setTextSize(13);
        monthRow.addView(previousMonth, new LinearLayout.LayoutParams(dp(112), dp(48)));
        TextView monthTitle = text(monthName(displayedMonth.get(Calendar.MONTH) + 1)
                        + " " + displayedMonth.get(Calendar.YEAR),
                19, TEXT, true);
        monthTitle.setGravity(Gravity.CENTER);
        monthRow.addView(monthTitle, new LinearLayout.LayoutParams(0, dp(48), 1f));
        TextView nextMonth = toolbarAction("МЕСЯЦ ›");
        nextMonth.setTextSize(13);
        monthRow.addView(nextMonth, new LinearLayout.LayoutParams(dp(112), dp(48)));
        panel.addView(monthRow, matchWrap());

        previousMonth.setOnClickListener(v -> {
            displayedMonth.add(Calendar.MONTH, -1);
            renderTvSameDayDatePicker(panel, displayedMonth, dialog);
        });
        nextMonth.setOnClickListener(v -> {
            displayedMonth.add(Calendar.MONTH, 1);
            renderTvSameDayDatePicker(panel, displayedMonth, dialog);
        });

        LinearLayout yearRow = new LinearLayout(this);
        yearRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams yearRowLp = matchWrap();
        yearRowLp.topMargin = dp(6);
        yearRowLp.bottomMargin = dp(8);
        TextView previousYear = toolbarAction("− ГОД");
        previousYear.setTextSize(13);
        yearRow.addView(previousYear, new LinearLayout.LayoutParams(dp(112), dp(44)));
        TextView yearTitle = text("ГОД " + displayedMonth.get(Calendar.YEAR),
                16, MUTED, true);
        yearTitle.setGravity(Gravity.CENTER);
        yearRow.addView(yearTitle, new LinearLayout.LayoutParams(0, dp(44), 1f));
        TextView nextYear = toolbarAction("+ ГОД");
        nextYear.setTextSize(13);
        yearRow.addView(nextYear, new LinearLayout.LayoutParams(dp(112), dp(44)));
        panel.addView(yearRow, yearRowLp);

        previousYear.setOnClickListener(v -> {
            displayedMonth.add(Calendar.YEAR, -1);
            renderTvSameDayDatePicker(panel, displayedMonth, dialog);
        });
        nextYear.setOnClickListener(v -> {
            displayedMonth.add(Calendar.YEAR, 1);
            renderTvSameDayDatePicker(panel, displayedMonth, dialog);
        });

        TextView today = toolbarAction("Сегодня");
        today.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams todayLp = new LinearLayout.LayoutParams(-1, dp(40));
        todayLp.bottomMargin = dp(8);
        panel.addView(today, todayLp);
        today.setOnClickListener(v -> {
            Calendar now = Calendar.getInstance();
            dialog.dismiss();
            applySameDayDate(now.get(Calendar.MONTH) + 1, now.get(Calendar.DAY_OF_MONTH));
        });

        String[] weekdays = {"ПН", "ВТ", "СР", "ЧТ", "ПТ", "СБ", "ВС"};
        LinearLayout weekdayRow = new LinearLayout(this);
        weekdayRow.setGravity(Gravity.CENTER_VERTICAL);
        for (String weekday : weekdays) {
            TextView label = text(weekday, 13, MUTED, true);
            label.setGravity(Gravity.CENTER);
            weekdayRow.addView(label, new LinearLayout.LayoutParams(0, dp(30), 1f));
        }
        panel.addView(weekdayRow, matchWrap());

        Calendar firstDay = (Calendar) displayedMonth.clone();
        firstDay.set(Calendar.DAY_OF_MONTH, 1);
        int offset = (firstDay.get(Calendar.DAY_OF_WEEK) + 5) % 7;
        int daysInMonth = firstDay.getActualMaximum(Calendar.DAY_OF_MONTH);
        int initialFocusDay = 1;
        if (displayedMonth.get(Calendar.MONTH) == sameDayMonth - 1
                && sameDayDay >= 1 && sameDayDay <= daysInMonth) {
            initialFocusDay = sameDayDay;
        }

        TextView initialFocus = null;
        int dayNumber = 1;
        for (int week = 0; week < 6; week++) {
            LinearLayout weekRow = new LinearLayout(this);
            weekRow.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams weekLp = matchWrap();
            weekLp.topMargin = dp(3);
            for (int column = 0; column < 7; column++) {
                int cell = week * 7 + column;
                LinearLayout.LayoutParams cellLp =
                        new LinearLayout.LayoutParams(0, dp(54), 1f);
                cellLp.leftMargin = dp(2);
                cellLp.rightMargin = dp(2);
                if (cell < offset || dayNumber > daysInMonth) {
                    weekRow.addView(new View(this), cellLp);
                    continue;
                }

                final int selectedDay = dayNumber++;
                TextView dayCell = text(String.valueOf(selectedDay), 20, TEXT, true);
                dayCell.setGravity(Gravity.CENTER);
                dayCell.setBackground(round(
                        displayedMonth.get(Calendar.MONTH) == sameDayMonth - 1
                                && selectedDay == sameDayDay ? ACCENT : PANEL, 9));
                dayCell.setFocusable(true);
                dayCell.setClickable(true);
                applyFocusStyle(dayCell,
                        displayedMonth.get(Calendar.MONTH) == sameDayMonth - 1
                                && selectedDay == sameDayDay ? ACCENT : PANEL,
                        0xFF347DD0, 9);
                dayCell.setContentDescription(selectedDay + " "
                        + monthName(displayedMonth.get(Calendar.MONTH) + 1) + " "
                        + displayedMonth.get(Calendar.YEAR));
                dayCell.setOnClickListener(v -> {
                    int selectedMonth = displayedMonth.get(Calendar.MONTH) + 1;
                    dialog.dismiss();
                    applySameDayDate(selectedMonth, selectedDay);
                });
                weekRow.addView(dayCell, cellLp);
                if (selectedDay == initialFocusDay) initialFocus = dayCell;
            }
            panel.addView(weekRow, weekLp);
        }

        if (initialFocus != null) {
            TextView focusTarget = initialFocus;
            focusTarget.post(focusTarget::requestFocus);
        } else {
            previousMonth.post(previousMonth::requestFocus);
        }
    }

    private void renderCalendarLevel() {
        content.removeAllViews();
        if (maintenanceGalleryMode) {
            TextView summary = text("Найдено файлов: " + maintenanceGalleryItems.size()
                    + " • максимум 100 за один поиск. Удерживай фото, чтобы отметить; можно выбрать все или только нужные.",
                    BuildConfig.IS_MOBILE ? 13 : 16, MUTED, false);
            LinearLayout.LayoutParams summaryLp = matchWrap();
            summaryLp.bottomMargin = dp(8);
            content.addView(summary, summaryLp);
            renderMedia();
            return;
        }
        if (folderNavigationMode) { renderCloudFolderContents(); return; }
        if (level == 6) { renderSameDayYears(); return; }
        if (level == 0 || level == 3) renderUndatedEntry();
        if (level == 0) renderYears(indexDatabase.getYearCounts(filter));
        else if (level == 1) renderMonths(indexDatabase.getMonthCounts(selectedYear, filter));
        else if (level == 2) renderDays(indexDatabase.getDayCounts(selectedYear, selectedMonth, filter));
        else renderMedia();
    }



    private void renderSameDayYears() {
        String dateLabel = sameDayDay + " " + monthName(sameDayMonth);
        TextView heading = text("Снимки на " + dateLabel + " из разных лет",
                BuildConfig.IS_MOBILE ? 15 : 18, MUTED, true);
        LinearLayout.LayoutParams headingLp = matchWrap();
        headingLp.bottomMargin = dp(10);
        content.addView(heading, headingLp);

        Map<Integer, Long> yearCounts =
                indexDatabase.getSameDayYearCounts(sameDayMonth, sameDayDay, filter);
        ArrayList<View> cards = new ArrayList<>();
        for (Map.Entry<Integer, Long> entry : yearCounts.entrySet()) {
            final int year = entry.getKey();
            long count = entry.getValue();
            TextView card = calendarCard(
                    sameDayDay + " " + monthName(sameDayMonth) + " " + year + " года",
                    count + " файлов • открыть");
            card.setOnClickListener(v -> {
                selected.clear();
                selectedYear = year;
                selectedMonth = sameDayMonth;
                selectedDay = sameDayDay;
                sameDayYearsMode = true;
                level = 3;
                mediaPage = 0;
                galleryFocusUrl = null;
                galleryScrollY = 0;
                showCalendar();
            });
            cards.add(card);
        }

        if (cards.isEmpty()) {
            content.addView(text("На " + dateLabel +
                    " в архиве нет фотографий или видео за другие годы.",
                    17, MUTED, false));
        } else {
            addGrid(cards, BuildConfig.IS_MOBILE ? 2 : 3, false);
        }
    }

    private void renderCloudFolderContents() {
        content.removeAllViews();
        if (client == null) {
            content.addView(text("Сначала подключись к облаку Mail.ru.", 17, MUTED, false));
            return;
        }
        if (currentFolderUrl == null) currentFolderUrl = client.rootUrl();

        if (cloudFolderLoading) {
            TextView loading = text("Загружаю содержимое папки…", 17, MUTED, false);
            loading.setGravity(Gravity.CENTER);
            content.addView(loading, matchWrap());
            return;
        }
        if (!currentFolderUrl.equals(loadedCloudFolderUrl)) {
            loadCurrentCloudFolder();
            return;
        }

        ArrayList<View> folders = new ArrayList<>();
        for (WebDavClient.CloudEntry entry : cloudFolderEntries) {
            if (!entry.directory) continue;
            folders.add(cloudFolderCard(entry));
        }
        if (!folders.isEmpty()) {
            TextView heading = text("Папки (" + folders.size() + ")", 14, MUTED, true);
            LinearLayout.LayoutParams headingLp = matchWrap();
            headingLp.bottomMargin = dp(8);
            content.addView(heading, headingLp);
            addGrid(folders, BuildConfig.IS_MOBILE ? 2 : 4, false);
        }

        cloudFolderMedia.clear();
        for (WebDavClient.CloudEntry entry : cloudFolderEntries) {
            if (entry.directory) continue;
            if ("photos".equals(filter) && entry.video) continue;
            if ("videos".equals(filter) && !entry.video) continue;
            cloudFolderMedia.add(new WebDavClient.MediaFile(
                    entry.url, entry.name, entry.video, entry.size,
                    entry.modifiedAt, 0L, entry.createdAt, ""));
        }

        loadCloudFolderMediaPage();
        if (!media.isEmpty()) {
            TextView heading = text("Файлы • сначала новые", 14, MUTED, true);
            LinearLayout.LayoutParams headingLp = matchWrap();
            headingLp.topMargin = dp(8);
            headingLp.bottomMargin = dp(8);
            content.addView(heading, headingLp);
            ArrayList<View> cards = new ArrayList<>();
            for (WebDavClient.MediaFile item : media) cards.add(mediaCard(item));
            addGrid(cards, BuildConfig.IS_MOBILE ? 3 : 4, false);
        }

        if (hasMoreMedia) {
            TextView more = calendarCard("Показать ещё", "Следующие " + MEDIA_PAGE_SIZE + " файлов");
            more.setOnClickListener(v -> {
                mediaPage++;
                showCalendar();
            });
            LinearLayout.LayoutParams moreLp = matchWrap();
            moreLp.topMargin = dp(8);
            content.addView(more, moreLp);
        }

        if (folders.isEmpty() && cloudFolderMedia.isEmpty()) {
            content.addView(text("В этой папке нет фотографий, видео или вложенных папок.",
                    17, MUTED, false));
            if (BuildConfig.IS_MOBILE && cloudFolderEntries.isEmpty()
                    && !isCurrentCloudRoot() && !folderUrlHistory.isEmpty()) {
                TextView deleteFolder = calendarCard("Удалить пустую папку", currentFolderName);
                deleteFolder.setOnClickListener(v -> confirmDeleteCurrentEmptyFolder());
                LinearLayout.LayoutParams deleteLp = matchWrap();
                deleteLp.topMargin = dp(12);
                content.addView(deleteFolder, deleteLp);
            }
        }
    }

    private boolean isCurrentCloudRoot() {
        return client == null || currentFolderUrl == null
                || currentFolderUrl.equals(client.rootUrl());
    }

    private void confirmDeleteCurrentEmptyFolder() {
        if (!BuildConfig.IS_MOBILE || client == null || isCurrentCloudRoot()
                || folderUrlHistory.isEmpty()) return;
        final String target = currentFolderUrl;
        final String parent = folderUrlHistory.get(folderUrlHistory.size() - 1);
        final String deletedName = currentFolderName;
        new AlertDialog.Builder(this)
                .setTitle("Удалить пустую папку?")
                .setMessage("Папка «" + deletedName + "» будет удалена из облака. Удалить можно только действительно пустую папку.")
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Удалить", (dialog, which) -> {
                    showProgress("Проверяю папку и удаляю…");
                    worker.execute(() -> {
                        String failure = null;
                        try {
                            client.deleteEmptyFolder(parent, target);
                        } catch (Exception exception) {
                            failure = exception.getMessage();
                            if (failure == null || failure.trim().isEmpty()) failure = "ошибка WebDAV";
                        }
                        final String error = failure;
                        runOnUiThread(() -> {
                            if (isFinishing()) return;
                            if (error == null) {
                                currentFolderUrl = folderUrlHistory.remove(folderUrlHistory.size() - 1);
                                currentFolderName = folderNameHistory.remove(folderNameHistory.size() - 1);
                                selected.clear();
                                mediaPage = 0;
                                loadedCloudFolderUrl = null;
                                cloudFolderEntries.clear();
                                cloudFolderMedia.clear();
                                showCalendar();
                                Toast.makeText(this, "Пустая папка удалена.", Toast.LENGTH_SHORT).show();
                            } else {
                                showCalendar();
                                Toast.makeText(this, "Не удалось удалить папку: " + error,
                                        Toast.LENGTH_LONG).show();
                            }
                        });
                    });
                })
                .show();
    }

    private View cloudFolderCard(WebDavClient.CloudEntry entry) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(8), dp(10), dp(8), dp(10));
        card.setBackground(round(PANEL, 14));
        card.setFocusable(true);
        card.setClickable(true);
        applyFocusStyle(card, PANEL, 0xFF315783, 14);

        LinearLayout details = new LinearLayout(this);
        details.setOrientation(LinearLayout.VERTICAL);
        details.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = text("📁 " + entry.name,
                BuildConfig.IS_MOBILE ? 13 : 17, TEXT, true);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        TextView hint = text("Открыть папку",
                BuildConfig.IS_MOBILE ? 10 : 12, MUTED, false);
        details.addView(name, matchWrap());
        LinearLayout.LayoutParams hintLp = matchWrap();
        hintLp.topMargin = dp(3);
        details.addView(hint, hintLp);
        card.addView(details, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView rename = toolbarAction("✎");
        rename.setTextSize(BuildConfig.IS_MOBILE ? 16 : 19);
        rename.setContentDescription("Переименовать папку " + entry.name);
        rename.setFocusable(true);
        LinearLayout.LayoutParams renameLp = new LinearLayout.LayoutParams(dp(40), dp(40));
        renameLp.leftMargin = dp(6);
        card.addView(rename, renameLp);
        card.setContentDescription("Папка " + entry.name + ". Открыть.");
        card.setOnClickListener(v -> openCloudFolder(entry));
        rename.setOnClickListener(v -> showRenameFolderDialog(entry));
        return card;
    }

    private void loadCurrentCloudFolder() {
        if (client == null || currentFolderUrl == null || cloudFolderLoading) return;
        final String requestedUrl = currentFolderUrl;
        final long requestToken = ++cloudFolderRequestToken;
        cloudFolderLoading = true;
        content.removeAllViews();
        TextView loading = text("Загружаю содержимое папки…", 17, MUTED, false);
        loading.setGravity(Gravity.CENTER);
        content.addView(loading, matchWrap());

        worker.execute(() -> {
            try {
                ArrayList<WebDavClient.CloudEntry> result = client.listFolder(requestedUrl);
                runOnUiThread(() -> {
                    if (isFinishing() || requestToken != cloudFolderRequestToken
                            || !folderNavigationMode
                            || !requestedUrl.equals(currentFolderUrl)) return;
                    cloudFolderEntries.clear();
                    cloudFolderEntries.addAll(result);
                    loadedCloudFolderUrl = requestedUrl;
                    cloudFolderLoading = false;
                    mediaPage = 0;
                    renderCloudFolderContents();
                    scheduleVisibleThumbnailLoads();
                });
            } catch (Exception exception) {
                runOnUiThread(() -> {
                    if (isFinishing() || requestToken != cloudFolderRequestToken
                            || !folderNavigationMode
                            || !requestedUrl.equals(currentFolderUrl)) return;
                    cloudFolderLoading = false;
                    content.removeAllViews();
                    TextView error = text("Не удалось открыть папку: " +
                            (exception.getMessage() == null ? "ошибка WebDAV" : exception.getMessage()),
                            15, Color.rgb(255, 130, 130), false);
                    content.addView(error, matchWrap());
                    TextView retry = calendarCard("Повторить", "Загрузить содержимое ещё раз");
                    retry.setOnClickListener(v -> loadCurrentCloudFolder());
                    LinearLayout.LayoutParams retryLp = matchWrap();
                    retryLp.topMargin = dp(10);
                    content.addView(retry, retryLp);
                });
            }
        });
    }

    private void showCreateFolderDialog() {
        if (!folderNavigationMode || client == null || currentFolderUrl == null) return;
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("Название папки");
        styleInput(input);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Создать папку")
                .setView(input)
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Создать", null)
                .create();
        dialog.setOnShowListener(ignored -> {
            Button positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            positive.setOnClickListener(v -> {
                String name = input.getText() == null ? "" : input.getText().toString().trim();
                if (!isValidFolderName(name)) {
                    input.setError("Имя не должно содержать символы / или обратную косую черту.");
                    return;
                }
                dialog.dismiss();
                final String parent = currentFolderUrl;
                runFolderOperation("Создаю папку…", "Папка создана.",
                        () -> client.createFolder(parent, name));
            });
            input.requestFocus();
        });
        dialog.show();
    }

    private void showRenameFolderDialog(WebDavClient.CloudEntry folder) {
        if (folder == null || !folder.directory || !folderNavigationMode
                || client == null || currentFolderUrl == null) return;
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(folder.name);
        input.setSelection(input.length());
        input.setHint("Новое название");
        styleInput(input);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Переименовать папку")
                .setView(input)
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Сохранить", null)
                .create();
        dialog.setOnShowListener(ignored -> {
            Button positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            positive.setOnClickListener(v -> {
                String name = input.getText() == null ? "" : input.getText().toString().trim();
                if (!isValidFolderName(name)) {
                    input.setError("Имя не должно содержать символы / или обратную косую черту.");
                    return;
                }
                dialog.dismiss();
                final String parent = currentFolderUrl;
                runFolderOperation("Переименовываю папку…", "Название папки изменено.",
                        () -> client.renameFolder(parent, folder.url, name));
            });
            input.requestFocus();
        });
        dialog.show();
    }

    private boolean isValidFolderName(String value) {
        if (value == null) return false;
        String name = value.trim();
        if (name.isEmpty() || ".".equals(name) || "..".equals(name)
                || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0) return false;
        for (int i = 0; i < name.length(); i++) {
            if (Character.isISOControl(name.charAt(i))) return false;
        }
        return true;
    }

    private interface FolderOperation {
        void execute() throws IOException;
    }

    private void runFolderOperation(String progressMessage, String successMessage,
                                    FolderOperation operation) {
        if (!folderNavigationMode || client == null || currentFolderUrl == null) return;
        final String parent = currentFolderUrl;
        showProgress(progressMessage);
        worker.execute(() -> {
            String error = null;
            try {
                operation.execute();
            } catch (Exception exception) {
                error = exception.getMessage();
                if (error == null || error.trim().isEmpty()) error = "ошибка WebDAV";
            }
            final String failure = error;
            runOnUiThread(() -> {
                if (isFinishing()) return;
                selected.clear();
                mediaPage = 0;
                loadedCloudFolderUrl = null;
                cloudFolderEntries.clear();
                cloudFolderMedia.clear();
                showCalendar();
                if (failure == null) {
                    Toast.makeText(this, successMessage, Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, "Операция не выполнена: " + failure,
                            Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private void chooseFilesForUpload() {
        if (!folderNavigationMode || client == null || currentFolderUrl == null) return;
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        picker.addCategory(Intent.CATEGORY_OPENABLE);
        picker.setType("*/*");
        picker.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"});
        picker.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        picker.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(picker, FOLDER_UPLOAD_REQUEST);
        } catch (Exception exception) {
            Toast.makeText(this,
                    "На устройстве нет доступного приложения для выбора файлов.",
                    Toast.LENGTH_LONG).show();
        }
    }

    private ArrayList<Uri> collectPickedFiles(Intent data) {
        ArrayList<Uri> result = new ArrayList<>();
        HashSet<String> seen = new HashSet<>();
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri uri = clip.getItemAt(i).getUri();
                if (uri != null && seen.add(uri.toString())) result.add(uri);
            }
        }
        Uri single = data.getData();
        if (single != null && seen.add(single.toString())) result.add(single);
        return result;
    }

    private String getPickedFileName(Uri uri) {
        String name = null;
        try (Cursor cursor = getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (column >= 0) name = cursor.getString(column);
            }
        } catch (Exception ignored) { }
        if (name == null || name.trim().isEmpty()) name = uri.getLastPathSegment();
        if (name == null || name.trim().isEmpty()) name = "MailCloud-media";
        return name.trim().replace('/', '_').replace('\\', '_');
    }

    private long getPickedFileSize(Uri uri) {
        try (Cursor cursor = getContentResolver().query(
                uri, new String[]{OpenableColumns.SIZE}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int column = cursor.getColumnIndex(OpenableColumns.SIZE);
                if (column >= 0 && !cursor.isNull(column)) {
                    long size = cursor.getLong(column);
                    if (size >= 0L) return size;
                }
            }
        } catch (Exception ignored) {
            // Some document providers do not publish a file size. The caller
            // falls back to a temporary file only for those providers.
        }
        return -1L;
    }

    private WebDavClient.UploadSource createUriUploadSource(Uri uri, long size) {
        return new WebDavClient.UploadSource() {
            @Override
            public InputStream openStream() throws IOException {
                InputStream input = getContentResolver().openInputStream(uri);
                if (input == null) throw new IOException("Не удалось открыть выбранный файл.");
                return input;
            }

            @Override
            public long length() {
                return size;
            }
        };
    }

    private WebDavClient.UploadSource createDocumentUploadSource(
            DocumentFile document, long size) {
        return new WebDavClient.UploadSource() {
            @Override
            public InputStream openStream() throws IOException {
                InputStream input = getContentResolver().openInputStream(document.getUri());
                if (input == null) throw new IOException("Не удалось открыть файл телефона.");
                return input;
            }

            @Override
            public long length() {
                return size;
            }
        };
    }

    private WebDavClient.UploadSource createFileUploadSource(File file) {
        return new WebDavClient.UploadSource() {
            @Override
            public InputStream openStream() throws IOException {
                return new FileInputStream(file);
            }

            @Override
            public long length() {
                return file.length();
            }
        };
    }

    private void reportUploadProgress(
            int fileNumber, int fileCount, String fileName,
            long sentBytes, long totalBytes, long startedAt,
            long[] lastUiUpdateAt, int[] lastPercent) {
        long now = SystemClock.elapsedRealtime();
        int percent = totalBytes > 0L
                ? (int) Math.min(100L, sentBytes * 100L / totalBytes) : -1;
        if (percent == lastPercent[0] && now - lastUiUpdateAt[0] < 500L) return;
        lastPercent[0] = percent;
        lastUiUpdateAt[0] = now;

        long elapsed = Math.max(1L, now - startedAt);
        long bytesPerSecond = UploadProgressFormatter.bytesPerSecond(sentBytes, elapsed);
        String progress = percent >= 0 ? percent + "%" : readableSize(sentBytes);
        String label = "Загружаю " + fileNumber + " из " + fileCount + ": " + fileName
                + " • " + progress + " • "
                + UploadProgressFormatter.formatRate(bytesPerSecond);
        long remaining = UploadProgressFormatter.remainingSeconds(
                sentBytes, totalBytes, bytesPerSecond);
        if (remaining >= 0L) label += " • осталось " + UploadProgressFormatter.formatEta(remaining);
        final String progressLabel = label;
        runOnUiThread(() -> setProgressLabel(progressLabel));
    }

    private void copyPickedFileToCache(Uri uri, File destination) throws IOException {
        InputStream input = getContentResolver().openInputStream(uri);
        if (input == null) throw new IOException("Не удалось открыть выбранный файл.");
        try (InputStream source = input;
             FileOutputStream output = new FileOutputStream(destination, false)) {
            byte[] buffer = new byte[64 * 1024];
            int count;
            while ((count = source.read(buffer)) != -1) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new IOException("Подготовка загрузки прервана.");
                }
                output.write(buffer, 0, count);
            }
            output.flush();
        }
    }

    private void uploadPickedFiles(ArrayList<Uri> uris) {
        if (uris == null || uris.isEmpty() || !folderNavigationMode
                || client == null || currentFolderUrl == null) return;
        final ArrayList<Uri> files = new ArrayList<>(uris);
        final String destinationFolder = currentFolderUrl;
        showProgress("Подготавливаю загрузку…");
        worker.execute(() -> {
            int uploaded = 0;
            ArrayList<String> errors = new ArrayList<>();
            for (int index = 0; index < files.size(); index++) {
                Uri uri = files.get(index);
                File temporaryFile = null;
                String fileName = getPickedFileName(uri);
                try {
                    String mimeType = getContentResolver().getType(uri);
                    if (!WebDavClient.isSupportedMediaFile(fileName)) {
                        if (fileName.lastIndexOf('.') < 0 && mimeType != null
                                && (mimeType.startsWith("image/") || mimeType.startsWith("video/"))) {
                            String extension = MimeTypeMap.getSingleton()
                                    .getExtensionFromMimeType(mimeType);
                            if (extension != null && !extension.trim().isEmpty()) {
                                fileName += "." + extension.trim();
                            }
                        }
                    }
                    if (!WebDavClient.isSupportedMediaFile(fileName)) {
                        throw new IOException("Поддерживаются фото и видео поддерживаемых форматов.");
                    }

                    long sourceSize = getPickedFileSize(uri);
                    WebDavClient.UploadSource uploadSource;
                    if (sourceSize >= 0L) {
                        uploadSource = createUriUploadSource(uri, sourceSize);
                    } else {
                        // Fallback for providers that cannot report content length:
                        // WebDAV PUT is sent with a known Content-Length instead of chunked transfer.
                        temporaryFile = File.createTempFile(
                                "mailcloud-upload-", ".tmp", getCacheDir());
                        final int fileNumber = index + 1;
                        final String labelName = fileName;
                        runOnUiThread(() -> setProgressLabel(
                                "Подготавливаю файл " + fileNumber + " из " + files.size()
                                        + ": " + labelName));
                        copyPickedFileToCache(uri, temporaryFile);
                        uploadSource = createFileUploadSource(temporaryFile);
                    }

                    final int fileNumber = index + 1;
                    final String labelName = fileName;
                    final long startedAt = SystemClock.elapsedRealtime();
                    final long[] lastUiUpdateAt = {0L};
                    final int[] lastPercent = {-2};
                    runOnUiThread(() -> setProgressLabel(
                            "Загружаю " + fileNumber + " из " + files.size() + ": " + labelName));
                    client.uploadFile(destinationFolder, fileName, uploadSource, mimeType,
                            (sentBytes, totalBytes) -> reportUploadProgress(
                                    fileNumber, files.size(), labelName, sentBytes, totalBytes,
                                    startedAt, lastUiUpdateAt, lastPercent));
                    String uploadedUrl = buildAutoUploadFileUrl(destinationFolder, fileName);
                    try {
                        WebDavClient.RemoteMetadata metadata = client.getRemoteMetadata(uploadedUrl);
                        WebDavClient.MediaFile uploadedItem = new WebDavClient.MediaFile(
                                uploadedUrl, fileName, isVideoName(fileName), metadata.size,
                                metadata.modifiedAt, 0L, metadata.createdAt, "");
                        indexUploadedMediaAndEnrich(uploadedItem);
                    } catch (IOException metadataUnavailable) {
                        // The normal incremental WebDAV scan will index this upload later.
                    }
                    uploaded++;
                } catch (Exception exception) {
                    AppErrorLog.record("MANUAL_UPLOAD_FILE", fileName, exception);
                    String message = exception.getMessage();
                    errors.add(fileName + ": "
                            + (message == null || message.trim().isEmpty()
                            ? "ошибка загрузки" : message));
                } finally {
                    if (temporaryFile != null && temporaryFile.exists()) {
                        //noinspection ResultOfMethodCallIgnored
                        temporaryFile.delete();
                    }
                }
            }

            if (uploaded > 0) requestSharedCatalogSync();
            final int uploadedCount = uploaded;
            final int totalCount = files.size();
            final ArrayList<String> failures = errors;
            runOnUiThread(() -> {
                if (isFinishing()) return;
                selected.clear();
                mediaPage = 0;
                loadedCloudFolderUrl = null;
                cloudFolderEntries.clear();
                cloudFolderMedia.clear();
                showCalendar();
                String message = "Загружено: " + uploadedCount + " из " + totalCount;
                if (!failures.isEmpty()) {
                    message += ". Ошибок: " + failures.size() + " — " + failures.get(0);
                }
                Toast.makeText(this, message, Toast.LENGTH_LONG).show();
            });
        });
    }

    private void loadCloudFolderMediaPage() {
        media.clear();
        long total = cloudFolderMedia.size();
        if (total <= 0L) {
            mediaPage = 0;
            hasMoreMedia = false;
            return;
        }
        long offset = (long) mediaPage * MEDIA_PAGE_SIZE;
        if (offset >= total && mediaPage > 0) {
            mediaPage = (int) ((total - 1L) / MEDIA_PAGE_SIZE);
            offset = (long) mediaPage * MEDIA_PAGE_SIZE;
        }
        int start = (int) offset;
        int end = (int) Math.min(total, offset + MEDIA_PAGE_SIZE);
        media.addAll(cloudFolderMedia.subList(start, end));
        hasMoreMedia = end < total;
    }

    private void openCloudFolder(WebDavClient.CloudEntry folder) {
        if (folder == null || !folder.directory) return;
        folderUrlHistory.add(currentFolderUrl);
        folderNameHistory.add(currentFolderName);
        currentFolderUrl = folder.url;
        currentFolderName = folder.name;
        level = 5;
        mediaPage = 0;
        selected.clear();
        loadedCloudFolderUrl = null;
        cloudFolderEntries.clear();
        cloudFolderMedia.clear();
        cloudFolderRequestToken++;
        cloudFolderLoading = false;
        showCalendar();
    }

    private void toggleNavigationMode() {
        if (client == null) return;
        sameDayYearsMode = false;
        folderNavigationMode = !folderNavigationMode;
        getPreferences(Context.MODE_PRIVATE).edit()
                .putBoolean("folder_navigation_mode", folderNavigationMode)
                .apply();
        selected.clear();
        mediaPage = 0;
        if (folderNavigationMode) {
            currentFolderUrl = client.rootUrl();
            currentFolderName = "Облако Mail.ru";
            folderUrlHistory.clear();
            folderNameHistory.clear();
            cloudFolderEntries.clear();
            cloudFolderMedia.clear();
            loadedCloudFolderUrl = null;
            cloudFolderRequestToken++;
            cloudFolderLoading = false;
            level = 0;
            showCalendar();
        } else {
            cloudFolderRequestToken++;
            cloudFolderLoading = false;
            loadedCloudFolderUrl = null;
            folderUrlHistory.clear();
            folderNameHistory.clear();
            level = 0;
            showLatestDay();
        }
    }

    private void refreshCurrentCloudFolder() {
        if (!folderNavigationMode || client == null || currentFolderUrl == null) return;
        selected.clear();
        mediaPage = 0;
        cloudFolderRequestToken++;
        cloudFolderLoading = false;
        loadedCloudFolderUrl = null;
        cloudFolderEntries.clear();
        cloudFolderMedia.clear();
        showCalendar();
    }

    private void renderUndatedEntry() {
        long count = indexDatabase.countUndatedFiles(filter);
        if (count <= 0L) return;
        TextView card = calendarCard("Файлы без даты", count + " фото и видео • открыть");
        card.setOnClickListener(v -> {
            selected.clear();
            level = 4;
            mediaPage = 0;
            galleryFocusUrl = null;
            galleryScrollY = 0;
            showCalendar();
        });
        LinearLayout.LayoutParams lp = matchWrap();
        lp.bottomMargin = dp(8);
        content.addView(card, lp);
    }

    private void renderYears(Map<Integer, Long> counts) {
        if (counts.isEmpty()) {
            if (indexDatabase.countUndatedFiles(filter) <= 0L) {
                String emptyMessage = galleryFolderUrl.isEmpty()
                        ? "В облаке пока нет медиафайлов."
                        : "В папке «" + galleryFolderName + "» нет медиафайлов.";
                content.addView(text(emptyMessage, 18, MUTED, false));
            }
            return;
        }
        ArrayList<View> cards = new ArrayList<>();
        for (Map.Entry<Integer, Long> entry : counts.entrySet()) {
            final int year = entry.getKey();
            TextView card = calendarCard(String.valueOf(year), entry.getValue() + " файлов");
            card.setOnClickListener(v -> {
                selectedYear = year;
                level = 1;
                showCalendar();
            });
            cards.add(card);
        }
        addGrid(cards, 3, false);
    }

    private void renderMonths(Map<Integer, Long> counts) {
        String[] names = {"", "Январь", "Февраль", "Март", "Апрель", "Май", "Июнь",
                "Июль", "Август", "Сентябрь", "Октябрь", "Ноябрь", "Декабрь"};
        ArrayList<View> cards = new ArrayList<>();
        for (int month = 1; month <= 12; month++) {
            long count = counts.containsKey(month) ? counts.get(month) : 0L;
            if (count == 0L) continue;
            final int chosen = month;
            TextView card = calendarCard(names[month], count + " файлов");
            card.setOnClickListener(v -> {
                selectedMonth = chosen;
                level = 2;
                showCalendar();
            });
            cards.add(card);
        }
        if (cards.isEmpty()) content.addView(text("В этом году файлов нет.", 17, MUTED, false));
        else addGrid(cards, BuildConfig.IS_MOBILE ? 2 : 4, true);
    }

    private void renderDays(Map<Integer, Long> counts) {
        String monthName = new DateFormatSymbols(new Locale("ru")).getMonths()[selectedMonth - 1];
        ArrayList<View> cards = new ArrayList<>();
        for (int day = 1; day <= 31; day++) {
            long count = counts.containsKey(day) ? counts.get(day) : 0L;
            if (count == 0L) continue;
            final int chosen = day;
            TextView card = calendarCard(day + " " + monthName, count + " файлов");
            card.setOnClickListener(v -> {
                selectedDay = chosen;
                level = 3;
                mediaPage = 0;
                galleryScrollY = 0;
                galleryFocusUrl = null;
                showCalendar();
            });
            cards.add(card);
        }
        if (cards.isEmpty()) content.addView(text("В этом месяце файлов нет.", 17, MUTED, false));
        else addGrid(cards, BuildConfig.IS_MOBILE ? 2 : 4, true);
    }

    private void renderMedia() {
        ArrayList<View> cards = new ArrayList<>();
        for (WebDavClient.MediaFile item : media) cards.add(mediaCard(item));
        if (cards.isEmpty() && mediaPage == 0) {
            String emptyMessage;
            if (maintenanceGalleryMode) {
                emptyMessage = "Найденные файлы уже удалены или недоступны.";
            } else if (level == 4) {
                emptyMessage = "Файлов без даты не найдено.";
            } else {
                long undatedCount = indexDatabase.countUndatedFiles(filter);
                emptyMessage = undatedCount > 0L
                        ? "В этот день файлов нет. Ещё " + undatedCount
                                + " файлов без даты доступны в разделе выше."
                        : "В этот день файлов нет.";
            }
            content.addView(text(emptyMessage, 17, MUTED, false));
        } else if (!cards.isEmpty()) {
            addGrid(cards, BuildConfig.IS_MOBILE ? 3 : 4);
        }
        if (hasMoreMedia) {
            TextView more = calendarCard("Показать ещё", "Следующие " + MEDIA_PAGE_SIZE + " файлов");
            more.setOnClickListener(v -> {
                mediaPage++;
                if (maintenanceGalleryMode) {
                    maintenanceGalleryScrollY = 0;
                    maintenanceGalleryFocusUrl = null;
                }
                showCalendar();
            });
            LinearLayout.LayoutParams lp = matchWrap();
            lp.topMargin = dp(8);
            content.addView(more, lp);
        }
    }

    private long[] selectedDayBounds() {
        Calendar start = Calendar.getInstance();
        start.set(Calendar.DAY_OF_MONTH, 1);
        start.set(Calendar.YEAR, selectedYear);
        start.set(Calendar.MONTH, selectedMonth - 1);
        start.set(Calendar.DAY_OF_MONTH, selectedDay);
        start.set(Calendar.HOUR_OF_DAY, 0);
        start.set(Calendar.MINUTE, 0);
        start.set(Calendar.SECOND, 0);
        start.set(Calendar.MILLISECOND, 0);
        long from = start.getTimeInMillis();
        Calendar end = (Calendar) start.clone();
        end.add(Calendar.DAY_OF_MONTH, 1);
        return new long[]{from, end.getTimeInMillis()};
    }

    private String selectedDaySyncKey(int year, int month, int day) {
        return String.format(Locale.US, "%04d-%02d-%02d", year, month, day);
    }

    private void scheduleSelectedDaySync() {
        if (folderNavigationMode || level != 3 || client == null || indexDatabase == null
                || selectedYear <= 0 || selectedMonth <= 0 || selectedDay <= 0) return;

        final int year = selectedYear;
        final int month = selectedMonth;
        final int day = selectedDay;
        final String key = selectedDaySyncKey(year, month, day);
        if (key.equals(lastCompletedSelectedDaySyncKey) || !selectedDaySyncQueued.add(key)) return;

        // Snapshot the currently loaded page on the UI thread. Its folders are
        // checked first; the rest of the selected day follows in the background.
        final ArrayList<String> visibleUrls = new ArrayList<>(media.size());
        for (WebDavClient.MediaFile item : media) {
            if (item != null && item.url != null) visibleUrls.add(item.url);
        }
        final long interactionVersionAtStart = userInteractionVersion;
        try {
            selectedDaySyncWorker.execute(() -> {
                SelectedDaySyncResult result = null;
                Exception failure = null;
                try {
                    result = synchronizeSelectedDay(
                            year, month, day, interactionVersionAtStart, visibleUrls);
                } catch (Exception exception) {
                    failure = exception;
                }

                final SelectedDaySyncResult syncResult = result;
                final Exception syncFailure = failure;
                runOnUiThread(() -> {
                    selectedDaySyncQueued.remove(key);
                    if (isFinishing()) return;

                    boolean stillOnRequestedDay = !folderNavigationMode && level == 3
                            && selectedYear == year && selectedMonth == month && selectedDay == day;
                    if (!stillOnRequestedDay) return;

                    // Mark completion even when the viewer is open. Returning from
                    // the viewer will render the reconciled database without a
                    // duplicate WebDAV pass.
                    lastCompletedSelectedDaySyncKey = key;

                    if (syncResult != null && syncResult.changed()) {
                        selected.removeAll(syncResult.staleUrls);
                        for (String url : syncResult.staleUrls) thumbnailCache.remove(url);
                        for (String url : syncResult.changedUrls) thumbnailCache.remove(url);
                        if (galleryFocusUrl != null && syncResult.staleUrls.contains(galleryFocusUrl)) {
                            galleryFocusUrl = null;
                        }
                        if (!showingViewer) {
                            // Refresh only the same day. showCalendar() preserves
                            // the scroll position and selected items still in the index.
                            showCalendar();
                        }
                    }

                    if (showingViewer) return;
                    if (syncFailure != null || (syncResult != null && syncResult.failedFolders > 0)) {
                        Toast.makeText(this,
                                "Не удалось обновить некоторые папки. Показаны сохранённые данные.",
                                Toast.LENGTH_SHORT).show();
                    } else if (syncResult != null && syncResult.removed > 0) {
                        Toast.makeText(this,
                                "Галерея обновлена. Удалённых файлов: " + syncResult.removed,
                                Toast.LENGTH_SHORT).show();
                    }
                });
            });
        } catch (RuntimeException rejected) {
            selectedDaySyncQueued.remove(key);
            runOnUiThread(() -> {
                if (isFinishing() || folderNavigationMode || level != 3
                        || selectedYear != year || selectedMonth != month || selectedDay != day) return;
                lastCompletedSelectedDaySyncKey = key;
                Toast.makeText(this,
                        "Синхронизация не запустилась. Показаны сохранённые данные.",
                        Toast.LENGTH_SHORT).show();
            });
        }
    }

    private static final long SELECTED_DAY_FOLDER_TIMEOUT_MS = 10_000L;

    private SelectedDaySyncResult synchronizeSelectedDay(
            int year, int month, int day, long interactionVersionAtStart,
            List<String> visibleUrls) throws IOException {
        ArrayList<WebDavClient.MediaFile> cachedFiles =
                indexDatabase.loadAllFilesForDay(year, month, day, "all");
        SelectedDaySyncResult result = new SelectedDaySyncResult();
        if (cachedFiles.isEmpty()) return result;

        ArrayList<String> cachedUrls = new ArrayList<>(cachedFiles.size());
        HashMap<String, WebDavClient.MediaFile> cachedByUrl =
                new HashMap<>(cachedFiles.size() * 2);
        for (WebDavClient.MediaFile item : cachedFiles) {
            cachedUrls.add(item.url);
            cachedByUrl.put(item.url, item);
        }

        ArrayList<String> prioritizedUrls =
                DaySyncPlanner.prioritizeVisibleUrls(visibleUrls, cachedUrls);
        Map<String, ArrayList<String>> urlsByFolder =
                DaySyncPlanner.groupUrlsByParent(prioritizedUrls, client.rootUrl());
        ArrayList<Map.Entry<String, ArrayList<String>>> folders =
                new ArrayList<>(urlsByFolder.entrySet());
        CompletionService<SelectedDayFolderSyncResult> completion =
                new ExecutorCompletionService<>(selectedDayFolderSyncWorker);
        ArrayList<Future<SelectedDayFolderSyncResult>> active = new ArrayList<>();
        ArrayList<WebDavClient.MediaFile> changedRemoteItems = new ArrayList<>();
        int nextFolder = 0;
        int completedFolders = 0;

        // Keep only three listings in flight. LinkedHashMap order means folders
        // represented on the visible page are checked before the rest of the day.
        // Each remote call has its own timeout; the full-day sweep continues in the
        // background and never delays opening or using the gallery.
        while (completedFolders < folders.size()) {
            while (active.size() < MAX_PARALLEL_SELECTED_DAY_FOLDERS
                    && nextFolder < folders.size()) {
                final Map.Entry<String, ArrayList<String>> folder = folders.get(nextFolder++);
                final ArrayList<String> folderUrls = new ArrayList<>(folder.getValue());
                active.add(completion.submit(() -> synchronizeSelectedDayFolder(
                        folder.getKey(), folderUrls, cachedByUrl,
                        SELECTED_DAY_FOLDER_TIMEOUT_MS)));
            }

            final Future<SelectedDayFolderSyncResult> completed;
            try {
                completed = completion.take();
            } catch (InterruptedException interrupted) {
                for (Future<?> task : active) task.cancel(true);
                Thread.currentThread().interrupt();
                throw new IOException("Синхронизация дня прервана.", interrupted);
            }
            active.remove(completed);
            completedFolders++;

            try {
                SelectedDayFolderSyncResult folderResult = completed.get();
                if (folderResult.failed) {
                    result.failedFolders++;
                } else {
                    result.staleUrls.addAll(folderResult.staleUrls);
                    changedRemoteItems.addAll(folderResult.changedRemoteItems);
                    result.addedOrUpdated += folderResult.addedOrUpdated;
                }
            } catch (InterruptedException interrupted) {
                for (Future<?> task : active) task.cancel(true);
                Thread.currentThread().interrupt();
                throw new IOException("Синхронизация дня прервана.", interrupted);
            } catch (ExecutionException | RuntimeException exception) {
                result.failedFolders++;
            }
        }

        if (!changedRemoteItems.isEmpty()) {
            ArrayList<WebDavClient.MediaFile> resolved = resolveDateBatch(changedRemoteItems);
            upsertBackgroundBatchSafely(resolved);
            for (WebDavClient.MediaFile item : changedRemoteItems) {
                result.changedUrls.add(item.url);
            }
            enqueueMediaDateEnrichment(changedRemoteItems, interactionVersionAtStart,
                    selectedDaySyncKey(year, month, day));
        }

        if (!result.staleUrls.isEmpty()) {
            HashSet<String> uniqueStaleUrls = new HashSet<>(result.staleUrls);
            result.staleUrls.clear();
            result.staleUrls.addAll(uniqueStaleUrls);
            result.removed = result.staleUrls.size();
            synchronized (deletedUrlsDuringBackgroundSync) {
                if (automaticIndexSyncScheduled.get()) {
                    deletedUrlsDuringBackgroundSync.addAll(result.staleUrls);
                }
                indexDatabase.removeUrls(result.staleUrls);
            }
        }
        return result;
    }

    private SelectedDayFolderSyncResult synchronizeSelectedDayFolder(
            String folderUrl, List<String> cachedFolderUrls,
            Map<String, WebDavClient.MediaFile> cachedByUrl, long timeoutMs) {
        SelectedDayFolderSyncResult result = new SelectedDayFolderSyncResult();
        if (Thread.currentThread().isInterrupted()) {
            result.failed = true;
            return result;
        }
        ArrayList<WebDavClient.CloudEntry> remoteEntries;
        try {
            remoteEntries = client.listFolderIfExists(folderUrl, timeoutMs);
        } catch (IOException exception) {
            result.failed = true;
            return result;
        }

        if (remoteEntries == null) {
            result.staleUrls.addAll(cachedFolderUrls);
            return result;
        }

        HashSet<String> remoteUrls = new HashSet<>();
        for (WebDavClient.CloudEntry entry : remoteEntries) {
            if (entry.directory || !WebDavClient.isSupportedMediaFile(entry.name)) continue;
            remoteUrls.add(entry.url);

            WebDavClient.MediaFile incoming = new WebDavClient.MediaFile(
                    entry.url, entry.name, entry.video, entry.size,
                    entry.modifiedAt, 0L, entry.createdAt, "");
            WebDavClient.MediaFile cached = cachedByUrl.get(entry.url);
            if (cached == null) {
                // The folder listing also contains files from other calendar days.
                // Reuse their indexed metadata instead of treating every one as new.
                cached = indexDatabase.getCachedDateFor(incoming);
            }
            boolean changed = cached == null
                    || cached.size != incoming.size
                    || cached.modifiedAt != incoming.modifiedAt
                    || cached.createdAt != incoming.createdAt
                    || !cached.name.equals(incoming.name);
            if (changed) {
                result.changedRemoteItems.add(incoming);
                result.addedOrUpdated++;
            }
        }

        result.staleUrls.addAll(
                DaySyncPlanner.findMissingUrls(cachedFolderUrls, remoteUrls));
        return result;
    }

    private void loadMediaPage() {
        if (maintenanceGalleryMode) {
            long total = maintenanceGalleryItems.size();
            if (total <= 0L) { mediaPage = 0; media.clear(); hasMoreMedia = false; return; }
            long offset = (long) mediaPage * MEDIA_PAGE_SIZE;
            if (offset >= total && mediaPage > 0) {
                mediaPage = (int) ((total - 1L) / MEDIA_PAGE_SIZE);
                offset = (long) mediaPage * MEDIA_PAGE_SIZE;
            }
            int start = (int) offset;
            int end = (int) Math.min(total, offset + MEDIA_PAGE_SIZE);
            media.clear();
            media.addAll(maintenanceGalleryItems.subList(start, end));
            hasMoreMedia = end < total;
            return;
        }
        long total;
        if (level == 4) total = indexDatabase.countUndatedFiles(filter);
        else total = indexDatabase.countFilesForDay(selectedYear, selectedMonth, selectedDay, filter);
        if (total <= 0L) { mediaPage = 0; media.clear(); hasMoreMedia = false; return; }
        long offset = (long) mediaPage * MEDIA_PAGE_SIZE;
        if (offset >= total && mediaPage > 0) {
            mediaPage = (int) ((total - 1L) / MEDIA_PAGE_SIZE);
            offset = (long) mediaPage * MEDIA_PAGE_SIZE;
        }
        media.clear();
        if (level == 4) media.addAll(indexDatabase.loadUndatedFiles(filter, MEDIA_PAGE_SIZE, offset));
        else media.addAll(indexDatabase.loadFilesForDay(
                selectedYear, selectedMonth, selectedDay, filter, MEDIA_PAGE_SIZE, offset));
        hasMoreMedia = offset + media.size() < total;
    }



    private View mediaCard(WebDavClient.MediaFile item) {
        FrameLayout card = new FrameLayout(this);
        card.setTag(item.url);
        mediaCardViews.put(item.url, card);
        card.setBackground(round(selected.contains(item.url) ? ACCENT : PANEL,
                BuildConfig.IS_MOBILE ? 14 : 12));
        card.setClipToOutline(true);
        card.setFocusable(true);
        card.setClickable(true);
        boolean itemSelected = selected.contains(item.url);
        applyFocusStyle(card,
                itemSelected ? ACCENT : PANEL,
                itemSelected ? 0xFF347DD0 : 0xFF315783,
                BuildConfig.IS_MOBILE ? 14 : 12);
        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        inner.setPadding(dp(BuildConfig.IS_MOBILE ? 4 : 5),
                dp(BuildConfig.IS_MOBILE ? 4 : 5),
                dp(BuildConfig.IS_MOBILE ? 4 : 5),
                dp(BuildConfig.IS_MOBILE ? 5 : 5));
        ImageView image = new ImageView(this);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setBackgroundColor(Color.rgb(38, 48, 65));
        String key = item.url;
        image.setTag(key);
        mediaThumbnailViews.put(key, image);
        mediaItemsByUrl.put(key, item);
        Bitmap cachedThumbnail = thumbnailCache.get(key);
        if (cachedThumbnail != null && !cachedThumbnail.isRecycled()) {
            image.setImageBitmap(cachedThumbnail);
        }
        inner.addView(image, new LinearLayout.LayoutParams(-1,
                dp(BuildConfig.IS_MOBILE ? 124 : 112)));
        TextView name = text(item.video ? "▶ " + item.name : item.name,
                BuildConfig.IS_MOBILE ? 11 : 12, TEXT, false);
        if (BuildConfig.IS_MOBILE) {
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            name.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE);
        } else {
            name.setMaxLines(2);
        }
        name.setPadding(dp(3), dp(6), dp(3), dp(2));
        inner.addView(name);
        TextView date = text(item.size > 0 ? readableSize(item.size) : "",
                BuildConfig.IS_MOBILE ? 10 : 11, MUTED, false);
        date.setPadding(dp(4), 0, dp(4), dp(2));
        inner.addView(date);
        card.addView(inner, new FrameLayout.LayoutParams(-1, -2));
        if (item.video) {
            TextView play = text("▶", 25, TEXT, true);
            play.setGravity(Gravity.CENTER);
            play.setBackground(round(0x99000000, 50));
            card.addView(play, new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER));
        }
        TextView check = text("✓", 19, TEXT, true);
        check.setGravity(Gravity.CENTER);
        check.setBackground(round(ACCENT, 40));
        check.setVisibility(itemSelected ? View.VISIBLE : View.GONE);
        card.addView(check, new FrameLayout.LayoutParams(dp(30), dp(30), Gravity.TOP | Gravity.RIGHT));
        mediaSelectionCheckViews.put(item.url, check);

        card.setOnClickListener(v -> {
            rememberGalleryState(item.url);
            if (!selected.isEmpty()) {
                toggleSelected(item);
                updateMediaCardSelectionUi(item);
            } else {
                openViewer(item);
            }
        });
        card.setOnLongClickListener(v -> {
            rememberGalleryState(item.url);
            toggleSelected(item);
            updateMediaCardSelectionUi(item);
            return true;
        });
        return card;
    }

    private void updateMediaCardSelectionUi(WebDavClient.MediaFile item) {
        boolean itemSelected = selected.contains(item.url);
        View card = mediaCardViews.get(item.url);
        if (card != null) {
            applyFocusStyle(card,
                    itemSelected ? ACCENT : PANEL,
                    itemSelected ? 0xFF347DD0 : 0xFF315783,
                    BuildConfig.IS_MOBILE ? 14 : 12);
        }
        TextView check = mediaSelectionCheckViews.get(item.url);
        if (check != null) {
            check.setVisibility(itemSelected ? View.VISIBLE : View.GONE);
        }
        updateSelectionToolbar();
    }

    private boolean isThumbnailGalleryLevel() {
        if (folderNavigationMode) {
            // The folder browser displays media at the root (level 0) and
            // inside folders (level 5); both use the same thumbnail pipeline.
            return level == 0 || level == 5;
        }
        return level == 3 || level == 4;
    }

    private void scheduleVisibleThumbnailLoads() {
        if (!isThumbnailGalleryLevel() || galleryScrollView == null || showingViewer) {
            uiHandler.removeCallbacks(delayedVideoThumbnailRunnable);
            return;
        }

        galleryScrollView.post(this::loadVisiblePhotoThumbnails);
        uiHandler.removeCallbacks(delayedVideoThumbnailRunnable);
        uiHandler.postDelayed(delayedVideoThumbnailRunnable, VIDEO_THUMBNAIL_IDLE_DELAY_MS);
    }

    private boolean isCardNearViewport(View card, boolean prefetch) {
        if (galleryScrollView == null || card == null || card.getHeight() <= 0) return false;

        int[] viewportLocation = new int[2];
        int[] cardLocation = new int[2];
        galleryScrollView.getLocationOnScreen(viewportLocation);
        card.getLocationOnScreen(cardLocation);

        int viewportTop = viewportLocation[1];
        int viewportBottom = viewportTop + galleryScrollView.getHeight();
        int cardTop = cardLocation[1];
        int cardBottom = cardTop + card.getHeight();
        int margin = prefetch ? dp(180) : 0;

        return cardBottom >= viewportTop - margin
                && cardTop <= viewportBottom + margin;
    }

    private void loadVisiblePhotoThumbnails() {
        if (!isThumbnailGalleryLevel() || galleryScrollView == null || showingViewer) return;

        // Photos in the visible area and the next row are loaded first.
        for (WebDavClient.MediaFile item : media) {
            if (item.video) continue;
            View card = mediaCardViews.get(item.url);
            if (!isCardNearViewport(card, true)) continue;
            requestGalleryThumbnail(item);
        }
    }

    private void loadNextVisibleVideoThumbnail() {
        if (!isThumbnailGalleryLevel() || galleryScrollView == null || showingViewer
                || videoThumbnailInFlight) return;

        // Remote video metadata extraction can be expensive. Do one visible
        // video at a time, only after the gallery has been idle.
        for (WebDavClient.MediaFile item : media) {
            if (!item.video) continue;
            View card = mediaCardViews.get(item.url);
            if (!isCardNearViewport(card, false)) continue;
            if (thumbnailCache.get(item.url) != null
                    || thumbnailLoadsRequested.contains(item.url)) continue;
            requestGalleryThumbnail(item);
            return;
        }
    }

    private void requestGalleryThumbnail(WebDavClient.MediaFile item) {
        if (item == null || thumbnailLoadsRequested.contains(item.url)) return;

        Bitmap cached = thumbnailCache.get(item.url);
        if (cached != null && !cached.isRecycled()) {
            ImageView image = mediaThumbnailViews.get(item.url);
            if (image != null && item.url.equals(image.getTag())) {
                image.setImageBitmap(cached);
            }
            return;
        }

        thumbnailLoadsRequested.add(item.url);
        final long requestGeneration = thumbnailGeneration;
        final boolean video = item.video;
        if (video) {
            videoThumbnailInFlight = true;
            activeVideoThumbnailUrl = item.url;
        }

        Future<?> task = thumbnails.submit(() -> {
            Bitmap bitmap = null;
            try {
                if (video) {
                    bitmap = loadVideoThumbnail(item.url);
                } else {
                    byte[] bytes = client.download(item.url, THUMBNAIL_DOWNLOAD_LIMIT);
                    bitmap = decodeThumbnail(bytes, item.url);
                    // A few formats need more header/container data to decode.
                    if (bitmap == null && bytes.length >= THUMBNAIL_DOWNLOAD_LIMIT) {
                        bytes = client.download(item.url, 12 * 1024 * 1024);
                        bitmap = decodeThumbnail(bytes, item.url);
                    }
                }
            } catch (Exception failure) {
                if (!ScreenshotNetworkFailureClassifier.isExpectedCancellation(
                        failure, Thread.currentThread().isInterrupted())) {
                    AppErrorLog.record("THUMBNAIL_LOAD", item.name, failure);
                }
            }

            final Bitmap loadedBitmap = bitmap;
            runOnUiThread(() -> {
                if (loadedBitmap != null && !loadedBitmap.isRecycled()) {
                    thumbnailCache.put(item.url, loadedBitmap);
                }

                if (requestGeneration != thumbnailGeneration) return;

                thumbnailLoadsRequested.remove(item.url);
                thumbnailTasks.remove(item.url);

                if (loadedBitmap != null && !loadedBitmap.isRecycled()) {
                    ImageView target = mediaThumbnailViews.get(item.url);
                    if (target != null && item.url.equals(target.getTag())) {
                        target.setImageBitmap(loadedBitmap);
                    }
                }

                if (video && item.url.equals(activeVideoThumbnailUrl)) {
                    videoThumbnailInFlight = false;
                    activeVideoThumbnailUrl = null;
                    if (!showingViewer && isThumbnailGalleryLevel()) {
                        uiHandler.removeCallbacks(delayedVideoThumbnailRunnable);
                        uiHandler.postDelayed(delayedVideoThumbnailRunnable, 500L);
                    }
                }
            });
        });
        thumbnailTasks.put(item.url, task);
    }

    private void cancelViewerImageLoad() {
        if (viewerImageLoad != null) {
            viewerImageLoad.cancel(true);
            viewerImageLoad = null;
        }
    }

    private void openViewer(WebDavClient.MediaFile item) {
        if (item == null) return;

        uiHandler.removeCallbacks(delayedVideoThumbnailRunnable);
        if (activeVideoThumbnailUrl != null) {
            Future<?> videoTask = thumbnailTasks.get(activeVideoThumbnailUrl);
            if (videoTask != null) videoTask.cancel(true);
        }
        cancelViewerImageLoad();
        uiHandler.removeCallbacks(slideshowAdvanceRunnable);
        slideshowScheduledMediaUrl = null;
        long requestToken = ++viewerOpenRequestToken;

        if (showingViewer && currentViewer != null && viewerMediaContainer != null) {
            captureViewerFrameAndOpen(item, requestToken);
        } else {
            openViewer(item, null, requestToken);
        }
    }

    /**
     * Keeps the last rendered frame visible while the next file is fetched or
     * the video decoder prepares its first frame. Photo views can be captured
     * synchronously; SurfaceView video output is captured with PixelCopy.
     */
    private void captureViewerFrameAndOpen(WebDavClient.MediaFile nextItem, long requestToken) {
        FrameLayout previousContainer = viewerMediaContainer;
        if (previousContainer == null || previousContainer.getWidth() <= 0
                || previousContainer.getHeight() <= 0) {
            openViewer(nextItem, null, requestToken);
            return;
        }

        if (currentViewer == null || !currentViewer.video) {
            openViewer(nextItem, captureViewerFrame(previousContainer), requestToken);
            return;
        }

        int width = previousContainer.getWidth();
        int height = previousContainer.getHeight();
        int[] location = new int[2];
        previousContainer.getLocationInWindow(location);
        Rect sourceRect = new Rect(
                location[0], location[1],
                location[0] + width, location[1] + height);

        View decor = getWindow().getDecorView();
        Rect windowBounds = new Rect(0, 0, decor.getWidth(), decor.getHeight());
        if (!sourceRect.intersect(windowBounds) || sourceRect.isEmpty()) {
            openViewer(nextItem, captureViewerFrame(previousContainer), requestToken);
            return;
        }

        Bitmap frame = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        try {
            PixelCopy.request(getWindow(), sourceRect, frame, copyResult -> {
                if (requestToken != viewerOpenRequestToken) {
                    if (!frame.isRecycled()) frame.recycle();
                    return;
                }
                if (copyResult == PixelCopy.SUCCESS) {
                    openViewer(nextItem, frame, requestToken);
                } else {
                    if (!frame.isRecycled()) frame.recycle();
                    openViewer(nextItem, captureViewerFrame(previousContainer), requestToken);
                }
            }, uiHandler);
        } catch (RuntimeException exception) {
            if (!frame.isRecycled()) frame.recycle();
            openViewer(nextItem, captureViewerFrame(previousContainer), requestToken);
        }
    }

    private Bitmap captureViewerFrame(View view) {
        if (view == null || view.getWidth() <= 0 || view.getHeight() <= 0) return null;
        Bitmap frame = null;
        try {
            frame = Bitmap.createBitmap(
                    view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(frame);
            view.draw(canvas);
            return frame;
        } catch (RuntimeException exception) {
            if (frame != null && !frame.isRecycled()) frame.recycle();
            return null;
        }
    }

    private void openViewer(
            WebDavClient.MediaFile item,
            Bitmap previousFrame,
            long requestToken) {
        if (requestToken != viewerOpenRequestToken || item == null) {
            if (previousFrame != null && !previousFrame.isRecycled()) previousFrame.recycle();
            return;
        }

        rememberGalleryState(item.url);
        currentViewerMediaReady = false;
        releaseVideoPlayer();
        clearViewerTransitionOverlay();
        showingViewer = true;
        currentViewer = item;
        currentViewerNeedsTransition = slideshowActive && slideshowTransitionPending;
        slideshowTransitionPending = false;
        currentViewerIndex = media.indexOf(item);
        currentViewerRotation = indexDatabase.getRotation(item.url);
        final long rotationRevisionAtOpen = ++viewerRotationRevision;
        scheduleSharedRotationRead(item, currentViewerRotation, rotationRevisionAtOpen);
        viewerToolbarVisible = false;
        viewerDeleteDialog = null;

        root = newRoot();
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(BuildConfig.IS_MOBILE
                ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        int toolbarHorizontalPadding = BuildConfig.IS_MOBILE ? 4 : 10;
        int toolbarVerticalPadding = BuildConfig.IS_MOBILE ? 4 : 6;
        bar.setPadding(
                dp(toolbarHorizontalPadding), dp(toolbarVerticalPadding),
                dp(toolbarHorizontalPadding), dp(toolbarVerticalPadding));
        bar.setBackgroundColor(PANEL);
        bar.setVisibility(View.GONE);
        viewerToolbar = bar;

        LinearLayout headerRow = bar;
        LinearLayout actionsRow = bar;
        if (BuildConfig.IS_MOBILE) {
            headerRow = new LinearLayout(this);
            headerRow.setGravity(Gravity.CENTER_VERTICAL);
            bar.addView(headerRow, new LinearLayout.LayoutParams(-1, dp(40)));

            actionsRow = new LinearLayout(this);
            actionsRow.setGravity(Gravity.CENTER_VERTICAL);
            bar.addView(actionsRow, new LinearLayout.LayoutParams(-1, dp(40)));
        }

        viewerBackAction = compactToolbarAction("‹ Назад");
        headerRow.addView(viewerBackAction);
        viewerBackAction.setOnClickListener(v -> returnToGallery());

        TextView title = text(item.name, BuildConfig.IS_MOBILE ? 12 : 13, TEXT, true);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                0, dp(BuildConfig.IS_MOBILE ? 36 : 44), 1f);
        titleParams.leftMargin = dp(8);
        titleParams.rightMargin = dp(6);
        headerRow.addView(title, titleParams);

        viewerRotateAction = compactToolbarAction("↻ 90°");
        headerRow.addView(viewerRotateAction);
        viewerRotateAction.setOnClickListener(v -> rotateViewerItem());

        viewerSlideshowAction = compactToolbarAction("▶ Слайд");
        addViewerToolbarAction(actionsRow, viewerSlideshowAction);
        viewerSlideshowAction.setOnClickListener(v -> toggleSlideshow());
        viewerSlideshowAction.setOnLongClickListener(v -> {
            showSlideshowSpeedDialog();
            return true;
        });

        viewerRadioPreviousAction = compactToolbarAction("◀ Радио");
        addViewerToolbarAction(actionsRow, viewerRadioPreviousAction);
        viewerRadioPreviousAction.setOnClickListener(v -> changeRadioStation(-1));

        viewerRadioToggleAction = compactToolbarAction("▶ Радио");
        addViewerToolbarAction(actionsRow, viewerRadioToggleAction);
        viewerRadioToggleAction.setOnClickListener(v -> toggleRadioPlayback());
        viewerRadioToggleAction.setOnLongClickListener(v -> {
            showRadioStationDialog();
            return true;
        });

        viewerRadioNextAction = compactToolbarAction("Радио ▶");
        addViewerToolbarAction(actionsRow, viewerRadioNextAction);
        viewerRadioNextAction.setOnClickListener(v -> changeRadioStation(1));

        viewerDownloadAction = compactToolbarAction("↓ Скачать");
        viewerDownloadAction.setContentDescription("Скачать файл в Загрузки");
        addViewerToolbarAction(actionsRow, viewerDownloadAction);
        viewerDownloadAction.setOnClickListener(v -> downloadCurrentViewerMedia());

        viewerDeleteAction = compactToolbarAction("Удалить");
        addViewerToolbarAction(actionsRow, viewerDeleteAction);
        viewerDeleteAction.setOnClickListener(v -> confirmDeleteViewerItem());

        if (BuildConfig.IS_MOBILE) {
            page.addView(bar, matchWrap());
        } else {
            page.addView(bar);
        }

        viewerMediaContainer = new FrameLayout(this);
        viewerMediaContainer.setBackgroundColor(Color.BLACK);
        page.addView(viewerMediaContainer, new LinearLayout.LayoutParams(-1, 0, 1));

        if (item.video) {
            videoPlayerView = createVideoPlayerView();
            viewerContent = videoPlayerView;
            viewerMediaContainer.addView(videoPlayerView,
                    new FrameLayout.LayoutParams(-1, -1));

            startViewerVideoPlayer(item, 0L, true);
        } else {
            ImageView image = new ImageView(this);
            image.setBackgroundColor(Color.BLACK);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            image.setFocusable(true);
            image.setFocusableInTouchMode(true);
            image.setContentDescription(item.name);
            image.setOnClickListener(v -> setViewerToolbarVisible(true));
            viewerContent = image;
            viewerMediaContainer.addView(image, new FrameLayout.LayoutParams(-1, -1));
            viewerImageLoad = viewerLoader.submit(() -> {
                try {
                    byte[] bytes = client.download(item.url, 32 * 1024 * 1024);
                    Bitmap bitmap = decodeViewerImage(bytes);
                    runOnUiThread(() -> {
                        if (!showingViewer || currentViewer != item || viewerContent != image) return;
                        viewerImageLoad = null;
                        if (bitmap != null) {
                            image.setImageBitmap(bitmap);
                            applyViewerRotation();
                        } else {
                            Toast.makeText(this, "Не удалось декодировать фото: " + item.name,
                                    Toast.LENGTH_LONG).show();
                        }
                        onViewerMediaReady(image);
                    });
                } catch (Exception exception) {
                    boolean confirmedMissing = false;
                    String errorMessage = exception.getMessage();
                    if (errorMessage != null && errorMessage.contains("(404)")) {
                        try {
                            confirmedMissing = !client.resourceExists(item.url);
                        } catch (IOException ignored) {
                            // Keep the original error when the verification request itself fails.
                        }
                    }
                    final boolean resourceMissing = confirmedMissing;
                    runOnUiThread(() -> {
                        if (showingViewer && currentViewer == item) {
                            viewerImageLoad = null;
                            if (resourceMissing) {
                                handleMissingViewerItem(item);
                                return;
                            }
                            Toast.makeText(this, "Ошибка загрузки фото: " + exception.getMessage(), Toast.LENGTH_LONG).show();
                            onViewerMediaFailed();
                        }
                    });
                }
            });
        }

        if (previousFrame != null && !previousFrame.isRecycled()) {
            showViewerTransitionOverlay(previousFrame);
        }
        if (BuildConfig.IS_MOBILE) {
            // Put a dedicated touch layer above PlayerView/TextureView. PlayerView can
            // request that its parent not intercept motion events, so the container
            // itself is not a reliable place to implement swipe and pinch gestures.
            ViewerGestureOverlay gestureOverlay = new ViewerGestureOverlay(this);
            viewerMediaContainer.addView(gestureOverlay,
                    new FrameLayout.LayoutParams(-1, -1));
        }
        root.addView(page, new LinearLayout.LayoutParams(-1, -1));
        if (viewerMediaContainer != null) {
            viewerMediaContainer.post(this::applyViewerRotation);
        }
        if (viewerContent != null) viewerContent.requestFocus();
        updateViewerToolbarActions();
    }


    private void startViewerVideoPlayer(
            WebDavClient.MediaFile item,
            long positionMs,
            boolean playWhenReady) {
        if (!showingViewer || currentViewer != item || videoPlayerView == null) return;

        currentViewerMediaReady = false;
        uiHandler.removeCallbacks(slideshowAdvanceRunnable);
        slideshowScheduledMediaUrl = null;

        ExoPlayer previousPlayer = videoPlayer;
        videoPlayer = null;
        videoPlayerView.setPlayer(null);
        if (previousPlayer != null) {
            previousPlayer.release();
        }

        Map<String, String> headers = new HashMap<>();
        headers.put("Authorization", client.authorizationHeader());
        headers.put("User-Agent", getMailCloudUserAgent());

        OkHttpClient playbackHttp = new OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .retryOnConnectionFailure(true)
                .build();

        DataSource.Factory dataSourceFactory = new OkHttpDataSource.Factory(playbackHttp)
                .setUserAgent(getMailCloudUserAgent())
                .setDefaultRequestProperties(headers);
        DefaultMediaSourceFactory mediaSourceFactory =
                new DefaultMediaSourceFactory(this).setDataSourceFactory(dataSourceFactory);

        ManualRotationRenderersFactory renderersFactory =
                new ManualRotationRenderersFactory(this, () -> currentViewerRotation);
        ExoPlayer player = new ExoPlayer.Builder(this, renderersFactory)
                .setMediaSourceFactory(mediaSourceFactory)
                .build();
        videoPlayer = player;
        player.setRepeatMode(Player.REPEAT_MODE_OFF);

        player.addListener(new Player.Listener() {
            @Override
            public void onRenderedFirstFrame() {
                if (videoPlayer == player && showingViewer && currentViewer == item
                        && videoPlayerView != null) {
                    onViewerMediaReady(videoPlayerView);
                }
            }

            @Override
            public void onVideoSizeChanged(VideoSize videoSize) {
                if (videoPlayer == player && showingViewer && currentViewer == item
                        && videoPlayerView != null) {
                    videoPlayerView.post(MainActivity.this::applyVideoPlayerAspectRatio);
                }
            }

            @Override
            public void onPlaybackStateChanged(int playbackState) {
                if (videoPlayer == player && playbackState == Player.STATE_ENDED
                        && showingViewer && currentViewer == item) {
                    advanceSlideshowAfterVideo();
                }
            }

            @Override
            public void onPlayerError(PlaybackException error) {
                if (videoPlayer != player || !showingViewer || currentViewer != item) return;
                if (videoPlayerView != null) {
                    onViewerMediaFailed();
                }
                String detail = error.getMessage();
                Throwable cause = error.getCause();
                if (cause != null && cause.getMessage() != null) {
                    detail = (detail == null ? "" : detail + "\n") + cause.getMessage();
                }
                String errorText = (detail == null || detail.trim().isEmpty())
                        ? "Проверь формат, кодек и доступ к файлу в облаке."
                        : detail;
                if (slideshowActive) {
                    Toast.makeText(MainActivity.this,
                            "Видео пропущено: " + errorText,
                            Toast.LENGTH_LONG).show();
                    advanceSlideshowAfterVideo();
                } else {
                    new AlertDialog.Builder(MainActivity.this)
                            .setTitle("Не удалось воспроизвести видео")
                            .setMessage(errorText + "\n\nЕсли файл использует неподдерживаемый кодек, телевизор не сможет его декодировать.")
                            .setPositiveButton("ОК", null)
                            .show();
                }
            }
        });

        videoPlayerView.setPlayer(player);
        player.setMediaItem(MediaItem.fromUri(item.url));
        if (positionMs > 0L) {
            player.seekTo(positionMs);
        }
        player.setPlayWhenReady(playWhenReady);
        player.prepare();
    }

    private PlayerView createVideoPlayerView() {
        // TextureView is required on phones so pinch zoom can transform video together
        // with the PlayerView. Keep SurfaceView on TV for efficient full-resolution output.
        PlayerView playerView;
        if (BuildConfig.IS_MOBILE) {
            playerView = (PlayerView) android.view.LayoutInflater.from(this)
                    .inflate(R.layout.player_view_texture, null, false);
        } else {
            playerView = new PlayerView(this);
            playerView.setUseController(false);
            playerView.setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING);
        }
        playerView.setBackgroundColor(Color.TRANSPARENT);
        playerView.setShutterBackgroundColor(Color.TRANSPARENT);
        playerView.setFocusable(true);
        playerView.setFocusableInTouchMode(true);
        return playerView;
    }

    private void applyVideoPlayerAspectRatio() {
        if (videoPlayer == null || videoPlayerView == null
                || currentViewer == null || !currentViewer.video) return;

        VideoSize size = videoPlayer.getVideoSize();
        if (size.width <= 0 || size.height <= 0) return;

        // The custom MediaCodec renderer reports dimensions after hardware rotation.
        float aspectRatio = (size.width * size.pixelWidthHeightRatio) / size.height;

        AspectRatioFrameLayout contentFrame =
                videoPlayerView.findViewById(androidx.media3.ui.R.id.exo_content_frame);
        if (contentFrame != null) {
            contentFrame.setAspectRatio(aspectRatio);
        }
    }


    /**
     * Removes a confirmed stale WebDAV entry from the local index and continues
     * at the same position in the refreshed page. The cloud file itself is never
     * modified; a 404 is verified with HEAD/PROPFIND before this method is called.
     */
    private void handleMissingViewerItem(WebDavClient.MediaFile missingItem) {
        if (!showingViewer || currentViewer != missingItem) return;

        if (folderNavigationMode) {
            cloudFolderMedia.removeIf(item -> item.url.equals(missingItem.url));
            cloudFolderEntries.removeIf(item -> item.url.equals(missingItem.url));
            loadCloudFolderMediaPage();
            if (!media.isEmpty()) {
                int nextIndex = Math.min(Math.max(0, currentViewerIndex), media.size() - 1);
                openViewer(media.get(nextIndex));
            } else {
                Toast.makeText(this, "Файл удалён из папки. Других файлов нет.",
                        Toast.LENGTH_SHORT).show();
                showCalendar();
            }
            return;
        }

        int missingIndex = media.indexOf(missingItem);
        indexDatabase.removeUrls(Collections.singletonList(missingItem.url));
        selected.remove(missingItem.url);

        if (missingIndex >= 0) {
            loadMediaPage();
            if (!media.isEmpty()) {
                int nextIndex = Math.min(missingIndex, media.size() - 1);
                openViewer(media.get(nextIndex));
                Toast.makeText(this,
                        "Файл больше не найден в облаке. Перешёл к следующему.",
                        Toast.LENGTH_SHORT).show();
                return;
            }
        }

        if (navigateAdjacentDay(1) || navigateAdjacentDay(-1)) {
            Toast.makeText(this,
                    "Файл больше не найден в облаке. Перешёл к следующему доступному дню.",
                    Toast.LENGTH_SHORT).show();
            return;
        }

        Toast.makeText(this,
                "Файл больше не найден в облаке. Устаревшая запись удалена из индекса.",
                Toast.LENGTH_LONG).show();
        galleryFocusUrl = null;
        stopSlideshow();
        showCalendar();
    }

    private void onViewerMediaReady(View view) {
        if (!showingViewer || currentViewer == null) return;
        currentViewerMediaReady = true;
        applyViewerTransitionIfNeeded(view);
        fadeViewerTransitionOverlay();
        scheduleSlideshowAdvance();
    }

    private void onViewerMediaFailed() {
        if (!showingViewer || currentViewer == null) return;
        // Keep the previous frame visible on a failed load instead of exposing
        // the black placeholder. Slideshow can still move past the failed file.
        currentViewerMediaReady = true;
        if (slideshowActive && !currentViewer.video) {
            scheduleSlideshowAdvance();
        }
    }

    private void applyViewerTransitionIfNeeded(View view) {
        // The previous frame overlay now provides the transition. Do not start
        // old random transforms from a transparent/black starting frame.
        currentViewerNeedsTransition = false;
    }

    private void showViewerTransitionOverlay(Bitmap frame) {
        if (viewerMediaContainer == null || frame == null || frame.isRecycled()) return;
        ImageView overlay = new ImageView(this);
        overlay.setScaleType(ImageView.ScaleType.FIT_CENTER);
        overlay.setImageBitmap(frame);
        overlay.setFocusable(false);
        overlay.setClickable(false);
        viewerMediaContainer.addView(overlay,
                new FrameLayout.LayoutParams(-1, -1));
        overlay.bringToFront();
        viewerTransitionOverlay = overlay;
    }

    private void fadeViewerTransitionOverlay() {
        ImageView overlay = viewerTransitionOverlay;
        if (overlay == null) return;

        overlay.animate().cancel();
        overlay.animate()
                .alpha(0f)
                .setDuration(320L)
                .withEndAction(() -> removeViewerTransitionOverlay(overlay))
                .start();
    }

    private void clearViewerTransitionOverlay() {
        ImageView overlay = viewerTransitionOverlay;
        if (overlay != null) {
            removeViewerTransitionOverlay(overlay);
        }
    }

    private void removeViewerTransitionOverlay(ImageView overlay) {
        if (overlay == null) return;
        overlay.animate().cancel();
        if (viewerTransitionOverlay == overlay) viewerTransitionOverlay = null;
        android.graphics.drawable.Drawable drawable = overlay.getDrawable();
        overlay.setImageDrawable(null);
        if (overlay.getParent() instanceof FrameLayout) {
            ((FrameLayout) overlay.getParent()).removeView(overlay);
        }
        if (drawable instanceof BitmapDrawable) {
            Bitmap bitmap = ((BitmapDrawable) drawable).getBitmap();
            if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
        }
    }

    private void rotateViewerItem() {
        if (!showingViewer || currentViewer == null) return;
        currentViewerRotation = SharedRotationMetadata.normalizeDegrees(
                currentViewerRotation + 90);
        viewerRotationRevision++;
        indexDatabase.setRotation(currentViewer.url, currentViewerRotation);
        thumbnailCache.remove(currentViewer.url);
        scheduleSharedRotationWrite(currentViewer.url, currentViewerRotation);
        requestSharedCatalogSync();

        if (currentViewer.video) {
            long positionMs = videoPlayer != null ? videoPlayer.getCurrentPosition() : 0L;
            boolean playWhenReady = videoPlayer != null && videoPlayer.getPlayWhenReady();
            startViewerVideoPlayer(currentViewer, positionMs, playWhenReady);
        } else {
            applyViewerRotation();
        }
        Toast.makeText(this, "Поворот: " + currentViewerRotation + "°", Toast.LENGTH_SHORT).show();
    }

    private void scheduleSharedRotationRead(
            WebDavClient.MediaFile item, int localRotation, long requestRevision) {
        WebDavClient activeClient = client;
        if (activeClient == null || item == null) return;
        try {
            rotationSyncWorker.execute(() -> {
                try {
                    Integer sharedRotation = activeClient.getSharedRotation(item.url);
                    if (sharedRotation == null) {
                        if (localRotation != 0) activeClient.setSharedRotation(item.url, localRotation);
                        return;
                    }

                    final int resolvedRotation = sharedRotation;
                    runOnUiThread(() -> {
                        if (isFinishing() || !showingViewer || currentViewer != item
                                || viewerRotationRevision != requestRevision) return;
                        if (currentViewerRotation == resolvedRotation) return;

                        currentViewerRotation = resolvedRotation;
                        indexDatabase.applyRemoteCatalogRotation(item.url, resolvedRotation);
                        thumbnailCache.remove(item.url);
                        if (item.video) {
                            long positionMs = videoPlayer != null
                                    ? videoPlayer.getCurrentPosition() : 0L;
                            boolean playWhenReady = videoPlayer != null
                                    && videoPlayer.getPlayWhenReady();
                            startViewerVideoPlayer(item, positionMs, playWhenReady);
                        } else {
                            applyViewerRotation();
                        }
                    });
                } catch (IOException failure) {
                    AppErrorLog.record("SHARED_ROTATION_READ", item.name, failure);
                    // Local rotation remains usable offline; the next open retries.
                }
            });
        } catch (RuntimeException rejected) {
            AppErrorLog.record("SHARED_ROTATION_READ_QUEUE_REJECTED", item.name, rejected);
            // Activity is shutting down.
        }
    }

    private void scheduleSharedRotationWrite(String mediaUrl, int degrees) {
        WebDavClient activeClient = client;
        if (activeClient == null || mediaUrl == null) return;
        final int normalized = SharedRotationMetadata.normalizeDegrees(degrees);
        try {
            rotationSyncWorker.execute(() -> {
                try {
                    activeClient.setSharedRotation(mediaUrl, normalized);
                } catch (IOException exception) {
                    AppErrorLog.record("SHARED_ROTATION_WRITE", mediaUrl, exception);
                    runOnUiThread(() -> {
                        if (!isFinishing() && showingViewer && currentViewer != null
                                && mediaUrl.equals(currentViewer.url)) {
                            Toast.makeText(this,
                                    "Поворот сохранён на устройстве, но не синхронизирован с облаком.",
                                    Toast.LENGTH_LONG).show();
                        }
                    });
                }
            });
        } catch (RuntimeException rejected) {
            AppErrorLog.record("SHARED_ROTATION_QUEUE_REJECTED", mediaUrl, rejected);
            // Local setting is already saved.
        }
    }

    private void applyViewerRotation() {
        if (viewerMediaContainer == null || viewerContent == null
                || (currentViewer != null && currentViewer.video)) return;
        int containerWidth = viewerMediaContainer.getWidth();
        int containerHeight = viewerMediaContainer.getHeight();
        if (containerWidth <= 0 || containerHeight <= 0) return;

        int normalized = SharedRotationMetadata.normalizeDegrees(currentViewerRotation);
        boolean quarterTurn = normalized % 180 != 0;
        int childWidth = quarterTurn ? containerHeight : containerWidth;
        int childHeight = quarterTurn ? containerWidth : containerHeight;
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                childWidth, childHeight, Gravity.CENTER);
        viewerContent.setLayoutParams(params);
        viewerContent.setPivotX(childWidth / 2f);
        viewerContent.setPivotY(childHeight / 2f);
        viewerContent.setRotation(normalized);
    }

    private void clearViewerReferences() {
        clearViewerTransitionOverlay();
        viewerToolbar = null;
        viewerContent = null;
        viewerBackAction = null;
        viewerRotateAction = null;
        viewerSlideshowAction = null;
        viewerRadioPreviousAction = null;
        viewerRadioToggleAction = null;
        viewerRadioNextAction = null;
        viewerDownloadAction = null;
        viewerDeleteAction = null;
        viewerMediaContainer = null;
        currentViewerNeedsTransition = false;
        currentViewerRotation = 0;
        viewerToolbarVisible = false;
        currentViewer = null;
        currentViewerIndex = -1;
        viewerDeleteDialog = null;
    }

    private boolean toggleViewerVideoPlayback() {
        if (!BuildConfig.IS_MOBILE || !showingViewer || currentViewer == null
                || !currentViewer.video || videoPlayer == null) return false;

        if (videoPlayer.getPlaybackState() == Player.STATE_ENDED) {
            videoPlayer.seekTo(0L);
            videoPlayer.play();
        } else if (videoPlayer.getPlayWhenReady()) {
            videoPlayer.pause();
        } else {
            videoPlayer.play();
        }
        return true;
    }

    private void setViewerToolbarVisible(boolean visible) {
        if (!showingViewer || viewerToolbar == null) return;
        viewerToolbarVisible = visible;
        viewerToolbar.setVisibility(visible ? View.VISIBLE : View.GONE);
        if (visible && viewerBackAction != null) {
            viewerBackAction.requestFocus();
        } else if (viewerContent != null) {
            viewerContent.requestFocus();
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int keyCode = event.getKeyCode();
        boolean radioPlayKey = keyCode == KeyEvent.KEYCODE_DPAD_CENTER
                || keyCode == KeyEvent.KEYCODE_ENTER
                || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER;

        if (showingViewer && downKeyPressed && keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            if (event.getAction() == KeyEvent.ACTION_UP) {
                uiHandler.removeCallbacks(downLongPressRunnable);
                boolean wasLongPress = downLongPressTriggered;
                downKeyPressed = false;
                downLongPressTriggered = false;
                if (!wasLongPress) handleViewerRemoteAction(KeyEvent.KEYCODE_DPAD_DOWN);
            }
            return true;
        }

        if (showingViewer && slideshowKeyPressed && radioPlayKey) {
            if (event.getAction() == KeyEvent.ACTION_UP) {
                uiHandler.removeCallbacks(slideshowLongPressRunnable);
                boolean wasLongPress = slideshowLongPressTriggered;
                slideshowKeyPressed = false;
                slideshowLongPressTriggered = false;
                if (!wasLongPress) toggleSlideshow();
            }
            return true;
        }

        if (showingViewer && radioKeyPressed && radioPlayKey) {
            if (event.getAction() == KeyEvent.ACTION_UP) {
                uiHandler.removeCallbacks(radioLongPressRunnable);
                boolean wasLongPress = radioLongPressTriggered;
                radioKeyPressed = false;
                radioLongPressTriggered = false;
                if (!wasLongPress) toggleRadioPlayback();
            }
            return true;
        }

        if (showingViewer && slideshowSpeedDialog != null && slideshowSpeedDialog.isShowing()) {
            return super.dispatchKeyEvent(event);
        }
        if (showingViewer && radioStationDialog != null && radioStationDialog.isShowing()) {
            return super.dispatchKeyEvent(event);
        }
        if (showingViewer && viewerDeleteDialog != null && viewerDeleteDialog.isShowing()) {
            return super.dispatchKeyEvent(event);
        }

        if (!BuildConfig.IS_MOBILE && showingViewer && slideshowActive
                && keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                && event.getAction() == KeyEvent.ACTION_DOWN
                && event.getRepeatCount() == 0
                && !downKeyPressed) {
            downKeyPressed = true;
            downLongPressTriggered = false;
            uiHandler.removeCallbacks(downLongPressRunnable);
            uiHandler.postDelayed(downLongPressRunnable, RADIO_LONG_PRESS_MS);
            return true;
        }

        if (showingViewer && viewerToolbarVisible
                && viewerSlideshowAction != null
                && viewerSlideshowAction.isFocused()
                && radioPlayKey
                && event.getAction() == KeyEvent.ACTION_DOWN
                && event.getRepeatCount() == 0
                && !slideshowKeyPressed) {
            slideshowKeyPressed = true;
            slideshowLongPressTriggered = false;
            uiHandler.removeCallbacks(slideshowLongPressRunnable);
            uiHandler.postDelayed(slideshowLongPressRunnable, RADIO_LONG_PRESS_MS);
            return true;
        }

        if (showingViewer && viewerToolbarVisible
                && viewerRadioToggleAction != null
                && viewerRadioToggleAction.isFocused()
                && radioPlayKey
                && event.getAction() == KeyEvent.ACTION_DOWN) {
            radioKeyPressed = true;
            radioLongPressTriggered = false;
            uiHandler.removeCallbacks(radioLongPressRunnable);
            uiHandler.postDelayed(radioLongPressRunnable, RADIO_LONG_PRESS_MS);
            return true;
        }

        if (showingViewer && event.getAction() == KeyEvent.ACTION_DOWN) {
            boolean toolbarHasFocus = viewerToolbarVisible
                    && viewerToolbar != null
                    && viewerToolbar.hasFocus();
            switch (event.getKeyCode()) {
                case KeyEvent.KEYCODE_DPAD_UP:
                    if (event.getRepeatCount() == 0) {
                        handleViewerRemoteAction(KeyEvent.KEYCODE_DPAD_UP);
                    }
                    return true;
                case KeyEvent.KEYCODE_DPAD_LEFT:
                    if (!toolbarHasFocus) {
                        if (event.getRepeatCount() == 0) {
                            handleViewerRemoteAction(KeyEvent.KEYCODE_DPAD_LEFT);
                        }
                        return true;
                    }
                    break;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    if (!toolbarHasFocus) {
                        if (event.getRepeatCount() == 0) {
                            handleViewerRemoteAction(KeyEvent.KEYCODE_DPAD_RIGHT);
                        }
                        return true;
                    }
                    break;
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    if (event.getRepeatCount() == 0) {
                        handleViewerRemoteAction(KeyEvent.KEYCODE_DPAD_DOWN);
                    }
                    return true;
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                case KeyEvent.KEYCODE_NUMPAD_ENTER:
                    if (!toolbarHasFocus) {
                        if (videoPlayer != null) {
                            if (videoPlayer.isPlaying()) videoPlayer.pause();
                            else videoPlayer.play();
                        } else {
                            setViewerToolbarVisible(true);
                        }
                        return true;
                    }
                    break;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    private void navigateViewer(int direction) {
        if (!showingViewer || currentViewer == null || currentViewerIndex < 0) return;

        int target = currentViewerIndex + direction;
        if (target >= 0 && target < media.size()) {
            openViewer(media.get(target));
            return;
        }

        if (folderNavigationMode) {
            if (direction > 0 && hasMoreMedia) {
                mediaPage++;
                loadCloudFolderMediaPage();
                if (!media.isEmpty()) {
                    openViewer(media.get(0));
                    return;
                }
            } else if (direction < 0 && mediaPage > 0) {
                mediaPage--;
                loadCloudFolderMediaPage();
                if (!media.isEmpty()) {
                    openViewer(media.get(media.size() - 1));
                    return;
                }
            }
            Toast.makeText(this,
                    direction > 0 ? "В папке больше нет файлов." : "Это самый новый файл в папке.",
                    Toast.LENGTH_SHORT).show();
            return;
        }

        if (direction > 0 && hasMoreMedia) {
            mediaPage++;
            loadMediaPage();
            if (!media.isEmpty()) {
                // Pages are oldest-first, so the first item is the next one.
                openViewer(media.get(0));
                return;
            }
        } else if (direction < 0 && mediaPage > 0) {
            mediaPage--;
            loadMediaPage();
            if (!media.isEmpty()) {
                // Going backwards enters the previous page at its latest item.
                openViewer(media.get(media.size() - 1));
                return;
            }
        }

        if (navigateAdjacentDay(direction)) return;

        String boundaryMessage;
        if (sameDayYearsMode) {
            boundaryMessage = direction > 0
                    ? "Нет более поздних лет с файлами за " + sameDayDay + " "
                            + monthName(sameDayMonth) + "."
                    : "Нет более ранних лет с файлами за " + sameDayDay + " "
                            + monthName(sameDayMonth) + ".";
        } else {
            boundaryMessage = direction > 0
                    ? "Нет более новых дней с медиа."
                    : "Нет более ранних дней с медиа.";
        }
        Toast.makeText(this, boundaryMessage, Toast.LENGTH_SHORT).show();
    }

    private boolean navigateAdjacentDay(int direction) {
        return navigateAdjacentDay(direction, false);
    }

    private boolean navigateAdjacentDay(int direction, boolean slideshowTransition) {
        if (level != 3 || selectedYear <= 0 || selectedMonth <= 0 || selectedDay <= 0) {
            return false;
        }

        if (sameDayYearsMode) {
            return navigateAdjacentSameDayYear(direction, slideshowTransition);
        }

        // Use the same local calendar-day key as the calendar and gallery SQL.
        // Forward opens the nearest newer day; backward opens the nearest older day.
        boolean older = direction < 0;
        long adjacentTimestamp = indexDatabase.getAdjacentDayTimestamp(
                selectedYear, selectedMonth, selectedDay, filter, older);
        if (adjacentTimestamp <= 0L) return false;

        Calendar adjacent = Calendar.getInstance();
        adjacent.setTimeInMillis(adjacentTimestamp);
        selectedYear = adjacent.get(Calendar.YEAR);
        selectedMonth = adjacent.get(Calendar.MONTH) + 1;
        selectedDay = adjacent.get(Calendar.DAY_OF_MONTH);
        level = 3;
        mediaPage = 0;
        loadMediaPage();

        if (media.isEmpty()) return false;
        // Forward opens the first (oldest) item of the next day. Backward opens
        // the last (newest) item of the previous day to preserve time direction.
        slideshowTransitionPending = slideshowTransition && slideshowActive;
        WebDavClient.MediaFile boundaryItem = direction > 0
                ? media.get(0) : media.get(media.size() - 1);
        openViewer(boundaryItem);
        return true;
    }

    private boolean navigateAdjacentSameDayYear(int direction, boolean slideshowTransition) {
        if (sameDayMonth <= 0 || sameDayDay <= 0 || selectedYear <= 0) return false;

        int adjacentYear = indexDatabase.getAdjacentSameDayYear(
                sameDayMonth, sameDayDay, selectedYear, filter, direction < 0);
        if (adjacentYear <= 0) return false;

        selectedYear = adjacentYear;
        selectedMonth = sameDayMonth;
        selectedDay = sameDayDay;
        level = 3;
        mediaPage = 0;
        loadMediaPage();
        if (media.isEmpty()) return false;

        // Files within each date are ordered oldest-first. Moving forward starts
        // at the first file of the next matching year; moving backward at its last.
        slideshowTransitionPending = slideshowTransition && slideshowActive;
        WebDavClient.MediaFile boundaryItem = direction > 0
                ? media.get(0) : media.get(media.size() - 1);
        openViewer(boundaryItem);
        return true;
    }

    private void confirmDeleteViewerItem() {
        if (!showingViewer || currentViewer == null
                || (viewerDeleteDialog != null && viewerDeleteDialog.isShowing())) return;

        WebDavClient.MediaFile item = currentViewer;
        boolean[] accepted = {false};
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Удалить файл?")
                .setMessage("Удалить «" + item.name + "» из облака Mail.ru?")
                .setPositiveButton("ОК", (dialogInterface, which) -> {
                    accepted[0] = true;
                    deleteFiles(Collections.singletonList(item.url));
                })
                .setNegativeButton("Отмена", null)
                .create();
        viewerDeleteDialog = dialog;
        dialog.setOnShowListener(ignored -> {
            Button ok = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            Button cancel = dialog.getButton(AlertDialog.BUTTON_NEGATIVE);
            if (ok != null) {
                ok.setFocusable(true);
                ok.setFocusableInTouchMode(true);
                applyFocusStyle(ok, 0xFF35465F, 0xFF315783, 8);
                GradientDrawable selectedButton = new GradientDrawable();
                selectedButton.setColor(0xFF315783);
                selectedButton.setCornerRadius(dp(8));
                selectedButton.setStroke(dp(3), 0xFFB8DCFF);
                ok.setBackground(selectedButton);
                ok.setTextColor(TEXT);
                ok.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
                ok.setElevation(dp(4));
                ok.post(ok::requestFocus);
            }
            if (cancel != null) {
                applyFocusStyle(cancel, 0xFF35465F, 0xFF315783, 8);
            }
        });
        dialog.setOnDismissListener(ignored -> {
            if (viewerDeleteDialog == dialog) viewerDeleteDialog = null;
            if (!accepted[0] && showingViewer && viewerContent != null) {
                viewerContent.requestFocus();
            }
        });
        dialog.show();
    }

    private Bitmap loadVideoThumbnail(String videoUrl) {
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        Map<String, String> headers = new HashMap<>();
        headers.put("Authorization", client.authorizationHeader());
        headers.put("User-Agent", getMailCloudUserAgent());
        try {
            // MediaMetadataRetriever requests the video with the same WebDAV credentials
            // and extracts a real sync frame. Do not feed an MP4/MKV container to BitmapFactory.
            retriever.setDataSource(videoUrl, headers);
            Bitmap frame = retriever.getScaledFrameAtTime(
                    1_000_000L,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    640,
                    360);
            if (frame == null) {
                frame = retriever.getScaledFrameAtTime(
                        0L,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        640,
                        360);
            }
            return frame;
        } catch (Exception ignored) {
            return null;
        } finally {
            try {
                retriever.release();
            } catch (Exception ignored) { }
        }
    }

    private void releaseVideoPlayer() {
        if (videoPlayerView != null) {
            videoPlayerView.setPlayer(null);
            videoPlayerView = null;
        }
        if (videoPlayer != null) {
            videoPlayer.release();
            videoPlayer = null;
        }
    }

    private void toggleSelected(WebDavClient.MediaFile item) {
        if (selected.contains(item.url)) selected.remove(item.url);
        else selected.add(item.url);
    }

    private void downloadSelectedMedia() {
        if (selected.isEmpty()) return;
        ArrayList<WebDavClient.MediaFile> files;
        if (folderNavigationMode) {
            files = new ArrayList<>();
            for (WebDavClient.MediaFile item : cloudFolderMedia) {
                if (selected.contains(item.url)) files.add(item);
            }
        } else {
            files = indexDatabase.loadFilesByUrls(new ArrayList<>(selected));
        }
        if (files.isEmpty()) {
            Toast.makeText(this, "Не удалось найти выбранные файлы в текущем списке.", Toast.LENGTH_LONG).show();
            return;
        }
        downloadMediaFiles(files);
    }

    private void downloadCurrentViewerMedia() {
        if (!showingViewer || currentViewer == null) return;
        downloadMediaFiles(Collections.singletonList(currentViewer));
    }

    private void downloadMediaFiles(List<WebDavClient.MediaFile> files) {
        if (files == null || files.isEmpty()) return;
        if (downloadInProgress) {
            Toast.makeText(this, "Скачивание уже выполняется.", Toast.LENGTH_SHORT).show();
            return;
        }

        ArrayList<WebDavClient.MediaFile> copy = new ArrayList<>(files);
        downloadInProgress = true;
        Toast.makeText(this, "Скачиваю: " + copy.size() + " файл(ов)…", Toast.LENGTH_SHORT).show();
        worker.execute(() -> {
            int saved = 0;
            ArrayList<String> errors = new ArrayList<>();
            for (WebDavClient.MediaFile item : copy) {
                try {
                    saveMediaToDownloads(item);
                    saved++;
                } catch (Exception exception) {
                    String message = exception.getMessage();
                    errors.add(item.name + ": " +
                            (message == null || message.trim().isEmpty() ? "ошибка скачивания" : message));
                }
            }

            final int savedCount = saved;
            final int totalCount = copy.size();
            final ArrayList<String> failures = errors;
            runOnUiThread(() -> {
                downloadInProgress = false;
                if (isFinishing()) return;
                if (failures.isEmpty()) {
                    Toast.makeText(this,
                            "Сохранено в Загрузки/MailCloud: " + savedCount,
                            Toast.LENGTH_LONG).show();
                } else {
                    String detail = failures.get(0);
                    if (failures.size() > 1) detail += "\nИ ещё ошибок: " + (failures.size() - 1);
                    Toast.makeText(this,
                            "Скачано: " + savedCount + " из " + totalCount + ". " + detail,
                            Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private void saveMediaToDownloads(WebDavClient.MediaFile item) throws IOException {
        String displayName = item.name == null ? "MailCloud-file" : item.name.trim();
        displayName = displayName.replace("/", "_").replace("\\", "_");
        if (displayName.isEmpty()) displayName = "MailCloud-file";
        String mimeType = getMediaMimeType(displayName, item.video);

        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, displayName);
        values.put(MediaStore.MediaColumns.MIME_TYPE, mimeType);
        values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                Environment.DIRECTORY_DOWNLOADS + "/MailCloud");
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);

        Uri destination = getContentResolver().insert(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
        if (destination == null) throw new IOException("Android не создал файл в папке Загрузки");

        boolean completed = false;
        try {
            OutputStream output = getContentResolver().openOutputStream(destination, "w");
            if (output == null) throw new IOException("Не удалось открыть файл для записи");
            try (OutputStream stream = output) {
                client.downloadTo(item.url, stream, null);
            }

            ContentValues ready = new ContentValues();
            ready.put(MediaStore.MediaColumns.IS_PENDING, 0);
            getContentResolver().update(destination, ready, null, null);
            completed = true;
        } finally {
            if (!completed) getContentResolver().delete(destination, null, null);
        }
    }

    private String getMediaMimeType(String name, boolean video) {
        int dot = name.lastIndexOf('.');
        if (dot >= 0 && dot < name.length() - 1) {
            String extension = name.substring(dot + 1).toLowerCase(Locale.ROOT);
            String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension);
            if (mime != null) return mime;
        }
        return video ? "video/mp4" : "image/jpeg";
    }

    private void showSettingsDialog() {
        ArrayList<String> actions = new ArrayList<>();
        actions.add("Фоновый поиск и удаление дублей");
        actions.add("Фоновый поиск и удаление скриншотов");
        actions.add("Проверить обновления приложения");
        actions.add("Обновить список");
        actions.add("Папка галереи");
        if (BuildConfig.IS_MOBILE) actions.add("Автозагрузка файлов");
        actions.add("Установить дату съёмки из даты создания файла");
        actions.add("Изменить год, месяц и день вручную");
        final int dateToolsStartIndex = BuildConfig.IS_MOBILE ? 6 : 5;
        final int cleanupStatusIndex = actions.size();
        actions.add("Статус фоновых задач");
        final int duplicateNetworkPolicyIndex = actions.size();
        actions.add("Сеть поиска дублей: "
                + DuplicateNetworkPolicy.menuLabel(DuplicateNetworkPolicy.isMobileNetworkAllowed(this)));
        final int sharedCatalogStatusIndex = actions.size();
        actions.add("Общий каталог — статус");
        final int errorLogIndex = actions.size();
        actions.add("Ошибки — скачать журнал (" + AppErrorLog.getEntryCount(this) + ")");
        final int crashLogIndex = actions.size();
        actions.add("Аварийный отчёт — скачать ("
                + (AppErrorLog.hasCrashReport(this) ? "есть" : "нет") + ")");

        new AlertDialog.Builder(this)
                .setTitle("Настройки")
                .setItems(actions.toArray(new String[0]), (dialog, which) -> {
                    if (which == 0) { startDuplicateSearch(); return; }
                    if (which == 1) { startScreenshotSearch(); return; }
                    if (which == 2) { checkForAppUpdate(); return; }
                    if (which == 3) {
                        if (folderNavigationMode) refreshCurrentCloudFolder();
                        else startRefresh();
                        return;
                    }
                    if (which == 4) { beginGalleryFolderPicker(); return; }
                    if (which == cleanupStatusIndex) {
                        showCleanupStatusDialog();
                        return;
                    }
                    if (which == duplicateNetworkPolicyIndex) {
                        showDuplicateNetworkPolicyDialog();
                        return;
                    }
                    if (which == sharedCatalogStatusIndex) {
                        showSharedCatalogStatusDialog();
                        return;
                    }
                    if (which == errorLogIndex) {
                        requestErrorLogExport();
                        return;
                    }
                    if (which == crashLogIndex) {
                        requestCrashLogExport();
                        return;
                    }
                    if (BuildConfig.IS_MOBILE && which == 5) {
                        showAutoUploadSettingsDialog();
                        return;
                    }
                    ArrayList<WebDavClient.MediaFile> targets = getDateEditTargets();
                    if (targets.isEmpty()) {
                        Toast.makeText(this,
                                "Открой фотографию или выдели одну либо несколько фотографий.",
                                Toast.LENGTH_LONG).show();
                        return;
                    }
                    if (which == dateToolsStartIndex) confirmDateUpdate(targets, true, 0L);
                    else if (which == dateToolsStartIndex + 1) showManualCaptureDatePicker(targets);
                })
                .setNegativeButton("Закрыть", null)
                .show();
    }

    private void showDuplicateNetworkPolicyDialog() {
        boolean currentValue = DuplicateNetworkPolicy.isMobileNetworkAllowed(this);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(12), dp(20), dp(8));

        Switch allowMobile = new Switch(this);
        allowMobile.setText("Разрешить мобильный интернет");
        allowMobile.setTextOn("Разрешён");
        allowMobile.setTextOff("Только Wi-Fi");
        allowMobile.setChecked(currentValue);
        content.addView(allowMobile, matchWrap());

        TextView warning = text(
                "При включении поиск дублей сможет скачивать полные файлы по мобильной сети "
                        + "для расчёта SHA-256. Это может израсходовать значительный объём трафика "
                        + "и привести к расходам по тарифу оператора. По умолчанию используется "
                        + "Wi-Fi без тарификации. Изменение применяется к ожидающей задаче; "
                        + "уже выполняющаяся партия завершится на текущей сети.",
                14, MUTED, false);
        LinearLayout.LayoutParams warningLp = matchWrap();
        warningLp.topMargin = dp(14);
        content.addView(warning, warningLp);

        new AlertDialog.Builder(this)
                .setTitle("Сеть для поиска дублей")
                .setView(content)
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Сохранить", (dialog, which) -> {
                    boolean selected = allowMobile.isChecked();
                    if (selected == currentValue) return;

                    DuplicateNetworkPolicy.setMobileNetworkAllowed(this, selected);
                    String encryptedPassword = getPreferences(Context.MODE_PRIVATE)
                            .getString("password", "");
                    if (email == null || email.trim().isEmpty()
                            || encryptedPassword == null || encryptedPassword.trim().isEmpty()) {
                        Toast.makeText(this,
                                "Настройка сохранена. Очередь применит её при следующем запуске поиска.",
                                Toast.LENGTH_LONG).show();
                        return;
                    }

                    Toast.makeText(this,
                            selected
                                    ? "Мобильный интернет разрешён. Обновляю условия ожидающей задачи…"
                                    : "Выбран режим «Только Wi-Fi». Обновляю условия ожидающей задачи…",
                            Toast.LENGTH_LONG).show();

                    try {
                        cleanupStatusReader.execute(() -> {
                            try {
                                DuplicateAutoCleanupWorker.applyNetworkPolicy(
                                        getApplicationContext(), email, encryptedPassword);
                                uiHandler.post(() -> {
                                    if (!isFinishing()) {
                                        Toast.makeText(this,
                                                "Сетевые условия поиска дублей обновлены.",
                                                Toast.LENGTH_LONG).show();
                                    }
                                });
                            } catch (Exception error) {
                                AppErrorLog.record("DUPLICATE_NETWORK_POLICY",
                                        "Применение сетевого режима фонового поиска дублей", error);
                                uiHandler.post(() -> {
                                    if (!isFinishing()) {
                                        Toast.makeText(this,
                                                "Настройка сохранена, но очередь не удалось обновить. "
                                                        + "Повтори запуск поиска дублей.",
                                                Toast.LENGTH_LONG).show();
                                    }
                                });
                            }
                        });
                    } catch (RuntimeException rejected) {
                        AppErrorLog.record("DUPLICATE_NETWORK_POLICY",
                                "Постановка обновления сетевого режима в очередь", rejected);
                        Toast.makeText(this,
                                "Настройка сохранена. Новые задачи будут использовать её.",
                                Toast.LENGTH_LONG).show();
                    }
                })
                .show();
    }

    private void showCleanupStatusDialog() {
        if (cleanupStatusDialog != null && cleanupStatusDialog.isShowing()) {
            refreshCleanupStatusDialog();
            return;
        }

        cleanupStatusText = text("Получаю состояние фоновых задач…", 16, TEXT, false);
        cleanupStatusText.setPadding(dp(8), dp(8), dp(8), dp(8));
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(cleanupStatusText);

        cleanupStatusDialog = new AlertDialog.Builder(this)
                .setTitle("Статус фоновых задач")
                .setView(scroll)
                .setPositiveButton("Закрыть", null)
                .create();
        cleanupStatusDialog.setOnDismissListener(dialog -> {
            uiHandler.removeCallbacks(cleanupStatusRefreshRunnable);
            cleanupStatusDialog = null;
            cleanupStatusText = null;
        });
        cleanupStatusDialog.show();
        refreshCleanupStatusDialog();
    }

    private void refreshCleanupStatusDialog() {
        if (cleanupStatusDialog == null || !cleanupStatusDialog.isShowing()
                || cleanupStatusText == null
                || !cleanupStatusRefreshInFlight.compareAndSet(false, true)) {
            return;
        }

        try {
            cleanupStatusReader.execute(() -> {
                String duplicateStatus = readCleanupWorkStatus(
                        "Поиск дублей", DuplicateAutoCleanupWorker.UNIQUE_WORK_NAME, true);
                String screenshotStatus = readCleanupWorkStatus(
                        "Поиск и очистка скриншотов", ScreenshotAutoCleanupWorker.UNIQUE_WORK_NAME, false);
                String timestamp = new SimpleDateFormat("HH:mm:ss", Locale.ROOT)
                        .format(new java.util.Date());
                String result = "Поиск дублей\n" + duplicateStatus
                        + "\n\nОчистка скриншотов\n" + screenshotStatus
                        + "\n\nОбновлено: " + timestamp
                        + "\nСтатус обновляется автоматически каждые 3 секунды.";
                uiHandler.post(() -> {
                    cleanupStatusRefreshInFlight.set(false);
                    if (cleanupStatusDialog == null || !cleanupStatusDialog.isShowing()
                            || cleanupStatusText == null) return;
                    cleanupStatusText.setText(result);
                    uiHandler.removeCallbacks(cleanupStatusRefreshRunnable);
                    uiHandler.postDelayed(cleanupStatusRefreshRunnable, 3000L);
                });
            });
        } catch (RuntimeException rejected) {
            cleanupStatusRefreshInFlight.set(false);
            if (cleanupStatusText != null) {
                cleanupStatusText.setText("Не удалось обновить состояние: " + rejected.getMessage());
            }
        }
    }

    private String readCleanupWorkStatus(String title, String uniqueWorkName, boolean duplicate) {
        final List<WorkInfo> workInfos;
        try {
            workInfos = WorkManager.getInstance(getApplicationContext())
                    .getWorkInfosForUniqueWork(uniqueWorkName).get(8L, TimeUnit.SECONDS);
        } catch (Exception error) {
            return "Не удалось получить состояние WorkManager: "
                    + (error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage());
        }

        boolean hasActiveWork = false;
        if (workInfos != null) {
            for (WorkInfo info : workInfos) {
                if (info == null) continue;
                WorkInfo.State workState = info.getState();
                if (workState == WorkInfo.State.RUNNING
                        || workState == WorkInfo.State.ENQUEUED
                        || workState == WorkInfo.State.BLOCKED) {
                    hasActiveWork = true;
                    break;
                }
            }
        }
        if (CleanupProgressFormatter.shouldWaitForDuplicateIndex(
                duplicate, automaticIndexSyncScheduled.get(),
                foregroundIndexScanInProgress, hasActiveWork)) {
            return "Состояние: ожидает завершения синхронизации облака.\n"
                    + "Сейчас MailCloud обновляет локальный индекс медиафайлов.\n"
                    + "Поиск дублей запустится автоматически после завершения сканирования.";
        }
        if (workInfos == null || workInfos.isEmpty()) {
            if (duplicate && isDuplicateCleanupPendingForeground(getApplicationContext())) {
                return "Состояние: ожидает запуска из открытого приложения.\n"
                        + "Оставь MailCloud открытым; поиск будет поставлен в очередь автоматически.";
            }
            return "Состояние: ещё не запускалась.\n"
                    + "Запусти эту очистку из верхних пунктов настроек.";
        }

        WorkInfo running = null;
        WorkInfo enqueued = null;
        WorkInfo blocked = null;
        WorkInfo latest = null;
        boolean anyFailed = false;
        boolean anyCancelled = false;
        boolean allSucceeded = true;

        int completedChecked = 0;
        int completedDeleted = 0;
        int remainingPrimary = -1;
        int remainingSecondary = -1;
        String completedStage = null;

        for (WorkInfo info : workInfos) {
            if (info == null) continue;
            latest = info;
            WorkInfo.State state = info.getState();
            if (state == WorkInfo.State.RUNNING) running = info;
            else if (state == WorkInfo.State.ENQUEUED) enqueued = info;
            else if (state == WorkInfo.State.BLOCKED) blocked = info;
            if (state == WorkInfo.State.FAILED) anyFailed = true;
            if (state == WorkInfo.State.CANCELLED) anyCancelled = true;
            if (state != WorkInfo.State.SUCCEEDED) allSucceeded = false;

            if (state == WorkInfo.State.SUCCEEDED) {
                androidx.work.Data output = info.getOutputData();
                completedChecked += Math.max(0, output.getInt(
                        duplicate ? "checked_candidates" : "checked", 0));
                completedDeleted += Math.max(0, output.getInt(
                        duplicate ? "deleted_to_trash" : "deleted", 0));
                int primary = output.getInt(
                        duplicate ? "remaining_hash_candidates" : "remaining_to_classify", -1);
                int secondary = output.getInt(
                        duplicate ? "remaining_verified_copies" : "remaining_to_delete", -1);
                if (primary >= 0) remainingPrimary = primary;
                if (secondary >= 0) remainingSecondary = secondary;
                String stage = output.getString("stage");
                if (stage != null) completedStage = stage;
            }
        }

        WorkInfo selected = running != null ? running
                : enqueued != null ? enqueued
                : blocked != null ? blocked : latest;
        if (selected == null) return title + ": состояние недоступно.";

        WorkInfo.State state = selected.getState();
        boolean allowMobileNetwork = DuplicateNetworkPolicy.isMobileNetworkAllowed(this);
        boolean screenshotCountsRead = false;
        int screenshotCheckedFromDatabase = -1;
        if (!duplicate) {
            MediaIndexDatabase statusDatabase = null;
            try {
                statusDatabase = new MediaIndexDatabase(getApplicationContext());
                int totalImages = statusDatabase.countImageFiles();
                int unclassifiedImages = statusDatabase.countUnclassifiedScreenshotCandidates();
                int pendingScreenshotDeletes = statusDatabase.countAutoDeleteScreenshotFiles();
                screenshotCheckedFromDatabase = Math.max(0, totalImages - unclassifiedImages);
                remainingPrimary = Math.max(0, unclassifiedImages);
                remainingSecondary = Math.max(0, pendingScreenshotDeletes);
                screenshotCountsRead = true;
            } catch (Exception statusDatabaseError) {
                AppErrorLog.record("CLEANUP_STATUS_DATABASE",
                        "Не удалось получить актуальные счётчики скриншотов из SQLite",
                        statusDatabaseError);
            } finally {
                if (statusDatabase != null) {
                    try {
                        statusDatabase.close();
                    } catch (Exception closeError) {
                        AppErrorLog.record("CLEANUP_STATUS_DATABASE_CLOSE",
                                "Не удалось закрыть базу после чтения статуса очистки",
                                closeError);
                    }
                }
            }
        }
        boolean screenshotBatchCompletedWithRemainingFiles = !duplicate
                && screenshotCountsRead
                && state == WorkInfo.State.SUCCEEDED
                && (remainingPrimary > 0 || remainingSecondary > 0);
        String stateLabel = screenshotBatchCompletedWithRemainingFiles
                ? CleanupProgressFormatter.screenshotCompletionLabel(
                        remainingPrimary, remainingSecondary)
                : CleanupProgressFormatter.stateLabel(
                        state.name(), duplicate, allowMobileNetwork);
        boolean deferredDuplicate = duplicate
                && isDuplicateCleanupPendingForeground(getApplicationContext());
        if (deferredDuplicate && state != WorkInfo.State.RUNNING
                && state != WorkInfo.State.ENQUEUED && state != WorkInfo.State.BLOCKED) {
            stateLabel = "Ожидает запуска из открытого приложения";
        }
        androidx.work.Data progress = selected.getProgress();
        int currentChecked = progress.getInt(duplicate ? "checked_candidates" : "checked", 0);
        int currentDeleted = progress.getInt(duplicate ? "deleted_to_trash" : "deleted", 0);
        int primaryFromProgress = progress.getInt(
                duplicate ? "remaining_hash_candidates" : "remaining_to_classify", -1);
        int secondaryFromProgress = progress.getInt(
                duplicate ? "remaining_verified_copies" : "remaining_to_delete", -1);
        if (primaryFromProgress >= 0 && (duplicate || !screenshotCountsRead)) {
            remainingPrimary = primaryFromProgress;
        }
        if (secondaryFromProgress >= 0 && (duplicate || !screenshotCountsRead)) {
            remainingSecondary = secondaryFromProgress;
        }

        int checked = !duplicate && screenshotCountsRead
                ? screenshotCheckedFromDatabase
                : completedChecked
                    + ((state == WorkInfo.State.RUNNING) ? Math.max(0, currentChecked) : 0);
        int deleted = completedDeleted
                + ((state == WorkInfo.State.RUNNING) ? Math.max(0, currentDeleted) : 0);

        String stage = progress.getString("stage");
        if (stage == null) stage = selected.getOutputData().getString("stage");
        if (stage == null) stage = completedStage;
        StringBuilder result = new StringBuilder(320);
        result.append("Состояние: ").append(stateLabel);
        if (duplicate) {
            result.append("\nСеть: ").append(DuplicateNetworkPolicy.statusLabel(allowMobileNetwork));
        }
        if (stage != null && state == WorkInfo.State.RUNNING) {
            result.append("\nЭтап: ").append(CleanupProgressFormatter.stageLabel(stage));
        }

        if (duplicate) {
            if (remainingPrimary >= 0) {
                int percent = CleanupProgressFormatter.percent(checked, remainingPrimary);
                result.append("\nПроверка SHA-256: ").append(checked).append(" / ")
                        .append(checked + remainingPrimary).append(" (").append(percent).append("%)");
                result.append("\nОсталось кандидатов на проверку: ").append(remainingPrimary);
            } else {
                result.append("\nПроверено кандидатов SHA-256: ").append(checked);
            }
            result.append("\nПодтверждённых лишних копий ожидает удаления: ")
                    .append(Math.max(0, remainingSecondary));
            result.append("\nПеремещено в корзину: ").append(deleted);
        } else {
            if (remainingPrimary >= 0) {
                int percent = CleanupProgressFormatter.percent(checked, remainingPrimary);
                result.append("\nКлассифицировано файлов: ").append(checked).append(" / ")
                        .append(checked + remainingPrimary).append(" (").append(percent).append("%)");
                result.append("\nОсталось классифицировать: ").append(remainingPrimary);
            } else {
                result.append("\nПроверено файлов: ").append(checked);
            }
            result.append("\nПодтверждённых скриншотов ожидает удаления: ")
                    .append(Math.max(0, remainingSecondary));
            result.append("\nПеремещено в корзину: ").append(deleted);
        }

        if (state == WorkInfo.State.ENQUEUED && duplicate && !allowMobileNetwork) {
            result.append("\nПримечание: поиск дублей ждёт Wi-Fi без тарификации.");
        } else if (state == WorkInfo.State.ENQUEUED && duplicate) {
            result.append("\nПримечание: мобильная сеть разрешена; задача ждёт подключения или очереди.");
        }
        if (state == WorkInfo.State.FAILED) {
            result.append("\nПодробности: Настройки → Ошибки — скачать журнал.");
            String failedStage = progress.getString("stage");
            if ("waiting_for_app_foreground".equals(failedStage)
                    || (duplicate && deferredDuplicate)) {
                result.append("\nAndroid отложил запуск фоновой службы. "
                        + "Повторная постановка в очередь выполняется автоматически, "
                        + "когда приложение открыто.");
            } else if ("stalled".equals(failedStage)) {
                result.append("\nПроверь журнал ошибок; автоматическое повторение остановлено.");
            } else if ("network_unavailable".equals(failedStage)) {
                result.append("\nСвязь с Mail.ru не восстановилась после нескольких попыток. Проверь интернет и запусти поиск из открытого приложения.");
            }
        } else if (state == WorkInfo.State.CANCELLED) {
            result.append("\nЗадача остановлена Android или пользователем.");
        } else if (state == WorkInfo.State.SUCCEEDED && anyFailed) {
            result.append("\nВ одной из предыдущих партий была ошибка; проверь журнал.");
        } else if (state == WorkInfo.State.SUCCEEDED && anyCancelled) {
            result.append("\nОдна из предыдущих партий была остановлена.");
        } else if (screenshotBatchCompletedWithRemainingFiles) {
            result.append("\nОчистка ещё не закончена: в индексе осталось классифицировать ")
                    .append(remainingPrimary).append(" изображений.");
            if (remainingSecondary > 0) {
                result.append("\nПодтверждённых скриншотов ожидает удаления: ")
                        .append(remainingSecondary).append(".");
            }
            result.append("\nПоследняя партия завершена; остаток проверен непосредственно по базе.");
        } else if (state == WorkInfo.State.SUCCEEDED && allSucceeded) {
            result.append("\nВсе партии этой последовательности завершены.");
        }
        return result.toString();
    }

    private void requestErrorLogExport() {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("text/plain");
        String timestamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT)
                .format(new java.util.Date());
        intent.putExtra(Intent.EXTRA_TITLE, "MailCloud-errors-" + timestamp + ".log");
        try {
            startActivityForResult(intent, ERROR_LOG_EXPORT_REQUEST);
        } catch (Exception exception) {
            AppErrorLog.record("ERROR_LOG_EXPORT_OPEN", "Сохранение журнала ошибок", exception);
            Toast.makeText(this,
                    "Не удалось открыть сохранение файла: " + exception.getMessage(),
                    Toast.LENGTH_LONG).show();
        }
    }

    private void requestCrashLogExport() {
        if (!AppErrorLog.hasCrashReport(this)) {
            Toast.makeText(this,
                    "Аварийный отчёт пока не создан. Он появится здесь после аварийного закрытия приложения.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("text/plain");
        String timestamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT)
                .format(new java.util.Date());
        intent.putExtra(Intent.EXTRA_TITLE, "MailCloud-crash-" + timestamp + ".log");
        try {
            startActivityForResult(intent, CRASH_LOG_EXPORT_REQUEST);
        } catch (Exception exception) {
            AppErrorLog.record("CRASH_LOG_EXPORT_OPEN",
                    "Сохранение аварийного отчёта", exception);
            Toast.makeText(this,
                    "Не удалось открыть сохранение аварийного отчёта: " + exception.getMessage(),
                    Toast.LENGTH_LONG).show();
        }
    }

    private void showSharedCatalogStatusDialog() {
        if (indexDatabase == null) return;
        String lastSuccess = "ещё не синхронизировался";
        long lastSuccessAt = indexDatabase.getSharedCatalogLastSuccessAt();
        if (lastSuccessAt > 0L) {
            lastSuccess = new SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.ROOT)
                    .format(new java.util.Date(lastSuccessAt));
        }
        String snapshot = indexDatabase.isSharedCatalogSnapshotPublished()
                ? "опубликован" : "ещё не опубликован";
        String message = "Расположение в корне Mail.ru WebDAV:\n"
                + "/.mailcloud-catalog/\n\n"
                + "Это скрытая папка с журналами событий и частями снимка, а не один общий JSON-файл."
                + "\n\nID этого устройства: " + indexDatabase.getSharedCatalogDeviceId()
                + "\nСобытий ожидают отправки: " + indexDatabase.getSharedCatalogPendingEventCount()
                + "\nСнимок этого устройства: " + snapshot
                + "\nСнимок другого устройства импортирован: "
                + (indexDatabase.isSharedCatalogSnapshotImported() ? "да" : "нет")
                + "\nПоследняя успешная синхронизация: " + lastSuccess;
        new AlertDialog.Builder(this)
                .setTitle("Общий облачный каталог")
                .setMessage(message)
                .setPositiveButton("Синхронизировать сейчас",
                        (dialog, which) -> synchronizeSharedCatalogNow())
                .setNegativeButton("Закрыть", null)
                .show();
    }

    private void synchronizeSharedCatalogNow() {
        if (client == null || indexDatabase == null) {
            Toast.makeText(this, "Сначала подключись к облаку Mail.ru.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        Toast.makeText(this, "Проверяю общий каталог в облаке…",
                Toast.LENGTH_SHORT).show();
        AppErrorLog.note("SHARED_CATALOG_MANUAL_SYNC_START",
                "trigger=user_button; pending_before="
                        + indexDatabase.getSharedCatalogPendingEventCount());
        try {
            sharedCatalogWorker.execute(() -> {
                long startedAt = System.currentTimeMillis();
                try {
                    SharedCatalogSync.Result result = runSharedCatalogSync();
                    AppErrorLog.note("SHARED_CATALOG_MANUAL_SYNC_SUCCESS",
                            "duration_ms=" + (System.currentTimeMillis() - startedAt)
                                    + "; published=" + result.published
                                    + "; pulled=" + result.pulled
                                    + "; applied=" + result.applied
                                    + "; has_more=" + result.hasMore
                                    + "; pending_after="
                                    + indexDatabase.getSharedCatalogPendingEventCount());
                    if (result.applied > 0) refreshAfterSharedCatalogChanges();
                    String message = "Общий каталог синхронизирован."
                            + "\nОтправлено событий: " + result.published
                            + "\nПолучено событий: " + result.pulled
                            + "\nПрименено изменений: " + result.applied
                            + "\nОстались следующие события: " + (result.hasMore ? "да" : "нет")
                            + "\nСобытий в локальной очереди: "
                            + indexDatabase.getSharedCatalogPendingEventCount();
                    runOnUiThread(() -> {
                        if (!isFinishing() && !isDestroyed()) {
                            new AlertDialog.Builder(this)
                                    .setTitle("Синхронизация завершена")
                                    .setMessage(message)
                                    .setPositiveButton("ОК", null)
                                    .show();
                        }
                    });
                } catch (Exception exception) {
                    AppErrorLog.record("SHARED_CATALOG_MANUAL_SYNC", ".mailcloud-catalog", exception);
                    runOnUiThread(() -> {
                        if (!isFinishing() && !isDestroyed()) {
                            new AlertDialog.Builder(this)
                                    .setTitle("Общий каталог недоступен")
                                    .setMessage((exception.getMessage() == null
                                            ? exception.getClass().getSimpleName()
                                            : exception.getMessage())
                                            + "\n\nПодробности записаны в журнал ошибок в настройках.")
                                    .setPositiveButton("ОК", null)
                                    .show();
                        }
                    });
                }
            });
        } catch (RuntimeException rejected) {
            AppErrorLog.record("SHARED_CATALOG_MANUAL_SYNC_QUEUE", ".mailcloud-catalog", rejected);
            Toast.makeText(this, "Не удалось запустить синхронизацию общего каталога.",
                    Toast.LENGTH_LONG).show();
        }
    }

    private void beginGalleryFolderPicker() {
        if (client == null) {
            Toast.makeText(this, "Сначала подключи облако Mail.ru.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        galleryFolderPickerUrlHistory.clear();
        galleryFolderPickerPathHistory.clear();
        showGalleryFolderPicker(client.rootUrl(), "Все папки");
    }

    private void showGalleryFolderPicker(String folderUrl, String folderPath) {
        if (client == null) return;
        showProgress("Получаю список папок…");
        worker.execute(() -> {
            ArrayList<WebDavClient.CloudEntry> entries;
            try {
                entries = client.listFolder(folderUrl);
            } catch (Exception exception) {
                String message = exception.getMessage();
                runOnUiThread(() -> {
                    if (!isFinishing()) {
                        showCalendar();
                        Toast.makeText(this, "Не удалось получить список папок: "
                                + (message == null ? "ошибка WebDAV" : message),
                                Toast.LENGTH_LONG).show();
                    }
                });
                return;
            }

            ArrayList<WebDavClient.CloudEntry> directories = new ArrayList<>();
            for (WebDavClient.CloudEntry entry : entries) {
                if (entry.directory) directories.add(entry);
            }

            runOnUiThread(() -> {
                if (isFinishing()) return;
                ArrayList<String> labels = new ArrayList<>();
                labels.add(folderUrl.equals(client.rootUrl())
                        ? "Использовать все папки облака"
                        : "Использовать только «" + folderPath + "»");
                boolean canGoUp = !galleryFolderPickerUrlHistory.isEmpty();
                if (canGoUp) labels.add("⬆ Назад");
                for (WebDavClient.CloudEntry directory : directories) {
                    labels.add("📁 " + directory.name);
                }

                final int directoryStart = canGoUp ? 2 : 1;
                AlertDialog dialog = new AlertDialog.Builder(this)
                        .setTitle("Папка для календарной галереи")
                        .setItems(labels.toArray(new String[0]), (dialogInterface, which) -> {
                            if (which == 0) {
                                applyGalleryFolderScope(
                                        folderUrl.equals(client.rootUrl()) ? "" : folderUrl,
                                        folderUrl.equals(client.rootUrl()) ? "Все папки" : folderPath);
                                return;
                            }
                            if (which == 1 && canGoUp) {
                                int last = galleryFolderPickerUrlHistory.size() - 1;
                                String parentUrl = galleryFolderPickerUrlHistory.remove(last);
                                String parentPath = galleryFolderPickerPathHistory.remove(last);
                                showGalleryFolderPicker(parentUrl, parentPath);
                                return;
                            }
                            int index = which - directoryStart;
                            if (index >= 0 && index < directories.size()) {
                                WebDavClient.CloudEntry selectedFolder = directories.get(index);
                                galleryFolderPickerUrlHistory.add(folderUrl);
                                galleryFolderPickerPathHistory.add(folderPath);
                                showGalleryFolderPicker(
                                        selectedFolder.url,
                                        "Все папки".equals(folderPath)
                                                ? selectedFolder.name
                                                : folderPath + " / " + selectedFolder.name);
                            }
                        })
                        .setNegativeButton("Отмена", (dialogInterface, which) -> showCalendar())
                        .create();
                dialog.setOnCancelListener(ignored -> showCalendar());
                dialog.show();
            });
        });
    }

    private void applyGalleryFolderScope(String folderUrl, String folderName) {
        String normalizedUrl = folderUrl == null ? "" : folderUrl.trim();
        if (!normalizedUrl.isEmpty() && !normalizedUrl.endsWith("/")) {
            normalizedUrl += "/";
        }
        galleryFolderUrl = normalizedUrl;
        galleryFolderName = folderName == null || folderName.trim().isEmpty()
                ? "Все папки" : folderName.trim();
        indexDatabase.setFolderScope(galleryFolderUrl);
        folderNavigationMode = false;
        currentFolderUrl = null;
        folderUrlHistory.clear();
        folderNameHistory.clear();
        cloudFolderEntries.clear();
        cloudFolderMedia.clear();
        loadedCloudFolderUrl = null;
        cloudFolderLoading = false;
        cloudFolderRequestToken++;
        getPreferences(Context.MODE_PRIVATE).edit()
                .putBoolean("folder_navigation_mode", false)
                .putString("gallery_folder_url", galleryFolderUrl)
                .putString("gallery_folder_name", galleryFolderName)
                // A remembered day from another folder must not be restored.
                .putInt("last_gallery_year", 0)
                .remove("last_gallery_focus_url")
                .putInt("last_gallery_page", 0)
                .putInt("last_gallery_scroll_y", 0)
                .apply();

        selected.clear();
        filter = "all";
        sameDayYearsMode = false;
        level = 0;
        mediaPage = 0;
        galleryFocusUrl = null;
        galleryScrollY = 0;
        showLatestDay();
        Toast.makeText(this,
                "Галерея: " + galleryFolderName,
                Toast.LENGTH_SHORT).show();
    }

    private void showAutoUploadSettingsDialog() {
        if (!BuildConfig.IS_MOBILE) return;
        android.content.SharedPreferences preferences = getPreferences(Context.MODE_PRIVATE);
        String sourceName = preferences.getString("auto_upload_source_name", "");
        String destinationName = preferences.getString("auto_upload_destination_name", "");
        String sourceUri = preferences.getString("auto_upload_source_uri", "");
        String destinationUrl = preferences.getString("auto_upload_destination_url", "");
        boolean enabled = preferences.getBoolean("auto_upload_enabled", false);
        boolean configured = !sourceUri.isEmpty() && !destinationUrl.isEmpty();
        String message;
        if (configured) {
            message = "Телефон: " + sourceName + "\nОблако: " + destinationName
                    + "\n\nПри запуске MailCloud новые фото и видео будут загружаться автоматически. "
                    + "Совпадения проверяются по имени, размеру и SHA-256. "
                    + "После подтверждения, что копия есть в облаке, файл удаляется с телефона.\n\nСостояние: "
                    + (enabled ? "включено" : "выключено");
        } else {
            message = "Выбери папку с фото и видео на телефоне, затем папку назначения в облаке Mail.ru. "
                    + "После подтверждённой загрузки локальные файлы будут удаляться.";
        }

        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle("Автозагрузка файлов")
                .setMessage(message)
                .setPositiveButton(configured ? "Изменить папки" : "Настроить",
                        (dialog, which) -> beginAutoUploadSetup())
                .setNegativeButton("Закрыть", null);
        if (configured) {
            builder.setNeutralButton(enabled ? "Выключить" : "Включить", (dialog, which) -> {
                boolean nextEnabled = !enabled;
                preferences.edit().putBoolean("auto_upload_enabled", nextEnabled).apply();
                Toast.makeText(this, nextEnabled
                        ? "Автозагрузка включена." : "Автозагрузка выключена.",
                        Toast.LENGTH_SHORT).show();
                if (nextEnabled) scheduleAutoUploadNow();
            });
        }
        builder.show();
    }

    private void beginAutoUploadSetup() {
        if (!BuildConfig.IS_MOBILE) return;
        autoUploadPickerUrlHistory.clear();
        autoUploadPickerPathHistory.clear();
        if (client == null) {
            Toast.makeText(this, "Сначала подключи облако Mail.ru.", Toast.LENGTH_LONG).show();
            return;
        }
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        picker.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(picker, AUTO_UPLOAD_TREE_REQUEST);
        } catch (Exception exception) {
            Toast.makeText(this, "Не удалось открыть выбор папки телефона.",
                    Toast.LENGTH_LONG).show();
        }
    }

    private void showAutoUploadRemoteFolderPicker(String folderUrl, String folderPath) {
        if (!BuildConfig.IS_MOBILE || client == null) return;
        showProgress("Получаю список папок облака…");
        worker.execute(() -> {
            ArrayList<WebDavClient.CloudEntry> entries;
            try {
                entries = client.listFolder(folderUrl);
            } catch (Exception exception) {
                String error = exception.getMessage();
                runOnUiThread(() -> {
                    if (!isFinishing()) {
                        showCalendar();
                        Toast.makeText(this, "Не удалось открыть папки облака: "
                                + (error == null ? "ошибка WebDAV" : error),
                                Toast.LENGTH_LONG).show();
                    }
                });
                return;
            }
            ArrayList<WebDavClient.CloudEntry> directories = new ArrayList<>();
            for (WebDavClient.CloudEntry entry : entries) {
                if (entry.directory) directories.add(entry);
            }
            runOnUiThread(() -> {
                if (isFinishing()) return;
                ArrayList<String> labels = new ArrayList<>();
                labels.add("Выбрать эту папку — " + folderPath);
                if (!autoUploadPickerUrlHistory.isEmpty()) labels.add("⬆ Назад");
                for (WebDavClient.CloudEntry directory : directories) {
                    labels.add("📁 " + directory.name);
                }
                final boolean canGoUp = !autoUploadPickerUrlHistory.isEmpty();
                final int directoryStart = canGoUp ? 2 : 1;
                new AlertDialog.Builder(this)
                        .setTitle("Куда загружать в облаке?")
                        .setItems(labels.toArray(new String[0]), (dialog, which) -> {
                            if (which == 0) {
                                android.content.SharedPreferences.Editor editor =
                                        getPreferences(Context.MODE_PRIVATE).edit();
                                editor.putString("auto_upload_destination_url", folderUrl)
                                        .putString("auto_upload_destination_name", folderPath)
                                        .putBoolean("auto_upload_enabled", true)
                                        .apply();
                                Toast.makeText(this, "Автозагрузка настроена. Начинаю первую проверку.",
                                        Toast.LENGTH_LONG).show();
                                scheduleAutoUploadNow();
                                return;
                            }
                            if (which == 1 && canGoUp) {
                                int last = autoUploadPickerUrlHistory.size() - 1;
                                String previousUrl = autoUploadPickerUrlHistory.remove(last);
                                String previousPath = autoUploadPickerPathHistory.remove(last);
                                showAutoUploadRemoteFolderPicker(previousUrl, previousPath);
                                return;
                            }
                            int index = which - directoryStart;
                            if (index >= 0 && index < directories.size()) {
                                WebDavClient.CloudEntry selectedFolder = directories.get(index);
                                autoUploadPickerUrlHistory.add(folderUrl);
                                autoUploadPickerPathHistory.add(folderPath);
                                showAutoUploadRemoteFolderPicker(
                                        selectedFolder.url,
                                        folderPath + " / " + selectedFolder.name);
                            }
                        })
                        .setNegativeButton("Отмена", (dialog, which) -> showCalendar())
                        .setOnCancelListener(dialog -> showCalendar())
                        .show();
            });
        });
    }

    private void scheduleAutoUploadNow() {
        if (!BuildConfig.IS_MOBILE || client == null) return;
        showProgress("Автозагрузка файлов…");
        worker.execute(() -> {
            runAutomaticUploadIfConfigured();
            runOnUiThread(() -> {
                if (!isFinishing()) showCalendar();
            });
        });
    }

    private void runAutomaticUploadIfConfigured() {
        if (!BuildConfig.IS_MOBILE || client == null || !autoUploadInProgress.compareAndSet(false, true)) {
            return;
        }
        AutoUploadSummary summary = new AutoUploadSummary();
        try {
            android.content.SharedPreferences preferences = getPreferences(Context.MODE_PRIVATE);
            if (!preferences.getBoolean("auto_upload_enabled", false)) return;
            String sourceValue = preferences.getString("auto_upload_source_uri", "");
            String destinationUrl = preferences.getString("auto_upload_destination_url", "");
            if (sourceValue.isEmpty() || destinationUrl.isEmpty()) return;
            Uri sourceUri = Uri.parse(sourceValue);
            DocumentFile sourceFolder = DocumentFile.fromTreeUri(this, sourceUri);
            if (sourceFolder == null || !sourceFolder.isDirectory()
                    || !sourceFolder.canRead() || !sourceFolder.canWrite()) {
                throw new IOException("У выбранной папки телефона нет постоянного доступа на чтение и удаление файлов. Настрой автозагрузку заново.");
            }
            HashMap<String, String> remoteHashCache = new HashMap<>();
            syncAutoUploadDirectory(sourceFolder, destinationUrl, 0, summary, remoteHashCache);
        } catch (Exception exception) {
            AppErrorLog.record("AUTO_UPLOAD", "Фоновая автозагрузка", exception);
            summary.failure(exception.getMessage() == null ? "ошибка автозагрузки" : exception.getMessage());
        } finally {
            autoUploadInProgress.set(false);
        }

        if (summary.uploaded > 0) requestSharedCatalogSync();
        final String message = "Автозагрузка: отправлено " + summary.uploaded
                + ", уже было в облаке " + summary.alreadyPresent
                + ", удалено с телефона " + summary.deletedFromPhone
                + ", ошибок " + summary.failed
                + (summary.firstError == null ? "" : ". " + summary.firstError);
        runOnUiThread(() -> {
            if (!isFinishing() && (summary.uploaded > 0 || summary.alreadyPresent > 0 || summary.failed > 0)) {
                Toast.makeText(this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void syncAutoUploadDirectory(
            DocumentFile localFolder,
            String remoteFolderUrl,
            int depth,
            AutoUploadSummary summary,
            Map<String, String> remoteHashCache) throws IOException {
        if (depth > 20) {
            summary.failure("Пропущена слишком глубокая вложенность папок.");
            return;
        }
        ArrayList<WebDavClient.CloudEntry> remoteEntries = client.listFolder(remoteFolderUrl);
        DocumentFile[] localEntries = localFolder.listFiles();

        for (DocumentFile localEntry : localEntries) {
            if (Thread.currentThread().isInterrupted()) {
                throw new IOException("Автозагрузка прервана.");
            }
            String localName = localEntry.getName();
            if (localName == null || localName.trim().isEmpty()) continue;

            // MediaProvider may expose deleted Android media through SAF as
            // ".trashed-<timestamp>-<original-name>". It must not be uploaded again.
            if (AutoUploadFileFilter.isAndroidTrashedEntry(localName)) continue;

            if (localEntry.isDirectory()) {
                if (!isValidFolderName(localName)) {
                    summary.failure("Пропущена папка с недопустимым именем: " + localName);
                    continue;
                }
                WebDavClient.CloudEntry remoteDirectory = null;
                for (WebDavClient.CloudEntry remote : remoteEntries) {
                    if (remote.directory && remote.name.equalsIgnoreCase(localName)) {
                        remoteDirectory = remote;
                        break;
                    }
                }
                String childRemoteUrl;
                if (remoteDirectory != null) {
                    childRemoteUrl = remoteDirectory.url;
                } else {
                    try {
                        client.createFolder(remoteFolderUrl, localName);
                        childRemoteUrl = buildAutoUploadChildFolderUrl(remoteFolderUrl, localName);
                        remoteEntries.add(new WebDavClient.CloudEntry(
                                childRemoteUrl, localName, true, false, 0L, 0L, 0L));
                    } catch (Exception exception) {
                        summary.failure("Папка " + localName + ": " + exception.getMessage());
                        continue;
                    }
                }
                try {
                    syncAutoUploadDirectory(localEntry, childRemoteUrl, depth + 1,
                            summary, remoteHashCache);
                } catch (Exception exception) {
                    summary.failure("Папка " + localName + ": " + exception.getMessage());
                }
                continue;
            }

            if (!localEntry.isFile()) continue;
            String fileName = localName.trim();
            String mimeType = localEntry.getType();
            if (!WebDavClient.isSupportedMediaFile(fileName)
                    && fileName.lastIndexOf('.') < 0
                    && mimeType != null && (mimeType.startsWith("image/") || mimeType.startsWith("video/"))) {
                String extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType);
                if (extension != null && !extension.trim().isEmpty()) fileName += "." + extension.trim();
            }
            if (!WebDavClient.isSupportedMediaFile(fileName)) continue;

            File temporaryFile = null;
            try {
                long fileSize = localEntry.length();
                WebDavClient.UploadSource uploadSource;
                if (fileSize > 0L) {
                    uploadSource = createDocumentUploadSource(localEntry, fileSize);
                } else {
                    // Unknown-length providers use the legacy disk-backed path so
                    // the WebDAV request always has a reliable Content-Length.
                    temporaryFile = File.createTempFile(
                            "mailcloud-autoupload-", ".tmp", getCacheDir());
                    copyDocumentFileToCache(localEntry, temporaryFile);
                    fileSize = temporaryFile.length();
                    uploadSource = createFileUploadSource(temporaryFile);
                }
                WebDavClient.CloudEntry sameName = null;
                for (WebDavClient.CloudEntry remote : remoteEntries) {
                    if (!remote.directory && remote.name.equalsIgnoreCase(fileName)) {
                        sameName = remote;
                        break;
                    }
                }

                if (sameName != null && sameName.size == fileSize) {
                    try {
                        // Hash only when a same-name, same-size remote candidate exists.
                        // New files no longer incur an extra complete local read.
                        String localHash = sha256UploadSource(uploadSource);
                        String remoteHash = remoteHashCache.get(sameName.url);
                        if (remoteHash == null) {
                            remoteHash = client.sha256(sameName.url, null);
                            remoteHashCache.put(sameName.url, remoteHash);
                        }
                        if (localHash.equals(remoteHash)) {
                            summary.alreadyPresent++;
                            if (localEntry.delete()) summary.deletedFromPhone++;
                            else summary.failure("Файл уже есть в облаке, но не удалось удалить локальную копию: " + fileName);
                            continue;
                        }
                    } catch (Exception ignored) {
                        // An uncertain hash is never treated as a duplicate and never authorizes deletion.
                    }
                }

                String uploadName = uniqueAutoUploadFileName(fileName, remoteEntries);
                final long startedAt = SystemClock.elapsedRealtime();
                final long[] lastUiUpdateAt = {0L};
                final int[] lastPercent = {-2};
                runOnUiThread(() -> setProgressLabel("Загружаю: " + uploadName));
                client.uploadFile(remoteFolderUrl, uploadName, uploadSource,
                        mimeType == null ? getMediaMimeType(uploadName,
                                isVideoName(uploadName)) : mimeType,
                        (sentBytes, totalBytes) -> reportUploadProgress(
                                1, 1, uploadName, sentBytes, totalBytes,
                                startedAt, lastUiUpdateAt, lastPercent));
                String uploadedUrl = buildAutoUploadFileUrl(remoteFolderUrl, uploadName);
                if (!verifyAutoUploadedFile(uploadedUrl, fileSize)) {
                    throw new IOException("Сервер не подтвердил наличие полной копии в облаке.");
                }
                try {
                    WebDavClient.RemoteMetadata metadata = client.getRemoteMetadata(uploadedUrl);
                    WebDavClient.MediaFile uploadedItem = new WebDavClient.MediaFile(
                            uploadedUrl, uploadName, isVideoName(uploadName), metadata.size,
                            metadata.modifiedAt, 0L, metadata.createdAt, "");
                    indexUploadedMediaAndEnrich(uploadedItem);
                } catch (IOException metadataUnavailable) {
                    // A later regular index scan remains the fallback.
                }
                summary.uploaded++;
                boolean isVideo = isVideoName(uploadName);
                remoteEntries.add(new WebDavClient.CloudEntry(
                        uploadedUrl, uploadName, false, isVideo, fileSize,
                        System.currentTimeMillis(), 0L));
                if (localEntry.delete()) {
                    summary.deletedFromPhone++;
                } else {
                    summary.failure("Файл загружен и проверен, но локальную копию удалить не удалось: " + fileName);
                }
            } catch (Exception exception) {
                summary.failure(fileName + ": "
                        + (exception.getMessage() == null ? "ошибка загрузки" : exception.getMessage()));
            } finally {
                if (temporaryFile != null && temporaryFile.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    temporaryFile.delete();
                }
            }
        }
    }

    private void copyDocumentFileToCache(DocumentFile source, File destination) throws IOException {
        InputStream input = getContentResolver().openInputStream(source.getUri());
        if (input == null) throw new IOException("Не удалось прочитать файл телефона.");
        try (InputStream stream = input;
             FileOutputStream output = new FileOutputStream(destination, false)) {
            byte[] buffer = new byte[64 * 1024];
            int count;
            while ((count = stream.read(buffer)) != -1) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new IOException("Подготовка файла прервана.");
                }
                output.write(buffer, 0, count);
            }
            output.flush();
        }
    }

    private String sha256UploadSource(WebDavClient.UploadSource source) throws IOException {
        final MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException exception) {
            throw new IOException("SHA-256 недоступен на устройстве.", exception);
        }
        InputStream opened = source.openStream();
        if (opened == null) throw new IOException("Не удалось открыть файл для проверки дубликата.");
        try (InputStream input = opened) {
            byte[] buffer = new byte[256 * 1024];
            int count;
            while ((count = input.read(buffer)) != -1) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new IOException("Проверка дубликата прервана.");
                }
                digest.update(buffer, 0, count);
            }
        }
        StringBuilder result = new StringBuilder(64);
        for (byte value : digest.digest()) {
            result.append(String.format(Locale.US, "%02x", value & 0xFF));
        }
        return result.toString();
    }

    private boolean verifyAutoUploadedFile(String fileUrl, long expectedSize) {
        for (int attempt = 0; attempt < 6; attempt++) {
            try {
                WebDavClient.RemoteMetadata metadata = client.getRemoteMetadata(fileUrl);
                if (metadata.size == expectedSize) return true;
            } catch (Exception ignored) { }
            if (attempt < 5) {
                try {
                    Thread.sleep(500L);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
        }
        return false;
    }

    private String buildAutoUploadChildFolderUrl(String parentUrl, String name) {
        String parent = parentUrl.endsWith("/") ? parentUrl : parentUrl + "/";
        return parent + Uri.encode(name) + "/";
    }

    private String buildAutoUploadFileUrl(String parentUrl, String name) {
        String parent = parentUrl.endsWith("/") ? parentUrl : parentUrl + "/";
        return parent + Uri.encode(name);
    }

    private String uniqueAutoUploadFileName(
            String originalName, List<WebDavClient.CloudEntry> remoteEntries) {
        boolean exists = false;
        for (WebDavClient.CloudEntry remote : remoteEntries) {
            if (!remote.directory && remote.name.equalsIgnoreCase(originalName)) {
                exists = true;
                break;
            }
        }
        if (!exists) return originalName;
        int dot = originalName.lastIndexOf('.');
        String stem = dot > 0 ? originalName.substring(0, dot) : originalName;
        String extension = dot > 0 ? originalName.substring(dot) : "";
        for (int index = 2; index < 10000; index++) {
            String candidate = stem + " (" + index + ")" + extension;
            boolean used = false;
            for (WebDavClient.CloudEntry remote : remoteEntries) {
                if (!remote.directory && remote.name.equalsIgnoreCase(candidate)) {
                    used = true;
                    break;
                }
            }
            if (!used) return candidate;
        }
        return stem + " (" + System.currentTimeMillis() + ")" + extension;
    }

    private boolean isVideoName(String name) {
        String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".mp4") || lower.endsWith(".mov") || lower.endsWith(".m4v")
                || lower.endsWith(".mkv") || lower.endsWith(".webm") || lower.endsWith(".avi")
                || lower.endsWith(".3gp") || lower.endsWith(".ts") || lower.endsWith(".mpeg")
                || lower.endsWith(".mpg");
    }

    private ArrayList<WebDavClient.MediaFile> getDateEditTargets() {
        if (!selected.isEmpty()) {
            if (folderNavigationMode) {
                ArrayList<WebDavClient.MediaFile> targets = new ArrayList<>();
                for (WebDavClient.MediaFile item : cloudFolderMedia) {
                    if (selected.contains(item.url)) targets.add(item);
                }
                return targets;
            }
            return indexDatabase.loadFilesByUrls(new ArrayList<>(selected));
        }
        if (showingViewer && currentViewer != null) {
            return new ArrayList<>(Collections.singletonList(currentViewer));
        }
        return new ArrayList<>();
    }

    private void showManualCaptureDatePicker(List<WebDavClient.MediaFile> targets) {
        Calendar initial = Calendar.getInstance();
        // Missing capture date is epoch zero. Default to 01.10.2026, not 01.01.1970.
        long savedCaptureDate = targets.get(0).dateTaken;
        if (savedCaptureDate > 86400000L) {
            initial.setTimeInMillis(savedCaptureDate);
        } else {
            initial.set(2026, Calendar.OCTOBER, 1, 12, 0, 0);
            initial.set(Calendar.MILLISECOND, 0);
        }

        DatePickerDialog picker = new DatePickerDialog(this,
                (view, year, month, dayOfMonth) -> {
                    Calendar chosen = Calendar.getInstance();
                    chosen.set(year, month, dayOfMonth, 12, 0, 0);
                    chosen.set(Calendar.MILLISECOND, 0);
                    confirmDateUpdate(targets, false, chosen.getTimeInMillis());
                },
                initial.get(Calendar.YEAR),
                initial.get(Calendar.MONTH),
                initial.get(Calendar.DAY_OF_MONTH));
        picker.setTitle("Дата съёмки");
        picker.show();
    }

    private void confirmDateUpdate(List<WebDavClient.MediaFile> targets,
                                   boolean useCreationDate, long manualDate) {
        int writable = 0;
        int skipped = 0;
        WebDavClient.MediaFile onlyPhoto = null;
        for (WebDavClient.MediaFile item : targets) {
            if (supportsExifWrite(item)) {
                writable++;
                onlyPhoto = item;
            } else {
                skipped++;
            }
        }
        if (writable == 0) {
            Toast.makeText(this,
                    "Поддерживаются JPEG, PNG и WebP. Видео и другие форматы пропускаются.",
                    Toast.LENGTH_LONG).show();
            return;
        }

        String message;
        if (useCreationDate) {
            message = "Установить дату создания файла как дату съёмки в EXIF для " +
                    writable + " фотографий?";
        } else {
            String newDate = formatDisplayDate(manualDate);
            if (writable == 1) {
                String oldDate = onlyPhoto == null ? "01.01.1970" :
                        formatDisplayDate(onlyPhoto.dateTaken);
                message = "Меняем дату съёмки с " + oldDate + " на " + newDate + "?";
            } else {
                message = "Меняем дату съёмки у " + writable + " фотографий на " +
                        newDate + "?\nВремя каждой фотографии будет сохранено.";
            }
        }
        if (skipped > 0) message += "\nПропускаемые файлы: " + skipped +
                " (видео и неподдерживаемые форматы).";

        new AlertDialog.Builder(this)
                .setTitle(useCreationDate ? "Дата создания файла" : "Изменение даты")
                .setMessage(message)
                .setNegativeButton("Нет", null)
                .setPositiveButton("Да", (dialog, which) ->
                        runCaptureDateUpdate(new ArrayList<>(targets), useCreationDate, manualDate))
                .show();
    }

    private boolean supportsExifWrite(WebDavClient.MediaFile item) {
        if (item == null || item.video || item.name == null) return false;
        String lower = item.name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".jpg") || lower.endsWith(".jpeg")
                || lower.endsWith(".png") || lower.endsWith(".webp");
    }

    private void runCaptureDateUpdate(List<WebDavClient.MediaFile> targets,
                                      boolean useCreationDate, long manualDate) {
        if (!maintenanceActive.compareAndSet(false, true)) {
            Toast.makeText(this, "Другая операция с файлами уже выполняется.", Toast.LENGTH_SHORT).show();
            return;
        }
        maintenanceCancelRequested = false;
        maintenanceCancellation = new WebDavClient.CancellationToken();
        showMaintenanceProgress("Изменение даты съёмки", targets.size());

        mediaMaintenanceWorker.execute(() -> {
            int changed = 0;
            int skipped = 0;
            int failed = 0;
            String firstError = null;
            String firstSkip = null;
            int processed = 0;
            for (WebDavClient.MediaFile item : targets) {
                if (maintenanceCancelRequested || Thread.currentThread().isInterrupted()) break;
                processed++;
                if (!supportsExifWrite(item)) {
                    skipped++;
                    continue;
                }
                try {
                    DateUpdateOutcome outcome = updateExifDate(item, useCreationDate, manualDate);
                    if (outcome.changed) changed++;
                    else if (outcome.skipped) {
                        skipped++;
                        if (firstSkip == null) firstSkip = outcome.error;
                    } else {
                        failed++;
                        if (firstError == null) firstError = outcome.error;
                    }
                } catch (Exception exception) {
                    failed++;
                    if (firstError == null) firstError = exception.getMessage();
                }
                updateMaintenanceProgress(processed, targets.size(),
                        "Изменено: " + changed + " • пропущено: " + skipped + " • ошибок: " + failed);
            }

            if (changed > 0) requestSharedCatalogSync();
            final int changedCount = changed;
            final int skippedCount = skipped;
            final int failedCount = failed;
            final String error = firstError;
            final String skip = firstSkip;
            final boolean cancelled = maintenanceCancelRequested;
            runOnUiThread(() -> {
                finishMaintenanceOperation();
                selected.clear();
                if (!isFinishing()) {
                    if (folderNavigationMode) refreshCurrentCloudFolder();
                    else showCalendar();
                }
                String result = "Изменено: " + changedCount +
                        "\nПропущено: " + skippedCount +
                        "\nОшибок: " + failedCount;
                if (cancelled) result += "\nОперация остановлена пользователем.";
                if (skip != null && !skip.trim().isEmpty()) result += "\n\nПричина пропуска: " + skip;
                if (error != null && !error.trim().isEmpty()) result += "\n\nПервая ошибка: " + error;
                if (!isFinishing()) {
                    new AlertDialog.Builder(this)
                            .setTitle("Обработка даты съёмки")
                            .setMessage(result)
                            .setPositiveButton("ОК", null)
                            .show();
                }
            });
        });
    }

    private DateUpdateOutcome updateExifDate(WebDavClient.MediaFile item,
                                              boolean useCreationDate, long manualDate)
            throws IOException {
        WebDavClient.RemoteMetadata remote = client.getRemoteMetadata(item.url);
        if (useCreationDate && remote.createdAt <= 0L) {
            return new DateUpdateOutcome(false, true,
                    "Mail.ru не сообщил DAV:creationdate для " + item.name);
        }

        String lower = item.name.toLowerCase(Locale.ROOT);
        int dot = lower.lastIndexOf('.');
        String extension = dot >= 0 ? lower.substring(dot) : ".jpg";
        File temp = File.createTempFile("mailcloud-exif-", extension, getCacheDir());
        try {
            try (FileOutputStream output = new FileOutputStream(temp)) {
                client.downloadTo(item.url, output, null);
            }

            ExifInterface exif = new ExifInterface(temp.getAbsolutePath());
            String oldDate = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL);
            long fallbackTime = item.dateTaken > 0L ? item.dateTaken :
                    (remote.createdAt > 0L ? remote.createdAt : remote.modifiedAt);
            long targetTimestamp = useCreationDate
                    ? remote.createdAt
                    : mergeManualDate(manualDate, oldDate, fallbackTime);
            if (targetTimestamp <= 0L) {
                return new DateUpdateOutcome(false, true,
                        "Не удалось определить целевую дату: " + item.name);
            }

            String newExifDate = formatExifDate(targetTimestamp);
            if (newExifDate.equals(oldDate)) {
                indexDatabase.updateCaptureMetadata(item.url, targetTimestamp, item.size,
                        remote.modifiedAt);
                return new DateUpdateOutcome(false, true, null);
            }

            exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, newExifDate);
            exif.setAttribute(ExifInterface.TAG_DATETIME_DIGITIZED, newExifDate);
            exif.setAttribute(ExifInterface.TAG_DATETIME, newExifDate);
            String offset = new SimpleDateFormat("XXX", Locale.US)
                    .format(new java.util.Date(targetTimestamp));
            exif.setAttribute("OffsetTimeOriginal", offset);
            exif.setAttribute("OffsetTimeDigitized", offset);
            exif.setAttribute("OffsetTime", offset);
            exif.saveAttributes();

            ExifInterface verification = new ExifInterface(temp.getAbsolutePath());
            String verified = verification.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL);
            if (!newExifDate.equals(verified)) {
                throw new IOException("Не удалось проверить сохранённую дату EXIF: " + item.name);
            }

            client.replaceFile(item.url, temp, remote);
            WebDavClient.RemoteMetadata updatedRemote = client.getRemoteMetadata(item.url);
            indexDatabase.updateCaptureMetadata(item.url, targetTimestamp, temp.length(),
                    updatedRemote.modifiedAt);
            return new DateUpdateOutcome(true, false, null);
        } finally {
            // Upload only after the new EXIF has been saved and verified.
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
        }
    }

    private long mergeManualDate(long selectedDay, String originalExifDate, long fallbackTimestamp) {
        Calendar target = Calendar.getInstance();
        target.setTimeInMillis(selectedDay);
        Calendar timeSource = Calendar.getInstance();
        long sourceTimestamp = parseExifDate(originalExifDate);
        if (sourceTimestamp <= 0L) sourceTimestamp = fallbackTimestamp;
        if (sourceTimestamp > 0L) timeSource.setTimeInMillis(sourceTimestamp);
        else timeSource.set(1970, Calendar.JANUARY, 1, 0, 0, 0);

        target.set(Calendar.HOUR_OF_DAY, timeSource.get(Calendar.HOUR_OF_DAY));
        target.set(Calendar.MINUTE, timeSource.get(Calendar.MINUTE));
        target.set(Calendar.SECOND, timeSource.get(Calendar.SECOND));
        target.set(Calendar.MILLISECOND, 0);
        return target.getTimeInMillis();
    }

    private long parseExifDate(String value) {
        if (value == null || value.trim().isEmpty()) return 0L;
        SimpleDateFormat format = new SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US);
        format.setLenient(false);
        try {
            java.util.Date parsed = format.parse(value.trim());
            return parsed == null ? 0L : parsed.getTime();
        } catch (ParseException ignored) {
            return 0L;
        }
    }

    private String formatExifDate(long timestamp) {
        return new SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US)
                .format(new java.util.Date(timestamp));
    }

    private String formatDisplayDate(long timestamp) {
        if (timestamp <= 0L) return "01.01.1970";
        return new SimpleDateFormat("dd.MM.yyyy", Locale.getDefault())
                .format(new java.util.Date(timestamp));
    }

    private void showMaintenanceProgress(String title, int max) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            dismissMaintenanceProgress();
            ProgressDialog dialog = new ProgressDialog(this);
            dialog.setTitle(title);
            dialog.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
            dialog.setIndeterminate(max <= 0);
            if (max > 0) dialog.setMax(max);
            dialog.setProgress(0);
            dialog.setCancelable(false);
            dialog.setButton(DialogInterface.BUTTON_NEGATIVE, "Отмена",
                    (opened, which) -> {
                        maintenanceCancelRequested = true;
                        WebDavClient.CancellationToken token = maintenanceCancellation;
                        if (token != null) token.cancel();
                    });
            maintenanceProgressDialog = dialog;
            dialog.show();
        });
    }

    private void updateMaintenanceProgress(int current, int max, String message) {
        runOnUiThread(() -> {
            if (maintenanceProgressDialog == null || !maintenanceProgressDialog.isShowing()) return;
            maintenanceProgressDialog.setIndeterminate(false);
            maintenanceProgressDialog.setMax(Math.max(1, max));
            maintenanceProgressDialog.setProgress(Math.min(current, Math.max(1, max)));
            maintenanceProgressDialog.setMessage(message);
        });
    }

    private void dismissMaintenanceProgress() {
        if (maintenanceProgressDialog != null) {
            if (maintenanceProgressDialog.isShowing()) maintenanceProgressDialog.dismiss();
            maintenanceProgressDialog = null;
        }
    }

    private void finishMaintenanceOperation() {
        maintenanceActive.set(false);
        maintenanceCancellation = null;
        dismissMaintenanceProgress();
    }

    private void confirmDelete(List<String> urls) {
        if (urls == null || urls.isEmpty()) return;
        new AlertDialog.Builder(this)
                .setTitle("Удалить файлы?")
                .setMessage("Будет удалено: " + urls.size() + ". Файлы будут удалены из облака Mail.ru.")
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Удалить", (dialog, which) -> deleteFiles(urls))
                .show();
    }

    private boolean hasDuplicateNotificationPermission() {
        if (android.os.Build.VERSION.SDK_INT < 33) return true;
        return checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    private boolean areAppNotificationsEnabled() {
        return androidx.core.app.NotificationManagerCompat.from(this).areNotificationsEnabled();
    }

    private void openAppNotificationSettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            intent.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
            startActivity(intent);
        } catch (Exception exception) {
            AppErrorLog.record("DUPLICATE_NOTIFICATION_SETTINGS",
                    "Открытие настроек уведомлений", exception);
            Toast.makeText(this,
                    "Открой настройки Android → Приложения → MailCloud Mobile → Уведомления.",
                    Toast.LENGTH_LONG).show();
        }
    }

    private void startDuplicateSearch() {
        if (client == null || email == null || email.trim().isEmpty()) {
            Toast.makeText(this, "Сначала подключись к облаку Mail.ru.",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (!hasDuplicateNotificationPermission()) {
            pendingDuplicateSearchPermission = true;
            new AlertDialog.Builder(this)
                    .setTitle("Разрешить уведомления о поиске дублей")
                    .setMessage("Android скрывает уведомления фоновой очистки, пока не разрешено их показывать. Разреши уведомления, чтобы видеть ход проверки в шторке.")
                    .setNegativeButton("Не сейчас", (dialog, which) ->
                            pendingDuplicateSearchPermission = false)
                    .setPositiveButton("Разрешить", (dialog, which) ->
                            requestPermissions(
                                    new String[]{android.Manifest.permission.POST_NOTIFICATIONS},
                                    DUPLICATE_NOTIFICATION_PERMISSION_REQUEST))
                    .show();
            return;
        }
        if (!areAppNotificationsEnabled()) {
            new AlertDialog.Builder(this)
                    .setTitle("Уведомления MailCloud выключены")
                    .setMessage("Включи уведомления приложения в настройках Android, чтобы видеть ход фонового поиска дублей.")
                    .setNegativeButton("Отмена", null)
                    .setPositiveButton("Открыть настройки",
                            (dialog, which) -> openAppNotificationSettings())
                    .show();
            return;
        }
        if (!scheduleAutomaticDuplicateCleanup()) {
            Toast.makeText(this,
                    "Фоновая проверка дублей запустится после завершения синхронизации облака.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        Toast.makeText(this,
                "Фоновый поиск и удаление точных дублей запущены. Продолжится после закрытия приложения.",
                Toast.LENGTH_LONG).show();
    }

    private static String classifyScreenshotNetworkFailure(IOException error) {
        String message = error == null ? "" : String.valueOf(error.getMessage());
        String lower = message.toLowerCase(Locale.ROOT);
        if (error instanceof java.net.SocketTimeoutException
                || error instanceof java.io.InterruptedIOException) return "SCREENSHOT_NETWORK_TIMEOUT";
        if (lower.contains("http 404") || lower.contains("http 410")) return "SCREENSHOT_FILE_MISSING";
        if (lower.contains("http 401") || lower.contains("http 403")) return "SCREENSHOT_HTTP_AUTH";
        if (lower.contains("http 5")) return "SCREENSHOT_HTTP_SERVER";
        return "SCREENSHOT_NETWORK_IO";
    }

    private boolean flushScreenshotMetadataBatch(
            ArrayList<SharedCatalogEvent.ScreenshotResult> batch) {
        if (batch == null || batch.isEmpty()) return false;
        indexDatabase.enqueueSharedCatalogEvent(SharedCatalogEvent.screenshotBatch(
                indexDatabase.getSharedCatalogDeviceId(), batch));
        batch.clear();
        return true;
    }

    private void startScreenshotSearch() {
        if (client == null || email == null || email.trim().isEmpty()) {
            Toast.makeText(this, "Сначала подключись к облаку Mail.ru.",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (!scheduleAutomaticScreenshotCleanup()) {
            Toast.makeText(this,
                    "Фоновая очистка запустится после завершения текущей синхронизации облака.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        Toast.makeText(this,
                "Фоновый поиск и удаление скриншотов запущены. Задача продолжится после закрытия приложения.",
                Toast.LENGTH_LONG).show();
    }

    private long maintenanceSortTimestamp(WebDavClient.MediaFile item) {
        return item.createdAt > 0L ? item.createdAt : item.modifiedAt;
    }

    private void hashDuplicateCandidates(
            List<WebDavClient.MediaFile> candidates,
            Map<String, ArrayList<WebDavClient.MediaFile>> cachedGroups,
            int candidateCount,
            int remainingCandidateCount) {
        if (maintenanceCancelRequested) {
            finishMaintenanceOperation();
            return;
        }
        showMaintenanceProgress("Сравнение SHA-256 (до 50 файлов)", candidateCount);
        mediaMaintenanceWorker.execute(() -> {
            Map<String, ArrayList<WebDavClient.MediaFile>> byHash = new HashMap<>();
            for (Map.Entry<String, ArrayList<WebDavClient.MediaFile>> entry : cachedGroups.entrySet()) {
                byHash.put(entry.getKey(), new ArrayList<>(entry.getValue()));
            }

            int processed = 0;
            int errors = 0;
            for (WebDavClient.MediaFile item : candidates) {
                if (maintenanceCancelRequested
                        || (maintenanceCancellation != null && maintenanceCancellation.isCancelled())) break;
                try {
                    String hash = client.sha256(item.url, maintenanceCancellation);
                    indexDatabase.updateFileHash(item, hash);
                    String key = item.size + ":" + hash;
                    byHash.computeIfAbsent(key, ignored -> new ArrayList<>()).add(item);
                } catch (IOException exception) {
                    if (maintenanceCancelRequested) break;
                    errors++;
                    AppErrorLog.record("DUPLICATE_HASH_IO", item.name, exception);
                } catch (Exception exception) {
                    errors++;
                    AppErrorLog.record("DUPLICATE_HASH", item.name, exception);
                }
                processed++;
                updateMaintenanceProgress(processed, candidateCount,
                        "Новых файлов проверено: " + processed + " из " + candidateCount
                                + " • ошибок чтения: " + errors);
            }

            ArrayList<DuplicateGroup> duplicates = duplicateGroupsFromHashes(byHash);
            if (processed > 0) requestSharedCatalogSync();
            final int checked = processed;
            final int failed = errors;
            if (failed > 0) {
                AppErrorLog.recordMessage("DUPLICATE_SCAN_SUMMARY", "Поиск дублей",
                        "Проверено SHA-256: " + checked + "; ошибок чтения: " + failed
                                + "; непроверенных кандидатов осталось: " + remainingCandidateCount);
            }
            final boolean cancelled = maintenanceCancelRequested
                    || (maintenanceCancellation != null && maintenanceCancellation.isCancelled());
            runOnUiThread(() -> {
                dismissMaintenanceProgress();
                maintenanceCancellation = null;
                maintenanceActive.set(false);
                if (isFinishing() || isDestroyed()) return;
                if (cancelled) {
                    Toast.makeText(this,
                            "Поиск дублей остановлен. Удалений не выполнялось.",
                            Toast.LENGTH_LONG).show();
                } else {
                    showDuplicateResults(duplicates, checked, failed, remainingCandidateCount);
                }
            });
        });
    }

    private ArrayList<DuplicateGroup> duplicateGroupsFromHashes(
            Map<String, ArrayList<WebDavClient.MediaFile>> byHash) {
        ArrayList<DuplicateGroup> duplicates = new ArrayList<>();
        for (Map.Entry<String, ArrayList<WebDavClient.MediaFile>> entry : byHash.entrySet()) {
            if (entry.getValue().size() > 1) {
                String key = entry.getKey();
                duplicates.add(new DuplicateGroup(entry.getValue().get(0).size,
                        key.substring(key.indexOf(':') + 1), entry.getValue()));
            }
        }
        duplicates.sort((left, right) -> {
            int countCompare = Integer.compare(right.files.size(), left.files.size());
            return countCompare != 0 ? countCompare : Long.compare(right.size, left.size);
        });
        return duplicates;
    }

    private void showDuplicateResults(
            List<DuplicateGroup> groups, int checkedFiles, int errors, int remainingCandidates) {
        if (groups == null || groups.isEmpty()) {
            String title = remainingCandidates > 0
                    ? "В этой партии точных дублей нет"
                    : "Дубли не найдены";
            String message = "Новых файлов проверено по SHA-256: " + checkedFiles
                    + "\nОшибок чтения: " + errors
                    + (remainingCandidates > 0
                    ? "\nОсталось непроверенных кандидатов: " + remainingCandidates
                    + "\nЗа один запуск проверяется не больше 50 файлов. Можно перейти к следующей партии."
                    : "\nВсе доступные группы одинакового размера проверены; точных совпадений нет.");
            AlertDialog.Builder builder = new AlertDialog.Builder(this)
                    .setTitle(title).setMessage(message);
            if (remainingCandidates > 0) {
                builder.setNegativeButton("Закрыть", null)
                        .setPositiveButton("Следующая партия", (dialog, which) -> startDuplicateSearch());
            } else {
                builder.setPositiveButton("ОК", null);
            }
            builder.show();
            return;
        }

        int totalCopies = duplicateCopyCount(groups);
        ArrayList<WebDavClient.MediaFile> reviewItems =
                duplicateReviewItems(groups, MAX_DUPLICATE_REVIEW_ITEMS);
        String message = "Найдено групп точных дублей: " + groups.size()
                + "\nЛишних копий в проверенных файлах: " + totalCopies
                + "\nВ галерее показано: " + reviewItems.size() + " (не больше 50)"
                + "\nНовых SHA-256 проверок в этом запуске: " + checkedFiles
                + "\nОсталось непроверенных кандидатов: " + remainingCandidates
                + "\nОшибок чтения: " + errors
                + "\n\nВажно: если одинаковых файла два, в галерею попадает одна лишняя копия, а исходник остаётся. "
                + "Поэтому один элемент в галерее может означать пару одинаковых файлов. "
                + "Хеши сохраняются, следующий запуск продолжит с непроверенных файлов. Ничего автоматически не удаляется.";
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle("Найдены одинаковые файлы")
                .setMessage(message)
                .setNegativeButton("Закрыть", null)
                .setPositiveButton("Посмотреть в галерее",
                        (dialog, which) -> openMaintenanceResultsGallery("Дубли", reviewItems));
        if (remainingCandidates > 0) {
            builder.setNeutralButton("Следующая партия", (dialog, which) -> startDuplicateSearch());
        }
        builder.show();
    }

    private ArrayList<WebDavClient.MediaFile> duplicateReviewItems(
            List<DuplicateGroup> groups, int limit) {
        ArrayList<WebDavClient.MediaFile> results = new ArrayList<>();
        if (groups == null || limit <= 0) return results;
        for (DuplicateGroup group : groups) {
            ArrayList<WebDavClient.MediaFile> sorted = sortedDuplicateFiles(group.files);
            for (int i = 1; i < sorted.size(); i++) {
                results.add(sorted.get(i));
                if (results.size() >= limit) return results;
            }
        }
        return results;
    }

    private int duplicateCopyCount(List<DuplicateGroup> groups) {
        int count = 0;
        for (DuplicateGroup group : groups) count += Math.max(0, group.files.size() - 1);
        return count;
    }

    private ArrayList<WebDavClient.MediaFile> sortedDuplicateFiles(List<WebDavClient.MediaFile> files) {
        ArrayList<WebDavClient.MediaFile> sorted = new ArrayList<>(files);
        sorted.sort((left, right) -> {
            long lt = left.createdAt > 0L ? left.createdAt : left.modifiedAt;
            long rt = right.createdAt > 0L ? right.createdAt : right.modifiedAt;
            int compare = Long.compare(lt, rt);
            return compare != 0 ? compare : left.url.compareToIgnoreCase(right.url);
        });
        return sorted;
    }

    

    private void deleteFiles(List<String> urls) {
        stopSlideshow();
        final boolean wasViewerDeletion = showingViewer
                && currentViewer != null
                && urls.contains(currentViewer.url);
        final int deletedViewerIndex = currentViewerIndex;
        final String deletedViewerUrl = wasViewerDeletion ? currentViewer.url : null;

        showingViewer = false;
        clearViewerReferences();
        releaseVideoPlayer();
        showProgress("Удаляю файлы из облака…");
        ArrayList<String> copy = new ArrayList<>(urls);
        worker.execute(() -> {
            ArrayList<String> deletedUrls = new ArrayList<>();
            String error = null;
            for (String url : copy) {
                try {
                    client.delete(url);
                    synchronized (deletedUrlsDuringBackgroundSync) {
                        deletedUrlsDuringBackgroundSync.add(url);
                    }
                    deletedUrls.add(url);
                } catch (Exception exception) {
                    error = exception.getMessage();
                }
            }
            media.removeIf(item -> deletedUrls.contains(item.url));
            indexDatabase.removeUrls(deletedUrls);
            if (!deletedUrls.isEmpty()) requestSharedCatalogSync();
            final int count = deletedUrls.size();
            final String lastError = error;
            runOnUiThread(() -> {
                if (isFinishing()) return;
                selected.clear();

                if (folderNavigationMode) {
                    if (!deletedUrls.isEmpty()) {
                        cloudFolderMedia.removeIf(item -> deletedUrls.contains(item.url));
                        cloudFolderEntries.removeIf(item -> deletedUrls.contains(item.url));
                    }
                    if (wasViewerDeletion) {
                        loadCloudFolderMediaPage();
                        if (media.isEmpty() && mediaPage > 0) {
                            mediaPage--;
                            loadCloudFolderMediaPage();
                        }
                        if (count == 0 && deletedViewerUrl != null) {
                            for (int i = 0; i < media.size(); i++) {
                                if (deletedViewerUrl.equals(media.get(i).url)) {
                                    Toast.makeText(this,
                                            "Не удалось удалить файл: " + lastError,
                                            Toast.LENGTH_LONG).show();
                                    openViewer(media.get(i));
                                    return;
                                }
                            }
                        }
                        if (!media.isEmpty()) {
                            int nextIndex = Math.min(Math.max(0, deletedViewerIndex), media.size() - 1);
                            if (lastError != null) {
                                Toast.makeText(this, "Удалено: " + count + ". Ошибка: " + lastError,
                                        Toast.LENGTH_LONG).show();
                            } else {
                                Toast.makeText(this, "Удалено: " + count, Toast.LENGTH_SHORT).show();
                            }
                            openViewer(media.get(nextIndex));
                            return;
                        }
                    }
                    if (lastError != null) {
                        Toast.makeText(this, "Удалено: " + count + ". Ошибка: " + lastError,
                                Toast.LENGTH_LONG).show();
                    } else {
                        Toast.makeText(this, "Удалено: " + count, Toast.LENGTH_SHORT).show();
                    }
                    showCalendar();
                    return;
                }

                if (maintenanceGalleryMode) {
                    maintenanceGalleryItems.removeIf(item -> deletedUrls.contains(item.url));
                    selected.clear();
                    int maxPage = maintenanceGalleryItems.isEmpty() ? 0
                            : (maintenanceGalleryItems.size() - 1) / MEDIA_PAGE_SIZE;
                    mediaPage = Math.min(mediaPage, maxPage);
                    maintenanceGalleryScrollY = 0;
                    maintenanceGalleryFocusUrl = null;
                    if (maintenanceGalleryItems.isEmpty()) exitMaintenanceResultsGallery();
                    else showCalendar();
                    if (lastError != null) {
                        Toast.makeText(this, "Удалено: " + count + ". Ошибка: " + lastError,
                                Toast.LENGTH_LONG).show();
                    } else Toast.makeText(this, "Удалено: " + count, Toast.LENGTH_SHORT).show();
                    return;
                }

                if (wasViewerDeletion) {
                    int oldPage = mediaPage;
                    loadMediaPage();

                    if (count == 0 && deletedViewerUrl != null) {
                        for (int i = 0; i < media.size(); i++) {
                            if (deletedViewerUrl.equals(media.get(i).url)) {
                                Toast.makeText(this,
                                        "Не удалось удалить файл: " + lastError,
                                        Toast.LENGTH_LONG).show();
                                openViewer(media.get(i));
                                return;
                            }
                        }
                    }

                    if (media.isEmpty() && mediaPage > 0) {
                        mediaPage--;
                        loadMediaPage();
                    }

                    if (!media.isEmpty()) {
                        int nextIndex;
                        if (mediaPage < oldPage) {
                            nextIndex = media.size() - 1;
                        } else {
                            nextIndex = Math.min(
                                    Math.max(0, deletedViewerIndex),
                                    media.size() - 1);
                        }

                        if (lastError != null) {
                            Toast.makeText(this,
                                    "Удалено: " + count + ". Ошибка: " + lastError,
                                    Toast.LENGTH_LONG).show();
                        } else {
                            Toast.makeText(this, "Удалено: " + count, Toast.LENGTH_SHORT).show();
                        }
                        openViewer(media.get(nextIndex));
                        return;
                    }

                    if (navigateAdjacentDay(1) || navigateAdjacentDay(-1)) {
                        if (lastError != null) {
                            Toast.makeText(this,
                                    "Удалено: " + count + ". Ошибка: " + lastError,
                                    Toast.LENGTH_LONG).show();
                        } else {
                            Toast.makeText(this, "Удалено: " + count, Toast.LENGTH_SHORT).show();
                        }
                        return;
                    }
                }

                if (lastError != null) {
                    Toast.makeText(this, "Удалено: " + count + ". Ошибка: " + lastError, Toast.LENGTH_LONG).show();
                } else {
                    Toast.makeText(this, "Удалено: " + count, Toast.LENGTH_SHORT).show();
                }
                showCalendar();
            });
        });
    }

    private void loadRadioStations() {
        if (radioStationsLoaded) return;
        try {
            radioStations.addAll(RadioStation.load(this));
            radioStationsLoaded = true;
            if (!radioStations.isEmpty()) {
                String savedStationUrl = getPreferences(Context.MODE_PRIVATE)
                        .getString("radio_station_url", "");
                int savedStationIndex = -1;
                if (!savedStationUrl.isEmpty()) {
                    for (int i = 0; i < radioStations.size(); i++) {
                        if (savedStationUrl.equals(radioStations.get(i).url)) {
                            savedStationIndex = i;
                            break;
                        }
                    }
                }
                radioStationIndex = savedStationIndex >= 0
                        ? savedStationIndex
                        : (savedStationUrl.isEmpty()
                                ? Math.floorMod(radioStationIndex, radioStations.size())
                                : 0);
            }
        } catch (Exception exception) {
            radioStationsLoaded = true;
            Toast.makeText(this, "Не удалось загрузить список радио: " + exception.getMessage(),
                    Toast.LENGTH_LONG).show();
        }
    }

    private void ensureRadioPlayer() {
        if (radioPlayer != null) return;
        radioPlayer = new ExoPlayer.Builder(this).build();
        radioPlayer.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int playbackState) {
                if (playbackState != Player.STATE_READY
                        || !radioPlayRequested || radioPaused) return;
                boolean recovered = radioRecovering;
                uiHandler.removeCallbacks(radioReconnectRunnable);
                radioReconnectPending = false;
                radioReconnectAttempts = 0;
                radioRecovering = false;
                radioLoading = false;
                updateViewerToolbarActions();
                if (recovered && !isFinishing()) {
                    Toast.makeText(MainActivity.this, "Радио снова играет.",
                            Toast.LENGTH_SHORT).show();
                    AppErrorLog.note("RADIO_RECONNECTED",
                            "station=" + currentRadioStationName());
                }
            }

            @Override
            public void onPlayerError(PlaybackException error) {
                radioLoading = false;
                if (radioPlayRequested && !radioPaused) {
                    boolean firstFailure = !radioRecovering;
                    radioRecovering = true;
                    updateViewerToolbarActions();
                    AppErrorLog.record("RADIO_PLAYBACK_ERROR",
                            currentRadioStationName(), error);
                    if (firstFailure) {
                        Toast.makeText(MainActivity.this,
                                "Связь с радио потеряна. Повторно подключаюсь автоматически…",
                                Toast.LENGTH_LONG).show();
                    }
                    scheduleRadioReconnect(false);
                    return;
                }
                updateViewerToolbarActions();
            }
        });
    }

    private String currentRadioStationName() {
        if (radioStationIndex < 0 || radioStationIndex >= radioStations.size()) return "unknown";
        return radioStations.get(radioStationIndex).name;
    }

    private void registerRadioNetworkCallback() {
        if (radioNetworkCallbackRegistered) return;
        Object service = getSystemService(Context.CONNECTIVITY_SERVICE);
        if (!(service instanceof ConnectivityManager)) return;
        radioConnectivityManager = (ConnectivityManager) service;
        radioNetworkCallback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(Network network) {
                onRadioNetworkAvailable();
            }

            @Override
            public void onCapabilitiesChanged(Network network, NetworkCapabilities capabilities) {
                if (capabilities != null
                        && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                    onRadioNetworkAvailable();
                }
            }
        };
        try {
            radioConnectivityManager.registerDefaultNetworkCallback(radioNetworkCallback);
            radioNetworkCallbackRegistered = true;
        } catch (RuntimeException exception) {
            AppErrorLog.record("RADIO_NETWORK_CALLBACK_REGISTER",
                    "Не удалось отслеживать восстановление интернет-соединения", exception);
        }
    }

    private void unregisterRadioNetworkCallback() {
        if (!radioNetworkCallbackRegistered || radioConnectivityManager == null
                || radioNetworkCallback == null) return;
        try {
            radioConnectivityManager.unregisterNetworkCallback(radioNetworkCallback);
        } catch (RuntimeException exception) {
            AppErrorLog.record("RADIO_NETWORK_CALLBACK_UNREGISTER",
                    "Не удалось отключить мониторинг радио-соединения", exception);
        } finally {
            radioNetworkCallbackRegistered = false;
            radioNetworkCallback = null;
            radioConnectivityManager = null;
        }
    }

    private void onRadioNetworkAvailable() {
        uiHandler.post(() -> {
            if (!radioPlayRequested || radioPaused || radioLoading || !radioRecovering) return;
            if (radioPlayer != null
                    && (radioPlayer.isPlaying()
                        || radioPlayer.getPlaybackState() == Player.STATE_BUFFERING)) return;
            scheduleRadioReconnect(true);
        });
    }

    private void scheduleRadioReconnect(boolean networkRestored) {
        if (!radioPlayRequested || radioPaused || isFinishing()) return;
        if (radioReconnectPending && !networkRestored) return;
        if (radioReconnectPending) uiHandler.removeCallbacks(radioReconnectRunnable);

        long delayMillis;
        if (networkRestored) {
            delayMillis = 750L;
        } else {
            radioReconnectAttempts++;
            delayMillis = RadioReconnectPolicy.delayMillis(radioReconnectAttempts);
        }
        radioReconnectPending = true;
        radioLoading = false;
        updateViewerToolbarActions();
        AppErrorLog.note("RADIO_RECONNECT_SCHEDULED",
                "station=" + currentRadioStationName()
                        + "; attempt=" + radioReconnectAttempts
                        + "; delay_ms=" + delayMillis
                        + "; network_restored=" + networkRestored);
        uiHandler.postDelayed(radioReconnectRunnable, delayMillis);
    }

    private void attemptRadioReconnect() {
        radioReconnectPending = false;
        if (!radioPlayRequested || radioPaused || isFinishing()) {
            updateViewerToolbarActions();
            return;
        }
        if (radioPlayer != null
                && (radioPlayer.isPlaying()
                    || radioPlayer.getPlaybackState() == Player.STATE_BUFFERING)) {
            updateViewerToolbarActions();
            return;
        }
        AppErrorLog.note("RADIO_RECONNECT_ATTEMPT",
                "station=" + currentRadioStationName()
                        + "; attempt=" + radioReconnectAttempts);
        playRadioStationInternal(radioStationIndex, true);
    }

    private void startRadioPlayback() {
        loadRadioStations();
        if (radioStations.isEmpty()) {
            Toast.makeText(this, "В списке радио нет станций.", Toast.LENGTH_SHORT).show();
            return;
        }
        if (radioPlayRequested || (radioPlayer != null && radioPlayer.isPlaying())) return;
        playRadioStation(radioStationIndex);
    }

    private void playRadioStation(int index) {
        uiHandler.removeCallbacks(radioReconnectRunnable);
        radioReconnectPending = false;
        radioReconnectAttempts = 0;
        radioRecovering = false;
        playRadioStationInternal(index, false);
    }

    private void playRadioStationInternal(int index, boolean reconnecting) {
        loadRadioStations();
        if (radioStations.isEmpty()) return;
        radioStationIndex = Math.floorMod(index, radioStations.size());
        RadioStation station = radioStations.get(radioStationIndex);
        getPreferences(Context.MODE_PRIVATE).edit()
                .putInt("radio_index", radioStationIndex)
                .putString("radio_station_url", station.url)
                .apply();

        long requestToken = ++radioRequestToken;
        radioPlayRequested = true;
        radioLoading = true;
        if (!reconnecting) radioPaused = false;
        updateViewerToolbarActions();

        radioWorker.execute(() -> {
            String playableUrl = null;
            String error = null;
            try {
                playableUrl = resolveRadioStreamUrl(station.url);
            } catch (Exception exception) {
                error = exception.getMessage();
            }
            final String resultUrl = playableUrl;
            final String resultError = error;
            runOnUiThread(() -> {
                if (isFinishing() || requestToken != radioRequestToken) return;
                radioLoading = false;
                if (resultUrl == null || resultUrl.trim().isEmpty()) {
                    if (radioPlayRequested && !radioPaused) {
                        boolean firstFailure = !radioRecovering;
                        radioRecovering = true;
                        updateViewerToolbarActions();
                        AppErrorLog.record("RADIO_STREAM_RESOLVE",
                                station.name, new IOException(
                                        resultError == null ? "Не удалось разрешить URL потока." : resultError));
                        if (firstFailure) {
                            Toast.makeText(this,
                                    "Не удалось подключиться к «" + station.name
                                            + "». Повторю попытку автоматически.",
                                    Toast.LENGTH_LONG).show();
                        }
                        scheduleRadioReconnect(false);
                    } else {
                        radioPlayRequested = false;
                        radioPaused = false;
                        updateViewerToolbarActions();
                    }
                    return;
                }
                ensureRadioPlayer();
                String lowerStreamUrl = resultUrl.toLowerCase(Locale.US);
                MediaItem radioItem = lowerStreamUrl.contains(".m3u8")
                        ? new MediaItem.Builder()
                                .setUri(resultUrl)
                                .setMimeType(MimeTypes.APPLICATION_M3U8)
                                .build()
                        : MediaItem.fromUri(resultUrl);
                radioPlayer.setMediaItem(radioItem);
                radioPlayer.prepare();
                radioPlayer.play();
                radioPlayRequested = true;
                updateViewerToolbarActions();
                if (!reconnecting) {
                    Toast.makeText(this, "Радио: " + station.name, Toast.LENGTH_SHORT).show();
                }
            });
        });
    }

    private String resolveRadioStreamUrl(String sourceUrl) throws IOException {
        String path = Uri.parse(sourceUrl).getPath();
        String lowerPath = path == null ? "" : path.toLowerCase(Locale.US);
        // Keep HLS .m3u8 manifests intact: Media3's HLS module opens them directly.
        // Only legacy PLS/M3U/ASX/WAX text playlists need resolving here.
        boolean isPlaylist = lowerPath.endsWith(".pls")
                || lowerPath.endsWith(".m3u")
                || lowerPath.endsWith(".asx")
                || lowerPath.endsWith(".wax");
        if (!isPlaylist) return sourceUrl;

        Request request = new Request.Builder()
                .url(sourceUrl)
                .header("User-Agent", getMailCloudUserAgent())
                .get()
                .build();
        String body;
        try (Response response = radioHttpClient.newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null) {
                throw new IOException("HTTP " + response.code());
            }
            body = response.body().string();
        }

        String candidate = null;
        Matcher pls = Pattern.compile("(?im)^\\s*File\\d+\\s*=\\s*(\\S+)").matcher(body);
        if (pls.find()) candidate = pls.group(1).trim();

        if (candidate == null && (lowerPath.endsWith(".asx") || lowerPath.endsWith(".wax"))) {
            Matcher asx = Pattern.compile("(?is)<ref[^>]+href\\s*=\\s*['\"]([^'\"]+)['\"]")
                    .matcher(body);
            if (asx.find()) candidate = asx.group(1).trim();
        }

        if (candidate == null) {
            for (String line : body.split("\\r?\\n")) {
                String value = line.trim();
                if (value.isEmpty() || value.startsWith("#") || value.startsWith(";")) continue;
                if (value.startsWith("http://") || value.startsWith("https://")) {
                    candidate = value;
                    break;
                }
            }
        }
        if (candidate == null) throw new IOException("плейлист не содержит прямой ссылки на поток");
        try {
            return new URI(sourceUrl).resolve(candidate).toString();
        } catch (Exception exception) {
            throw new IOException("неверная ссылка на поток", exception);
        }
    }

    private void handleRadioLongPress() {
        if (!radioKeyPressed || !showingViewer || !viewerToolbarVisible
                || viewerRadioToggleAction == null || !viewerRadioToggleAction.isFocused()) return;
        radioLongPressTriggered = true;
        showRadioStationDialog();
    }

    private void handleSlideshowLongPress() {
        if (!slideshowKeyPressed || !showingViewer || !viewerToolbarVisible
                || viewerSlideshowAction == null || !viewerSlideshowAction.isFocused()) return;
        slideshowLongPressTriggered = true;
        showSlideshowSpeedDialog();
    }

    private void handleDownLongPress() {
        if (!downKeyPressed || !showingViewer || BuildConfig.IS_MOBILE || !slideshowActive) return;
        downLongPressTriggered = true;
        toggleRadioPauseDuringSlideshow();
    }

    private void toggleRadioPauseDuringSlideshow() {
        if (!radioPlayRequested) {
            Toast.makeText(this, "Радио сейчас не воспроизводится.", Toast.LENGTH_SHORT).show();
            return;
        }

        if (radioPaused) {
            radioPaused = false;
            int state = radioPlayer == null ? Player.STATE_IDLE : radioPlayer.getPlaybackState();
            if (radioRecovering || radioPlayer == null
                    || state == Player.STATE_IDLE || state == Player.STATE_ENDED) {
                if (!radioRecovering) radioRecovering = true;
                scheduleRadioReconnect(true);
            } else {
                radioPlayer.play();
                Toast.makeText(this, "Радио продолжает играть.", Toast.LENGTH_SHORT).show();
            }
        } else {
            // A manual pause must also stop retries while the player is already IDLE.
            radioPaused = true;
            uiHandler.removeCallbacks(radioReconnectRunnable);
            radioReconnectPending = false;
            if (radioPlayer != null) radioPlayer.pause();
            Toast.makeText(this, "Радио на паузе.", Toast.LENGTH_SHORT).show();
        }
        updateViewerToolbarActions();
    }

    private int getSlideshowIntervalSeconds() {
        SharedPreferences preferences = getPreferences(Context.MODE_PRIVATE);
        int saved = preferences.getInt(
                PREF_SLIDESHOW_INTERVAL_SECONDS, DEFAULT_SLIDESHOW_INTERVAL_SECONDS);
        for (int option : SLIDESHOW_INTERVAL_OPTIONS_SECONDS) {
            if (option == saved) return saved;
        }
        return DEFAULT_SLIDESHOW_INTERVAL_SECONDS;
    }

    private void showSlideshowSpeedDialog() {
        if (!showingViewer || (slideshowSpeedDialog != null && slideshowSpeedDialog.isShowing())) {
            return;
        }

        String[] labels = new String[SLIDESHOW_INTERVAL_OPTIONS_SECONDS.length];
        int selectedIndex = 0;
        int currentSeconds = getSlideshowIntervalSeconds();
        for (int i = 0; i < SLIDESHOW_INTERVAL_OPTIONS_SECONDS.length; i++) {
            int seconds = SLIDESHOW_INTERVAL_OPTIONS_SECONDS[i];
            labels[i] = seconds + (seconds == 3 ? " секунды" : " секунд");
            if (seconds == currentSeconds) selectedIndex = i;
        }
        final int initialSelectedIndex = selectedIndex;

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Скорость слайдшоу")
                .setSingleChoiceItems(labels, selectedIndex, (opened, which) -> {
                    int seconds = SLIDESHOW_INTERVAL_OPTIONS_SECONDS[which];
                    getPreferences(Context.MODE_PRIVATE).edit()
                            .putInt(PREF_SLIDESHOW_INTERVAL_SECONDS, seconds)
                            .apply();

                    // Apply the new interval immediately to the current photo.
                    // A video already playing is never interrupted by this setting.
                    if (slideshowActive && showingViewer && currentViewer != null
                            && !currentViewer.video) {
                        uiHandler.removeCallbacks(slideshowAdvanceRunnable);
                        slideshowScheduledMediaUrl = null;
                        scheduleSlideshowAdvance();
                    }
                    Toast.makeText(this, "Интервал слайдшоу: " + seconds + " с",
                            Toast.LENGTH_SHORT).show();
                    opened.dismiss();
                })
                .setNegativeButton("Закрыть", (opened, which) -> opened.dismiss())
                .create();
        slideshowSpeedDialog = dialog;
        dialog.setOnShowListener(ignored -> {
            ListView list = dialog.getListView();
            if (list != null) {
                list.setSelection(initialSelectedIndex);
                list.requestFocus();
            }
        });
        dialog.setOnDismissListener(ignored -> {
            if (slideshowSpeedDialog == dialog) slideshowSpeedDialog = null;
            if (showingViewer && viewerSlideshowAction != null && viewerToolbarVisible) {
                viewerSlideshowAction.requestFocus();
            }
        });
        dialog.show();
    }

    private void showRadioStationDialog() {
        if (!showingViewer || (radioStationDialog != null && radioStationDialog.isShowing())) return;
        loadRadioStations();
        if (radioStations.isEmpty()) {
            Toast.makeText(this, "Список радиостанций пуст.", Toast.LENGTH_SHORT).show();
            return;
        }

        String[] stationNames = new String[radioStations.size()];
        for (int i = 0; i < radioStations.size(); i++) {
            stationNames[i] = radioStations.get(i).name;
        }

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Выбрать радиостанцию")
                .setSingleChoiceItems(stationNames, radioStationIndex, (opened, which) -> {
                    opened.dismiss();
                    playRadioStation(which);
                })
                .setNegativeButton("Закрыть", (opened, which) -> opened.dismiss())
                .create();
        radioStationDialog = dialog;
        dialog.setOnShowListener(ignored -> {
            ListView list = dialog.getListView();
            if (list != null) {
                list.setSelection(radioStationIndex);
                list.requestFocus();
            }
        });
        dialog.setOnDismissListener(ignored -> {
            if (radioStationDialog == dialog) radioStationDialog = null;
            if (showingViewer && viewerRadioToggleAction != null && viewerToolbarVisible) {
                viewerRadioToggleAction.requestFocus();
            }
        });
        dialog.show();
    }

    private void changeRadioStation(int offset) {
        loadRadioStations();
        if (radioStations.isEmpty()) return;
        playRadioStation(radioStationIndex + offset);
    }

    private void stopRadioPlayback() {
        uiHandler.removeCallbacks(radioReconnectRunnable);
        radioReconnectPending = false;
        radioReconnectAttempts = 0;
        radioRecovering = false;
        radioRequestToken++;
        radioLoading = false;
        radioPlayRequested = false;
        radioPaused = false;
        if (radioPlayer != null) {
            radioPlayer.pause();
            radioPlayer.stop();
        }
        updateViewerToolbarActions();
    }

    private void toggleRadioPlayback() {
        if (radioLoading) {
            stopRadioPlayback();
        } else if (radioPlayRequested || (radioPlayer != null && radioPlayer.isPlaying())) {
            if (radioPaused && radioPlayer != null) {
                radioPaused = false;
                int state = radioPlayer.getPlaybackState();
                if (radioRecovering || state == Player.STATE_IDLE || state == Player.STATE_ENDED) {
                    if (!radioRecovering) radioRecovering = true;
                    scheduleRadioReconnect(true);
                } else {
                    radioPlayer.play();
                }
                updateViewerToolbarActions();
            } else {
                // Radio audio and slideshow navigation are independent controls.
                stopRadioPlayback();
            }
        } else {
            startRadioPlayback();
        }
    }

    private void updateViewerToolbarActions() {
        if (viewerSlideshowAction != null) {
            viewerSlideshowAction.setText(slideshowActive ? "Ⅱ Слайд" : "▶ Слайд");
        }
        if (viewerRadioToggleAction != null) {
            String radioLabel = radioRecovering || radioReconnectPending
                    ? "↻ Радио"
                    : (radioPlayRequested && !radioPaused || radioLoading ? "Ⅱ Радио" : "▶ Радио");
            viewerRadioToggleAction.setText(radioLabel);
        }
    }

    private void toggleSlideshow() {
        if (slideshowActive) {
            stopSlideshow();
        } else {
            startSlideshow();
        }
    }

    private void startSlideshow() {
        if (!showingViewer || currentViewer == null) return;
        slideshowActive = true;
        startRadioPlayback();
        updateViewerToolbarActions();
        // If the user starts the slideshow after the current video has already
        // reached STATE_ENDED, that callback has already been delivered. Advance
        // immediately instead of waiting for an event that will never repeat.
        if (currentViewer.video && videoPlayer != null
                && videoPlayer.getPlaybackState() == Player.STATE_ENDED) {
            advanceSlideshowAfterVideo();
            return;
        }

        // Photos use the configured interval. Videos advance only after
        // ExoPlayer reports STATE_ENDED.
        scheduleSlideshowAdvance();
    }

    private void stopSlideshow() {
        uiHandler.removeCallbacks(slideshowAdvanceRunnable);
        slideshowScheduledMediaUrl = null;
        if (!slideshowActive) {
            slideshowTransitionPending = false;
            return;
        }
        slideshowActive = false;
        slideshowTransitionPending = false;
        currentViewerNeedsTransition = false;
        updateViewerToolbarActions();
    }

    private void scheduleSlideshowAdvance() {
        if (!slideshowActive || !showingViewer || currentViewer == null
                || !currentViewerMediaReady || currentViewer.video) return;

        // A player can report more than one rendered-first-frame event for the
        // same item. Do not restart the timer for that item.
        String mediaUrl = currentViewer.url;
        if (mediaUrl.equals(slideshowScheduledMediaUrl)) return;

        uiHandler.removeCallbacks(slideshowAdvanceRunnable);
        slideshowScheduledMediaUrl = mediaUrl;
        uiHandler.postDelayed(slideshowAdvanceRunnable,
                getSlideshowIntervalSeconds() * 1000L);
    }

    private void advanceSlideshowAfterVideo() {
        if (!slideshowActive || !showingViewer || currentViewer == null
                || !currentViewer.video) return;
        slideshowScheduledMediaUrl = currentViewer.url;
        advanceSlideshow();
    }

    private void advanceSlideshow() {
        if (!slideshowActive || !showingViewer || currentViewer == null) return;
        if (slideshowScheduledMediaUrl == null
                || !slideshowScheduledMediaUrl.equals(currentViewer.url)) return;

        // openViewer() releases the completed or failed video when moving to
        // the next item. Videos are never stopped by the photo timer.
        slideshowScheduledMediaUrl = null;

        if (currentViewerIndex >= 0 && currentViewerIndex + 1 < media.size()) {
            slideshowTransitionPending = true;
            openViewer(media.get(currentViewerIndex + 1));
            return;
        }

        if (hasMoreMedia) {
            mediaPage++;
            if (folderNavigationMode) loadCloudFolderMediaPage();
            else loadMediaPage();
            if (!media.isEmpty()) {
                slideshowTransitionPending = true;
                openViewer(media.get(0));
                return;
            }
        }

        if (folderNavigationMode) {
            stopSlideshow();
            Toast.makeText(this, "В папке больше нет файлов для слайдшоу.", Toast.LENGTH_SHORT).show();
            return;
        }

        if (navigateAdjacentDay(1, true)) return;

        if (sameDayYearsMode) {
            stopSlideshow();
            Toast.makeText(this,
                    "В этот день больше нет файлов за последующие годы.",
                    Toast.LENGTH_SHORT).show();
            return;
        }

        long earliest = indexDatabase.getEarliestTimestamp(filter);
        if (earliest > 0L) {
            Calendar firstDay = Calendar.getInstance();
            firstDay.setTimeInMillis(earliest);
            selectedYear = firstDay.get(Calendar.YEAR);
            selectedMonth = firstDay.get(Calendar.MONTH) + 1;
            selectedDay = firstDay.get(Calendar.DAY_OF_MONTH);
            level = 3;
            mediaPage = 0;
            loadMediaPage();
            if (!media.isEmpty()) {
                slideshowTransitionPending = true;
                openViewer(media.get(0));
                return;
            }
        }

        stopSlideshow();
        Toast.makeText(this, "В библиотеке больше нет медиа для слайдшоу.", Toast.LENGTH_SHORT).show();
    }

    private void scheduleAutomaticAppUpdateCheck() {
        if (!automaticAppUpdateCheckStarted.compareAndSet(false, true)) return;
        updateChecker.execute(() -> {
            try {
                GithubAppUpdater.UpdateInfo update = GithubAppUpdater.findUpdate(this);
                if (update == null) return;
                runOnUiThread(() -> showAvailableUpdateDialog(update));
            } catch (Exception ignored) {
                // Startup checks are deliberately silent when offline or GitHub is unavailable.
                // The user can still run the manual check from the Settings menu.
            }
        });
    }

    private void checkForAppUpdate() {
        Toast.makeText(this, "Проверяю обновления на GitHub…", Toast.LENGTH_SHORT).show();
        updateChecker.execute(() -> {
            try {
                GithubAppUpdater.UpdateInfo update = GithubAppUpdater.findUpdate(this);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (update == null) {
                        new AlertDialog.Builder(this)
                                .setTitle("Обновления")
                                .setMessage("Установлена последняя версия MailCloud. Новых опубликованных версий нет.")
                                .setPositiveButton("ОК", null)
                                .show();
                        return;
                    }
                    showAvailableUpdateDialog(update);
                });
            } catch (Exception exception) {
                AppErrorLog.record("MANUAL_UPDATE_CHECK", "Проверка обновлений приложения", exception);
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        new AlertDialog.Builder(this)
                                .setTitle("Не удалось проверить обновления")
                                .setMessage(exception.getMessage() == null ? "Ошибка соединения с GitHub." : exception.getMessage())
                                .setPositiveButton("ОК", null)
                                .show();
                    }
                });
            }
        });
    }

    private void showAvailableUpdateDialog(GithubAppUpdater.UpdateInfo update) {
        if (update == null || isFinishing() || isDestroyed()) return;
        if (availableUpdateDialog != null && availableUpdateDialog.isShowing()) return;

        StringBuilder message = new StringBuilder();
        message.append("Установлена версия: ").append(GithubAppUpdater.currentVersion(this));
        message.append("\nДоступна версия: ").append(update.versionName);
        message.append("\nРазмер: ").append(readableSize(update.size));
        if (update.releaseNotes != null && !update.releaseNotes.trim().isEmpty()) {
            message.append("\n\n").append(update.releaseNotes.trim());
        }

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Доступно обновление")
                .setMessage(message.toString())
                .setNegativeButton("Позже", null)
                .setPositiveButton("Скачать и установить",
                        (opened, which) -> downloadAndInstallUpdate(update))
                .create();
        availableUpdateDialog = dialog;
        dialog.setOnDismissListener(ignored -> {
            if (availableUpdateDialog == dialog) availableUpdateDialog = null;
        });
        dialog.show();
    }

    private void downloadAndInstallUpdate(GithubAppUpdater.UpdateInfo update) {
        showProgress("Скачиваю обновление с GitHub…");
        worker.execute(() -> {
            try {
                File apk = GithubAppUpdater.download(this, update, percent ->
                        runOnUiThread(() -> {
                            if (!isFinishing() && percent >= 0) {
                                setProgressLabel("Скачивание обновления: " + percent + "%");
                            }
                        }));
                runOnUiThread(() -> {
                    if (!isFinishing()) requestApkInstall(apk);
                });
            } catch (Exception exception) {
                AppErrorLog.record("UPDATE_DOWNLOAD", "Скачивание APK обновления", exception);
                runOnUiThread(() -> {
                    if (!isFinishing()) {
                        showCalendar();
                        Toast.makeText(this,
                                "Не удалось скачать обновление: " + exception.getMessage(),
                                Toast.LENGTH_LONG).show();
                    }
                });
            }
        });
    }

    private void requestApkInstall(File apk) {
        pendingUpdateFile = apk;
        if (!getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(this)
                    .setTitle("Разрешение на установку")
                    .setMessage("Разреши этому приложению устанавливать обновления из неизвестных источников. После возврата откроется установка.")
                    .setNegativeButton("Отмена", (dialog, which) -> pendingUpdateFile = null)
                    .setPositiveButton("Открыть настройки", (dialog, which) -> {
                        Intent settings = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + getPackageName()));
                        startActivityForResult(settings, UPDATE_PERMISSION_REQUEST);
                    })
                    .show();
            return;
        }
        launchApkInstaller(apk);
    }

    private void launchApkInstaller(File apk) {
        try {
            Uri apkUri = FileProvider.getUriForFile(
                    this, getPackageName() + ".fileprovider", apk);
            Intent install = new Intent(Intent.ACTION_VIEW);
            install.setDataAndType(apkUri, "application/vnd.android.package-archive");
            install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(install);
        } catch (Exception exception) {
            AppErrorLog.record("APK_INSTALLER_OPEN", "Запуск установщика APK", exception);
            Toast.makeText(this,
                    "Не удалось открыть установщик: " + exception.getMessage(),
                    Toast.LENGTH_LONG).show();
        }
    }

    @Override
    public void onRequestPermissionsResult(
            int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != DUPLICATE_NOTIFICATION_PERMISSION_REQUEST) return;

        boolean shouldStartSearch = pendingDuplicateSearchPermission;
        pendingDuplicateSearchPermission = false;
        boolean granted = grantResults != null && grantResults.length > 0
                && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED;
        if (!shouldStartSearch) return;
        if (granted) {
            startDuplicateSearch();
        } else {
            new AlertDialog.Builder(this)
                    .setTitle("Уведомления не разрешены")
                    .setMessage("Поиск можно видеть в шторке только после разрешения уведомлений MailCloud. Включи их в настройках Android.")
                    .setNegativeButton("Позже", null)
                    .setPositiveButton("Открыть настройки",
                            (dialog, which) -> openAppNotificationSettings())
                    .show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == CRASH_LOG_EXPORT_REQUEST) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                try {
                    OutputStream destination =
                            getContentResolver().openOutputStream(data.getData(), "wt");
                    if (destination == null) {
                        throw new IOException("Не удалось открыть файл назначения.");
                    }
                    AppErrorLog.copyCrashReportTo(this, destination);
                    Toast.makeText(this,
                            "Аварийный отчёт сохранён. Исходный журнал оставлен в приложении.",
                            Toast.LENGTH_LONG).show();
                } catch (Exception exception) {
                    AppErrorLog.record("CRASH_LOG_EXPORT_WRITE",
                            "Запись аварийного отчёта", exception);
                    Toast.makeText(this,
                            "Не удалось сохранить аварийный отчёт: " + exception.getMessage(),
                            Toast.LENGTH_LONG).show();
                }
            }
            return;
        }
        if (requestCode == ERROR_LOG_EXPORT_REQUEST) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                try {
                    OutputStream destination = getContentResolver().openOutputStream(data.getData(), "wt");
                    if (destination == null) throw new IOException("Не удалось открыть файл назначения.");
                    AppErrorLog.copyToAndClear(this, destination);
                    Toast.makeText(this, "Журнал ошибок сохранён. Записи очищены.",
                            Toast.LENGTH_LONG).show();
                } catch (Exception exception) {
                    AppErrorLog.record("ERROR_LOG_EXPORT_WRITE", "Запись журнала ошибок", exception);
                    Toast.makeText(this, "Не удалось сохранить журнал: "
                                    + exception.getMessage(),
                            Toast.LENGTH_LONG).show();
                }
            }
            return;
        }
        if (requestCode == AUTO_UPLOAD_TREE_REQUEST) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                Uri treeUri = data.getData();
                int grants = data.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                try {
                    getContentResolver().takePersistableUriPermission(treeUri, grants);
                } catch (Exception exception) {
                    Toast.makeText(this,
                            "Проводник не разрешил постоянный доступ к папке. Выбери другую папку.",
                            Toast.LENGTH_LONG).show();
                    return;
                }
                boolean readGranted = false;
                boolean writeGranted = false;
                for (android.content.UriPermission permission : getContentResolver().getPersistedUriPermissions()) {
                    if (treeUri.equals(permission.getUri())) {
                        readGranted = permission.isReadPermission();
                        writeGranted = permission.isWritePermission();
                        break;
                    }
                }
                if (!readGranted || !writeGranted) {
                    Toast.makeText(this,
                            "Для автозагрузки с удалением нужен постоянный доступ на чтение и запись. Выбери другую папку.",
                            Toast.LENGTH_LONG).show();
                    return;
                }
                DocumentFile sourceFolder = DocumentFile.fromTreeUri(this, treeUri);
                if (sourceFolder == null || !sourceFolder.isDirectory()) {
                    Toast.makeText(this, "Не удалось открыть выбранную папку телефона.",
                            Toast.LENGTH_LONG).show();
                    return;
                }
                String sourceName = sourceFolder.getName();
                if (sourceName == null || sourceName.trim().isEmpty()) sourceName = "Папка телефона";
                getPreferences(Context.MODE_PRIVATE).edit()
                        .putString("auto_upload_source_uri", treeUri.toString())
                        .putString("auto_upload_source_name", sourceName)
                        .remove("auto_upload_destination_url")
                        .remove("auto_upload_destination_name")
                        .putBoolean("auto_upload_enabled", false)
                        .apply();
                showAutoUploadRemoteFolderPicker(client.rootUrl(), "Облако Mail.ru");
            }
            return;
        }
        if (requestCode == FOLDER_UPLOAD_REQUEST) {
            if (resultCode == RESULT_OK && data != null) {
                ArrayList<Uri> uris = collectPickedFiles(data);
                if (!uris.isEmpty()) {
                    for (Uri uri : uris) {
                        try {
                            getContentResolver().takePersistableUriPermission(
                                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        } catch (Exception ignored) {
                            // Temporary read permission is sufficient for this immediate upload.
                        }
                    }
                    uploadPickedFiles(uris);
                }
            }
            return;
        }
        if (requestCode == UPDATE_PERMISSION_REQUEST) {
            if (pendingUpdateFile != null && getPackageManager().canRequestPackageInstalls()) {
                File apk = pendingUpdateFile;
                pendingUpdateFile = null;
                launchApkInstaller(apk);
            } else {
                pendingUpdateFile = null;
                Toast.makeText(this,
                        "Разрешение не предоставлено. Установка обновления отменена.",
                        Toast.LENGTH_LONG).show();
            }
        }
    }

    private void startRefresh() {
        if (folderNavigationMode) {
            refreshCurrentCloudFolder();
            return;
        }
        showProgress("Обновляю индекс облака…");
        worker.execute(() -> {
            final long metadataInteractionVersion = userInteractionVersion;
            try {
                final String syncToken = java.util.UUID.randomUUID().toString();
                indexDatabase.beginSync(syncToken);
                foregroundIndexScanInProgress = true;
                metadataRefreshPending.set(false);
                long scannedCount = client.scanIndex(
                        batch -> indexAndEnqueueMetadata(
                                batch, syncToken, metadataInteractionVersion),
                        (folders, files, folder) ->
                                runOnUiThread(() -> {
                                    if (!isFinishing()) {
                                        setProgressLabel("Папок: " + folders + " • медиа: " + files);
                                    }
                                }));
                indexDatabase.finishSync(syncToken, scannedCount);
                foregroundIndexScanInProgress = false;
                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    selected.clear();
                    mediaPage = 0;
                    showLatestDay();
                    if (metadataRefreshPending.getAndSet(false)) {
                        refreshCalendarAfterAutomaticSync(metadataInteractionVersion);
                    }
                });
                requestSharedCatalogSync();
                scheduleAutomaticScreenshotCleanup();
                scheduleAutomaticDuplicateCleanup();
            } catch (Exception exception) {
                foregroundIndexScanInProgress = false;
                runOnUiThread(() -> showLogin("Не удалось обновить облако: " + exception.getMessage()));
            }
        });
    }

    private void navigateCalendarBack() {
        if (maintenanceGalleryMode) { exitMaintenanceResultsGallery(); return; }
        selected.clear();
        if (!folderNavigationMode && level == 3 && sameDayYearsMode) {
            selectedMonth = sameDayMonth;
            selectedDay = sameDayDay;
            level = 6;
            mediaPage = 0;
            galleryFocusUrl = null;
            galleryScrollY = 0;
            showCalendar();
            return;
        }
        if (!folderNavigationMode && level == 6) {
            sameDayYearsMode = false;
            level = 0;
            mediaPage = 0;
            showCalendar();
            return;
        }
        if (folderNavigationMode) {
            cloudFolderRequestToken++;
            cloudFolderLoading = false;
            loadedCloudFolderUrl = null;
            cloudFolderEntries.clear();
            cloudFolderMedia.clear();
            mediaPage = 0;
            if (!folderUrlHistory.isEmpty()) {
                currentFolderUrl = folderUrlHistory.remove(folderUrlHistory.size() - 1);
                currentFolderName = folderNameHistory.remove(folderNameHistory.size() - 1);
                level = currentFolderUrl != null && client != null
                        && currentFolderUrl.equals(client.rootUrl()) ? 0 : 5;
                showCalendar();
            } else {
                folderNavigationMode = false;
                getPreferences(Context.MODE_PRIVATE).edit()
                        .putBoolean("folder_navigation_mode", false)
                        .apply();
                level = 0;
                showLatestDay();
            }
            return;
        }
        if (level == 4) level = 0;
        else level = Math.max(0, level - 1);
        showCalendar();
    }

    private String levelTitle() {
        if (maintenanceGalleryMode) return maintenanceGalleryTitle;
        if (folderNavigationMode) {
            return level == 0 ? "Облако Mail.ru" : currentFolderName;
        }
        if (level == 6) return "В этот день";
        if (level == 0) return galleryFolderName;
        if (level == 4) return "Без даты";
        if (level == 1) return String.valueOf(selectedYear);
        if (level == 2) return selectedYear + " • " + monthName(selectedMonth);
        return selectedDay + " " + monthName(selectedMonth) + " " + selectedYear;
    }

    private static String monthName(int month) {
        String[] names = {"", "января", "февраля", "марта", "апреля", "мая", "июня",
                "июля", "августа", "сентября", "октября", "ноября", "декабря"};
        return month >= 1 && month <= 12 ? names[month] : "";
    }

    private TextView calendarCard(String heading, String subtitle) {
        TextView card = text(heading + "\n" + subtitle,
                BuildConfig.IS_MOBILE ? 15 : 19, TEXT, true);
        card.setGravity(Gravity.CENTER);
        card.setPadding(
                dp(BuildConfig.IS_MOBILE ? 8 : 10),
                dp(BuildConfig.IS_MOBILE ? 14 : 20),
                dp(BuildConfig.IS_MOBILE ? 8 : 10),
                dp(BuildConfig.IS_MOBILE ? 14 : 20));
        if (BuildConfig.IS_MOBILE) {
            card.setMinHeight(dp(82));
            card.setMaxLines(3);
            card.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE);
        }
        card.setBackground(round(PANEL, 14));
        card.setFocusable(true);
        card.setClickable(true);
        applyFocusStyle(card, PANEL, 0xFF315783, 14);
        return card;
    }

    private void addGrid(List<View> cards, int columns) {
        addGrid(cards, columns, false);
    }

    private void addGrid(List<View> cards, int columns, boolean highlightFirst) {
        if (highlightFirst && !cards.isEmpty()) {
            View first = cards.get(0);
            first.setBackground(round(ACCENT, 14));
            applyFocusStyle(first, ACCENT, 0xFF347DD0, 14);
            first.setSelected(true);
            first.setContentDescription("Первый доступный элемент, выбран");
            first.post(() -> {
                if (!BuildConfig.IS_MOBILE && first.isShown()) first.requestFocus();
            });
        }
        for (int start = 0; start < cards.size(); start += columns) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.TOP);
            LinearLayout.LayoutParams rowLp = matchWrap();
            rowLp.bottomMargin = dp(BuildConfig.IS_MOBILE ? 12 : 10);
            content.addView(row, rowLp);
            for (int col = 0; col < columns; col++) {
                int index = start + col;
                if (index >= cards.size()) break;
                LinearLayout.LayoutParams cellLp = new LinearLayout.LayoutParams(0, -2, 1);
                cellLp.leftMargin = dp(BuildConfig.IS_MOBILE ? 4 : 5);
                cellLp.rightMargin = dp(BuildConfig.IS_MOBILE ? 4 : 5);
                row.addView(cards.get(index), cellLp);
            }
        }
    }


    private void handleViewerRemoteAction(int keyCode) {
        if (!showingViewer || currentViewer == null) return;
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_UP:
                // On phones, swiping up always reveals the toolbar.
                // The TV remote keeps its original toggle behavior.
                setViewerToolbarVisible(BuildConfig.IS_MOBILE || !viewerToolbarVisible);
                break;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                confirmDeleteViewerItem();
                break;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                navigateViewer(-1);
                break;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                navigateViewer(1);
                break;
            default:
                break;
        }
    }

    /**
     * Dedicated touch surface above the media renderer.
     *
     * At 1x, a horizontal one-finger swipe navigates between media items.
     * A pinch zooms the image/video; while zoomed, one finger pans the media.
     * Navigation stays disabled for the entire multi-touch gesture and for all
     * later one-finger drags until the scale has returned to 1x.
     */
    private final class ViewerGestureOverlay extends View {
        private static final int AXIS_NONE = 0;
        private static final int AXIS_HORIZONTAL = 1;
        private static final int AXIS_VERTICAL = 2;

        private final float touchSlop;
        private final float minimumSwipeDistance;
        private final ScaleGestureDetector scaleDetector;

        private float startX;
        private float startY;
        private float lastX;
        private float lastY;
        private float viewerScale = 1f;
        private float translationX;
        private float translationY;
        private int gestureAxis = AXIS_NONE;
        private boolean multiTouchGesture;
        private boolean moved;

        ViewerGestureOverlay(Context context) {
            super(context);
            setClickable(true);
            setFocusable(false);
            setBackgroundColor(Color.TRANSPARENT);

            ViewConfiguration configuration = ViewConfiguration.get(context);
            touchSlop = configuration.getScaledTouchSlop();
            minimumSwipeDistance = Math.max(dp(48), touchSlop * 4f);

            scaleDetector = new ScaleGestureDetector(context,
                    new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                        @Override
                        public boolean onScale(ScaleGestureDetector detector) {
                            if (!showingViewer || viewerContent == null
                                    || viewerContent.getWidth() <= 0
                                    || viewerContent.getHeight() <= 0) return false;

                            float oldScale = viewerScale;
                            float requestedScale = oldScale * detector.getScaleFactor();
                            float newScale = Math.max(1f, Math.min(5f, requestedScale));
                            if (Math.abs(newScale - oldScale) < 0.0001f) return true;

                            float factor = newScale / oldScale;
                            float focusX = detector.getFocusX() - viewerContent.getLeft();
                            float focusY = detector.getFocusY() - viewerContent.getTop();
                            float centerX = viewerContent.getWidth() / 2f;
                            float centerY = viewerContent.getHeight() / 2f;

                            // Keep the content point under the fingers stationary while zooming.
                            translationX = focusX - centerX
                                    - (focusX - centerX - translationX) * factor;
                            translationY = focusY - centerY
                                    - (focusY - centerY - translationY) * factor;
                            viewerScale = newScale;

                            if (viewerScale <= 1.02f) {
                                resetContentTransform();
                            } else {
                                applyContentTransform();
                            }
                            moved = true;
                            return true;
                        }

                        @Override
                        public void onScaleEnd(ScaleGestureDetector detector) {
                            if (viewerScale <= 1.02f) resetContentTransform();
                        }
                    });
            scaleDetector.setQuickScaleEnabled(false);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (!BuildConfig.IS_MOBILE || !showingViewer || viewerContent == null) {
                return false;
            }

            // The overlay is the actual touch target, so the player cannot steal
            // events or disallow the parent from seeing them.
            scaleDetector.onTouchEvent(event);

            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    startX = lastX = event.getX();
                    startY = lastY = event.getY();
                    gestureAxis = AXIS_NONE;
                    multiTouchGesture = false;
                    moved = false;
                    return true;

                case MotionEvent.ACTION_POINTER_DOWN:
                    multiTouchGesture = true;
                    gestureAxis = AXIS_NONE;
                    moved = true;
                    return true;

                case MotionEvent.ACTION_MOVE:
                    if (event.getPointerCount() > 1 || multiTouchGesture) {
                        multiTouchGesture = true;
                        return true;
                    }

                    if (viewerScale > 1.02f) {
                        // At any zoom level above 1x, a one-finger drag pans.
                        // It must never be interpreted as previous/next navigation.
                        float dx = event.getX() - lastX;
                        float dy = event.getY() - lastY;
                        if (Math.abs(dx) > 0.1f || Math.abs(dy) > 0.1f) moved = true;
                        translationX += dx;
                        translationY += dy;
                        lastX = event.getX();
                        lastY = event.getY();
                        applyContentTransform();
                        return true;
                    }

                    float dx = event.getX() - startX;
                    float dy = event.getY() - startY;
                    if (gestureAxis == AXIS_NONE) {
                        float absX = Math.abs(dx);
                        float absY = Math.abs(dy);
                        if (absX > touchSlop && absX > absY * 1.15f) {
                            gestureAxis = AXIS_HORIZONTAL;
                            moved = true;
                        } else if (absY > touchSlop && absY > absX * 1.15f) {
                            gestureAxis = AXIS_VERTICAL;
                            moved = true;
                        }
                    }
                    return true;

                case MotionEvent.ACTION_POINTER_UP:
                    // Keep the gesture marked multi-touch until every finger is lifted.
                    // This prevents the remaining finger from accidentally swiping a file.
                    multiTouchGesture = true;
                    return true;

                case MotionEvent.ACTION_UP:
                    if (!multiTouchGesture && viewerScale <= 1.02f) {
                        float swipeDx = event.getX() - startX;
                        float swipeDy = event.getY() - startY;
                        if (gestureAxis == AXIS_HORIZONTAL
                                && Math.abs(swipeDx) >= minimumSwipeDistance) {
                            navigateViewer(swipeDx < 0f ? 1 : -1);
                        } else if (gestureAxis == AXIS_VERTICAL
                                && Math.abs(swipeDy) >= minimumSwipeDistance) {
                            if (swipeDy > 0f) {
                                setViewerToolbarVisible(true);
                            } else {
                                confirmDeleteViewerItem();
                            }
                        } else if (!moved && Math.abs(swipeDx) < touchSlop
                                && Math.abs(swipeDy) < touchSlop) {
                            if (currentViewer != null && currentViewer.video
                                    && isCenterTap(startX, startY)
                                    && toggleViewerVideoPlayback()) {
                                // A center tap on mobile video toggles pause/resume.
                            } else {
                                setViewerToolbarVisible(true);
                            }
                        }
                    }
                    finishGesture();
                    return true;

                case MotionEvent.ACTION_CANCEL:
                    finishGesture();
                    return true;

                default:
                    return true;
            }
        }

        private boolean isCenterTap(float x, float y) {
            float width = Math.max(1f, getWidth());
            float height = Math.max(1f, getHeight());
            return Math.abs(x - width / 2f) <= width * 0.25f
                    && Math.abs(y - height / 2f) <= height * 0.25f;
        }

        private void applyContentTransform() {
            if (viewerContent == null) return;
            int width = viewerContent.getWidth();
            int height = viewerContent.getHeight();
            if (width <= 0 || height <= 0) return;

            viewerContent.setPivotX(width / 2f);
            viewerContent.setPivotY(height / 2f);

            float maxX = width * (viewerScale - 1f) / 2f;
            float maxY = height * (viewerScale - 1f) / 2f;
            translationX = Math.max(-maxX, Math.min(maxX, translationX));
            translationY = Math.max(-maxY, Math.min(maxY, translationY));

            viewerContent.setScaleX(viewerScale);
            viewerContent.setScaleY(viewerScale);
            viewerContent.setTranslationX(translationX);
            viewerContent.setTranslationY(translationY);
        }

        private void resetContentTransform() {
            viewerScale = 1f;
            translationX = 0f;
            translationY = 0f;
            if (viewerContent != null) {
                viewerContent.setScaleX(1f);
                viewerContent.setScaleY(1f);
                viewerContent.setTranslationX(0f);
                viewerContent.setTranslationY(0f);
                viewerContent.setPivotX(viewerContent.getWidth() / 2f);
                viewerContent.setPivotY(viewerContent.getHeight() / 2f);
            }
        }

        private void finishGesture() {
            startX = 0f;
            startY = 0f;
            lastX = 0f;
            lastY = 0f;
            gestureAxis = AXIS_NONE;
            multiTouchGesture = false;
            moved = false;
        }
    }

    private String getMailCloudUserAgent() {
        return BuildConfig.IS_MOBILE ? "MailCloud-Mobile/1.0.38" : "MailCloud-TV/1.5.46";
    }

    private LinearLayout newRoot() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        view.setBackgroundColor(BG);
        if (BuildConfig.IS_MOBILE) {
            ViewCompat.setOnApplyWindowInsetsListener(view, (target, windowInsets) -> {
                Insets safeInsets = windowInsets.getInsets(
                        WindowInsetsCompat.Type.systemBars()
                                | WindowInsetsCompat.Type.displayCutout());
                target.setPadding(
                        safeInsets.left, safeInsets.top,
                        safeInsets.right, safeInsets.bottom);
                return windowInsets;
            });
        }
        setContentView(view);
        if (BuildConfig.IS_MOBILE) {
            ViewCompat.requestApplyInsets(view);
        }
        return view;
    }

    private void applyFocusStyle(View view, int normalColor, int focusedColor, int radius) {
        view.setFocusable(true);
        view.setOnFocusChangeListener((focusedView, hasFocus) ->
                applyFocusAppearance(focusedView, hasFocus, normalColor, focusedColor, radius));
        applyFocusAppearance(view, view.hasFocus(), normalColor, focusedColor, radius);
    }

    private void applyFocusAppearance(View view, boolean hasFocus,
                                      int normalColor, int focusedColor, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(hasFocus ? focusedColor : normalColor);
        background.setCornerRadius(dp(radius));
        background.setStroke(
                dp(hasFocus ? 3 : 1),
                hasFocus ? 0xFFB8DCFF : 0xFF46566F);
        view.setBackground(background);
        view.setElevation(hasFocus ? dp(6) : 0f);
    }

    private TextView toolbarAction(String value) {
        TextView view = text(value, 14, TEXT, true);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(12), dp(8), dp(12), dp(8));
        view.setBackground(round(0xFF35465F, 10));
        view.setFocusable(true);
        applyFocusStyle(view, 0xFF35465F, 0xFF315783, 10);
        return view;
    }

    private Button button(String value) {
        Button button = new Button(this);
        button.setText(value);
        button.setTextColor(TEXT);
        button.setTextSize(16);
        button.setAllCaps(false);
        button.setBackground(round(ACCENT, 12));
        button.setFocusable(true);
        applyFocusStyle(button, ACCENT, 0xFF347DD0, 12);
        return button;
    }

    private void addViewerToolbarAction(LinearLayout row, TextView action) {
        if (BuildConfig.IS_MOBILE) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(36), 1f);
            params.leftMargin = dp(1);
            params.rightMargin = dp(1);
            row.addView(action, params);
        } else {
            row.addView(action);
        }
    }

    private TextView compactToolbarAction(String value) {
        TextView view = toolbarAction(value);
        view.setTextSize(BuildConfig.IS_MOBILE ? 10 : 11);
        int horizontalPadding = BuildConfig.IS_MOBILE ? 2 : 7;
        view.setPadding(dp(horizontalPadding), dp(7), dp(horizontalPadding), dp(7));
        view.setSingleLine(true);
        view.setEllipsize(android.text.TextUtils.TruncateAt.END);
        view.setMinWidth(0);
        return view;
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    private void styleInput(EditText input) {
        input.setPadding(dp(14), dp(12), dp(14), dp(12));
        input.setBackground(round(PANEL, 10));
        input.setTextSize(16);
        input.setSelectAllOnFocus(false);
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(-1, -2);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private String readableSize(long size) {
        if (size < 1024) return size + " Б";
        if (size < 1024 * 1024) return String.format(Locale.getDefault(), "%.1f КБ", size / 1024.0);
        return String.format(Locale.getDefault(), "%.1f МБ", size / (1024.0 * 1024.0));
    }

    private Bitmap decodeViewerImage(byte[] bytes) {
        if (bytes == null || bytes.length == 0) return null;

        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;

        int screenLong = Math.max(
                getResources().getDisplayMetrics().widthPixels,
                getResources().getDisplayMetrics().heightPixels);
        int imageLong = Math.max(bounds.outWidth, bounds.outHeight);

        int sample = 1;
        while (imageLong / (sample * 2) >= screenLong) {
            sample *= 2;
        }

        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
        return applyExifOrientation(bitmap, bytes);
    }

    private Bitmap decodeThumbnail(byte[] bytes, String mediaUrl) {
        if (bytes == null || bytes.length == 0) return null;
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
        int sample = 1;
        while (bounds.outWidth / sample > 640 || bounds.outHeight / sample > 640) sample *= 2;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        options.inPreferredConfig = Bitmap.Config.RGB_565;
        Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
        bitmap = applyExifOrientation(bitmap, bytes);
        return applyManualBitmapRotation(
                bitmap, indexDatabase == null ? 0 : indexDatabase.getRotation(mediaUrl));
    }

    private Bitmap applyManualBitmapRotation(Bitmap bitmap, int degrees) {
        if (bitmap == null || bitmap.isRecycled()) return bitmap;
        int normalized = SharedRotationMetadata.normalizeDegrees(degrees);
        if (normalized == 0) return bitmap;
        Matrix matrix = new Matrix();
        matrix.postRotate(normalized);
        Bitmap rotated = Bitmap.createBitmap(
                bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);
        if (rotated != bitmap) bitmap.recycle();
        return rotated;
    }

    private Bitmap applyExifOrientation(Bitmap bitmap, byte[] bytes) {
        if (bitmap == null || bytes == null || bytes.length == 0) return bitmap;

        try {
            ExifInterface exif = new ExifInterface(new ByteArrayInputStream(bytes));
            int rotationDegrees = exif.getRotationDegrees();
            boolean flipped = exif.isFlipped();
            if (rotationDegrees == 0 && !flipped) return bitmap;

            Matrix transform = new Matrix();
            if (rotationDegrees != 0) transform.postRotate(rotationDegrees);
            if (flipped) transform.postScale(-1f, 1f);

            Bitmap oriented = Bitmap.createBitmap(
                    bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), transform, true);
            if (oriented != bitmap) bitmap.recycle();
            return oriented;
        } catch (IOException | RuntimeException ignored) {
            // Some formats or damaged files may not contain readable EXIF data.
            // Keep the decoded pixels rather than failing to display the image.
            return bitmap;
        }
    }

    private String encrypt(String value) {
        if (value == null || value.isEmpty()) return "";
        try {
            KeyStore store = KeyStore.getInstance("AndroidKeyStore");
            store.load(null);
            if (!store.containsAlias(KEY_ALIAS)) {
                KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
                generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                        KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setRandomizedEncryptionRequired(true)
                        .build());
                generator.generateKey();
            }
            SecretKey key = (SecretKey) store.getKey(KEY_ALIAS, null);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key);
            byte[] encrypted = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
            byte[] iv = cipher.getIV();
            return android.util.Base64.encodeToString(iv, android.util.Base64.NO_WRAP) + ":" +
                    android.util.Base64.encodeToString(encrypted, android.util.Base64.NO_WRAP);
        } catch (Exception exception) {
            return "";
        }
    }

    static String decryptCredential(String encoded) {
        if (encoded == null || encoded.isEmpty()) return "";
        try {
            String[] parts = encoded.split(":", 2);
            if (parts.length != 2) return "";
            byte[] iv = android.util.Base64.decode(parts[0], android.util.Base64.NO_WRAP);
            byte[] ciphertext = android.util.Base64.decode(parts[1], android.util.Base64.NO_WRAP);
            KeyStore store = KeyStore.getInstance("AndroidKeyStore");
            store.load(null);
            SecretKey key = (SecretKey) store.getKey(KEY_ALIAS, null);
            if (key == null) return "";
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
            return new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
        } catch (Exception exception) {
            return "";
        }
    }

    @Override
    public void onUserInteraction() {
        super.onUserInteraction();
        userInteractionVersion++;
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();

        // Radio must never keep playing after the user leaves the app.
        // onUserLeaveHint() is used instead of onPause(), which also runs for
        // transient system UI and dialogs.
        stopRadioPlayback();

        // TV should also stop slideshow scheduling and the active video on HOME.
        if (!BuildConfig.IS_MOBILE) {
            stopSlideshow();
            if (videoPlayer != null) {
                videoPlayer.pause();
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        activityResumed = true;
        if (isDuplicateCleanupPendingForeground(getApplicationContext())) {
            if (client != null) scheduleAutomaticDuplicateCleanup();
            uiHandler.removeCallbacks(deferredDuplicateCleanupRetryRunnable);
            uiHandler.postDelayed(deferredDuplicateCleanupRetryRunnable, 3000L);
        }
    }

    @Override
    protected void onPause() {
        activityResumed = false;
        uiHandler.removeCallbacks(deferredDuplicateCleanupRetryRunnable);
        if (showingViewer && currentViewer != null) {
            galleryFocusUrl = currentViewer.url;
        }
        persistGalleryPosition();
        super.onPause();
    }

    @Override
    public void onBackPressed() {
        if (showingViewer) {
            returnToGallery();
        } else if (folderNavigationMode || level > 0) {
            navigateCalendarBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        persistGalleryPosition();
        unregisterRadioNetworkCallback();
        uiHandler.removeCallbacks(radioReconnectRunnable);
        uiHandler.removeCallbacks(radioLongPressRunnable);
        uiHandler.removeCallbacks(downLongPressRunnable);
        if (radioStationDialog != null && radioStationDialog.isShowing()) {
            radioStationDialog.dismiss();
        }
        if (availableUpdateDialog != null && availableUpdateDialog.isShowing()) {
            availableUpdateDialog.dismiss();
        }
        maintenanceCancelRequested = true;
        if (maintenanceCancellation != null) maintenanceCancellation.cancel();
        dismissMaintenanceProgress();
        stopSlideshow();
        stopRadioPlayback();
        releaseVideoPlayer();
        if (radioPlayer != null) {
            radioPlayer.release();
            radioPlayer = null;
        }
        uiHandler.removeCallbacksAndMessages(null);
        if (cleanupStatusDialog != null && cleanupStatusDialog.isShowing()) {
            cleanupStatusDialog.dismiss();
        }
        cleanupStatusReader.shutdownNow();
        cancelViewerImageLoad();
        for (Future<?> task : thumbnailTasks.values()) task.cancel(true);
        thumbnailTasks.clear();
        radioWorker.shutdownNow();
        mediaMaintenanceWorker.shutdownNow();
        updateChecker.shutdownNow();
        backgroundIndexer.shutdownNow();
        sharedCatalogWorker.shutdownNow();
        selectedDaySyncWorker.shutdownNow();
        selectedDayFolderSyncWorker.shutdownNow();
        rotationSyncWorker.shutdownNow();
        mediaMetadataIndexer.shutdownNow();
        screenshotMetadataIndexer.shutdownNow();
        worker.shutdownNow();
        viewerLoader.shutdownNow();
        thumbnails.shutdownNow();
        if (indexDatabase != null) indexDatabase.close();
        super.onDestroy();
    }
}
