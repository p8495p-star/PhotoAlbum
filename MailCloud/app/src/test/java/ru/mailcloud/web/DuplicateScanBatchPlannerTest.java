package ru.mailcloud.web;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class DuplicateScanBatchPlannerTest {
    private static List<String> makeValues(String prefix, int count) {
        ArrayList<String> values = new ArrayList<>();
        for (int i = 0; i < count; i++) values.add(prefix + i);
        return values;
    }

    @Test
    public void takesFiftyFromTheLargestCandidateGroupFirst() {
        List<List<String>> groups = Arrays.asList(
                Arrays.asList("small-a1", "small-a2"),
                makeValues("large-", 1300),
                Arrays.asList("small-b1", "small-b2"));
        List<Boolean> cached = Arrays.asList(false, false, false);

        ArrayList<String> first = DuplicateScanBatchPlanner.firstBatchBySizeGroup(groups, cached, 50);

        assertEquals(50, first.size());
        assertEquals("large-0", first.get(0));
        assertEquals("large-49", first.get(49));
    }

    @Test
    public void takesWholeUsefulGroupInsteadOfOnlyTwoFiles() {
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
    public void doesNotTakeSingleUncachedFileWhenOnlyOneSlotRemains() {
        List<List<String>> groups = Arrays.asList(
                Arrays.asList("known-a", "known-b"),
                Arrays.asList("new-b1", "new-b2"));
        List<Boolean> cached = Arrays.asList(true, false);

        ArrayList<String> first = DuplicateScanBatchPlanner.firstBatchBySizeGroup(groups, cached, 3);

        assertEquals(Arrays.asList("known-a", "known-b"), first);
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
