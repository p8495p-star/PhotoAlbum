package ru.mailcloud.web;

import android.content.Context;

import androidx.work.BackoffPolicy;
import androidx.work.Constraints;
import androidx.work.Data;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Persistent background screenshot classifier and cleanup.
 *
 * Work is deliberately bounded: each invocation handles a few resumable batches,
 * then appends another WorkManager request if more eligible work remains.
 */
public final class ScreenshotAutoCleanupWorker extends Worker {
    static final String UNIQUE_WORK_NAME = "mailcloud-screenshot-auto-cleanup";
    private static final String INPUT_EMAIL = "account_email";
    private static final String INPUT_ENCRYPTED_PASSWORD = "encrypted_password";

    private static final int METADATA_BATCH_SIZE = 50;
    private static final int MAX_BATCHES_PER_RUN = 8;
    private static final int MAX_DELETE_PER_BATCH = 5;
    private static final int PARALLEL_METADATA_CHECKS = 3;
    private static final int METADATA_PREFIX_BYTES = 256 * 1024;
    private static final int MAX_FULL_HEIF_METADATA_BYTES = 12 * 1024 * 1024;

    private volatile WebDavClient.CancellationToken activeCancellation;

    private static final class MetadataCheck {
        final WebDavClient.MediaFile item;
        final Boolean screenshot;
        final boolean missing;
        final IOException error;

        MetadataCheck(WebDavClient.MediaFile item, Boolean screenshot,
                      boolean missing, IOException error) {
            this.item = item;
            this.screenshot = screenshot;
            this.missing = missing;
            this.error = error;
        }
    }

    private static final class DeleteSummary {
        int deleted;
        int deferred;
        int refreshed;
    }

    private static final class AuthenticationException extends IOException {
        AuthenticationException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    public ScreenshotAutoCleanupWorker(Context context, WorkerParameters parameters) {
        super(context, parameters);
    }

    /** Schedules a persistent one-time pass. The password value remains encrypted. */
    static void enqueue(Context context, String email, String encryptedPassword) {
        if (context == null || email == null || email.trim().isEmpty()
                || encryptedPassword == null || encryptedPassword.trim().isEmpty()) return;
        Data input = new Data.Builder()
                .putString(INPUT_EMAIL, email.trim())
                .putString(INPUT_ENCRYPTED_PASSWORD, encryptedPassword)
                .build();
        WorkManager.getInstance(context.getApplicationContext()).enqueueUniqueWork(
                UNIQUE_WORK_NAME, ExistingWorkPolicy.KEEP, buildRequest(input));
    }

    private static OneTimeWorkRequest buildRequest(Data input) {
        Constraints constraints = new Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build();
        return new OneTimeWorkRequest.Builder(ScreenshotAutoCleanupWorker.class)
                .setInputData(input)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30L, TimeUnit.SECONDS)
                .build();
    }

    @Override
    public Result doWork() {
        Context context = getApplicationContext();
        AppErrorLog.initialize(context);

        String email = getInputData().getString(INPUT_EMAIL);
        String encryptedPassword = getInputData().getString(INPUT_ENCRYPTED_PASSWORD);
        String password = MainActivity.decryptCredential(encryptedPassword);
        if (email == null || email.trim().isEmpty() || password.isEmpty()) {
            AppErrorLog.recordMessage("SCREENSHOT_AUTO_CLEANUP_AUTH",
                    "Фоновая очистка скриншотов",
                    "Не удалось прочитать сохранённые зашифрованные учётные данные.");
            return Result.failure();
        }

        boolean cleanupLockAcquired;
        try {
            cleanupLockAcquired = MediaCleanupLock.tryAcquire(30L, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            AppErrorLog.note("CLEANUP_LOCK_INTERRUPTED",
                    "Ожидание очереди фоновой очистки прервано; задача будет повторена.");
            return Result.retry();
        }
        if (!cleanupLockAcquired) {
            AppErrorLog.note("CLEANUP_LOCK_DEFERRED",
                    "Другой очиститель ещё работает; задача перенесена без параллельной обработки.");
            return Result.retry();
        }

        MediaIndexDatabase database = new MediaIndexDatabase(context);
        WebDavClient client = new WebDavClient(email, password);
        ExecutorService metadataExecutor = Executors.newFixedThreadPool(
                PARALLEL_METADATA_CHECKS, runnable -> {
                    Thread thread = new Thread(() -> {
                        android.os.Process.setThreadPriority(
                                android.os.Process.THREAD_PRIORITY_BACKGROUND);
                        runnable.run();
                    }, "mailcloud-auto-screenshot-exif");
                    thread.setDaemon(true);
                    return thread;
                });
        WebDavClient.CancellationToken cancellation = new WebDavClient.CancellationToken();
        activeCancellation = cancellation;

        int checked = 0;
        AtomicInteger unreadable = new AtomicInteger();
        int discovered = 0;
        int deleted = 0;
        int deferred = 0;
        int refreshed = 0;
        boolean catalogChanged = false;
        ArrayList<SharedCatalogEvent.ScreenshotResult> sharedResults = new ArrayList<>();

        try {
            client.testConnection();
            int initialRemainingToClassify = database.countUnclassifiedScreenshotCandidates();
            int initialRemainingToDelete = database.countAutoDeleteScreenshotFiles();
            setProgressAsync(new Data.Builder()
                    .putString("stage", "classifying")
                    .putInt("checked", 0)
                    .putInt("deleted", 0)
                    .putInt("remaining_to_classify", initialRemainingToClassify)
                    .putInt("remaining_to_delete", initialRemainingToDelete)
                    .build());
            HashMap<String, Boolean> cachedStates = database.loadScreenshotMetadataStates();
            for (WebDavClient.MediaFile item : database.loadAllFiles()) {
                if (isStopped()) throw new InterruptedIOException("Фоновая задача остановлена.");
                if (item.video || !MediaSearchFilters.isScreenshot(item.name, item.url)) continue;
                if (Boolean.TRUE.equals(cachedStates.get(item.url))) continue;

                database.updateScreenshotMetadata(item, true);
                sharedResults.add(new SharedCatalogEvent.ScreenshotResult(
                        item.url, item.size, item.modifiedAt, true));
                discovered++;
                catalogChanged = true;
                if (sharedResults.size() >= 50) {
                    flushScreenshotEvents(database, sharedResults);
                    sharedResults.clear();
                }
            }

            if (discovered > 0) catalogChanged = true;

            for (int batchNumber = 0; batchNumber < MAX_BATCHES_PER_RUN; batchNumber++) {
                if (isStopped()) throw new InterruptedIOException("Фоновая задача остановлена.");

                int batchChecked = classifyNextBatch(
                        client, database, metadataExecutor, cancellation, sharedResults, unreadable);
                checked += batchChecked;
                if (batchChecked > 0) catalogChanged = true;

                DeleteSummary deleteSummary = deleteConfirmedBatch(client, database);
                deleted += deleteSummary.deleted;
                deferred += deleteSummary.deferred;
                refreshed += deleteSummary.refreshed;
                if (deleteSummary.deleted > 0) catalogChanged = true;

                setProgressAsync(new Data.Builder()
                        .putString("stage", "classifying_and_deleting")
                        .putInt("checked", checked)
                        .putInt("deleted", deleted)
                        .putInt("unreadable_not_deleted", unreadable.get())
                        .putInt("deferred_for_safety", deferred)
                        .putInt("remaining_to_classify",
                                database.countUnclassifiedScreenshotCandidates())
                        .putInt("remaining_to_delete",
                                database.countAutoDeleteScreenshotFiles())
                        .build());

                int remainingToClassify = database.countUnclassifiedScreenshotCandidates();
                int remainingToDelete = database.countAutoDeleteScreenshotFiles();
                if (remainingToClassify == 0 && remainingToDelete == 0) break;

                if (batchChecked == 0 && deleteSummary.deleted == 0
                        && deleteSummary.deferred == 0 && deleteSummary.refreshed == 0) {
                    break;
                }
            }

            flushScreenshotEvents(database, sharedResults);

            if (catalogChanged || database.getSharedCatalogPendingEventCount() > 0L) {
                try {
                    SharedCatalogSync.Result sync = SharedCatalogSync.sync(client, database);
                    AppErrorLog.note("SCREENSHOT_AUTO_CATALOG_SYNC",
                            "published=" + sync.published + "; pulled=" + sync.pulled
                                    + "; applied=" + sync.applied);
                } catch (Exception syncError) {
                    AppErrorLog.record("SCREENSHOT_AUTO_CATALOG_SYNC",
                            "Не удалось опубликовать изменения общего каталога", syncError);
                }
            }

            int remainingToClassify = database.countUnclassifiedScreenshotCandidates();
            int remainingToDelete = database.countAutoDeleteScreenshotFiles();
            AppErrorLog.note("SCREENSHOT_AUTO_CLEANUP_BATCH",
                    "checked=" + checked + "; unreadable_not_deleted=" + unreadable.get()
                            + "; discovered_by_name=" + discovered
                            + "; deleted_to_trash=" + deleted
                            + "; deferred_for_safety=" + deferred
                            + "; refreshed_remote_versions=" + refreshed
                            + "; remaining_to_classify=" + remainingToClassify
                            + "; remaining_to_delete=" + remainingToDelete);

            boolean hasMoreWork = remainingToClassify > 0 || remainingToDelete > 0;
            setProgressAsync(new Data.Builder()
                    .putString("stage", hasMoreWork ? "batch_finished" : "completed")
                    .putInt("checked", checked)
                    .putInt("deleted", deleted)
                    .putInt("unreadable_not_deleted", unreadable.get())
                    .putInt("deferred_for_safety", deferred)
                    .putInt("remaining_to_classify", remainingToClassify)
                    .putInt("remaining_to_delete", remainingToDelete)
                    .build());

            if (hasMoreWork) {
                WorkManager.getInstance(context).enqueueUniqueWork(
                        UNIQUE_WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE,
                        buildRequest(getInputData()));
                AppErrorLog.note("SCREENSHOT_AUTO_CLEANUP_CONTINUED",
                        "Следующая фоновая партия поставлена в очередь.");
            } else {
                AppErrorLog.note("SCREENSHOT_AUTO_CLEANUP_COMPLETE",
                        "Все доступные изображения классифицированы; подтверждённые скриншоты перемещены в корзину. "
                                + "Неизменяемые или неподтверждённые версии не удалялись.");
            }
            Data output = new Data.Builder()
                    .putInt("checked", checked)
                    .putInt("deleted", deleted)
                    .putInt("unreadable_not_deleted", unreadable.get())
                    .putInt("deferred_for_safety", deferred)
                    .putInt("remaining_to_classify", remainingToClassify)
                    .putInt("remaining_to_delete", remainingToDelete)
                    .build();
            return Result.success(output);
        } catch (AuthenticationException authenticationError) {
            AppErrorLog.record("SCREENSHOT_AUTO_CLEANUP_AUTH",
                    "Доступ к облаку Mail.ru", authenticationError);
            return Result.failure();
        } catch (IOException ioError) {
            if (ScreenshotNetworkFailureClassifier.isExpectedCancellation(
                    ioError, Thread.currentThread().isInterrupted())) {
                AppErrorLog.note("SCREENSHOT_AUTO_CLEANUP_INTERRUPTED",
                        "Фоновая проверка отменена системой; курсор сохранён для продолжения.");
                return Result.retry();
            }
            AppErrorLog.record("SCREENSHOT_AUTO_CLEANUP_IO",
                    "Фоновая проверка WebDAV", ioError);
            return isAuthenticationFailure(ioError) ? Result.failure() : Result.retry();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            AppErrorLog.note("SCREENSHOT_AUTO_CLEANUP_INTERRUPTED",
                    "Курсор сохранён; WorkManager продолжит задачу позднее.");
            return Result.retry();
        } catch (Exception error) {
            AppErrorLog.record("SCREENSHOT_AUTO_CLEANUP",
                    "Фоновая очистка скриншотов", error);
            return CleanupRetryPolicy.isTransientDatabaseFailure(error)
                    ? Result.retry() : Result.failure();
        } finally {
            try {
                flushScreenshotEvents(database, sharedResults);
            } catch (Exception queueError) {
                AppErrorLog.record("SCREENSHOT_AUTO_CLEANUP_OUTBOX",
                        "Не удалось сохранить события скриншотов в локальную очередь", queueError);
            }
            cancellation.cancel();
            activeCancellation = null;
            metadataExecutor.shutdownNow();
            try {
                database.close();
            } finally {
                MediaCleanupLock.release();
            }
        }
    }

    private int classifyNextBatch(
            WebDavClient client,
            MediaIndexDatabase database,
            ExecutorService executor,
            WebDavClient.CancellationToken cancellation,
            ArrayList<SharedCatalogEvent.ScreenshotResult> sharedResults,
            AtomicInteger unreadableCount)
            throws IOException, InterruptedException {
        String cursor = database.getScreenshotScanCursor();
        ArrayList<WebDavClient.MediaFile> batch =
                database.loadUnclassifiedScreenshotBatch(METADATA_BATCH_SIZE, cursor);
        if (batch.isEmpty() && cursor != null && !cursor.isEmpty()) {
            database.setScreenshotScanCursor("");
            batch = database.loadUnclassifiedScreenshotBatch(METADATA_BATCH_SIZE, "");
        }
        if (batch.isEmpty()) {
            database.setScreenshotScanCursor("");
            return 0;
        }

        CompletionService<MetadataCheck> completion =
                new ExecutorCompletionService<>(executor);
        HashMap<Future<MetadataCheck>, Integer> positions = new HashMap<>();
        for (int i = 0; i < batch.size(); i++) {
            WebDavClient.MediaFile item = batch.get(i);
            final int position = i;
            Future<MetadataCheck> future = completion.submit(
                    () -> inspect(item, client, cancellation));
            positions.put(future, position);
        }

        boolean[] completed = new boolean[batch.size()];
        int frontier = 0;
        int checked = 0;
        for (int received = 0; received < batch.size(); received++) {
            if (isStopped()) {
                cancellation.cancel();
                throw new InterruptedIOException("Фоновая задача остановлена.");
            }
            Future<MetadataCheck> future = completion.take();
            Integer position = positions.remove(future);
            if (position == null) continue;

            final MetadataCheck check;
            try {
                check = future.get();
            } catch (ExecutionException failure) {
                cancellation.cancel();
                Throwable cause = failure.getCause();
                throw new IOException(cause == null ? "Ошибка чтения метаданных." : cause.getMessage(),
                        cause);
            } catch (CancellationException cancelled) {
                throw new InterruptedIOException("Проверка изображения отменена.");
            }

            if (check.error != null) {
                cancellation.cancel();
                for (Future<MetadataCheck> pending : positions.keySet()) pending.cancel(true);
                if (isAuthenticationFailure(check.error)) {
                    throw new AuthenticationException("Mail.ru отклонил авторизацию.", check.error);
                }
                throw check.error;
            }

            if (check.missing) {
                database.removeUrls(Collections.singletonList(check.item.url));
            } else {
                boolean screenshot = Boolean.TRUE.equals(check.screenshot);
                if (check.screenshot == null) {
                    unreadableMetadata(database, check.item);
                    unreadableCount.incrementAndGet();
                }
                database.updateScreenshotMetadata(check.item, screenshot);
                sharedResults.add(new SharedCatalogEvent.ScreenshotResult(
                        check.item.url, check.item.size, check.item.modifiedAt, screenshot));
                if (sharedResults.size() >= 50) {
                    flushScreenshotEvents(database, sharedResults);
                    sharedResults.clear();
                }
            }

            completed[position] = true;
            checked++;
            while (frontier < completed.length && completed[frontier]) {
                database.setScreenshotScanCursor(
                        ScreenshotScanBatchPlanner.cursorKey(batch.get(frontier)));
                frontier++;
            }
        }

        if (frontier == batch.size() && batch.size() < METADATA_BATCH_SIZE) {
            database.setScreenshotScanCursor("");
        }
        return checked;
    }

    private MetadataCheck inspect(WebDavClient.MediaFile item,
                                  WebDavClient client,
                                  WebDavClient.CancellationToken cancellation) {
        try {
            if (cancellation.isCancelled() || isStopped()) {
                return new MetadataCheck(item, null, false,
                        new InterruptedIOException("Проверка изображения отменена."));
            }
            if (MediaSearchFilters.isScreenshot(item.name, item.url)) {
                return new MetadataCheck(item, true, false, null);
            }

            byte[] prefix = client.downloadMetadataPrefix(
                    item.url, METADATA_PREFIX_BYTES, cancellation);
            MediaDateResolver.ScreenshotInspection inspection =
                    MediaDateResolver.inspectScreenshotImage(prefix);

            if (!inspection.isReadable() && MediaSearchFilters.isHeifName(item.name)
                    && item.size > 0L && item.size <= MAX_FULL_HEIF_METADATA_BYTES) {
                byte[] full = client.download(item.url, MAX_FULL_HEIF_METADATA_BYTES, cancellation);
                inspection = MediaDateResolver.inspectScreenshotImage(full);
            }
            return new MetadataCheck(item, inspection.screenshot, false, null);
        } catch (WebDavClient.RemoteResourceNotFoundException missing) {
            return new MetadataCheck(item, null, true, null);
        } catch (IOException error) {
            return new MetadataCheck(item, null, false, error);
        } catch (RuntimeException error) {
            return new MetadataCheck(item, null, false,
                    new IOException("Не удалось проверить EXIF: " + error.getMessage(), error));
        }
    }

    private DeleteSummary deleteConfirmedBatch(
            WebDavClient client, MediaIndexDatabase database) throws IOException {
        DeleteSummary summary = new DeleteSummary();
        List<WebDavClient.MediaFile> candidates =
                database.loadAutoDeleteScreenshotFiles(MAX_DELETE_PER_BATCH);
        for (WebDavClient.MediaFile item : candidates) {
            if (isStopped()) throw new InterruptedIOException("Удаление остановлено.");
            try {
                WebDavClient.RemoteMetadata remote = client.getRemoteMetadata(item.url);
                if (!ScreenshotDeletionSafety.mayDelete(item, remote)) {
                    if (remote.size != item.size || remote.modifiedAt != item.modifiedAt) {
                        refreshRemoteVersion(database, item, remote);
                        summary.refreshed++;
                    } else {
                        database.markScreenshotAutoDeleteDeferred(item);
                        summary.deferred++;
                    }
                    continue;
                }

                try {
                    client.deleteIfUnchanged(item.url, remote);
                    database.removeUrls(Collections.singletonList(item.url));
                    summary.deleted++;
                } catch (WebDavClient.RemoteResourceChangedException changed) {
                    WebDavClient.RemoteMetadata latest = client.getRemoteMetadata(item.url);
                    refreshRemoteVersion(database, item, latest);
                    summary.refreshed++;
                }
            } catch (WebDavClient.RemoteResourceNotFoundException missing) {
                database.removeUrls(Collections.singletonList(item.url));
                summary.deleted++;
            }
        }
        return summary;
    }

    private static void refreshRemoteVersion(
            MediaIndexDatabase database,
            WebDavClient.MediaFile item,
            WebDavClient.RemoteMetadata remote) {
        long createdAt = remote.createdAt > 0L ? remote.createdAt : item.createdAt;
        WebDavClient.MediaFile refreshed = new WebDavClient.MediaFile(
                item.url, item.name, item.video, remote.size, remote.modifiedAt,
                item.dateTaken, createdAt, item.dateSource);
        database.refreshMediaVersionAndInvalidateScreenshotMetadata(refreshed);
    }

    private static void unreadableMetadata(
            MediaIndexDatabase database, WebDavClient.MediaFile item) {
        AppErrorLog.note("SCREENSHOT_METADATA_UNREADABLE_NOT_DELETED",
                "Файл оставлен без удаления: " + item.name
                        + "; size=" + item.size + "; modified_at=" + item.modifiedAt);
    }

    private static void flushScreenshotEvents(
            MediaIndexDatabase database,
            ArrayList<SharedCatalogEvent.ScreenshotResult> sharedResults) {
        if (sharedResults == null || sharedResults.isEmpty()) return;
        database.enqueueSharedCatalogEvent(SharedCatalogEvent.screenshotBatch(
                database.getSharedCatalogDeviceId(), sharedResults));
        sharedResults.clear();
    }

    private static boolean isAuthenticationFailure(Throwable error) {
        for (Throwable current = error; current != null; current = current.getCause()) {
            String message = current.getMessage();
            if (message != null
                    && (message.contains("401") || message.contains("403"))) return true;
        }
        return false;
    }

    @Override
    public void onStopped() {
        super.onStopped();
        WebDavClient.CancellationToken cancellation = activeCancellation;
        if (cancellation != null) cancellation.cancel();
    }
}
