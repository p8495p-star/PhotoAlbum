package ru.mailcloud.web;

import java.io.EOFException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.Locale;

/** Retry transient WebDAV connectivity faults without restarting the foreground Worker. */
final class NetworkRetryPolicy {
    static final int MAX_CONSECUTIVE_FAILURES = 8;
    private static final long INITIAL_DELAY_MILLIS = 15_000L;
    private static final long MAX_DELAY_MILLIS = 120_000L;

    private NetworkRetryPolicy() {
    }

    static boolean isTransientNetworkFailure(Throwable error) {
        int depth = 0;
        for (Throwable current = error; current != null && depth < 20;
             current = current.getCause(), depth++) {
            if (current instanceof SocketTimeoutException
                    || current instanceof UnknownHostException
                    || current instanceof ConnectException
                    || current instanceof NoRouteToHostException
                    || current instanceof SocketException
                    || current instanceof EOFException) {
                return true;
            }

            if (!(current instanceof IOException)) continue;
            String message = current.getMessage();
            if (message == null) continue;
            String normalized = message.toLowerCase(Locale.ROOT);
            if (normalized.contains("unexpected end of stream")
                    || normalized.contains("failed to connect")
                    || normalized.contains("unable to resolve host")
                    || normalized.contains("no address associated with hostname")
                    || normalized.contains("connection reset")
                    || normalized.contains("software caused connection abort")
                    || normalized.contains("network is unreachable")
                    || normalized.contains("temporarily unavailable")
                    || normalized.contains("http 408")
                    || normalized.contains("http 425")
                    || normalized.contains("http 429")
                    || normalized.contains("http 500")
                    || normalized.contains("http 502")
                    || normalized.contains("http 503")
                    || normalized.contains("http 504")) {
                return true;
            }
        }
        return false;
    }

    static long retryDelayMillis(int consecutiveFailure) {
        int exponent = Math.max(0, Math.min(20, consecutiveFailure - 1));
        long delay = INITIAL_DELAY_MILLIS;
        for (int i = 0; i < exponent && delay < MAX_DELAY_MILLIS; i++) {
            delay = Math.min(MAX_DELAY_MILLIS, delay * 2L);
        }
        return delay;
    }
}
