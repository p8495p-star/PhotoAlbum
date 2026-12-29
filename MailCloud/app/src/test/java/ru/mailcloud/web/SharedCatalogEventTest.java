package ru.mailcloud.web;

import org.json.JSONException;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class SharedCatalogEventTest {
    @Test
    public void upsertEventRoundTripsAllMediaFields() throws Exception {
        WebDavClient.MediaFile media = new WebDavClient.MediaFile(
                "https://webdav.cloud.mail.ru/Photos/IMG_001.HEIC",
                "IMG_001.HEIC", false, 24576L,
                1767000000000L, 1766900000000L, 1767000000000L, "EXIF");
        SharedCatalogEvent event = SharedCatalogEvent.upsert("device-a", media).withSequence(17L);

        SharedCatalogEvent decoded = SharedCatalogEvent.fromJson(event.toJson().toString());

        assertEquals("device-a", decoded.deviceId);
        assertEquals(17L, decoded.sequence);
        assertEquals(SharedCatalogEvent.UPSERT, decoded.operation);
        assertEquals(media.url, decoded.url);
        assertEquals(media.name, decoded.name);
        assertEquals(media.size, decoded.size);
        assertEquals(media.dateTaken, decoded.dateTaken);
        assertEquals("EXIF", decoded.dateSource);
    }

    @Test
    public void deleteEventKeepsTombstoneMetadata() throws Exception {
        SharedCatalogEvent event = SharedCatalogEvent.delete(
                "device-b", "https://webdav.cloud.mail.ru/a.jpg", 123L, 456L).withSequence(3L);
        SharedCatalogEvent decoded = SharedCatalogEvent.fromJson(event.toJson().toString());

        assertEquals(SharedCatalogEvent.DELETE, decoded.operation);
        assertEquals(123L, decoded.size);
        assertEquals(456L, decoded.modifiedAt);
    }

    @Test
    public void metadataEventsRoundTripWithoutMediaPayload() throws Exception {
        SharedCatalogEvent rotation = SharedCatalogEvent.rotation(
                "device-a", "https://webdav.cloud.mail.ru/a.jpg", 450, 99L, 10L).withSequence(9L);
        SharedCatalogEvent decodedRotation =
                SharedCatalogEvent.fromJson(rotation.toJson().toString());
        assertEquals(Integer.valueOf(90), decodedRotation.rotationDegrees);

        SharedCatalogEvent screenshot = SharedCatalogEvent.screenshot(
                "device-a", "https://webdav.cloud.mail.ru/a.jpg", true, 99L, 10L);
        assertTrue(SharedCatalogEvent.fromJson(
                screenshot.withSequence(10L).toJson().toString()).screenshot);

        SharedCatalogEvent hash = SharedCatalogEvent.hash(
                "device-a", "https://webdav.cloud.mail.ru/a.jpg", "abc123", 99L, 10L);
        assertEquals("abc123", SharedCatalogEvent.fromJson(
                hash.withSequence(11L).toJson().toString()).sha256);

        WebDavClient.MediaFile datedMedia = new WebDavClient.MediaFile(
                "https://webdav.cloud.mail.ru/a.jpg", "a.jpg", false, 120L,
                20L, 30L, 40L, "MANUAL");
        SharedCatalogEvent date = SharedCatalogEvent.date("device-a", datedMedia);
        SharedCatalogEvent decodedDate =
                SharedCatalogEvent.fromJson(date.withSequence(12L).toJson().toString());
        assertEquals(SharedCatalogEvent.DATE, decodedDate.operation);
        assertEquals(30L, decodedDate.dateTaken);
        assertEquals(20L, decodedDate.modifiedAt);
        assertEquals("MANUAL", decodedDate.dateSource);
    }

    @Test
    public void screenshotBatchRoundTripsPositiveAndNegativeClassifications() throws Exception {
        java.util.List<SharedCatalogEvent.ScreenshotResult> items = java.util.Arrays.asList(
                new SharedCatalogEvent.ScreenshotResult(
                        "https://webdav.cloud.mail.ru/a.png", 100L, 10L, true),
                new SharedCatalogEvent.ScreenshotResult(
                        "https://webdav.cloud.mail.ru/b.jpg", 200L, 20L, false));
        SharedCatalogEvent event = SharedCatalogEvent.screenshotBatch("device-a", items)
                .withSequence(21L);

        SharedCatalogEvent decoded =
                SharedCatalogEvent.fromJson(event.toJson().toString());

        assertEquals(SharedCatalogEvent.SCREENSHOT_BATCH, decoded.operation);
        assertEquals(2, decoded.screenshotResults.size());
        assertTrue(decoded.screenshotResults.get(0).screenshot);
        assertFalse(decoded.screenshotResults.get(1).screenshot);
        assertEquals("https://webdav.cloud.mail.ru/b.jpg",
                decoded.screenshotResults.get(1).url);
        assertEquals(20L, decoded.screenshotResults.get(1).modifiedAt);
    }

    @Test
    public void screenshotBatchRoundTripsPositiveAndNegativeClassifications() throws Exception {
        java.util.List<SharedCatalogEvent.ScreenshotResult> items = java.util.Arrays.asList(
                new SharedCatalogEvent.ScreenshotResult(
                        "https://webdav.cloud.mail.ru/a.png", 100L, 10L, true),
                new SharedCatalogEvent.ScreenshotResult(
                        "https://webdav.cloud.mail.ru/b.jpg", 200L, 20L, false));
        SharedCatalogEvent event = SharedCatalogEvent.screenshotBatch("device-a", items)
                .withSequence(21L);

        SharedCatalogEvent decoded =
                SharedCatalogEvent.fromJson(event.toJson().toString());

        assertEquals(SharedCatalogEvent.SCREENSHOT_BATCH, decoded.operation);
        assertEquals(2, decoded.screenshotResults.size());
        assertTrue(decoded.screenshotResults.get(0).screenshot);
        assertFalse(decoded.screenshotResults.get(1).screenshot);
        assertEquals("https://webdav.cloud.mail.ru/b.jpg",
                decoded.screenshotResults.get(1).url);
        assertEquals(20L, decoded.screenshotResults.get(1).modifiedAt);
    }

    @Test
    public void rejectsUnknownOperationsAndBadSequence() throws Exception {
        String valid = SharedCatalogEvent.delete(
                "device-a", "https://webdav.cloud.mail.ru/a.jpg", 1L, 2L)
                .withSequence(1L).toJson().toString();
        String badOp = valid.replace("DELETE", "DELETE_ALL");
        try {
            SharedCatalogEvent.fromJson(badOp);
            throw new AssertionError("Unknown operation must be rejected.");
        } catch (JSONException expected) { }
        String badSequence = valid.replace("\"sequence\":1", "\"sequence\":0");
        try {
            SharedCatalogEvent.fromJson(badSequence);
            throw new AssertionError("Zero sequence must be rejected.");
        } catch (JSONException expected) { }
    }

    @Test
    public void sequenceBucketsAreStableAtBoundaries() {
        assertEquals(0L, SharedCatalogEvent.bucketForSequence(1L));
        assertEquals(0L, SharedCatalogEvent.bucketForSequence(1000L));
        assertEquals(1L, SharedCatalogEvent.bucketForSequence(1001L));
        assertEquals("00000001", SharedCatalogEvent.bucketName(1L));
        assertEquals("00000000000000000001.json",
                SharedCatalogEvent.eventFileName(1L));
    }
}
