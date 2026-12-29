package ru.mailcloud.web;

import android.content.Context;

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
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/** Bounded, downloadable diagnostics for handled and unhandled application errors. */
final class AppErrorLog {
    private static final Object LOCK = new Object();
    private static final long MAX_LOG_BYTES = 2L * 1024L * 1024L;
    private static final AtomicBoolean HANDLER_INSTALLED = new AtomicBoolean(false);
    private static volatile Context appContext;
    private static volatile Thread.UncaughtExceptionHandler previousHandler;

    private AppErrorLog() {
    }

    static void initialize(Context context) {
        if (context == null) return;
        appContext = context.getApplicationContext();
        ensureLogFile();
        if (HANDLER_INSTALLED.compareAndSet(false, true)) {
            previousHandler = Thread.getDefaultUncaughtExceptionHandler();
            Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
                record("UNCAUGHT", thread == null ? "unknown-thread" : thread.getName(), error);
                Thread.UncaughtExceptionHandler previous = previousHandler;
                if (previous != null) {
                    previous.uncaughtException(thread, error);
                } else {
                    android.os.Process.killProcess(android.os.Process.myPid());
                    System.exit(10);
                }
            });
        }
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
        append(category, source, detail);
    }

    static void recordMessage(String category, String source, String message) {
        append(category, source, message == null ? "Подробности отсутствуют." : message);
    }

    private static void append(String category, String source, String detail) {
        synchronized (LOCK) {
            File file = ensureLogFile();
            if (file == null) return;
            try {
                rotateIfNeeded(file, detail == null ? 0 : detail.length() * 2L);
                try (BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(
                        new FileOutputStream(file, true), StandardCharsets.UTF_8))) {
                    writer.write(timestamp());
                    writer.write(" ERROR [");
                    writer.write(clean(category, 80));
                    writer.write("] ");
                    writer.write(clean(source, 220));
                    writer.newLine();
                    if (detail != null && !detail.isEmpty()) {
                        writer.write(detail.length() > 60000 ? detail.substring(0, 60000) : detail);
                    }
                    writer.newLine();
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
            try (BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(
                    new FileOutputStream(file), StandardCharsets.UTF_8))) {
                writer.write("MailCloud — журнал ошибок приложения");
                writer.newLine();
                writer.write("Версия: " + BuildConfig.VERSION_NAME + " • "
                        + (BuildConfig.IS_MOBILE ? "Mobile" : "TV"));
                writer.newLine();
                writer.write("Устройство: " + android.os.Build.MANUFACTURER + " "
                        + android.os.Build.MODEL + " • Android API " + android.os.Build.VERSION.SDK_INT);
                writer.newLine();
                writer.write("Файл содержит диагностические сведения. Не содержит пароль Mail.ru.");
                writer.newLine();
                writer.newLine();
            } catch (IOException ignored) {
                return null;
            }
        }
        return file;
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
                // Leave the current file intact when rotation fails.
            }
        }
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
        int count = 0;
        try (BufferedReader reader = new BufferedReader(new java.io.InputStreamReader(
                new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.contains(" ERROR [")) count++;
            }
        } catch (IOException ignored) {
            return count;
        }
        File previous = new File(file.getParentFile(), "mailcloud-errors.log.1");
        if (previous.isFile()) {
            try (BufferedReader reader = new BufferedReader(new java.io.InputStreamReader(
                    new FileInputStream(previous), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.contains(" ERROR [")) count++;
                }
            } catch (IOException ignored) {
                // The current log's count is still useful.
            }
        }
        return count;
    }

    static void copyTo(Context context, OutputStream destination) throws IOException {
        if (destination == null) throw new IOException("Не удалось открыть файл назначения.");
        File file = getLogFile(context);
        if (file == null || !file.isFile()) throw new IOException("Файл журнала ошибок не найден.");
        try (OutputStream output = destination) {
            File previous = new File(file.getParentFile(), "mailcloud-errors.log.1");
            if (previous.isFile()) copyFile(previous, output);
            copyFile(file, output);
            output.flush();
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
