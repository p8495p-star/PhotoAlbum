package ru.mailcloud.web;

import java.util.Locale;

final class UploadProgressFormatter {
    private static final long KIB = 1024L;
    private static final long MIB = 1024L * 1024L;

    private UploadProgressFormatter() {
    }

    static long bytesPerSecond(long sentBytes, long elapsedMillis) {
        if (sentBytes <= 0L || elapsedMillis <= 0L) return 0L;
        return sentBytes * 1000L / elapsedMillis;
    }

    static long remainingSeconds(long sentBytes, long totalBytes, long bytesPerSecond) {
        if (totalBytes < 0L || sentBytes < 0L || totalBytes <= sentBytes
                || bytesPerSecond <= 0L) return -1L;
        return (totalBytes - sentBytes + bytesPerSecond - 1L) / bytesPerSecond;
    }

    static String formatRate(long bytesPerSecond) {
        if (bytesPerSecond <= 0L) return "скорость рассчитывается";
        if (bytesPerSecond >= MIB) {
            return String.format(Locale.getDefault(), "%.1f МБ/с",
                    bytesPerSecond / (double) MIB);
        }
        return String.format(Locale.getDefault(), "%.0f КБ/с",
                bytesPerSecond / (double) KIB);
    }

    static String formatEta(long seconds) {
        if (seconds < 0L) return "";
        long hours = seconds / 3600L;
        long minutes = (seconds % 3600L) / 60L;
        long remainder = seconds % 60L;
        if (hours > 0L) return String.format(Locale.getDefault(), "%d:%02d:%02d",
                hours, minutes, remainder);
        return String.format(Locale.getDefault(), "%d:%02d", minutes, remainder);
    }
}
