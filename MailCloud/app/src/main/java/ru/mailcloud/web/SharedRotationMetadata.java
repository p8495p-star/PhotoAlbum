package ru.mailcloud.web;

import java.io.IOException;

final class SharedRotationMetadata {
    static final String SIDECAR_SUFFIX = ".mailcloud-rotation";

    private SharedRotationMetadata() {
    }

    static int normalizeDegrees(int degrees) {
        int normalized = ((degrees % 360) + 360) % 360;
        if (normalized % 90 != 0) {
            throw new IllegalArgumentException("Поворот должен быть кратен 90 градусам.");
        }
        return normalized;
    }

    static Integer parseDegrees(String value) {
        if (value == null || value.trim().isEmpty()) return null;
        try {
            return normalizeDegrees(Integer.parseInt(value.trim()));
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    static String sidecarUrl(String mediaUrl, String webDavRoot) throws IOException {
        if (mediaUrl == null || mediaUrl.trim().isEmpty()
                || mediaUrl.contains("?") || mediaUrl.contains("#")) {
            throw new IOException("Некорректный адрес фотографии для метаданных поворота.");
        }
        DaySyncPlanner.parentFolderUrl(mediaUrl, webDavRoot);
        int lastSlash = mediaUrl.lastIndexOf('/');
        if (lastSlash < 0 || lastSlash == mediaUrl.length() - 1) {
            throw new IOException("Некорректный адрес фотографии для метаданных поворота.");
        }
        // A leading dot keeps the small metadata file out of ordinary file pickers.
        return mediaUrl.substring(0, lastSlash + 1) + "."
                + mediaUrl.substring(lastSlash + 1) + SIDECAR_SUFFIX;
    }
}
