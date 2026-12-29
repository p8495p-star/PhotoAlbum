package ru.mailcloud.web;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class DuplicateScanBatchPlannerTest {
    @Test
    public void takesAtMostFiftyFilesForOneHashBatch() {
        List<WebDavClient.MediaFile> candidates = new ArrayList<>();
        for (int i = 0; i < 1300; i++) {
            candidates.add(new WebDavClient.MediaFile(
                    "https://cloud.example/" + i + ".jpg", "IMG_" + i + ".jpg",
                    false, 1024, 1000L + i, 1000L + i));
        }

        ArrayList<WebDavClient.MediaFile> first =
                DuplicateScanBatchPlanner.firstBatch(candidates, 50);

        assertEquals(50, first.size());
        assertTrue(candidates.size() - first.size() > 0);
    }

    @Test
    public void doesNotChangeSourceListWhenTakingBatch() {
        List<String> values = new ArrayList<>();
        for (int i = 0; i < 80; i++) values.add("file-" + i);

        ArrayList<String> batch = DuplicateScanBatchPlanner.firstBatch(values, 50);

        assertEquals(50, batch.size());
        assertEquals(80, values.size());
        assertEquals("file-0", batch.get(0));
        assertEquals("file-49", batch.get(49));
    }

    @Test
    public void emptyOrNonPositiveLimitsReturnEmptyBatch() {
        assertTrue(DuplicateScanBatchPlanner.firstBatch(null, 50).isEmpty());
        assertTrue(DuplicateScanBatchPlanner.firstBatch(new ArrayList<String>(), 50).isEmpty());
        assertTrue(DuplicateScanBatchPlanner.firstBatch(java.util.Arrays.asList("a", "b"), 0).isEmpty());
    }
}
