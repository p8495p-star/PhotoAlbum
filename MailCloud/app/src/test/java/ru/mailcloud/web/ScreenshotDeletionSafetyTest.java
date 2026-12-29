package ru.mailcloud.web;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ScreenshotDeletionSafetyTest {
    private WebDavClient.MediaFile image(long size, long modifiedAt) {
        return new WebDavClient.MediaFile(
                "https://webdav.cloud.mail.ru/disk/Screenshot_1.png",
                "Screenshot_1.png", false, size, modifiedAt, 0L);
    }

    private WebDavClient.RemoteMetadata remote(long size, long modifiedAt) {
        return new WebDavClient.RemoteMetadata(0L, modifiedAt, size, "\"etag-1\"");
    }

    @Test
    public void acceptsOnlyExactRemoteVersion() {
        assertTrue(ScreenshotDeletionSafety.mayDelete(image(1024L, 1700000000000L),
                remote(1024L, 1700000000000L)));
    }

    @Test
    public void rejectsChangedSize() {
        assertFalse(ScreenshotDeletionSafety.mayDelete(image(1024L, 1700000000000L),
                remote(2048L, 1700000000000L)));
    }

    @Test
    public void rejectsChangedModificationTime() {
        assertFalse(ScreenshotDeletionSafety.mayDelete(image(1024L, 1700000000000L),
                remote(1024L, 1700000001000L)));
    }

    @Test
    public void rejectsUnknownModificationTime() {
        assertFalse(ScreenshotDeletionSafety.mayDelete(image(1024L, 0L),
                remote(1024L, 0L)));
        assertFalse(ScreenshotDeletionSafety.mayDelete(image(1024L, 1700000000000L),
                remote(1024L, 0L)));
    }

    @Test
    public void rejectsEmptyFilesAndVideos() {
        assertFalse(ScreenshotDeletionSafety.mayDelete(image(0L, 1700000000000L),
                remote(0L, 1700000000000L)));
        WebDavClient.MediaFile video = new WebDavClient.MediaFile(
                "https://webdav.cloud.mail.ru/disk/Screenshot_1.mp4",
                "Screenshot_1.mp4", true, 1024L, 1700000000000L, 0L);
        assertFalse(ScreenshotDeletionSafety.mayDelete(video,
                remote(1024L, 1700000000000L)));
    }
}
