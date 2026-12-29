package ru.mailcloud.web;

final class SelectedDaySyncGate {
    private SelectedDaySyncGate() {
    }

    static boolean shouldWait(
            int level,
            boolean folderNavigationMode,
            boolean connected,
            String dayKey,
            String completedDayKey,
            boolean syncQueued) {
        if (folderNavigationMode || level != 3 || !connected
                || dayKey == null || dayKey.trim().isEmpty()) {
            return false;
        }
        return syncQueued || !dayKey.equals(completedDayKey);
    }
}
