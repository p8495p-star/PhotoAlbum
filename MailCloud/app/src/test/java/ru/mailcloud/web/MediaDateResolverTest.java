package ru.mailcloud.web;

import org.junit.Test;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Calendar;
import java.util.TimeZone;
import static org.junit.Assert.*;

public class MediaDateResolverTest {
    @Test
    public void parsesCameraImgNameWithExactTime() {
        MediaDateResolver.DateInfo info =
                MediaDateResolver.fromFilename("IMG_20250418_170858.jpg");
        assertNotNull(info);
        assertEquals("FILENAME_TIMESTAMP", info.source);
        Calendar value = Calendar.getInstance();
        value.setTimeInMillis(info.timestamp);
        assertEquals(2025, value.get(Calendar.YEAR));
        assertEquals(Calendar.APRIL, value.get(Calendar.MONTH));
        assertEquals(18, value.get(Calendar.DAY_OF_MONTH));
        assertEquals(17, value.get(Calendar.HOUR_OF_DAY));
        assertEquals(8, value.get(Calendar.MINUTE));
        assertEquals(58, value.get(Calendar.SECOND));
    }

    @Test
    public void parsesPixelNameAsUtc() {
        MediaDateResolver.DateInfo info =
                MediaDateResolver.fromFilename("PXL_20250418_170858123.jpg");
        assertNotNull(info);
        assertEquals("FILENAME_PIXEL_UTC", info.source);
        Calendar utc = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        utc.setTimeInMillis(info.timestamp);
        assertEquals(2025, utc.get(Calendar.YEAR));
        assertEquals(Calendar.APRIL, utc.get(Calendar.MONTH));
        assertEquals(18, utc.get(Calendar.DAY_OF_MONTH));
        assertEquals(17, utc.get(Calendar.HOUR_OF_DAY));
        assertEquals(8, utc.get(Calendar.MINUTE));
        assertEquals(58, utc.get(Calendar.SECOND));
    }

    @Test
    public void parsesAndroidScreenshotName() {
        MediaDateResolver.DateInfo info =
                MediaDateResolver.fromFilename("Screenshot_2025-04-18-17-08-58.png");
        assertNotNull(info);
        assertEquals("FILENAME_TIMESTAMP", info.source);
        Calendar value = Calendar.getInstance();
        value.setTimeInMillis(info.timestamp);
        assertEquals(2025, value.get(Calendar.YEAR));
        assertEquals(Calendar.APRIL, value.get(Calendar.MONTH));
        assertEquals(18, value.get(Calendar.DAY_OF_MONTH));
        assertEquals(17, value.get(Calendar.HOUR_OF_DAY));
        assertEquals(8, value.get(Calendar.MINUTE));
        assertEquals(58, value.get(Calendar.SECOND));
    }

    @Test
    public void parsesDottedVideoExportNameWithExactTime() {
        MediaDateResolver.DateInfo info =
                MediaDateResolver.fromFilename("2024-10-09 13.59.39.MOV");
        assertNotNull(info);
        assertEquals("FILENAME_VIDEO_TIMESTAMP", info.source);
        Calendar value = Calendar.getInstance();
        value.setTimeInMillis(info.timestamp);
        assertEquals(2024, value.get(Calendar.YEAR));
        assertEquals(Calendar.OCTOBER, value.get(Calendar.MONTH));
        assertEquals(9, value.get(Calendar.DAY_OF_MONTH));
        assertEquals(13, value.get(Calendar.HOUR_OF_DAY));
        assertEquals(59, value.get(Calendar.MINUTE));
        assertEquals(39, value.get(Calendar.SECOND));
    }

    @Test
    public void parsesDottedVideoExportNameWithSpaceSuffix() {
        MediaDateResolver.DateInfo info =
                MediaDateResolver.fromFilename("2024-08-22 10.53.07.MP4");
        assertNotNull(info);
        assertEquals("FILENAME_VIDEO_TIMESTAMP", info.source);
    }

    @Test
    public void rejectsMalformedDottedVideoTimestamp() {
        assertNull(MediaDateResolver.fromFilename("2024-13-44 29.62.88.MOV"));
    }

    @Test
    public void parsesGenericCameraNameWithoutMilliseconds() {
        MediaDateResolver.DateInfo info =
                MediaDateResolver.fromFilename("DSC_20250418_170858.jpg");
        assertNotNull(info);
        assertEquals("FILENAME_TIMESTAMP", info.source);
    }

    @Test
    public void parsesCompactVidNameWithExactTime() {
        MediaDateResolver.DateInfo info =
                MediaDateResolver.fromFilename("VID20250104145310.mp4");
        assertNotNull(info);
        assertEquals("FILENAME_COMPACT_TIMESTAMP", info.source);
        Calendar value = Calendar.getInstance();
        value.setTimeInMillis(info.timestamp);
        assertEquals(2025, value.get(Calendar.YEAR));
        assertEquals(Calendar.JANUARY, value.get(Calendar.MONTH));
        assertEquals(4, value.get(Calendar.DAY_OF_MONTH));
        assertEquals(14, value.get(Calendar.HOUR_OF_DAY));
        assertEquals(53, value.get(Calendar.MINUTE));
        assertEquals(10, value.get(Calendar.SECOND));
    }

    @Test
    public void parsesAppleQuickTimeCreationDateWithItsUtcOffset() {
        TimeZone original = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        try {
            MediaDateResolver.DateInfo info =
                    MediaDateResolver.fromQuickTimeCreationDate("2027-01-01T00:15:00+03:00");
            assertNotNull(info);
            assertEquals("QUICKTIME_CREATION_DATE", info.source);
            assertEquals(Instant.parse("2026-12-31T21:15:00Z").toEpochMilli(),
                    info.timestamp);
        } finally {
            TimeZone.setDefault(original);
        }
    }

    @Test
    public void parsesVideoMetadataWithIphoneStyleOffsetAcrossMidnight() {
        TimeZone original = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        try {
            MediaDateResolver.DateInfo info =
                    MediaDateResolver.fromVideoMetadata("2027-01-01T00:15:00+03:00");
            assertNotNull(info);
            assertEquals("VIDEO_METADATA", info.source);
            Calendar value = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
            value.setTimeInMillis(info.timestamp);
            assertEquals(2026, value.get(Calendar.YEAR));
            assertEquals(Calendar.DECEMBER, value.get(Calendar.MONTH));
            assertEquals(31, value.get(Calendar.DAY_OF_MONTH));
            assertEquals(21, value.get(Calendar.HOUR_OF_DAY));
            assertEquals(15, value.get(Calendar.MINUTE));
        } finally {
            TimeZone.setDefault(original);
        }
    }

    @Test
    public void fallbackPrefersFilenameThenWebDavCreatedThenModified() {
        MediaDateResolver.DateInfo filename =
                MediaDateResolver.fromAvailableFallback("VID20250104145310.mp4", 0L, 0L);
        assertNotNull(filename);
        assertEquals("FILENAME_COMPACT_TIMESTAMP", filename.source);

        MediaDateResolver.DateInfo created =
                MediaDateResolver.fromAvailableFallback("video.mp4", 1700000000000L, 1800000000000L);
        assertNotNull(created);
        assertEquals("WEBDAV_CREATED", created.source);
        assertEquals(1700000000000L, created.timestamp);

        MediaDateResolver.DateInfo modified =
                MediaDateResolver.fromAvailableFallback("video.mp4", 0L, 1800000000000L);
        assertNotNull(modified);
        assertEquals("WEBDAV_MODIFIED", modified.source);
        assertEquals(0L, modified.timestamp);

        assertNull(MediaDateResolver.fromAvailableFallback("video.mp4", 0L, 0L));
    }

    @Test
    public void parsesWhatsappDayOnlyNameAtNoon() {
        MediaDateResolver.DateInfo info =
                MediaDateResolver.fromFilename("IMG-20250418-WA0001.jpg");
        assertNotNull(info);
        assertEquals("FILENAME_DATE", info.source);
        Calendar value = Calendar.getInstance();
        value.setTimeInMillis(info.timestamp);
        assertEquals(2025, value.get(Calendar.YEAR));
        assertEquals(Calendar.APRIL, value.get(Calendar.MONTH));
        assertEquals(18, value.get(Calendar.DAY_OF_MONTH));
        assertEquals(12, value.get(Calendar.HOUR_OF_DAY));
    }

    @Test
    public void rejectsClearlyInvalidFutureCameraDate() {
        assertNull(MediaDateResolver.fromFilename("IMG_22020418_170858.jpg"));
    }

    @Test
    public void rejectsMalformedCameraDate() {
        assertNull(MediaDateResolver.fromFilename("IMG_20251344_296199.jpg"));
    }
}
