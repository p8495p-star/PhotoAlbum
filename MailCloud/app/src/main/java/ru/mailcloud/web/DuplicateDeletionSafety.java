package ru.mailcloud.web;

import java.util.Locale;

/**
 * Allows automatic duplicate deletion only when the exact SHA-256 and strong
 * WebDAV ETag observed during hashing still identify the current remote file.
 */
final class DuplicateDeletionSafety {
    static final String UNSAFE_ETAG_MARKER = "!UNSAFE!";

    private DuplicateDeletionSafety() {
    }

    static boolean hasStrongEtag(String etag) {
        if (etag == null) return false;
        String value = etag.trim();
        return !value.isEmpty()
                && !UNSAFE_ETAG_MARKER.equals(value)
                && !value.regionMatches(true, 0, "W/", 0, 2);
    }

    static boolean isValidSha256(String hash) {
        if (hash == null || hash.length() != 64) return false;
        for (int i = 0; i < hash.length(); i++) {
            char c = Character.toLowerCase(hash.charAt(i));
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) return false;
        }
        return true;
    }

    static boolean matchesHashedVersion(WebDavClient.MediaFile indexed,
                                        String expectedSha256,
                                        String expectedEtag,
                                        WebDavClient.RemoteMetadata remote) {
        if (indexed == null || indexed.video || indexed.size <= 0L
                || remote == null || remote.size != indexed.size
                || !isValidSha256(expectedSha256)
                || !hasStrongEtag(expectedEtag)
                || !hasStrongEtag(remote.etag)) {
            return false;
        }
        if (!expectedEtag.trim().equals(remote.etag.trim())) return false;
        return indexed.modifiedAt <= 0L || remote.modifiedAt <= 0L
                || indexed.modifiedAt == remote.modifiedAt;
    }

    static String safeEtagForCache(WebDavClient.RemoteMetadata before,
                                   WebDavClient.RemoteMetadata after) {
        if (before == null || after == null) return UNSAFE_ETAG_MARKER;
        if (!hasStrongEtag(before.etag) || !hasStrongEtag(after.etag)) {
            return UNSAFE_ETAG_MARKER;
        }
        return before.etag.trim().equals(after.etag.trim())
                ? after.etag.trim() : UNSAFE_ETAG_MARKER;
    }
}
