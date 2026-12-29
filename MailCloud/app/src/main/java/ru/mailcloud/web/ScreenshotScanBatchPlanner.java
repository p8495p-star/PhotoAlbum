package ru.mailcloud.web;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Selects a small, resumable screenshot metadata batch.
 * Candidates are supplied in the database's stable order: size ASC, URL ASC.
 */
final class ScreenshotScanBatchPlanner {
    static final class Batch {
        final List<WebDavClient.MediaFile> files;
        final int startIndex;
        final int endIndex;
        final int remainingAfterBatch;
        final boolean wrappedToStart;

        Batch(List<WebDavClient.MediaFile> files, int startIndex, int endIndex,
              int remainingAfterBatch, boolean wrappedToStart) {
            this.files = files;
            this.startIndex = startIndex;
            this.endIndex = endIndex;
            this.remainingAfterBatch = remainingAfterBatch;
            this.wrappedToStart = wrappedToStart;
        }
    }

    private ScreenshotScanBatchPlanner() {
    }

    static String cursorKey(WebDavClient.MediaFile item) {
        if (item == null) return "";
        long size = Math.max(0L, item.size);
        return String.format(Locale.ROOT, "%019d", size) + "\t"
                + (item.url == null ? "" : item.url);
    }

    static Batch nextBatch(List<WebDavClient.MediaFile> candidates, String cursor, int limit) {
        if (candidates == null || candidates.isEmpty() || limit <= 0) {
            return new Batch(Collections.emptyList(), 0, 0, 0, false);
        }

        int start = 0;
        boolean wrapped = false;
        if (cursor != null && !cursor.isEmpty()) {
            while (start < candidates.size()
                    && cursorKey(candidates.get(start)).compareTo(cursor) <= 0) {
                start++;
            }
            if (start >= candidates.size()) {
                // All remaining candidates have already been passed in this cycle.
                // Start a new cycle so transient failures can be retried.
                start = 0;
                wrapped = true;
            }
        }

        int end = Math.min(candidates.size(), start + limit);
        ArrayList<WebDavClient.MediaFile> batch =
                new ArrayList<>(candidates.subList(start, end));
        return new Batch(batch, start, end, candidates.size() - end, wrapped);
    }
}
