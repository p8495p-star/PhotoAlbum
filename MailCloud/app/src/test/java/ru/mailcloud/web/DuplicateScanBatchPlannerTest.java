package ru.mailcloud.web;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class DuplicateScanBatchPlannerTest {
    @Test
    public void takesAtMostFiftyFilesForOneHashBatch() {
        List<List<String>> groups = new ArrayList<>();
        List<Boolean> cached = new ArrayList<>();
        for (int i = 0; i < 1300; i += 2) {
            groups.add(Arrays.asList("file-" + i, "file-" + (i + 1)));
            cached.add(false);
        }

        ArrayList<String> first = DuplicateScanBatchPlanner.firstBatchBySizeGroup(groups, cached, 50);

        assertEquals(50, first.size());
        assertTrue(first.size() <= 50);
    }

    @Test
    public void keepsUncachedFilesTogetherInPairs() {
        List<List<String>> groups = Arrays.asList(
                Arrays.asList("a1", "a2", "a3", "a4"),
                Arrays.asList("b1", "b2", "b3"));
        List<Boolean> cached = Arrays.asList(false, false);

        ArrayList<String> first = DuplicateScanBatchPlanner.firstBatchBySizeGroup(groups, cached, 4);

        assertEquals(Arrays.asList("a1", "a2", "a3", "a4"), first);
    }

    @Test
    public void comparesSingleUnknownFileAgainstExistingCachedHash() {
        List<List<String>> groups = Arrays.asList(
                Arrays.asList("new-1", "new-2", "new-3"));
        List<Boolean> cached = Arrays.asList(true);

        ArrayList<String> first = DuplicateScanBatchPlanner.firstBatchBySizeGroup(groups, cached, 2);

        assertEquals(Arrays.asList("new-1", "new-2"), first);
    }

    @Test
    public void doesNotSplitPairWhenOnlyOneSlotRemains() {
        List<List<String>> groups = Arrays.asList(
                Arrays.asList("known-a"),
                Arrays.asList("new-b1", "new-b2"));
        List<Boolean> cached = Arrays.asList(true, false);

        ArrayList<String> first = DuplicateScanBatchPlanner.firstBatchBySizeGroup(groups, cached, 2);

        assertEquals(1, first.size());
        assertEquals("known-a", first.get(0));
    }

    @Test
    public void emptyOrNonPositiveLimitsReturnEmptyBatch() {
        assertTrue(DuplicateScanBatchPlanner.firstBatchBySizeGroup(null, null, 50).isEmpty());
        assertTrue(DuplicateScanBatchPlanner.firstBatchBySizeGroup(
                new ArrayList<List<String>>(), null, 50).isEmpty());
        assertTrue(DuplicateScanBatchPlanner.firstBatchBySizeGroup(
                Arrays.asList(Arrays.asList("a", "b")), Arrays.asList(false), 0).isEmpty());
    }
}
