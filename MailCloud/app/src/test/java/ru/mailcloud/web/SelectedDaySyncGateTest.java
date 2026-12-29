package ru.mailcloud.web;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SelectedDaySyncGateTest {
    @Test
    public void waitsBeforeOpeningAnUnsyncedDay() {
        assertTrue(SelectedDaySyncGate.shouldWait(
                3, false, true, "2026-12-29", null, false));
    }

    @Test
    public void doesNotWaitAfterTheSameDayHasBeenSynchronized() {
        assertFalse(SelectedDaySyncGate.shouldWait(
                3, false, true, "2026-12-29", "2026-12-29", false));
    }

    @Test
    public void keepsWaitingWhileThatDayIsAlreadyBeingSynchronized() {
        assertTrue(SelectedDaySyncGate.shouldWait(
                3, false, true, "2026-12-29", "2026-12-29", true));
    }

    @Test
    public void bypassesSyncForOtherCalendarLevels() {
        assertFalse(SelectedDaySyncGate.shouldWait(
                2, false, true, "2026-12-29", null, false));
    }

    @Test
    public void bypassesSyncInFolderNavigation() {
        assertFalse(SelectedDaySyncGate.shouldWait(
                3, true, true, "2026-12-29", null, false));
    }

    @Test
    public void allowsCachedDayWhenCloudIsNotConnected() {
        assertFalse(SelectedDaySyncGate.shouldWait(
                3, false, false, "2026-12-29", null, false));
    }
}
