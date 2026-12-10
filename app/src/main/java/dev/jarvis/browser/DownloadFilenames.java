package dev.jarvis.browser;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class DownloadFilenames {
    private static final int MAX_NAME_LENGTH = 160;
    private static final Map<String, String> MIME_EXTENSIONS;

    static {
        HashMap<String, String> m = new HashMap<>();
        m.put("application/vnd.android.package-archive", ".apk");
        m.put("application/pdf", ".pdf");
        m.put("application/zip", ".zip");
        m.put("application/x-zip-compressed", ".zip");
        m.put("application/gzip", ".gz");
        m.put("application/x-gzip", ".gz");
        m.put("application/x-tar", ".tar");
        m.put("application/json", ".json");
        m.put("application/msword", ".doc");
        m.put("application/vnd.openxmlformats-officedocument.wordprocessingml.document", ".docx");
        m.put("application/vnd.ms-excel", ".xls");
        m.put("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", ".xlsx");
        m.put("text/plain", ".txt");
        m.put("text/csv", ".csv");
        m.put("text/html", ".html");
        m.put("image/png", ".png");
        m.put("image/jpeg", ".jpg");
        m.put("image/jpg", ".jpg");
        m.put("image/webp", ".webp");
        m.put("image/gif", ".gif");
        m.put("image/svg+xml", ".svg");
        m.put("audio/mpeg", ".mp3");
        m.put("audio/mp4", ".m4a");
        m.put("video/mp4", ".mp4");
        m.put("video/webm", ".webm");
        MIME_EXTENSIONS = Collections.unmodifiableMap(m);
    }

    private DownloadFilenames() {}

    static String resolveFilename(String contentDisposition, String url, String mimeType) {
        String candidate = parseContentDisposition(contentDisposition);
        String name = sanitizeFilename(candidate);
        if (name == null) {
            name = sanitizeFilename(filenameFromUrl(url));
        }
        if (name == null) {
            name = "download";
        }
        if (!hasExtension(name)) {
            name = clampLength(name + inferExtension(mimeType));
        }
        return name;
    }

    static String headerIgnoreCase(Map<String, String> headers, String targetName) {
        if (headers == null || targetName == null) return null;
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (targetName.equalsIgnoreCase(entry.getKey())) {
                return entry.getValue();
            }
        }
        return null;
    }

    static String inferExtension(String mimeType) {
        String normalized = normalizeMime(mimeType);
        if (normalized != null) {
            String known = MIME_EXTENSIONS.get(normalized);
            if (known != null) return known;
        }
        return ".bin";
    }

    static String normalizeMime(String mimeType) {
        if (mimeType == null) return null;
        int semi = mimeType.indexOf(';');
        String base = (semi >= 0 ? mimeType.substring(0, semi) : mimeType).trim().toLowerCase(Locale.ROOT);
        return base.isEmpty() ? null : base;
    }

    static String sanitizeFilename(String raw) {
        if (raw == null) return null;
        int lastSlash = Math.max(raw.lastIndexOf('/'), raw.lastIndexOf('\\'));
        String tail = lastSlash >= 0 ? raw.substring(lastSlash + 1) : raw;

        StringBuilder cleaned = new StringBuilder(tail.length());
        for (int i = 0; i < tail.length(); i++) {
            char c = tail.charAt(i);
            if (c < 0x20 || c == 0x7f) continue;
            if (c == '/' || c == '\\' || c == ':' || c == '*' || c == '?'
                    || c == '"' || c == '<' || c == '>' || c == '|') {
                cleaned.append('_');
            } else {
                cleaned.append(c);
            }
        }
        String result = cleaned.toString().trim();
        while (result.contains("..")) {
            result = result.replace("..", "");
        }
        while (result.startsWith(".")) {
            result = result.substring(1).trim();
        }
        while (result.endsWith(".")) {
            result = result.substring(0, result.length() - 1).trim();
        }
        if (result.isEmpty()) return null;
        return clampLength(result);
    }

    private static String parseContentDisposition(String header) {
        if (header == null || header.trim().isEmpty()) return null;
        String starValue = null;
        String plainValue = null;
        for (String param : splitParams(header)) {
            int eq = param.indexOf('=');
            if (eq <= 0) continue;
            String key = param.substring(0, eq).trim().toLowerCase(Locale.ROOT);
            String val = param.substring(eq + 1).trim();
            if ("filename*".equals(key)) {
                starValue = decodeRfc5987(unquote(val));
            } else if ("filename".equals(key) && plainValue == null) {
                plainValue = unquote(val);
            }
        }
        if (starValue != null && !starValue.trim().isEmpty()) return starValue;
        return plainValue;
    }

    private static List<String> splitParams(String header) {
        ArrayList<String> parts = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        boolean escape = false;
        for (int i = 0; i < header.length(); i++) {
            char c = header.charAt(i);
            if (escape) {
                current.append(c);
                escape = false;
            } else if (c == '\\' && inQuotes) {
                current.append(c);
                escape = true;
            } else if (c == '"') {
                inQuotes = !inQuotes;
                current.append(c);
            } else if (c == ';' && !inQuotes) {
                parts.add(current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        if (current.length() > 0) parts.add(current.toString());
        return parts;
    }

    private static String unquote(String val) {
        if (val.length() >= 2 && val.startsWith("\"") && val.endsWith("\"")) {
            String inner = val.substring(1, val.length() - 1);
            StringBuilder out = new StringBuilder(inner.length());
            for (int i = 0; i < inner.length(); i++) {
                char c = inner.charAt(i);
                if (c == '\\' && i + 1 < inner.length()) {
                    out.append(inner.charAt(++i));
                } else {
                    out.append(c);
                }
            }
            return out.toString();
        }
        return val;
    }

    private static String decodeRfc5987(String encoded) {
        if (encoded == null) return null;
        int firstQuote = encoded.indexOf('\'');
        int secondQuote = firstQuote >= 0 ? encoded.indexOf('\'', firstQuote + 1) : -1;
        if (firstQuote >= 0 && secondQuote > firstQuote) {
            String charsetName = encoded.substring(0, firstQuote).trim();
            String valuePart = encoded.substring(secondQuote + 1);
            Charset charset = StandardCharsets.UTF_8;
            if (!charsetName.isEmpty()) {
                try {
                    charset = Charset.forName(charsetName);
                } catch (RuntimeException ignored) {
                    charset = StandardCharsets.UTF_8;
                }
            }
            return percentDecode(valuePart, charset);
        }
        return percentDecode(encoded, StandardCharsets.UTF_8);
    }

    private static String filenameFromUrl(String url) {
        if (url == null) return null;
        String clean = url.trim();
        if (clean.isEmpty()) return null;
        int hash = clean.indexOf('#');
        if (hash >= 0) clean = clean.substring(0, hash);
        int query = clean.indexOf('?');
        if (query >= 0) clean = clean.substring(0, query);
        int schemeEnd = clean.indexOf("://");
        int pathStart;
        if (schemeEnd >= 0) {
            pathStart = clean.indexOf('/', schemeEnd + 3);
            if (pathStart < 0) return null;
        } else {
            pathStart = 0;
        }
        String path = clean.substring(pathStart);
        int lastSlash = path.lastIndexOf('/');
        String segment = lastSlash >= 0 ? path.substring(lastSlash + 1) : path;
        if (segment.isEmpty()) return null;
        return percentDecode(segment, StandardCharsets.UTF_8);
    }

    private static String percentDecode(String input, Charset charset) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(input.length());
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (c == '%' && i + 2 < input.length()) {
                int hi = Character.digit(input.charAt(i + 1), 16);
                int lo = Character.digit(input.charAt(i + 2), 16);
                if (hi >= 0 && lo >= 0) {
                    bytes.write((hi << 4) | lo);
                    i += 2;
                    continue;
                }
            }
            byte[] utf = String.valueOf(c).getBytes(charset);
            bytes.write(utf, 0, utf.length);
        }
        return new String(bytes.toByteArray(), charset);
    }

    private static boolean hasExtension(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 && dot < name.length() - 1 && (name.length() - dot) <= 12;
    }

    private static String clampLength(String name) {
        if (name.length() <= MAX_NAME_LENGTH) return name;
        int dot = name.lastIndexOf('.');
        if (dot > 0 && name.length() - dot <= 12) {
            String ext = name.substring(dot);
            int baseLen = Math.max(1, MAX_NAME_LENGTH - ext.length());
            return name.substring(0, baseLen) + ext;
        }
        return name.substring(0, MAX_NAME_LENGTH);
    }
}
