package ru.mailcloud.web;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ScreenshotScanBatchPlannerTest {
    private static WebDavClient.MediaFile file(String url, long size) {
        return new WebDavClient.MediaFile(url, url, false, size, 1L, 0L);
    }

    @Test
    public void selectsBoundedBatchAfterSavedCursor() {
        List<WebDavClient.MediaFile> files = Arrays.asList(
                file("a.jpg", 2L), file("b.jpg", 2L),
                file("c.jpg", 3L), file("d.jpg", 3L),
                file("e.jpg", 4L));

        ScreenshotScanBatchPlanner.Batch batch = ScreenshotScanBatchPlanner.nextBatch(
                files, ScreenshotScanBatchPlanner.cursorKey(files.get(1)), 2);

        assertEquals(2, batch.files.size());
        assertEquals("c.jpg", batch.files.get(0).url);
        assertEquals("d.jpg", batch.files.get(1).url);
        assertEquals(1, batch.remainingAfterBatch);
        assertFalse(batch.wrappedToStart);
    }

    @Test
    public void wrapsToBeginningWhenCursorReachedEnd() {
        List<WebDavClient.MediaFile> files = Arrays.asList(
                file("a.jpg", 2L), file("b.jpg", 3L), file("c.jpg", 4L));

        ScreenshotScanBatchPlanner.Batch batch = ScreenshotScanBatchPlanner.nextBatch(
                files, ScreenshotScanBatchPlanner.cursorKey(files.get(2)), 2);

        assertEquals(2, batch.files.size());
        assertEquals("a.jpg", batch.files.get(0).url);
        assertEquals("b.jpg", batch.files.get(1).url);
        assertTrue(batch.wrappedToStart);
    }

    @Test
    public void sortsCursorKeysByNumericSizeThenUrl() {
        List<WebDavClient.MediaFile> files = Arrays.asList(
                file("small.jpg", 9L), file("medium.jpg", 10L), file("large-a.jpg", 100L),
                file("large-b.jpg", 100L));

        ScreenshotScanBatchPlanner.Batch batch = ScreenshotScanBatchPlanner.nextBatch(
                files, ScreenshotScanBatchPlanner.cursorKey(files.get(0)), 2);

        assertEquals("medium.jpg", batch.files.get(0).url);
        assertEquals("large-a.jpg", batch.files.get(1).url);
    }

    @Test
    public void emptyCandidatesOrInvalidLimitReturnEmptyBatch() {
        assertTrue(ScreenshotScanBatchPlanner.nextBatch(null, "", 50).files.isEmpty());
        assertTrue(ScreenshotScanBatchPlanner.nextBatch(
                Arrays.asList(file("a.jpg", 2L)), "", 0).files.isEmpty());
    }
}
