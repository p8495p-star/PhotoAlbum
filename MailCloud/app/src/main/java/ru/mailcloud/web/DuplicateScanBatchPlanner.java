package ru.mailcloud.web;

import java.util.ArrayList;
import java.util.List;

/** Selects a bounded prefix of files whose SHA-256 hashes have not been cached yet. */
final class DuplicateScanBatchPlanner {
    private DuplicateScanBatchPlanner() {
    }

    static <T> ArrayList<T> firstBatch(List<T> candidates, int limit) {
        if (candidates == null || candidates.isEmpty() || limit <= 0) {
            return new ArrayList<>();
        }
        int count = Math.min(candidates.size(), limit);
        return new ArrayList<>(candidates.subList(0, count));
    }
}
