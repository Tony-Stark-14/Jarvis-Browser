package dev.jarvis.browser;

import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

final class DownloadPolicy {
    static final int MAX_REDIRECT_HOPS = 10;
    private static final int MAX_DATA_URI_LENGTH = 8 * 1024 * 1024;
    private static final Map<String, String> EXTENSION_MIMES;

    static {
        HashMap<String, String> m = new HashMap<>();
        m.put("apk", "application/vnd.android.package-archive");
        m.put("pdf", "application/pdf");
        m.put("zip", "application/zip");
        m.put("gz", "application/gzip");
        m.put("tar", "application/x-tar");
        m.put("json", "application/json");
        m.put("txt", "text/plain");
        m.put("csv", "text/csv");
        m.put("html", "text/html");
        m.put("png", "image/png");
        m.put("jpg", "image/jpeg");
        m.put("jpeg", "image/jpeg");
        m.put("webp", "image/webp");
        m.put("gif", "image/gif");
        m.put("svg", "image/svg+xml");
        m.put("mp3", "audio/mpeg");
        m.put("m4a", "audio/mp4");
        m.put("mp4", "video/mp4");
        m.put("webm", "video/webm");
        EXTENSION_MIMES = Collections.unmodifiableMap(m);
    }

    private DownloadPolicy() {}

    static boolean shouldReopenSession(boolean hasSession, boolean sessionOpen, boolean killed) {
        return !hasSession || !sessionOpen || killed;
    }

    static boolean shouldOpenDownloadsOverlay(boolean hasOpener, boolean hasLoadedPage) {
        return !hasOpener && !hasLoadedPage;
    }

    static boolean shouldAutoCloseChildDownloadTab(boolean hasOpener, boolean hasLoadedPage) {
        return hasOpener && !hasLoadedPage;
    }

    static boolean isRedirectStatus(int statusCode) {
        return statusCode == 301
                || statusCode == 302
                || statusCode == 303
                || statusCode == 307
                || statusCode == 308;
    }

    static String resolveRedirectTarget(
            String currentUrl,
            int statusCode,
            String locationHeader,
            int hopCount
    ) {
        if (!isRedirectStatus(statusCode) || hopCount < 0 || hopCount >= MAX_REDIRECT_HOPS) {
            return null;
        }
        String resolved = Navigation.resolveLocation(currentUrl, locationHeader);
        if (resolved == null) return null;
        String destination = Navigation.resultDestination(resolved);
        return Navigation.allows(destination) ? destination : null;
    }

    static boolean isStreamableDownloadUri(String rawUri) {
        if (rawUri == null) return false;
        String trimmed = rawUri.trim();
        if (trimmed.isEmpty()) return false;
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.startsWith("blob:")) {
            String inner = trimmed.substring(5).trim();
            return Navigation.allows(inner);
        }
        if (lower.startsWith("data:")) {
            if (trimmed.length() > MAX_DATA_URI_LENGTH) return false;
            int comma = trimmed.indexOf(',');
            if (comma <= 5) return false;
            for (int i = 0; i < comma; i++) {
                char c = trimmed.charAt(i);
                if (c <= 0x1f || c == 0x7f) return false;
            }
            return true;
        }
        return Navigation.allows(trimmed);
    }

    static String normalizeMediaStoreMime(String filename, String rawMime) {
        if (filename != null && filename.toLowerCase(Locale.ROOT).endsWith(".apk")) {
            return "application/vnd.android.package-archive";
        }
        String clean = DownloadFilenames.normalizeMime(rawMime);
        if (isValidMimeToken(clean) && !"application/octet-stream".equals(clean)) {
            return clean;
        }
        if (filename != null) {
            int dot = filename.lastIndexOf('.');
            if (dot > 0 && dot < filename.length() - 1) {
                String ext = filename.substring(dot + 1).toLowerCase(Locale.ROOT);
                String mapped = EXTENSION_MIMES.get(ext);
                if (mapped != null) return mapped;
            }
        }
        return "application/octet-stream";
    }

    private static boolean isValidMimeToken(String mime) {
        if (mime == null || mime.isEmpty() || mime.length() > 127) return false;
        int slash = mime.indexOf('/');
        if (slash <= 0 || slash >= mime.length() - 1 || mime.indexOf('/', slash + 1) >= 0) {
            return false;
        }
        for (int i = 0; i < mime.length(); i++) {
            char c = mime.charAt(i);
            if (c <= 0x20 || c >= 0x7f || Character.isWhitespace(c)) return false;
        }
        return true;
    }
}
