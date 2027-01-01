package ru.mailcloud.web;

/** Shared labels and percentage formatting for background cleanup status. */
final class CleanupProgressFormatter {
    private CleanupProgressFormatter() {
    }

    static int percent(int completed, int remaining) {
        long safeCompleted = Math.max(0L, completed);
        long safeRemaining = Math.max(0L, remaining);
        long total = safeCompleted + safeRemaining;
        if (total <= 0L) return 100;
        return (int) Math.max(0L, Math.min(100L, safeCompleted * 100L / total));
    }

    static String stateLabel(String state, boolean duplicate, boolean allowMobileNetwork) {
        if ("RUNNING".equals(state)) return "Выполняется сейчас";
        if ("ENQUEUED".equals(state)) {
            return duplicate && !allowMobileNetwork
                    ? "Ожидает Wi-Fi без тарификации или свободной очереди"
                    : "Ожидает подключения к интернету или свободной очереди";
        }
        if ("BLOCKED".equals(state)) return "Ожидает завершения предыдущей фоновой задачи";
        if ("SUCCEEDED".equals(state)) return "Завершено";
        if ("FAILED".equals(state)) return "Ошибка";
        if ("CANCELLED".equals(state)) return "Остановлено";
        return "Состояние неизвестно";
    }

    static boolean shouldWaitForDuplicateIndex(boolean duplicate,
                                                boolean automaticIndexSyncScheduled,
                                                boolean foregroundIndexScanInProgress,
                                                boolean hasActiveWork) {
        return duplicate
                && (automaticIndexSyncScheduled || foregroundIndexScanInProgress)
                && !hasActiveWork;
    }

    static String screenshotCompletionLabel(int remainingToClassify, int remainingToDelete) {
        return remainingToClassify > 0 || remainingToDelete > 0
                ? "Партия завершена; остались необработанные файлы"
                : "Завершено";
    }

    static String stageLabel(String stage) {
        if ("preparing".equals(stage)) return "Подготовка индекса";
        if ("hashing".equals(stage)) return "Проверка SHA-256";
        if ("classifying".equals(stage)) return "Определение скриншотов по метаданным";
        if ("classifying_and_deleting".equals(stage)) return "Проверка и безопасная очистка";
        if ("batch_finished".equals(stage)) return "Партия завершена; готовится следующая";
        if ("deleting".equals(stage)) return "Проверка и перемещение подтверждённых копий";
        if ("waiting_for_cleanup_queue".equals(stage)) return "Ожидает очереди очистки скриншотов";
        if ("waiting_for_network_retry".equals(stage)) return "Ожидает восстановления соединения с Mail.ru";
        if ("network_unavailable".equals(stage)) return "Не удалось восстановить соединение с Mail.ru";
        if ("interrupted".equals(stage)) return "Остановлено";
        if ("waiting_for_app_foreground".equals(stage)) return "Ожидает запуска из открытого приложения";
        if ("stalled".equals(stage)) return "Остановлено: нет прогресса";
        if ("completed".equals(stage)) return "Завершение";
        return stage;
    }
}
