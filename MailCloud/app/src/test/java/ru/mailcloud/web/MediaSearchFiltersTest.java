package ru.mailcloud.web;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MediaSearchFiltersTest {
    @Test
    public void detectsCommonScreenshotFilePrefixes() {
        assertTrue(MediaSearchFilters.isScreenshot("Screenshot_20261229-101530.png", null));
        assertTrue(MediaSearchFilters.isScreenshot("screen-shot_2026-12-29.jpg", null));
        assertTrue(MediaSearchFilters.isScreenshot("Screen Shot 2026-12-29.png", null));
        assertTrue(MediaSearchFilters.isScreenshot("Скриншот_2026-12-29.png", null));
        assertTrue(MediaSearchFilters.isScreenshot("Снимок экрана 2026-12-29.png", null));
    }

    @Test
    public void detectsScreenshotFoldersEvenWhenPathIsUrlEncoded() {
        assertTrue(MediaSearchFilters.isScreenshot("IMG_2040.PNG",
                "https://cloud.example/Pictures/Screenshots/IMG_2040.PNG"));
        assertTrue(MediaSearchFilters.isScreenshot("image.png",
                "https://cloud.example/Pictures/Screen%20Shots/image.png"));
        assertTrue(MediaSearchFilters.isScreenshot("image.png",
                "https://cloud.example/%D0%A1%D0%BA%D1%80%D0%B8%D0%BD%D1%88%D0%BE%D1%82%D1%8B/image.png"));
    }

    @Test
    public void detectsHeicAndHeifByExtension() {
        assertTrue(MediaSearchFilters.isHeifName("IMG_001.HEIC"));
        assertTrue(MediaSearchFilters.isHeifName("screenshot.heif"));
        assertFalse(MediaSearchFilters.isHeifName("IMG_001.JPG"));
        assertFalse(MediaSearchFilters.isHeifName(null));
    }

    @Test
    public void detectsAppleScreenshotExifUserCommentAndImageDescription() {
        assertTrue(MediaSearchFilters.isScreenshotMetadata("Screenshot", null, null));
        assertTrue(MediaSearchFilters.isScreenshotMetadata("\uFEFFScreenshot", null, null));
        String asciiUserComment = "ASCII" + (char) 0 + (char) 0 + (char) 0 + "Screenshot";
        assertTrue(MediaSearchFilters.isScreenshotMetadata(asciiUserComment, null, null));
        assertTrue(MediaSearchFilters.isScreenshotMetadata(null, "Screenshot", null));
    }

    @Test
    public void detectsScreenshotLabelInXmpButNotOrdinaryComments() {
        assertTrue(MediaSearchFilters.isScreenshotMetadata(null, null,
                "<x:xmpmeta><dc:description>Screenshot</dc:description></x:xmpmeta>"
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assertFalse(MediaSearchFilters.isScreenshotMetadata(
                "Photograph of the screenshot on a monitor", null, null));
        assertFalse(MediaSearchFilters.isScreenshotMetadata("Camera image", "IMG_0021", null));
    }

    @Test
    public void doesNotMatchOrdinaryCameraPhotosOrSubstrings() {
        assertFalse(MediaSearchFilters.isScreenshot("IMG_20261229.jpg",
                "https://cloud.example/DCIM/Camera/IMG_20261229.jpg"));
        assertFalse(MediaSearchFilters.isScreenshot("holiday_screenshot.jpg", null));
        assertFalse(MediaSearchFilters.isScreenshot("photo.png", null));
        assertFalse(MediaSearchFilters.isScreenshot(null, null));
    }
}
