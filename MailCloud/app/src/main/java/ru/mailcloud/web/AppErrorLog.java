package ru.mailcloud.web;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.SystemClock;
import android.provider.MediaStore;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Bounded diagnostics for handled and unhandled errors.
 * The exported journal is cleared only after the destination has been fully written.
 */
final class AppErrorLog {
    private static final Object LOCK = new Object();
    private static final Object CRASH_LOCK = new Object();
    private static final Object HANDLER_LOCK = new Object();
    private static final long MAX_LOG_BYTES = 2L * 1024L * 1024L;
    private static final AtomicBoolean PROCESS_SESSION_RECORDED = new AtomicBoolean(false);
    private static volatile Context appContext;
    private static volatile Thread.UncaughtExceptionHandler installedUncaughtExceptionHandler;

    private AppErrorLog() {
    }

    static void initialize(Context context) {
        if (context == null) return;
        appContext = context.getApplicationContext();
        // Install first: even failures while creating the ordinary diagnostic log
        // must be caught by the crash-only writer.
        installUncaughtExceptionHandler();
        try {
            ensureLogFile();
        } catch (Throwable initializationError) {
            try {
                android.util.Log.e("MailCloud", "Не удалось инициализировать журнал приложения",
                        initializationError);
            } catch (Throwable ignored) {
                // Never let diagnostics interfere with crash delivery.
            }
        }
        // Recover a report left internally by a previous crash before Activity startup.
        try {
            publishPendingCrashReportToDownloads(context);
        } catch (Throwable exportError) {
            try {
                android.util.Log.w("MailCloud", "Не удалось восстановить аварийный отчёт в Загрузки",
                        exportError);
            } catch (Throwable ignored) {
                // App startup must not depend on diagnostic export.
            }
        }
        if (PROCESS_SESSION_RECORDED.compareAndSet(false, true)) {
            append("INFO", "APP_SESSION_START", "process startup",
                    "version=" + BuildConfig.VERSION_NAME
                            + "; version_code=" + BuildConfig.VERSION_CODE
                            + "; flavor=" + (BuildConfig.IS_MOBILE ? "Mobile" : "TV")
                            + "; package=" + BuildConfig.APPLICATION_ID
                            + "; device=" + Build.MANUFACTURER + " " + Build.MODEL
                            + "; android=" + Build.VERSION.RELEASE
                            + "; api=" + Build.VERSION.SDK_INT
                            + "; pid=" + android.os.Process.myPid(), false);
        }
    }

    private static void installUncaughtExceptionHandler() {
        synchronized (HANDLER_LOCK) {
            Thread.UncaughtExceptionHandler current =
                    Thread.getDefaultUncaughtExceptionHandler();
            if (current != null && current == installedUncaughtExceptionHandler) return;

            // Capture this delegate in the handler instance. Do not read a mutable
            // global delegate during a crash, otherwise a later re-install could recurse.
            final Thread.UncaughtExceptionHandler delegate = current;
            Thread.UncaughtExceptionHandler handler = (thread, error) -> {
                try {
                    writeCrashReport(thread, error);
                } catch (Throwable loggingFailure) {
                    try {
                        android.util.Log.e("MailCloud", "Не удалось сохранить crash-отчёт",
                                loggingFailure);
                    } catch (Throwable ignored) {
                        // The platform handler must still receive the original exception.
                    }
                }

                if (delegate != null) {
                    try {
                        delegate.uncaughtException(thread, error);
                        return;
                    } catch (Throwable delegateFailure) {
                        try {
                            android.util.Log.e("MailCloud", "Системный обработчик аварии завершился с ошибкой",
                                    delegateFailure);
                        } catch (Throwable ignored) {
                            // Fall through to process termination.
                        }
                    }
                }
                android.os.Process.killProcess(android.os.Process.myPid());
                System.exit(10);
            };

            try {
                Thread.setDefaultUncaughtExceptionHandler(handler);
                installedUncaughtExceptionHandler = handler;
            } catch (Throwable installFailure) {
                try {
                    android.util.Log.e("MailCloud", "Не удалось установить обработчик аварий",
                            installFailure);
                } catch (Throwable ignored) {
                    // No safe fallback is available here.
                }
            }
        }
    }

    private static void writeCrashReport(Thread thread, Throwable error) throws IOException {
        synchronized (CRASH_LOCK) {
            Context context = appContext;
            if (context == null) throw new IOException("Application context ещё не доступен.");
            File directory = new File(context.getFilesDir(), "logs");
            if (!directory.exists() && !directory.mkdirs()) {
                throw new IOException("Не удалось создать каталог журнала аварий.");
            }
            File file = new File(directory, "mailcloud-crash.log");

            StringBuilder header = new StringBuilder(512);
            header.append("\n========== MAILCLOUD CRASH ==========\n");
            header.append("time=").append(timestamp()).append('\n');
            header.append("version=").append(BuildConfig.VERSION_NAME)
                    .append("; version_code=").append(BuildConfig.VERSION_CODE).append('\n');
            header.append("flavor=").append(BuildConfig.IS_MOBILE ? "Mobile" : "TV")
                    .append("; package=").append(BuildConfig.APPLICATION_ID).append('\n');
            header.append("device=").append(Build.MANUFACTURER).append(' ')
                    .append(Build.MODEL).append("; android=").append(Build.VERSION.RELEASE)
                    .append("; api=").append(Build.VERSION.SDK_INT).append('\n');
            header.append("pid=").append(android.os.Process.myPid())
                    .append("; thread=").append(thread == null ? "unknown" : thread.getName())
                    .append("; thread_id=").append(thread == null ? -1L : thread.getId()).append('\n');
            Runtime runtime = Runtime.getRuntime();
            header.append("heap_used=").append(runtime.totalMemory() - runtime.freeMemory())
                    .append("; heap_max=").append(runtime.maxMemory()).append('\n');
            header.append("exception=").append(error == null ? "unknown" : error.getClass().getName())
                    .append(": ").append(error == null ? "no details" : String.valueOf(error.getMessage()))
                    .append('\n');

            CrashReportFile.append(file, header.toString(), error);
            try {
                publishPendingCrashReportToDownloads(context);
            } catch (Throwable exportError) {
                try {
                    android.util.Log.e("MailCloud",
                            "Crash-файл сохранён во внутреннюю память, но копия в Загрузки не создана",
                            exportError);
                } catch (Throwable ignored) {
                    // Preserve original exception delivery even if diagnostics fail.
                }
            }
        }
    }

    /**
     * Publishes the internal crash report to the public Downloads/MailCloud folder.
     * MediaStore is used for Android scoped storage; no storage permission or app UI is needed.
     */
    private static void publishPendingCrashReportToDownloads(Context context) throws IOException {
        if (context == null) return;
        synchronized (CRASH_LOCK) {
            File current = getCrashLogFile(context);
            if (current == null) throw new IOException("Каталог аварийного отчёта недоступен.");
            File previous = new File(current.getParentFile(), current.getName() + ".1");
            if (!CrashReportFile.hasReport(current, previous)) return;

            String signature = crashFileStamp(previous) + "|" + crashFileStamp(current);
            File marker = new File(current.getParentFile(), "mailcloud-crash-exported.marker");
            if (marker.isFile()) {
                try (BufferedReader reader = new BufferedReader(new java.io.InputStreamReader(
                        new FileInputStream(marker), StandardCharsets.UTF_8))) {
                    if (signature.equals(reader.readLine())) return;
                } catch (IOException ignored) {
                    // Retry export when the marker cannot be read.
                }
            }

            ContentResolver resolver = context.getContentResolver();
            String fileTimestamp = new SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.ROOT)
                    .format(new Date());
            ContentValues pending = new ContentValues();
            pending.put(MediaStore.MediaColumns.DISPLAY_NAME,
                    "MailCloud-crash-" + fileTimestamp + "-" + android.os.Process.myPid() + ".log");
            pending.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
            pending.put(MediaStore.MediaColumns.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + "/MailCloud");
            pending.put(MediaStore.MediaColumns.IS_PENDING, 1);

            Uri destination = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, pending);
            if (destination == null) {
                throw new IOException("Android не создал файл в Загрузках.");
            }

            boolean published = false;
            try {
                OutputStream output = resolver.openOutputStream(destination, "w");
                if (output == null) throw new IOException("Не удалось открыть файл в Загрузках.");
                CrashReportFile.copyTo(previous, current, output);

                ContentValues ready = new ContentValues();
                ready.put(MediaStore.MediaColumns.IS_PENDING, 0);
                if (resolver.update(destination, ready, null, null) <= 0) {
                    throw new IOException("Android не опубликовал crash-файл в Загрузках.");
                }
                published = true;

                try (FileOutputStream stream = new FileOutputStream(marker, false)) {
                    stream.write(signature.getBytes(StandardCharsets.UTF_8));
                    stream.getFD().sync();
                } catch (IOException markerError) {
                    try {
                        android.util.Log.w("MailCloud",
                                "Аварийный файл сохранён, но не удалось записать маркер экспорта",
                                markerError);
                    } catch (Throwable ignored) {
                        // A duplicate export on next startup is safer than losing the report.
                    }
                }
            } finally {
                if (!published) {
                    try {
                        resolver.delete(destination, null, null);
                    } catch (Throwable ignored) {
                        // Pending row cleanup is best effort.
                    }
                }
            }
        }
    }

    private static String crashFileStamp(File file) {
        return file != null && file.isFile()
                ? file.length() + ":" + file.lastModified() : "-";
    }

    static boolean hasCrashReport(Context context) {
        File file = getCrashLogFile(context);
        if (file == null) return false;
        File previous = new File(file.getParentFile(), file.getName() + ".1");
        return CrashReportFile.hasReport(file, previous);
    }

    static void copyCrashReportTo(Context context, OutputStream destination) throws IOException {
        if (destination == null) throw new IOException("Не удалось открыть файл назначения.");
        synchronized (CRASH_LOCK) {
            File file = getCrashLogFile(context);
            if (file == null) throw new IOException("Каталог отчёта об аварии недоступен.");
            File previous = new File(file.getParentFile(), file.getName() + ".1");
            if (!CrashReportFile.hasReport(file, previous)) {
                throw new IOException("Отчёт об аварии ещё не создан.");
            }
            // Unlike the ordinary error-log export, keep the crash file after copying.
            CrashReportFile.copyTo(previous, file, destination);
        }
    }

    private static File getCrashLogFile(Context context) {
        Context resolved = context == null ? appContext : context.getApplicationContext();
        if (resolved == null) return null;
        File directory = new File(resolved.getFilesDir(), "logs");
        if (!directory.exists() && !directory.mkdirs()) return null;
        return new File(directory, "mailcloud-crash.log");
    }

    static void record(String category, String source, Throwable error) {
        String detail;
        if (error == null) {
            detail = "Причина не передана.";
        } else {
            StringWriter buffer = new StringWriter();
            error.printStackTrace(new PrintWriter(buffer));
            detail = buffer.toString();
        }
        append("ERROR", category, source, detail, true);
    }

    static void recordMessage(String category, String source, String message) {
        append("ERROR", category, source,
                message == null ? "Подробности отсутствуют." : message, true);
    }

    /** Adds a low-noise operation breadcrumb without increasing the error counter. */
    static void note(String category, String detail) {
        append("INFO", category, "diagnostic breadcrumb", detail, false);
    }

    private static void append(String level, String category, String source,
                               String detail, boolean includeDiagnostics) {
        synchronized (LOCK) {
            File file = ensureLogFile();
            if (file == null) return;
            try {
                long nextBytes = detail == null ? 0L
                        : detail.getBytes(StandardCharsets.UTF_8).length;
                if (includeDiagnostics) {
                    nextBytes += diagnosticSnapshot().getBytes(StandardCharsets.UTF_8).length;
                }
                rotateIfNeeded(file, nextBytes);
                try (BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(
                        new FileOutputStream(file, true), StandardCharsets.UTF_8))) {
                    writer.write(timestamp());
                    writer.write(" ");
                    writer.write(level);
                    writer.write(" [");
                    writer.write(clean(category, 100));
                    writer.write("] ");
                    writer.write(clean(source, 240));
                    writer.newLine();
                    if (detail != null && !detail.isEmpty()) {
                        writer.write(detail.length() > 60000 ? detail.substring(0, 60000) : detail);
                        writer.newLine();
                    }
                    if (includeDiagnostics) {
                        writer.write("--- RUNTIME DIAGNOSTICS ---");
                        writer.newLine();
                        writer.write(diagnosticSnapshot());
                        writer.newLine();
                    }
                    writer.newLine();
                }
            } catch (IOException ignored) {
                // Diagnostics must never crash or block the application.
            }
        }
    }

    private static File ensureLogFile() {
        Context context = appContext;
        if (context == null) return null;
        File directory = new File(context.getFilesDir(), "logs");
        if (!directory.exists() && !directory.mkdirs()) return null;
        File file = new File(directory, "mailcloud-errors.log");
        if (!file.exists()) {
            try {
                writeHeader(file);
            } catch (IOException ignored) {
                return null;
            }
        }
        return file;
    }

    private static void writeHeader(File file) throws IOException {
        try (BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(
                new FileOutputStream(file, false), StandardCharsets.UTF_8))) {
            writer.write("MailCloud — журнал ошибок и диагностики");
            writer.newLine();
            writer.write("Версия: " + BuildConfig.VERSION_NAME + " (code "
                    + BuildConfig.VERSION_CODE + ") • "
                    + (BuildConfig.IS_MOBILE ? "Mobile" : "TV"));
            writer.newLine();
            writer.write("Package: " + BuildConfig.APPLICATION_ID);
            writer.newLine();
            writer.write("Устройство: " + Build.MANUFACTURER + " " + Build.MODEL
                    + " • Android " + Build.VERSION.RELEASE + " (API "
                    + Build.VERSION.SDK_INT + ")");
            writer.newLine();
            writer.write("ABI: " + join(Build.SUPPORTED_ABIS));
            writer.newLine();
            writer.write("Язык: " + Locale.getDefault().toLanguageTag()
                    + " • Часовой пояс: " + TimeZone.getDefault().getID());
            writer.newLine();
            writer.write("Содержимое не включает пароль Mail.ru, токены авторизации, SSID или IP-адреса.");
            writer.newLine();
            writer.newLine();
        }
    }

    private static void rotateIfNeeded(File file, long nextBytes) {
        if (!file.exists() || file.length() + nextBytes <= MAX_LOG_BYTES) return;
        File previous = new File(file.getParentFile(), "mailcloud-errors.log.1");
        if (previous.exists()) previous.delete();
        if (!file.renameTo(previous)) {
            try (FileOutputStream stream = new FileOutputStream(file, false)) {
                stream.write(("MailCloud error log rotated at " + timestamp() + "\n")
                        .getBytes(StandardCharsets.UTF_8));
            } catch (IOException ignored) {
                // Leave the current log intact when rotation fails.
            }
        }
    }

    private static String diagnosticSnapshot() {
        StringBuilder out = new StringBuilder(640);
        Context context = appContext;
        Thread thread = Thread.currentThread();
        Runtime runtime = Runtime.getRuntime();
        long usedHeap = runtime.totalMemory() - runtime.freeMemory();
        out.append("time_ms=").append(System.currentTimeMillis()).append('\n');
        out.append("uptime_ms=").append(SystemClock.elapsedRealtime()).append('\n');
        out.append("pid=").append(android.os.Process.myPid())
                .append("; thread=").append(thread.getName())
                .append("; thread_id=").append(thread.getId())
                .append("; thread_state=").append(thread.getState()).append('\n');
        out.append("heap_used_bytes=").append(usedHeap)
                .append("; heap_allocated_bytes=").append(runtime.totalMemory())
                .append("; heap_max_bytes=").append(runtime.maxMemory()).append('\n');

        if (context != null) {
            File files = context.getFilesDir();
            out.append("storage_total_bytes=").append(files.getTotalSpace())
                    .append("; storage_free_bytes=").append(files.getUsableSpace()).append('\n');
            out.append("package=").append(context.getPackageName()).append('\n');
            appendNetworkState(out, context);
        }
        return out.toString();
    }

    private static void appendNetworkState(StringBuilder out, Context context) {
        try {
            ConnectivityManager manager = (ConnectivityManager)
                    context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (manager == null) {
                out.append("network=unavailable (ConnectivityManager null)\n");
                return;
            }
            Network network = manager.getActiveNetwork();
            NetworkCapabilities capabilities = network == null
                    ? null : manager.getNetworkCapabilities(network);
            if (capabilities == null) {
                out.append("network=disconnected_or_unknown\n");
                return;
            }
            out.append("network_transports=");
            boolean first = true;
            first = appendTransport(out, capabilities, NetworkCapabilities.TRANSPORT_WIFI,
                    "wifi", first);
            first = appendTransport(out, capabilities, NetworkCapabilities.TRANSPORT_CELLULAR,
                    "cellular", first);
            first = appendTransport(out, capabilities, NetworkCapabilities.TRANSPORT_ETHERNET,
                    "ethernet", first);
            first = appendTransport(out, capabilities, NetworkCapabilities.TRANSPORT_VPN,
                    "vpn", first);
            if (first) out.append("other");
            out.append("; validated=")
                    .append(capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
                    .append("; internet=")
                    .append(capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))
                    .append("; metered=")
                    .append(!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
                    .append('\n');
        } catch (Exception exception) {
            out.append("network_diagnostics_error=")
                    .append(exception.getClass().getSimpleName()).append('\n');
        }
    }

    private static boolean appendTransport(StringBuilder out, NetworkCapabilities capabilities,
                                           int transport, String label, boolean first) {
        if (!capabilities.hasTransport(transport)) return first;
        if (!first) out.append(',');
        out.append(label);
        return false;
    }

    private static String join(String[] values) {
        if (values == null || values.length == 0) return "unknown";
        StringBuilder result = new StringBuilder();
        for (String value : values) {
            if (result.length() > 0) result.append(',');
            result.append(value);
        }
        return result.toString();
    }

    private static String timestamp() {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.ROOT)
                .format(new Date());
    }

    private static String clean(String value, int maxLength) {
        if (value == null || value.trim().isEmpty()) return "unknown";
        String cleaned = value.replace('\n', ' ').replace('\r', ' ').trim();
        return cleaned.length() > maxLength ? cleaned.substring(0, maxLength) : cleaned;
    }

    static File getLogFile(Context context) {
        if (appContext == null && context != null) initialize(context);
        return ensureLogFile();
    }

    static int getEntryCount(Context context) {
        File file = getLogFile(context);
        if (file == null || !file.isFile()) return 0;
        int count = countErrors(file);
        File previous = new File(file.getParentFile(), "mailcloud-errors.log.1");
        if (previous.isFile()) count += countErrors(previous);
        return count;
    }

    private static int countErrors(File file) {
        int count = 0;
        try (BufferedReader reader = new BufferedReader(new java.io.InputStreamReader(
                new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.contains(" ERROR [")) count++;
            }
        } catch (IOException ignored) {
            // Keep the count gathered so far.
        }
        return count;
    }

    /**
     * Copies both log generations and clears them only after the destination stream
     * was flushed and closed successfully. All writers are serialized with the export.
     */
    static void copyToAndClear(Context context, OutputStream destination) throws IOException {
        if (destination == null) throw new IOException("Не удалось открыть файл назначения.");
        synchronized (LOCK) {
            File file = getLogFile(context);
            if (file == null || !file.isFile()) {
                throw new IOException("Файл журнала ошибок не найден.");
            }
            File previous = new File(file.getParentFile(), "mailcloud-errors.log.1");
            try (OutputStream output = destination) {
                if (previous.isFile()) copyFile(previous, output);
                copyFile(file, output);
                output.flush();
            }

            File fresh = new File(file.getParentFile(), "mailcloud-errors.log.new");
            try {
                writeHeader(fresh);
                if (previous.exists() && !previous.delete()) {
                    throw new IOException("Не удалось очистить старую часть журнала ошибок.");
                }
                try {
                    Files.move(fresh.toPath(), file.toPath(),
                            StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException unsupported) {
                    Files.move(fresh.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                if (fresh.exists()) fresh.delete();
            }
        }
    }

    private static void copyFile(File source, OutputStream output) throws IOException {
        try (FileInputStream input = new FileInputStream(source)) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
        }
    }
}
