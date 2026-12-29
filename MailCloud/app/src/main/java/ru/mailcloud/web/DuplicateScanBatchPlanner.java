package ru.mailcloud.web;

import java.util.ArrayList;
import java.util.List;

/** Selects a bounded batch while concentrating work on the largest same-size groups. */
final class DuplicateScanBatchPlanner {
    private DuplicateScanBatchPlanner() {
    }

    /**
     * Process the largest groups first. With no cached hash, at least two files
     * from a size group are required; once one hash exists, each new file can
     * be compared against that cached hash alone.
     */
    static <T> ArrayList<T> firstBatchBySizeGroup(
            List<? extends List<T>> candidatesBySize,
            List<Boolean> groupHasCachedHash,
            int limit) {
        ArrayList<T> result = new ArrayList<>();
        if (candidatesBySize == null || candidatesBySize.isEmpty() || limit <= 0) {
            return result;
        }

        ArrayList<Integer> order = new ArrayList<>();
        for (int i = 0; i < candidatesBySize.size(); i++) order.add(i);
        order.sort((left, right) -> {
            List<T> leftGroup = candidatesBySize.get(left);
            List<T> rightGroup = candidatesBySize.get(right);
            int leftSize = leftGroup == null ? 0 : leftGroup.size();
            int rightSize = rightGroup == null ? 0 : rightGroup.size();
            return Integer.compare(rightSize, leftSize);
        });

        for (int groupIndex : order) {
            List<T> group = candidatesBySize.get(groupIndex);
            if (group == null || group.isEmpty()) continue;
            boolean hasCachedHash = groupHasCachedHash != null
                    && groupIndex < groupHasCachedHash.size()
                    && Boolean.TRUE.equals(groupHasCachedHash.get(groupIndex));

            int availableSlots = limit - result.size();
            int take = Math.min(group.size(), availableSlots);
            if (take <= 0) break;
            if (!hasCachedHash && take < 2) continue;
            result.addAll(group.subList(0, take));
            if (result.size() >= limit) break;
        }
        return result;
    }
}
