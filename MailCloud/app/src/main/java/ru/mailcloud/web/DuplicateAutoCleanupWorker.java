package ru.mailcloud.web;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.pm.ServiceInfo;
import android.os.Build;

import androidx.work.BackoffPolicy;
import androidx.work.Constraints;
import androidx.work.Data;
import androidx.core.app.NotificationCompat;
import androidx.work.ExistingWorkPolicy;
import androidx.work.ForegroundInfo;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkInfo;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Persistent duplicate detection and cleanup with a configurable network policy.
 *
 * Hashes are calculated in bounded batches and cached together with the strong
 * ETag observed before and after the download. Only extra copies whose current
 * ETag still matches that hash record can be moved to the Mail.ru trash.
 */
public final class DuplicateAutoCleanupWorker extends Worker {
    static final String UNIQUE_WORK_NAME = "mailcloud-duplicate-auto-cleanup-v2";
    private static final String LEGACY_UNIQUE_WORK_NAME = "mailcloud-duplicate-auto-cleanup";
    private static final String INPUT_EMAIL = "account_email";
    private static final String INPUT_ENCRYPTED_PASSWORD = "encrypted_password";

    private static final int HASH_BATCH_SIZE = 12;
    private static final int PARALLEL_HASH_CHECKS = 2;
    private static final int MAX_DELETES_PER_RUN = 5;
    private static final String NOTIFICATION_CHANNEL_ID = "mailcloud_duplicate_cleanup";
    private static final int NOTIFICATION_ID = 54120;

    private volatile WebDavClient.CancellationToken activeCancellation;

    private static final class HashPlan {
        final ArrayList<ArrayList<WebDavClient.MediaFile>> groups;
        final ArrayList<Boolean> groupHasStrongCachedHash;
        final ArrayList<WebDavClient.MediaFile> nextBatch;
        final int pendingCandidates;

        HashPlan(ArrayList<ArrayList<WebDavClient.MediaFile>> groups,
                 ArrayList<Boolean> groupHasStrongCachedHash,
                 ArrayList<WebDavClient.MediaFile> nextBatch,
                 int pendingCandidates) {
            this.groups = groups;
            this.groupHasStrongCachedHash = groupHasStrongCachedHash;
            this.nextBatch = nextBatch;
            this.pendingCandidates = pendingCandidates;
        }
    }

    private static final class HashCheck {
        final WebDavClient.MediaFile item;
        final String hash;
        final String etagForCache;
        final WebDavClient.RemoteMetadata changedRemote;
        final boolean missing;
        final boolean unverifiable;
        final IOException error;

        private HashCheck(WebDavClient.MediaFile item, String hash, String etagForCache,
                          WebDavClient.RemoteMetadata changedRemote,
                          boolean missing, boolean unverifiable, IOException error) {
            this.item = item;
            this.hash = hash;
            this.etagForCache = etagForCache;
            this.changedRemote = changedRemote;
            this.missing = missing;
            this.unverifiable = unverifiable;
            this.error = error;
        }

        static HashCheck hashed(WebDavClient.MediaFile item, String hash, String etag) {
            return new HashCheck(item, hash, etag, null, false, false, null);
        }

        static HashCheck changed(WebDavClient.MediaFile item,
                                 WebDavClient.RemoteMetadata remote) {
            return new HashCheck(item, null, null, remote, false, false, null);
        }

        static HashCheck missing(WebDavClient.MediaFile item) {
            return new HashCheck(item, null, null, null, true, false, null);
        }

        static HashCheck unverifiable(WebDavClient.MediaFile item) {
            return new HashCheck(item, null, DuplicateDeletionSafety.UNSAFE_ETAG_MARKER,
                    null, false, true, null);
        }

        static HashCheck failed(WebDavClient.MediaFile item, IOException error) {
            return new HashCheck(item, null, null, null, false, false, error);
        }
    }

    private static final class HashSummary {
        int hashed;
        int refreshed;
        int missing;
        int unverifiable;

        boolean hasChanges() {
            return hashed > 0 || refreshed > 0 || missing > 0 || unverifiable > 0;
        }
    }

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

    private static final class DeleteSummary {
        int deleted;
        int refreshed;
        int missing;
    }

    public DuplicateAutoCleanupWorker(Context context, WorkerParameters parameters) {
        super(context, parameters);
    }

    /** Credentials stay encrypted; the selected network policy is persisted with the work request. */
    static void enqueue(Context context, String email, String encryptedPassword) {
        if (context == null || email == null || email.trim().isEmpty()
                || encryptedPassword == null || encryptedPassword.trim().isEmpty()) return;
        Data input = new Data.Builder()
                .putString(INPUT_EMAIL, email.trim())
                .putString(INPUT_ENCRYPTED_PASSWORD, encryptedPassword)
                .build();
        NetworkType requiredNetwork = DuplicateNetworkPolicy.requiredNetworkType(
                DuplicateNetworkPolicy.isMobileNetworkAllowed(context));
        WorkManager manager = WorkManager.getInstance(context.getApplicationContext());
        // Version 1 used a chain of short workers. Cancel any leftover chain so it
        // cannot keep trying to start a new foreground service in the background.
        manager.cancelUniqueWork(LEGACY_UNIQUE_WORK_NAME);
        manager.enqueueUniqueWork(
                UNIQUE_WORK_NAME, ExistingWorkPolicy.KEEP, buildRequest(input, requiredNetwork));
        AppErrorLog.note("DUPLICATE_AUTO_CLEANUP_ENQUEUED",
                "unique_work=" + UNIQUE_WORK_NAME + "; required_network=" + requiredNetwork.name());
    }

    /**
     * Replaces unfinished v1/v2 work after the user changes network policy.
     * Hashes already saved in SQLite are retained and re-used after re-enqueue.
     */
    static void applyNetworkPolicy(Context context, String email, String encryptedPassword)
            throws Exception {
        if (context == null || email == null || email.trim().isEmpty()
                || encryptedPassword == null || encryptedPassword.trim().isEmpty()) {
            throw new IllegalArgumentException("Для обновления очереди нужны учётные данные Mail.ru.");
        }

        WorkManager manager = WorkManager.getInstance(context.getApplicationContext());
        List<WorkInfo> current = manager.getWorkInfosForUniqueWork(UNIQUE_WORK_NAME)
                .get(15L, TimeUnit.SECONDS);
        List<WorkInfo> legacy = manager.getWorkInfosForUniqueWork(LEGACY_UNIQUE_WORK_NAME)
                .get(15L, TimeUnit.SECONDS);
        boolean unfinished = hasUnfinishedWork(current) || hasUnfinishedWork(legacy);

        manager.cancelUniqueWork(LEGACY_UNIQUE_WORK_NAME).getResult()
                .get(15L, TimeUnit.SECONDS);
        if (unfinished) {
            manager.cancelUniqueWork(UNIQUE_WORK_NAME).getResult()
                    .get(20L, TimeUnit.SECONDS);
            enqueue(context, email, encryptedPassword);
            NetworkType requiredNetwork = DuplicateNetworkPolicy.requiredNetworkType(
                    DuplicateNetworkPolicy.isMobileNetworkAllowed(context));
            AppErrorLog.note("DUPLICATE_AUTO_CLEANUP_NETWORK_POLICY_APPLIED",
                    "Незавершённая задача пересоздана с сетевым условием "
                            + requiredNetwork.name() + "; SHA-256 кэш сохранён.");
        } else {
            AppErrorLog.note("DUPLICATE_AUTO_CLEANUP_NETWORK_POLICY_SAVED",
                    "Нет ожидающей задачи; новое сетевое условие применится при следующем запуске.");
        }
    }

    private static boolean hasUnfinishedWork(List<WorkInfo> infos) {
        if (infos == null) return false;
        for (WorkInfo info : infos) {
            if (info == null) continue;
            WorkInfo.State state = info.getState();
            if (state == WorkInfo.State.ENQUEUED
                    || state == WorkInfo.State.RUNNING
                    || state == WorkInfo.State.BLOCKED) return true;
        }
        return false;
    }

    private static OneTimeWorkRequest buildRequest(Data input, NetworkType requiredNetwork) {
        Constraints constraints = new Constraints.Builder()
                .setRequiredNetworkType(requiredNetwork)
                .build();
        return new OneTimeWorkRequest.Builder(DuplicateAutoCleanupWorker.class)
                .setInputData(input)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1L, TimeUnit.MINUTES)
                .build();
    }

    @Override
    public Result doWork() {
        Context context = getApplicationContext();
        AppErrorLog.initialize(context);
        AppErrorLog.note("DUPLICATE_AUTO_CLEANUP_WORKER_STARTED",
                "work_id=" + getId() + "; attempt=" + getRunAttemptCount()
                        + "; mode=single_foreground_session");

        String email = getInputData().getString(INPUT_EMAIL);
        String encryptedPassword = getInputData().getString(INPUT_ENCRYPTED_PASSWORD);
        String password = MainActivity.decryptCredential(encryptedPassword);
        if (email == null || email.trim().isEmpty() || password.isEmpty()) {
            AppErrorLog.recordMessage("DUPLICATE_AUTO_CLEANUP_AUTH",
                    "Фоновый поиск дублей",
                    "Не удалось прочитать сохранённые зашифрованные учётные данные.");
            return Result.failure();
        }

        // Promote once for the entire scan. Do not append a second Worker after
        // every 12 files: Android may reject a new foreground-service start when
        // the app is in background (ForegroundServiceStartNotAllowedException).
        try {
            setForegroundAsync(createForegroundInfo(context)).get();
            MainActivity.clearDuplicateCleanupPendingForeground(context);
            AppErrorLog.note("DUPLICATE_AUTO_CLEANUP_FOREGROUND_STARTED",
                    "work_id=" + getId() + "; scope=entire_scan_session");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            AppErrorLog.note("DUPLICATE_AUTO_CLEANUP_FOREGROUND_INTERRUPTED",
                    "Запуск уведомления прерван; задача будет повторена.");
            return Result.retry();
        } catch (ExecutionException foregroundError) {
            Throwable cause = foregroundError.getCause() == null
                    ? foregroundError : foregroundError.getCause();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                    && cause instanceof android.app.ForegroundServiceStartNotAllowedException) {
                MainActivity.markDuplicateCleanupPendingForeground(context);
                Data deferredOutput = new Data.Builder()
                        .putString("stage", "waiting_for_app_foreground")
                        .putString("reason", "Android запретил запуск foreground service из фона.")
                        .build();
                AppErrorLog.note("DUPLICATE_AUTO_CLEANUP_REQUIRES_FOREGROUND_START",
                        "Android отложил поиск дублей: запуск службы запрещён в фоне. "
                                + "Поиск будет автоматически повторно поставлен в очередь "
                                + "после возвращения приложения на передний план.");
                return Result.failure(deferredOutput);
            }
            AppErrorLog.record("DUPLICATE_AUTO_CLEANUP_FOREGROUND",
                    "Не удалось показать уведомление фонового поиска дублей", cause);
            return Result.failure();
        }

        boolean cleanupLockAcquired = false;
        try {
            while (!cleanupLockAcquired && !isStopped()) {
                cleanupLockAcquired = MediaCleanupLock.tryAcquire(5L, TimeUnit.SECONDS);
                if (!cleanupLockAcquired) {
                    setProgressAsync(new Data.Builder()
                            .putString("stage", "waiting_for_cleanup_queue")
                            .putInt("checked_candidates", 0)
                            .putInt("deleted_to_trash", 0)
                            .build());
                    Thread.sleep(1000L);
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            AppErrorLog.note("CLEANUP_LOCK_INTERRUPTED",
                    "Ожидание очереди фоновой очистки было прервано.");
            setProgressAsync(new Data.Builder().putString("stage", "interrupted").build());
            return Result.failure();
        }
        if (!cleanupLockAcquired || isStopped()) {
            AppErrorLog.note("CLEANUP_LOCK_STOPPED",
                    "Поиск дублей остановлен до получения общей блокировки.");
            setProgressAsync(new Data.Builder().putString("stage", "interrupted").build());
            return Result.failure();
        }

        boolean cleanupLockHeld = true;
        MediaIndexDatabase database = new MediaIndexDatabase(context);
        WebDavClient client = new WebDavClient(email, password);
        ExecutorService hashExecutor = Executors.newFixedThreadPool(
                PARALLEL_HASH_CHECKS, runnable -> {
                    Thread thread = new Thread(() -> {
                        android.os.Process.setThreadPriority(
                                android.os.Process.THREAD_PRIORITY_BACKGROUND);
                        runnable.run();
                    }, "mailcloud-auto-duplicate-hash");
                    thread.setDaemon(true);
                    return thread;
                });
        WebDavClient.CancellationToken cancellation = new WebDavClient.CancellationToken();
        activeCancellation = cancellation;

        int totalCheckedCandidates = 0;
        int totalHashed = 0;
        int totalDeleted = 0;
        int totalIndexedFiles = 0;
        int remainingHashCandidates = 0;
        int remainingDuplicates = 0;
        int completedBatches = 0;
        int consecutiveNetworkFailures = 0;

        try {
            while (true) {
                try {
                    if (isStopped() || cancellation.isCancelled()) {
                        throw new InterruptedIOException("Фоновый поиск дублей остановлен.");
                    }
                    client.testConnection();

                    ArrayList<WebDavClient.MediaFile> allFiles = database.loadAllFiles();
                HashMap<String, String> hashes = database.loadCachedFileHashes();
                HashMap<String, String> hashEtags = database.loadCachedFileHashEtags();
                HashPlan currentPlan = buildHashPlan(allFiles, hashes, hashEtags);
                totalIndexedFiles = allFiles.size();
                remainingHashCandidates = currentPlan.pendingCandidates;
                remainingDuplicates = countVerifiedDuplicateCopies(allFiles, hashes, hashEtags);

                if (completedBatches == 0) {
                    setProgressAsync(new Data.Builder()
                            .putString("stage", "preparing")
                            .putInt("checked_candidates", 0)
                            .putInt("remaining_hash_candidates", remainingHashCandidates)
                            .putInt("deleted_to_trash", 0)
                            .putInt("remaining_verified_copies", remainingDuplicates)
                            .putInt("total_indexed_files", totalIndexedFiles)
                            .putInt("completed_batches", 0)
                            .build());
                }

                if (currentPlan.nextBatch.isEmpty() && remainingDuplicates == 0) {
                    break;
                }

                HashSummary hashSummary = hashCandidates(
                        client, database, hashExecutor, cancellation,
                        currentPlan.nextBatch, currentPlan.pendingCandidates,
                        totalCheckedCandidates);

                // Re-read persisted state after hashing; deletion never uses a stale plan.
                allFiles = database.loadAllFiles();
                hashes = database.loadCachedFileHashes();
                hashEtags = database.loadCachedFileHashEtags();
                DeleteSummary deleteSummary = deleteVerifiedDuplicates(
                        client, database, allFiles, hashes, hashEtags, cancellation);

                boolean catalogChanged = hashSummary.hasChanges()
                        || deleteSummary.deleted > 0
                        || deleteSummary.missing > 0;
                long pendingCatalogEvents = database.getSharedCatalogPendingEventCount();
                if (catalogChanged || pendingCatalogEvents > 0L) {
                    try {
                        SharedCatalogSync.Result sync = SharedCatalogSync.sync(client, database);
                        AppErrorLog.note("DUPLICATE_AUTO_CATALOG_SYNC",
                                "published=" + sync.published + "; pulled=" + sync.pulled
                                        + "; applied=" + sync.applied);
                    } catch (Exception syncError) {
                        AppErrorLog.record("DUPLICATE_AUTO_CATALOG_SYNC",
                                "Не удалось опубликовать изменения общего каталога", syncError);
                    }
                }

                // Rebuild the plan from SQLite after every bounded hash/delete batch.
                allFiles = database.loadAllFiles();
                hashes = database.loadCachedFileHashes();
                hashEtags = database.loadCachedFileHashEtags();
                HashPlan remainingPlan = buildHashPlan(allFiles, hashes, hashEtags);
                remainingHashCandidates = remainingPlan.pendingCandidates;
                remainingDuplicates = countVerifiedDuplicateCopies(allFiles, hashes, hashEtags);
                totalIndexedFiles = allFiles.size();

                int checkedThisBatch = hashSummary.hashed + hashSummary.refreshed
                        + hashSummary.missing + hashSummary.unverifiable;
                totalCheckedCandidates += checkedThisBatch;
                totalHashed += hashSummary.hashed;
                totalDeleted += deleteSummary.deleted;
                completedBatches++;

                boolean hasMoreWork = !remainingPlan.nextBatch.isEmpty() || remainingDuplicates > 0;
                String stage = !remainingPlan.nextBatch.isEmpty() ? "hashing"
                        : (remainingDuplicates > 0 ? "deleting" : "completed");
                setProgressAsync(new Data.Builder()
                        .putString("stage", stage)
                        .putInt("checked_candidates", totalCheckedCandidates)
                        .putInt("hashed", totalHashed)
                        .putInt("deleted_to_trash", totalDeleted)
                        .putInt("remaining_hash_candidates", remainingHashCandidates)
                        .putInt("remaining_verified_copies", remainingDuplicates)
                        .putInt("total_indexed_files", totalIndexedFiles)
                        .putInt("completed_batches", completedBatches)
                        .build());

                AppErrorLog.note("DUPLICATE_AUTO_CLEANUP_BATCH",
                        "batch=" + completedBatches
                                + "; hashed=" + hashSummary.hashed
                                + "; checked=" + checkedThisBatch
                                + "; unverifiable_without_strong_etag=" + hashSummary.unverifiable
                                + "; refreshed_remote_versions=" + hashSummary.refreshed
                                + "; missing_during_hash=" + hashSummary.missing
                                + "; deleted_to_trash=" + deleteSummary.deleted
                                + "; refreshed_before_delete=" + deleteSummary.refreshed
                                + "; missing_before_delete=" + deleteSummary.missing
                                + "; checked_total=" + totalCheckedCandidates
                                + "; remaining_hash_candidates=" + remainingHashCandidates
                                + "; remaining_verified_copies=" + remainingDuplicates);

                consecutiveNetworkFailures = 0;
                if (!hasMoreWork) break;

                boolean madeProgress = hashSummary.hasChanges()
                        || deleteSummary.deleted > 0
                        || deleteSummary.refreshed > 0
                        || deleteSummary.missing > 0;
                if (!madeProgress) {
                    AppErrorLog.recordMessage("DUPLICATE_AUTO_CLEANUP_STALLED",
                            "Фоновый поиск дублей",
                            "Остались кандидаты или подтверждённые копии, но последняя партия не изменила состояние. Автоматический цикл остановлен для предотвращения бесконечного повтора.");
                    setProgressAsync(new Data.Builder()
                            .putString("stage", "stalled")
                            .putInt("checked_candidates", totalCheckedCandidates)
                            .putInt("deleted_to_trash", totalDeleted)
                            .putInt("remaining_hash_candidates", remainingHashCandidates)
                            .putInt("remaining_verified_copies", remainingDuplicates)
                            .putInt("total_indexed_files", totalIndexedFiles)
                            .putInt("completed_batches", completedBatches)
                            .build());
                    return Result.failure();
                }

                // Yield the shared cleanup lock between batches so screenshot
                // classification can make progress too. This same Worker keeps
                // its foreground service; no new foreground-service start occurs.
                MediaCleanupLock.release();
                cleanupLockHeld = false;
                setProgressAsync(new Data.Builder()
                        .putString("stage", "waiting_for_cleanup_queue")
                        .putInt("checked_candidates", totalCheckedCandidates)
                        .putInt("deleted_to_trash", totalDeleted)
                        .putInt("remaining_hash_candidates", remainingHashCandidates)
                        .putInt("remaining_verified_copies", remainingDuplicates)
                        .putInt("total_indexed_files", totalIndexedFiles)
                        .putInt("completed_batches", completedBatches)
                        .build());

                boolean reacquired = false;
                while (!reacquired && !isStopped()) {
                    // Give any already-enqueued screenshot worker a chance to acquire
                    // the fair semaphore before this long-running scan takes it again.
                    Thread.sleep(1000L);
                    reacquired = MediaCleanupLock.tryAcquire(5L, TimeUnit.SECONDS);
                }
                if (!reacquired) {
                    throw new InterruptedIOException(
                            "Поиск дублей остановлен во время ожидания очереди очистки.");
                }
                cleanupLockHeld = true;
                } catch (IOException networkError) {
                    if (isStopped()) {
                        throw new InterruptedIOException("Фоновый поиск дублей остановлен.");
                    }
                    if (isAuthenticationFailure(networkError)
                            || !NetworkRetryPolicy.isTransientNetworkFailure(networkError)) {
                        throw networkError;
                    }

                    consecutiveNetworkFailures++;
                    if (consecutiveNetworkFailures > NetworkRetryPolicy.MAX_CONSECUTIVE_FAILURES) {
                        setProgressAsync(new Data.Builder()
                                .putString("stage", "network_unavailable")
                                .putInt("checked_candidates", totalCheckedCandidates)
                                .putInt("deleted_to_trash", totalDeleted)
                                .putInt("remaining_hash_candidates", remainingHashCandidates)
                                .putInt("remaining_verified_copies", remainingDuplicates)
                                .putInt("total_indexed_files", totalIndexedFiles)
                                .putInt("completed_batches", completedBatches)
                                .putInt("network_retry_count", consecutiveNetworkFailures)
                                .build());
                        AppErrorLog.record("DUPLICATE_AUTO_CLEANUP_NETWORK_RETRY_LIMIT",
                                "Связь с Mail.ru не восстановилась",
                                networkError);
                        return Result.failure();
                    }

                    long delayMillis = NetworkRetryPolicy.retryDelayMillis(
                            consecutiveNetworkFailures);
                    cancellation.cancel();
                    cancellation = new WebDavClient.CancellationToken();
                    activeCancellation = cancellation;

                    if (cleanupLockHeld) {
                        MediaCleanupLock.release();
                        cleanupLockHeld = false;
                    }

                    setProgressAsync(new Data.Builder()
                            .putString("stage", "waiting_for_network_retry")
                            .putInt("checked_candidates", totalCheckedCandidates)
                            .putInt("deleted_to_trash", totalDeleted)
                            .putInt("remaining_hash_candidates", remainingHashCandidates)
                            .putInt("remaining_verified_copies", remainingDuplicates)
                            .putInt("total_indexed_files", totalIndexedFiles)
                            .putInt("completed_batches", completedBatches)
                            .putInt("network_retry_count", consecutiveNetworkFailures)
                            .putLong("network_retry_delay_ms", delayMillis)
                            .build());
                    AppErrorLog.record("DUPLICATE_AUTO_CLEANUP_NETWORK_RETRY",
                            "Временная ошибка сети; повтор выполняется в том же foreground-сеансе через "
                                    + delayMillis + " мс. Проверенные SHA-256 сохранены.",
                            networkError);

                    Thread.sleep(delayMillis);
                    boolean reacquired = false;
                    while (!reacquired && !isStopped()) {
                        reacquired = MediaCleanupLock.tryAcquire(5L, TimeUnit.SECONDS);
                        if (!reacquired) {
                            setProgressAsync(new Data.Builder()
                                    .putString("stage", "waiting_for_cleanup_queue")
                                    .putInt("checked_candidates", totalCheckedCandidates)
                                    .putInt("deleted_to_trash", totalDeleted)
                                    .putInt("remaining_hash_candidates", remainingHashCandidates)
                                    .putInt("remaining_verified_copies", remainingDuplicates)
                                    .putInt("total_indexed_files", totalIndexedFiles)
                                    .putInt("completed_batches", completedBatches)
                                    .build());
                            Thread.sleep(1000L);
                        }
                    }
                    if (!reacquired) {
                        throw new InterruptedIOException(
                                "Поиск дублей остановлен во время ожидания восстановления сети.");
                    }
                    cleanupLockHeld = true;
                }
            }

            AppErrorLog.note("DUPLICATE_AUTO_CLEANUP_COMPLETE",
                    "Проверка всех доступных групп завершена. checked=" + totalCheckedCandidates
                            + "; hashed=" + totalHashed
                            + "; deleted_to_trash=" + totalDeleted
                            + "; indexed_files=" + totalIndexedFiles
                            + "; batches=" + completedBatches
                            + "; versions without strong ETag were not deleted.");
            Data output = new Data.Builder()
                    .putInt("checked_candidates", totalCheckedCandidates)
                    .putInt("hashed", totalHashed)
                    .putInt("deleted_to_trash", totalDeleted)
                    .putInt("remaining_hash_candidates", remainingHashCandidates)
                    .putInt("remaining_verified_copies", remainingDuplicates)
                    .putInt("total_indexed_files", totalIndexedFiles)
                    .putInt("completed_batches", completedBatches)
                    .build();
            return Result.success(output);
        } catch (IOException error) {
            AppErrorLog.record("DUPLICATE_AUTO_CLEANUP_IO",
                    "Фоновый поиск и удаление дублей", error);
            setProgressAsync(new Data.Builder()
                    .putString("stage", "network_unavailable")
                    .putInt("checked_candidates", totalCheckedCandidates)
                    .putInt("deleted_to_trash", totalDeleted)
                    .putInt("remaining_hash_candidates", remainingHashCandidates)
                    .putInt("remaining_verified_copies", remainingDuplicates)
                    .build());
            return Result.failure();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            AppErrorLog.note("DUPLICATE_AUTO_CLEANUP_INTERRUPTED",
                    "Проверенные SHA-256 сохранены. Для продолжения запусти поиск снова из открытого приложения.");
            setProgressAsync(new Data.Builder()
                    .putString("stage", "interrupted")
                    .putInt("checked_candidates", totalCheckedCandidates)
                    .putInt("deleted_to_trash", totalDeleted)
                    .putInt("remaining_hash_candidates", remainingHashCandidates)
                    .putInt("remaining_verified_copies", remainingDuplicates)
                    .build());
            return Result.failure();
        } catch (Exception error) {
            AppErrorLog.record("DUPLICATE_AUTO_CLEANUP",
                    "Фоновый поиск и удаление дублей", error);
            return Result.failure();
        } finally {
            try {
                cancellation.cancel();
            } catch (Exception ignored) {
                // Cancellation is best effort during worker shutdown.
            }
            activeCancellation = null;
            hashExecutor.shutdownNow();
            try {
                database.close();
            } finally {
                if (cleanupLockHeld) MediaCleanupLock.release();
            }
        }
    }

    private HashPlan buildHashPlan(
            List<WebDavClient.MediaFile> allFiles,
            Map<String, String> hashes,
            Map<String, String> etags) {
        TreeMap<Long, ArrayList<WebDavClient.MediaFile>> bySize = new TreeMap<>();
        if (allFiles != null) {
            for (WebDavClient.MediaFile item : allFiles) {
                if (item == null || item.url == null || item.size <= 0L) continue;
                bySize.computeIfAbsent(item.size, ignored -> new ArrayList<>()).add(item);
            }
        }

        ArrayList<ArrayList<WebDavClient.MediaFile>> candidatesBySize = new ArrayList<>();
        ArrayList<Boolean> groupHasStrongHash = new ArrayList<>();
        int pendingCount = 0;

        ArrayList<Map.Entry<Long, ArrayList<WebDavClient.MediaFile>>> ordered =
                new ArrayList<>(bySize.entrySet());
        ordered.sort((left, right) -> {
            int countCompare = Integer.compare(right.getValue().size(), left.getValue().size());
            return countCompare != 0 ? countCompare : Long.compare(right.getKey(), left.getKey());
        });

        for (Map.Entry<Long, ArrayList<WebDavClient.MediaFile>> entry : ordered) {
            ArrayList<WebDavClient.MediaFile> sameSize = new ArrayList<>(entry.getValue());
            if (sameSize.size() < 2) continue;
            sortOriginalFirst(sameSize);

            boolean hasStrongCachedHash = false;
            ArrayList<WebDavClient.MediaFile> unverified = new ArrayList<>();
            for (WebDavClient.MediaFile item : sameSize) {
                String hash = hashes == null ? null : hashes.get(item.url);
                String etag = etags == null ? null : etags.get(item.url);
                if (DuplicateDeletionSafety.UNSAFE_ETAG_MARKER.equals(etag)) {
                    // A metadata-only check already proved this version cannot be
                    // protected by a strong ETag. Do not download the full file again.
                    continue;
                }
                if (DuplicateDeletionSafety.isValidSha256(hash)
                        && DuplicateDeletionSafety.hasStrongEtag(etag)) {
                    hasStrongCachedHash = true;
                }
                if (!DuplicateDeletionSafety.isValidSha256(hash)
                        || etag == null || etag.trim().isEmpty()
                        || !DuplicateDeletionSafety.hasStrongEtag(etag)) {
                    unverified.add(item);
                }
            }

            // Without one trusted cached hash, at least two files in this size
            // group must remain eligible for hashing. A lone file cannot prove a duplicate.
            if (!unverified.isEmpty()
                    && (hasStrongCachedHash || unverified.size() >= 2)) {
                candidatesBySize.add(unverified);
                groupHasStrongHash.add(hasStrongCachedHash);
                pendingCount += unverified.size();
            }
        }

        ArrayList<WebDavClient.MediaFile> batch =
                DuplicateScanBatchPlanner.firstBatchBySizeGroup(
                        candidatesBySize, groupHasStrongHash, HASH_BATCH_SIZE);
        return new HashPlan(candidatesBySize, groupHasStrongHash, batch, pendingCount);
    }

    private HashSummary hashCandidates(
            WebDavClient client,
            MediaIndexDatabase database,
            ExecutorService executor,
            WebDavClient.CancellationToken cancellation,
            List<WebDavClient.MediaFile> candidates,
            int totalPendingCandidates,
            int checkedBeforeThisBatch)
            throws IOException, InterruptedException {
        HashSummary summary = new HashSummary();
        if (candidates == null || candidates.isEmpty()) return summary;

        CompletionService<HashCheck> completion = new ExecutorCompletionService<>(executor);
        HashMap<Future<HashCheck>, WebDavClient.MediaFile> pending = new HashMap<>();
        for (WebDavClient.MediaFile item : candidates) {
            if (isStopped()) throw new InterruptedIOException("Фоновый поиск дублей остановлен.");
            Future<HashCheck> future = completion.submit(
                    () -> hashOne(client, item, cancellation));
            pending.put(future, item);
        }

        int completed = 0;
        for (int i = 0; i < candidates.size(); i++) {
            if (isStopped()) {
                cancellation.cancel();
                cancelPending(pending);
                throw new InterruptedIOException("Фоновый поиск дублей остановлен.");
            }
            Future<HashCheck> future = completion.take();
            pending.remove(future);
            final HashCheck check;
            try {
                check = future.get();
            } catch (ExecutionException failure) {
                cancellation.cancel();
                cancelPending(pending);
                Throwable cause = failure.getCause();
                throw new IOException(cause == null ? "Ошибка расчёта SHA-256."
                        : cause.getMessage(), cause);
            } catch (CancellationException cancelled) {
                throw new InterruptedIOException("Расчёт SHA-256 отменён.");
            }

            if (check.error != null) {
                cancellation.cancel();
                cancelPending(pending);
                throw check.error;
            }
            if (check.missing) {
                database.removeUrls(Collections.singletonList(check.item.url));
                summary.missing++;
            } else if (check.changedRemote != null) {
                refreshRemoteVersion(database, check.item, check.changedRemote);
                summary.refreshed++;
            } else if (check.unverifiable) {
                database.markFileHashUnverifiable(check.item);
                summary.unverifiable++;
            } else {
                database.updateFileHash(check.item, check.hash, check.etagForCache);
                summary.hashed++;
            }

            completed++;
            setProgressAsync(new Data.Builder()
                    .putString("stage", "hashing")
                    .putInt("checked_candidates", checkedBeforeThisBatch + completed)
                    .putInt("hashed_in_batch", completed)
                    .putInt("batch_size", candidates.size())
                    .putInt("remaining_hash_candidates",
                            Math.max(0, totalPendingCandidates - completed))
                    .build());
        }
        return summary;
    }

    private HashCheck hashOne(WebDavClient client,
                              WebDavClient.MediaFile item,
                              WebDavClient.CancellationToken cancellation) {
        try {
            if (cancellation.isCancelled() || isStopped()) {
                return HashCheck.failed(item,
                        new InterruptedIOException("Расчёт SHA-256 отменён."));
            }
            WebDavClient.RemoteMetadata before = client.getRemoteMetadata(item.url);
            if (!matchesIndexedVersion(item, before)) {
                return HashCheck.changed(item, before);
            }
            if (!DuplicateDeletionSafety.hasStrongEtag(before.etag)) {
                // There is no safe If-Match token for this version. Remember the
                // metadata-only result and avoid downloading a large file needlessly.
                return HashCheck.unverifiable(item);
            }

            String hash = client.sha256(item.url, cancellation);
            WebDavClient.RemoteMetadata after = client.getRemoteMetadata(item.url);
            if (!sameRemoteVersion(before, after)) {
                return HashCheck.changed(item, after);
            }

            String etag = DuplicateDeletionSafety.safeEtagForCache(before, after);
            return HashCheck.hashed(item, hash, etag);
        } catch (WebDavClient.RemoteResourceNotFoundException missing) {
            return HashCheck.missing(item);
        } catch (IOException error) {
            return HashCheck.failed(item, error);
        } catch (RuntimeException error) {
            return HashCheck.failed(item,
                    new IOException("Не удалось проверить файл " + item.name + ": "
                            + error.getMessage(), error));
        }
    }

    private boolean matchesIndexedVersion(WebDavClient.MediaFile item,
                                           WebDavClient.RemoteMetadata remote) {
        if (item == null || remote == null || item.size <= 0L
                || remote.size != item.size) return false;
        return item.modifiedAt <= 0L || remote.modifiedAt <= 0L
                || item.modifiedAt == remote.modifiedAt;
    }

    private boolean sameRemoteVersion(WebDavClient.RemoteMetadata before,
                                      WebDavClient.RemoteMetadata after) {
        if (before == null || after == null || before.size != after.size) return false;
        if (before.modifiedAt != after.modifiedAt) return false;
        String beforeEtag = before.etag == null ? "" : before.etag.trim();
        String afterEtag = after.etag == null ? "" : after.etag.trim();
        return beforeEtag.equals(afterEtag);
    }

    private DeleteSummary deleteVerifiedDuplicates(
            WebDavClient client,
            MediaIndexDatabase database,
            List<WebDavClient.MediaFile> allFiles,
            Map<String, String> hashes,
            Map<String, String> etags,
            WebDavClient.CancellationToken cancellation) throws IOException {
        DeleteSummary summary = new DeleteSummary();
        ArrayList<DuplicateGroup> groups = findVerifiedDuplicateGroups(allFiles, hashes, etags);
        for (DuplicateGroup group : groups) {
            if (summary.deleted >= MAX_DELETES_PER_RUN) break;
            if (cancellation.isCancelled() || isStopped()) {
                throw new InterruptedIOException("Удаление дублей остановлено.");
            }

            ArrayList<WebDavClient.MediaFile> ordered = new ArrayList<>(group.files);
            sortOriginalFirst(ordered);
            WebDavClient.MediaFile keeper = ordered.get(0);
            String keeperEtag = etags.get(keeper.url);

            for (int i = 1; i < ordered.size() && summary.deleted < MAX_DELETES_PER_RUN; i++) {
                if (cancellation.isCancelled() || isStopped()) {
                    throw new InterruptedIOException("Удаление дублей остановлено.");
                }
                WebDavClient.MediaFile duplicate = ordered.get(i);
                String duplicateEtag = etags.get(duplicate.url);

                final WebDavClient.RemoteMetadata keeperRemote;
                try {
                    keeperRemote = client.getRemoteMetadata(keeper.url);
                } catch (WebDavClient.RemoteResourceNotFoundException missingKeeper) {
                    database.removeUrls(Collections.singletonList(keeper.url));
                    summary.missing++;
                    // The former keeper disappeared; do not delete another file until
                    // the next pass chooses a new original from the refreshed index.
                    break;
                }

                if (!DuplicateDeletionSafety.matchesHashedVersion(
                        keeper, group.hash, keeperEtag, keeperRemote)) {
                    refreshRemoteVersion(database, keeper, keeperRemote);
                    summary.refreshed++;
                    break;
                }

                final WebDavClient.RemoteMetadata duplicateRemote;
                try {
                    duplicateRemote = client.getRemoteMetadata(duplicate.url);
                } catch (WebDavClient.RemoteResourceNotFoundException missingDuplicate) {
                    database.removeUrls(Collections.singletonList(duplicate.url));
                    summary.missing++;
                    continue;
                }

                if (!DuplicateDeletionSafety.matchesHashedVersion(
                        duplicate, group.hash, duplicateEtag, duplicateRemote)) {
                    refreshRemoteVersion(database, duplicate, duplicateRemote);
                    summary.refreshed++;
                    continue;
                }

                // Recheck the kept original immediately before deleting the extra copy.
                final WebDavClient.RemoteMetadata keeperRecheck;
                try {
                    keeperRecheck = client.getRemoteMetadata(keeper.url);
                } catch (WebDavClient.RemoteResourceNotFoundException missingKeeper) {
                    database.removeUrls(Collections.singletonList(keeper.url));
                    summary.missing++;
                    break;
                }
                if (!DuplicateDeletionSafety.matchesHashedVersion(
                        keeper, group.hash, keeperEtag, keeperRecheck)) {
                    refreshRemoteVersion(database, keeper, keeperRecheck);
                    summary.refreshed++;
                    break;
                }

                try {
                    // DELETE is conditional on the strong ETag just verified above.
                    client.deleteIfUnchanged(duplicate.url, duplicateRemote);
                    database.removeUrls(Collections.singletonList(duplicate.url));
                    summary.deleted++;
                } catch (WebDavClient.RemoteResourceChangedException changed) {
                    try {
                        WebDavClient.RemoteMetadata latest = client.getRemoteMetadata(duplicate.url);
                        refreshRemoteVersion(database, duplicate, latest);
                        summary.refreshed++;
                    } catch (WebDavClient.RemoteResourceNotFoundException missing) {
                        database.removeUrls(Collections.singletonList(duplicate.url));
                        summary.missing++;
                    }
                }
            }
        }
        return summary;
    }

    private ArrayList<DuplicateGroup> findVerifiedDuplicateGroups(
            List<WebDavClient.MediaFile> allFiles,
            Map<String, String> hashes,
            Map<String, String> etags) {
        HashMap<String, ArrayList<WebDavClient.MediaFile>> byHash = new HashMap<>();
        if (allFiles != null) {
            for (WebDavClient.MediaFile item : allFiles) {
                if (item == null || item.url == null || item.size <= 0L) continue;
                String hash = hashes == null ? null : hashes.get(item.url);
                String etag = etags == null ? null : etags.get(item.url);
                if (!DuplicateDeletionSafety.isValidSha256(hash)
                        || !DuplicateDeletionSafety.hasStrongEtag(etag)) continue;
                String key = item.size + ":" + hash;
                byHash.computeIfAbsent(key, ignored -> new ArrayList<>()).add(item);
            }
        }

        ArrayList<DuplicateGroup> groups = new ArrayList<>();
        for (Map.Entry<String, ArrayList<WebDavClient.MediaFile>> entry : byHash.entrySet()) {
            if (entry.getValue().size() < 2) continue;
            int separator = entry.getKey().indexOf(':');
            long size = Long.parseLong(entry.getKey().substring(0, separator));
            String hash = entry.getKey().substring(separator + 1);
            groups.add(new DuplicateGroup(size, hash, entry.getValue()));
        }
        groups.sort((left, right) -> {
            int countCompare = Integer.compare(right.files.size(), left.files.size());
            return countCompare != 0 ? countCompare : Long.compare(right.size, left.size);
        });
        return groups;
    }

    private int countVerifiedDuplicateCopies(
            List<WebDavClient.MediaFile> allFiles,
            Map<String, String> hashes,
            Map<String, String> etags) {
        int count = 0;
        for (DuplicateGroup group : findVerifiedDuplicateGroups(allFiles, hashes, etags)) {
            count += Math.max(0, group.files.size() - 1);
        }
        return count;
    }

    private static void sortOriginalFirst(ArrayList<WebDavClient.MediaFile> files) {
        files.sort(Comparator
                .comparingLong((WebDavClient.MediaFile item) ->
                        item.createdAt > 0L ? item.createdAt : item.modifiedAt)
                .thenComparing(item -> item.url == null ? "" : item.url,
                        String.CASE_INSENSITIVE_ORDER));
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

    private static void cancelPending(Map<Future<HashCheck>, WebDavClient.MediaFile> pending) {
        for (Future<HashCheck> future : pending.keySet()) future.cancel(true);
        pending.clear();
    }

    private static boolean isAuthenticationFailure(Throwable error) {
        for (Throwable current = error; current != null; current = current.getCause()) {
            String message = current.getMessage();
            if (message != null) {
                String lower = message.toLowerCase(java.util.Locale.ROOT);
                if (lower.contains("http 401") || lower.contains("http 403")) return true;
            }
        }
        return false;
    }

    private static ForegroundInfo createForegroundInfo(Context context) {
        NotificationManager manager =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager != null) {
            NotificationChannel channel = new NotificationChannel(
                    NOTIFICATION_CHANNEL_ID,
                    "Фоновая очистка дублей",
                    NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("Поиск одинаковых файлов и безопасное удаление лишних копий.");
            manager.createNotificationChannel(channel);
        }

        Notification notification = new NotificationCompat.Builder(
                context, NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("MailCloud")
                .setContentText("Проверяю файлы и ищу точные дубли по SHA-256")
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setProgress(0, 0, true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return new ForegroundInfo(
                    NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        }
        return new ForegroundInfo(NOTIFICATION_ID, notification);
    }

    @Override
    public void onStopped() {
        super.onStopped();
        WebDavClient.CancellationToken cancellation = activeCancellation;
        if (cancellation != null) cancellation.cancel();
    }
}
