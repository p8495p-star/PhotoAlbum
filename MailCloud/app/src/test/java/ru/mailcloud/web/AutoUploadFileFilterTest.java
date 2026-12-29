package ru.mailcloud.web;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AutoUploadFileFilterTest {
    @Test
    public void detectsAndroidTrashedVideoFromUploadScreen() {
        assertTrue(AutoUploadFileFilter.isAndroidTrashedEntry(
                ".trashed-1801062806-VID_20260813_150649.mp4"));
    }

    @Test
    public void detectsAndroidTrashedPhotoSeenInTheCloudGallery() {
        assertTrue(AutoUploadFileFilter.isAndroidTrashedEntry(
                ".trashed-1801062803-IMG_20261224_152700_771.jpg"));
    }

    @Test
    public void rejectsMalformedTrashLikeFileNames() {
        assertFalse(AutoUploadFileFilter.isAndroidTrashedEntry(".trashed-photo.jpg"));
        assertFalse(AutoUploadFileFilter.isAndroidTrashedEntry(".trashed--photo.jpg"));
        assertFalse(AutoUploadFileFilter.isAndroidTrashedEntry(".trashed-time-photo.jpg"));
    }

    @Test
    public void detectsAndroidTrashPrefixWithoutCaseSensitivity() {
        assertTrue(AutoUploadFileFilter.isAndroidTrashedEntry(
                " .TRASHED-1801062806-photo.jpg "));
    }

    @Test
    public void keepsRegularPhotoAndVideoFiles() {
        assertFalse(AutoUploadFileFilter.isAndroidTrashedEntry("IMG_20261228.jpg"));
        assertFalse(AutoUploadFileFilter.isAndroidTrashedEntry("VID_20261228.mp4"));
    }

    @Test
    public void doesNotTreatEveryHiddenFileAsTrashed() {
        assertFalse(AutoUploadFileFilter.isAndroidTrashedEntry(".nomedia"));
        assertFalse(AutoUploadFileFilter.isAndroidTrashedEntry(".private-video.mp4"));
    }

    @Test
    public void handlesMissingNames() {
        assertFalse(AutoUploadFileFilter.isAndroidTrashedEntry(null));
        assertFalse(AutoUploadFileFilter.isAndroidTrashedEntry(""));
        assertFalse(AutoUploadFileFilter.isAndroidTrashedEntry("   "));
    }
}
