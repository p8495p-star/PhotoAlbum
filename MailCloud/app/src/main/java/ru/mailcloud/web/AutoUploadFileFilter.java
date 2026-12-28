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
        return displayName != null
                && displayName.trim().toLowerCase(Locale.ROOT)
                        .startsWith(ANDROID_TRASHED_PREFIX);
    }
}
