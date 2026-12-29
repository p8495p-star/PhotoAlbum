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
            if (segment.startsWith("screenshot") || segment.startsWith("screen_shot")
                    || segment.startsWith("screen-shot") || segment.startsWith("screen shot")
                    || segment.equals("снимок экрана") || segment.startsWith("снимки экрана")
                    || segment.startsWith("скриншот")) return true;
        }
        return false;
    }

    static boolean isHeifName(String displayName) {
        if (displayName == null) return false;
        String name = displayName.trim().toLowerCase(Locale.ROOT);
        return name.endsWith(".heic") || name.endsWith(".heif");
    }

    static boolean isScreenshotMetadata(
            String userComment, String imageDescription, byte[] xmp) {
        if (isScreenshotLabel(userComment) || isScreenshotLabel(imageDescription)) return true;
        if (xmp == null || xmp.length == 0) return false;
        String text = new String(xmp, StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
        return text.contains(">screenshot<")
                || text.contains(">screenshot ")
                || text.contains("xmp:label=\"screenshot\"")
                || text.contains("photoshop:label=\"screenshot\"");
    }

    private static boolean isScreenshotLabel(String value) {
        if (value == null || value.trim().isEmpty()) return false;
        String normalized = value.replace('\0', ' ')
                .replace("\uFEFF", "")
                .trim()
                .toLowerCase(Locale.ROOT);
        // EXIF UserComment may prefix the value with an encoding designator.
        for (String encoding : new String[]{"ascii", "unicode", "jis", "undefined"}) {
            if (normalized.startsWith(encoding)) {
                normalized = normalized.substring(encoding.length()).trim();
                break;
            }
        }
        if (!normalized.startsWith("screenshot")) return false;
        if (normalized.length() == "screenshot".length()) return true;
        char next = normalized.charAt("screenshot".length());
        return Character.isWhitespace(next) || next == '_' || next == '-' || next == ':';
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
