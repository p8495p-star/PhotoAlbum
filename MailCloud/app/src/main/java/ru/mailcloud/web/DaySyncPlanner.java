package ru.mailcloud.web;

import java.io.IOException;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

final class DaySyncPlanner {
    private DaySyncPlanner() {
    }

    static ArrayList<String> prioritizeVisibleUrls(
            List<String> visibleUrls, List<String> allCachedUrls) {
        LinkedHashSet<String> ordered = new LinkedHashSet<>();
        if (visibleUrls != null) {
            for (String url : visibleUrls) {
                if (url != null && !url.trim().isEmpty()) ordered.add(url);
            }
        }
        if (allCachedUrls != null) {
            for (String url : allCachedUrls) {
                if (url != null && !url.trim().isEmpty()) ordered.add(url);
            }
        }
        return new ArrayList<>(ordered);
    }

    static LinkedHashMap<String, ArrayList<String>> groupUrlsByParent(
            List<String> resourceUrls, String webDavRoot) throws IOException {
        LinkedHashMap<String, ArrayList<String>> groups = new LinkedHashMap<>();
        if (resourceUrls == null) return groups;
        for (String resourceUrl : resourceUrls) {
            if (resourceUrl == null || resourceUrl.trim().isEmpty()) continue;
            String parent = parentFolderUrl(resourceUrl, webDavRoot);
            ArrayList<String> urls = groups.get(parent);
            if (urls == null) {
                urls = new ArrayList<>();
                groups.put(parent, urls);
            }
            urls.add(resourceUrl);
        }
        return groups;
    }

    static String parentFolderUrl(String resourceUrl, String webDavRoot) throws IOException {
        try {
            URL resource = new URL(resourceUrl);
            URL root = new URL(webDavRoot);
            String rootPath = root.getPath();
            if (!rootPath.endsWith("/")) rootPath += "/";

            if (!"https".equalsIgnoreCase(resource.getProtocol())
                    || !resource.getHost().equalsIgnoreCase(root.getHost())
                    || resource.getPort() != root.getPort()
                    || !resource.getPath().startsWith(rootPath)) {
                throw new IOException("Ресурс находится вне корня WebDAV.");
            }

            String path = resource.getPath();
            int lastSlash = path.lastIndexOf('/');
            if (lastSlash < rootPath.length() - 1) {
                throw new IOException("Не удалось определить родительскую папку файла.");
            }
            String parentPath = path.substring(0, lastSlash + 1);
            URL parent = new URL(resource.getProtocol(), resource.getHost(),
                    resource.getPort(), parentPath);
            return parent.toExternalForm();
        } catch (IOException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IOException("Некорректный адрес WebDAV-файла.", exception);
        }
    }

    static ArrayList<String> findMissingUrls(
            List<String> cachedUrls, Set<String> remoteUrls) {
        ArrayList<String> missing = new ArrayList<>();
        Set<String> normalizedRemote = new HashSet<>();
        if (remoteUrls != null) {
            for (String url : remoteUrls) {
                if (url != null) normalizedRemote.add(normalizeResourceUrl(url));
            }
        }
        if (cachedUrls != null) {
            for (String url : cachedUrls) {
                if (url != null && !normalizedRemote.contains(normalizeResourceUrl(url))) {
                    missing.add(url);
                }
            }
        }
        return missing;
    }

    private static String normalizeResourceUrl(String value) {
        try {
            URL url = new URL(value);
            String path = url.getPath();
            while (path.length() > 1 && path.endsWith("/")) {
                path = path.substring(0, path.length() - 1);
            }
            return new URL(url.getProtocol(), url.getHost(), url.getPort(), path).toExternalForm();
        } catch (Exception ignored) {
            return value;
        }
    }
}
