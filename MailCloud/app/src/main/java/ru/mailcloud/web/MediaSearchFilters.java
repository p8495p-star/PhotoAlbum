package ru.mailcloud.web;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

final class MediaSearchFilters {
    private MediaSearchFilters() {
    }

    static boolean isScreenshot(String displayName, String mediaUrl) {
        String name = normalize(displayName);
        if (name.startsWith("screenshot")
                || name.startsWith("screen_shot")
                || name.startsWith("screen-shot")
                || name.startsWith("screen shot")
                || name.startsWith("screen_capture")
                || name.startsWith("screen-capture")
                || name.startsWith("screen capture")
                || name.startsWith("снимок экрана")
                || name.startsWith("скриншот")) return true;

        String path = normalize(mediaUrl).replace('\\', '/');
        for (String segment : path.split("/")) {
            if (segment.equals("screenshot") || segment.equals("screenshots")
                    || segment.equals("screen_shot") || segment.equals("screen_shots")
                    || segment.equals("screen-shot") || segment.equals("screen-shots")
                    || segment.equals("screen shot") || segment.equals("screen shots")
                    || segment.equals("снимок экрана") || segment.equals("снимки экрана")
                    || segment.equals("скриншот") || segment.equals("скриншоты")) return true;
        }
        return false;
    }

    private static String normalize(String value) {
        if (value == null || value.trim().isEmpty()) return "";
        String decoded = value;
        try {
            decoded = URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8.name());
        } catch (Exception ignored) {
            // Keep the original value when a provider returns malformed escaping.
        }
        return decoded.trim().toLowerCase(Locale.ROOT);
    }
}
