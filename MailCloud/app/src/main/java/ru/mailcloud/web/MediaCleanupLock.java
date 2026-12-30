package ru.mailcloud.web;

import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Serializes the two persistent media-cleanup workers in the app process.
 *
 * Both workers use separate SQLiteOpenHelper instances against the same file.
 * Running their full-index reads and writes concurrently caused SQLITE_BUSY
 * and multiplied peak memory use on phones with large cloud libraries.
 */
final class MediaCleanupLock {
    private static final Semaphore LOCK = new Semaphore(1, true);

    private MediaCleanupLock() {
    }

    static boolean tryAcquire(long timeout, TimeUnit unit) throws InterruptedException {
        return LOCK.tryAcquire(timeout, unit);
    }

    static void release() {
        LOCK.release();
    }
}
