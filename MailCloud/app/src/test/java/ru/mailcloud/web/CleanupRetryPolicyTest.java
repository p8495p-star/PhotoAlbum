package ru.mailcloud.web;

import org.junit.Test;

import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class CleanupRetryPolicyTest {
    @Test
    public void retriesSqliteBusyErrors() {
        assertTrue(CleanupRetryPolicy.isTransientDatabaseFailure(
                new RuntimeException("database is locked (code 5 SQLITE_BUSY)")));
    }

    @Test
    public void retriesCursorWindowReadFailures() {
        assertTrue(CleanupRetryPolicy.isTransientDatabaseFailure(
                new IllegalStateException("Couldn't read row from CursorWindow")));
    }

    @Test
    public void doesNotRetryUnrelatedProgrammingErrors() {
        assertFalse(CleanupRetryPolicy.isTransientDatabaseFailure(
                new IllegalArgumentException("invalid media URL")));
    }

    @Test
    public void cleanupLockAllowsOnlyOneWorkerAtATime() throws Exception {
        assertTrue(MediaCleanupLock.tryAcquire(0L, TimeUnit.MILLISECONDS));
        try {
            assertFalse(MediaCleanupLock.tryAcquire(0L, TimeUnit.MILLISECONDS));
        } finally {
            MediaCleanupLock.release();
        }
        assertTrue(MediaCleanupLock.tryAcquire(0L, TimeUnit.MILLISECONDS));
        MediaCleanupLock.release();
    }
}
