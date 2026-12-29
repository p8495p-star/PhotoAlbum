package ru.mailcloud.web;

/**
 * Conservative guard for automatic screenshot deletion. The indexed file must
 * still be the same non-empty image version seen by the scanner.
 */
final class ScreenshotDeletionSafety {
    private ScreenshotDeletionSafety() {
    }

    static boolean mayDelete(WebDavClient.MediaFile indexed,
                             WebDavClient.RemoteMetadata remote) {
        return indexed != null
                && !indexed.video
                && indexed.size > 0L
                && indexed.modifiedAt > 0L
                && remote != null
                && remote.size == indexed.size
                && remote.modifiedAt > 0L
                && remote.modifiedAt == indexed.modifiedAt;
    }
}
