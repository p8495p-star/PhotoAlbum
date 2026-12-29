package ru.mailcloud.web;

import java.util.ArrayList;
import java.util.List;

/** Selects a bounded prefix of unhashed files without splitting new size groups into singletons. */
final class DuplicateScanBatchPlanner {
    private DuplicateScanBatchPlanner() {
    }

    /**
     * When a size group has no known hash yet, take two files together so their
     * contents can be compared in this batch. If a size group already has a
     * cached hash, each new file can be compared against that known hash alone.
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

            int step = hasCachedHash ? 1 : 2;
            for (int index = 0; index + step <= group.size(); index += step) {
                if (result.size() + step > limit) return result;
                result.addAll(group.subList(index, index + step));
            }
        }
        return result;
    }
}
