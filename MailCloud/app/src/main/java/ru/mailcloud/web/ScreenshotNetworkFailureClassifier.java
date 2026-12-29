package ru.mailcloud.web;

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

    static boolean isNameResolutionFailure(Throwable failure) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable current = failure; current != null && visited.add(current);
             current = current.getCause()) {
            if (current instanceof UnknownHostException) return true;
        }
        return false;
    }
}
