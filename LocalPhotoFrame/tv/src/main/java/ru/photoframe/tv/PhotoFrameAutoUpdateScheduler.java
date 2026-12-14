package ru.photoframe.tv;

import android.content.Context;

import androidx.work.BackoffPolicy;
import androidx.work.Constraints;
import androidx.work.Data;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

public final class PhotoFrameAutoUpdateScheduler {
    private static final String PERIODIC_NAME = "photoframe-background-auto-update";
    private static final String INITIAL_NAME = "photoframe-background-auto-update-initial";

    private PhotoFrameAutoUpdateScheduler() { }

    public static UUID checkNow(Context context) {
        Constraints constraints = new Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build();
        OneTimeWorkRequest request = new OneTimeWorkRequest.Builder(PhotoFrameUpdateWorker.class)
                .setInputData(new Data.Builder()
                        .putBoolean(PhotoFrameUpdateWorker.INPUT_MANUAL_CHECK, true)
                        .build())
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
                .build();
        WorkManager.getInstance(context).enqueueUniqueWork(
                "photoframe-manual-update-check", ExistingWorkPolicy.REPLACE, request);
        return request.getId();
    }

    public static void schedule(Context context) {
        Constraints constraints = new Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build();

        PeriodicWorkRequest periodic = new PeriodicWorkRequest.Builder(
                PhotoFrameUpdateWorker.class, 15, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
                .build();

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC_NAME, ExistingPeriodicWorkPolicy.KEEP, periodic);

        OneTimeWorkRequest firstCheck = new OneTimeWorkRequest.Builder(PhotoFrameUpdateWorker.class)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
                .build();

        WorkManager.getInstance(context).enqueueUniqueWork(
                INITIAL_NAME, ExistingWorkPolicy.KEEP, firstCheck);
    }
}
