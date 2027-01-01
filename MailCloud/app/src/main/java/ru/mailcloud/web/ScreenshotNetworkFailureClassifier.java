package ru.mailcloud.web;

import java.io.InterruptedIOException;
import java.net.UnknownHostException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/** Identifies host-resolution failures wrapped by HTTP/client exceptions. */
final class ScreenshotNetworkFailureClassifier {
    private ScreenshotNetworkFailureClassifier() {
    }

    static boolean isResourceMissingFailure(Throwable failure) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable current = failure; current != null && visited.add(current);
             current = current.getCause()) {
            if (current instanceof WebDavClient.RemoteResourceNotFoundException) return true;
        }
        return false;
    }

    static boolean isTransportUnavailableFailure(Throwable failure) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable current = failure; current != null && visited.add(current);
             current = current.getCause()) {
            if (current instanceof UnknownHostException
                    || current instanceof java.net.SocketException
                    || current instanceof java.net.ConnectException
                    || current instanceof java.net.NoRouteToHostException
                    || current instanceof java.net.SocketTimeoutException
                    || current instanceof java.io.InterruptedIOException) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns true only for explicit task/thumbnail cancellation.
     * SocketTimeoutException is also an InterruptedIOException; its timeout
     * must remain visible as a real network failure unless the task was stopped.
     */
    static boolean isExpectedCancellation(Throwable failure, boolean threadInterrupted) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable current = failure; current != null && visited.add(current);
             current = current.getCause()) {
            if (!(current instanceof InterruptedIOException)) continue;
            String message = current.getMessage();
            if (threadInterrupted
                    || "Фоновая задача остановлена.".equals(message)
                    || "Поиск дублей остановлен.".equals(message)
                    || "Фоновый поиск дублей остановлен.".equals(message)
                    || "Загрузка метаданных отменена.".equals(message)
                    || "Загрузка метаданных прервана.".equals(message)) {
                return true;
            }
        }
        return false;
    }

    static boolean isNameResolutionFailure(Throwable failure) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable current = failure; current != null && visited.add(current);
             current = current.getCause()) {
            if (current instanceof UnknownHostException) return true;
        }
        return false;
    }
}
