package ru.mailcloud.web;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class CleanupProgressFormatterTest {
    @Test
    public void computesPercentFromCheckedAndRemainingCounts() {
        assertEquals(0, CleanupProgressFormatter.percent(0, 100));
        assertEquals(25, CleanupProgressFormatter.percent(25, 75));
        assertEquals(100, CleanupProgressFormatter.percent(100, 0));
    }

    @Test
    public void clampsInvalidProgressValues() {
        assertEquals(100, CleanupProgressFormatter.percent(-5, 0));
        assertEquals(0, CleanupProgressFormatter.percent(-5, 10));
        assertEquals(50, CleanupProgressFormatter.percent(Integer.MAX_VALUE, Integer.MAX_VALUE));
    }

    @Test
    public void waitsForIndexSyncInsteadOfShowingAnOldDuplicateFailure() {
        assertTrue(CleanupProgressFormatter.shouldWaitForDuplicateIndex(true, true, false, false));
        assertTrue(CleanupProgressFormatter.shouldWaitForDuplicateIndex(true, false, true, false));
        assertFalse(CleanupProgressFormatter.shouldWaitForDuplicateIndex(true, true, false, true));
        assertFalse(CleanupProgressFormatter.shouldWaitForDuplicateIndex(false, true, false, false));
        assertFalse(CleanupProgressFormatter.shouldWaitForDuplicateIndex(true, false, false, false));
    }

    @Test
    public void doesNotCallScreenshotCleanupCompleteWhileImagesRemain() {
        assertEquals("Партия завершена; остались необработанные файлы",
                CleanupProgressFormatter.screenshotCompletionLabel(3819, 0));
        assertEquals("Партия завершена; остались необработанные файлы",
                CleanupProgressFormatter.screenshotCompletionLabel(0, 3));
        assertEquals("Завершено",
                CleanupProgressFormatter.screenshotCompletionLabel(0, 0));
    }

    @Test
    public void distinguishesRunningAndWaitingStates() {
        assertEquals("Выполняется сейчас",
                CleanupProgressFormatter.stateLabel("RUNNING", true, false));
        assertTrue(CleanupProgressFormatter.stateLabel("ENQUEUED", true, false)
                .contains("Wi-Fi"));
        assertTrue(CleanupProgressFormatter.stateLabel("ENQUEUED", true, true)
                .contains("интернету"));
        assertTrue(CleanupProgressFormatter.stateLabel("ENQUEUED", false, false)
                .contains("интернету"));
        assertEquals("Завершено",
                CleanupProgressFormatter.stateLabel("SUCCEEDED", false, false));
        assertEquals("Ошибка",
                CleanupProgressFormatter.stateLabel("FAILED", true, false));
    }
}
