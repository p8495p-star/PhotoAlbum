package ru.mailcloud.web;

import android.content.Context;

import androidx.work.NetworkType;

/** Persists and formats the user's network choice for background duplicate hashing. */
final class DuplicateNetworkPolicy {
    private static final String PREFERENCES_FILE = MainActivity.class.getSimpleName();
    private static final String KEY_ALLOW_MOBILE_NETWORK = "duplicate_cleanup_allow_mobile_network";

    private DuplicateNetworkPolicy() {
    }

    static boolean isMobileNetworkAllowed(Context context) {
        if (context == null) return false;
        return context.getSharedPreferences(PREFERENCES_FILE, Context.MODE_PRIVATE)
                .getBoolean(KEY_ALLOW_MOBILE_NETWORK, false);
    }

    static void setMobileNetworkAllowed(Context context, boolean allowed) {
        if (context == null) throw new IllegalArgumentException("Context is required.");
        context.getSharedPreferences(PREFERENCES_FILE, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_ALLOW_MOBILE_NETWORK, allowed)
                .apply();
    }

    static NetworkType requiredNetworkType(boolean allowMobileNetwork) {
        return allowMobileNetwork ? NetworkType.CONNECTED : NetworkType.UNMETERED;
    }

    static String menuLabel(boolean allowMobileNetwork) {
        return allowMobileNetwork ? "мобильный интернет разрешён" : "только Wi-Fi";
    }

    static String statusLabel(boolean allowMobileNetwork) {
        return allowMobileNetwork
                ? "мобильный интернет разрешён (возможен расход трафика)"
                : "только Wi-Fi без тарификации";
    }
}
