package ru.mailcloud.web;

import java.util.ArrayList;
import java.util.List;

/** Selects a bounded batch while concentrating work on the largest same-size groups. */
final class DuplicateScanBatchPlanner {
    private DuplicateScanBatchPlanner() {
    }

    /**
     * Processes the largest candidate groups first. With no cached hash, at
     * least two files from a size group are required; taking a full batch from
     * one large group is substantially more useful than hashing pairs scattered
     * across dozens of unrelated size groups. Once hashes exist, one new file
     * can be compared against the cached hashes from that group.
     */
    static <T> ArrayList<T> firstBatchBySizeGroup(
            List<? extends List<T>> candidatesBySize,
            List<Boolean> groupHasCachedHash,
            int limit) {
        ArrayList<T> result = new ArrayList<>();
        if (candidatesBySize == null || candidatesBySize.isEmpty() || limit <= 0) {
            return result;
        }

        for (int groupIndex = 0; groupIndex < candidatesBySize.size(); groupIndex++) {
            List<T> group = candidatesBySize.get(groupIndex);
            if (group == null || group.isEmpty()) continue;
            boolean hasCachedHash = groupHasCachedHash != null
                    && groupIndex < groupHasCachedHash.size()
                    && Boolean.TRUE.equals(groupHasCachedHash.get(groupIndex));

            int availableSlots = limit - result.size();
            int take = Math.min(group.size(), availableSlots);
            if (take <= 0) break;
            if (!hasCachedHash && take < 2) {
                // Leave one slot unused rather than waste a network request on
                // a file which cannot be compared with anything in this batch.
                continue;
            }
            result.addAll(group.subList(0, take));
            if (result.size() >= limit) break;
        }
        return result;
    }
}
