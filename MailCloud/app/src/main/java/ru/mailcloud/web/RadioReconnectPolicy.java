package ru.mailcloud.web;

/** Retry schedule used when an Internet radio stream drops temporarily. */
final class RadioReconnectPolicy {
    private static final long INITIAL_DELAY_MILLIS = 5_000L;
    private static final long MAX_DELAY_MILLIS = 60_000L;

    private RadioReconnectPolicy() {
    }

    static long delayMillis(int attempt) {
        int exponent = Math.max(0, Math.min(20, attempt - 1));
        long delay = INITIAL_DELAY_MILLIS;
        for (int i = 0; i < exponent && delay < MAX_DELAY_MILLIS; i++) {
            delay = Math.min(MAX_DELAY_MILLIS, delay * 2L);
        }
        return delay;
    }
}
