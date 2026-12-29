package ru.mailcloud.web;

import java.util.Locale;

/**
 * Filters entries that Android's MediaProvider has moved to its trash area.
 */
final class AutoUploadFileFilter {
    private static final String ANDROID_TRASHED_PREFIX = ".trashed-";

    private AutoUploadFileFilter() {
    }

    static boolean isAndroidTrashedEntry(String displayName) {
        if (displayName == null) return false;
        String name = displayName.trim().toLowerCase(Locale.ROOT);
        if (!name.startsWith(ANDROID_TRASHED_PREFIX)) return false;

        int separator = name.indexOf('-', ANDROID_TRASHED_PREFIX.length());
        if (separator <= ANDROID_TRASHED_PREFIX.length()
                || separator == name.length() - 1) return false;
        for (int i = ANDROID_TRASHED_PREFIX.length(); i < separator; i++) {
            if (!Character.isDigit(name.charAt(i))) return false;
        }
        return true;
    }
}
