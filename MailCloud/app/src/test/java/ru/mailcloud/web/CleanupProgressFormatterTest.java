package ru.mailcloud.web;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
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
        assertEquals(100, CleanupProgressFormatter.percent(Integer.MAX_VALUE, Integer.MAX_VALUE));
    }

    @Test
    public void distinguishesRunningAndWaitingStates() {
        assertEquals("Выполняется сейчас",
                CleanupProgressFormatter.stateLabel("RUNNING", true));
        assertTrue(CleanupProgressFormatter.stateLabel("ENQUEUED", true)
                .contains("Wi-Fi"));
        assertTrue(CleanupProgressFormatter.stateLabel("ENQUEUED", false)
                .contains("интернета"));
        assertEquals("Завершено",
                CleanupProgressFormatter.stateLabel("SUCCEEDED", false));
        assertEquals("Ошибка",
                CleanupProgressFormatter.stateLabel("FAILED", true));
    }
}
