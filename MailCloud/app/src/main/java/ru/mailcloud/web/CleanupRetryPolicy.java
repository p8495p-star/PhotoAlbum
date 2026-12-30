package ru.mailcloud.web;

import java.util.Locale;

/** Classifies recoverable local database failures from bounded cleanup workers. */
final class CleanupRetryPolicy {
    private CleanupRetryPolicy() {
    }

    static boolean isTransientDatabaseFailure(Throwable error) {
        int depth = 0;
        for (Throwable current = error; current != null && depth < 16; current = current.getCause(), depth++) {
            String type = current.getClass().getSimpleName();
            if ("SQLiteDatabaseLockedException".equals(type)
                    || "SQLiteBusyException".equals(type)) {
                return true;
            }

            String message = current.getMessage();
            if (message == null) continue;
            String normalized = message.toLowerCase(Locale.ROOT);
            if (normalized.contains("database is locked")
                    || normalized.contains("sqlite_busy")
                    || normalized.contains("database is busy")
                    || normalized.contains("cursorwindow")
                    || normalized.contains("cursor window")) {
                return true;
            }
        }
        return false;
    }
}
