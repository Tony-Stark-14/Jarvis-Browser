package dev.jarvis.browser;

import android.util.AtomicFile;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

final class BrowserStore {
    static final int MAX_HISTORY = 1000;
    static final int MAX_RECENT_QUERIES = 40;
    static final int MAX_DOWNLOADS = 200;

    interface Storage {
        byte[] read() throws IOException;
        void write(byte[] data) throws IOException;
    }

    static final class HistoryEntry {
        final String id;
        final String url;
        String title;
        long visitedAt;

        HistoryEntry(String id, String url, String title, long visitedAt) {
            this.id = id;
            this.url = url;
            this.title = title;
            this.visitedAt = visitedAt;
        }
    }

    static final class BookmarkEntry {
        final String id;
        final String title;
        final String url;
        final long createdAt;

        BookmarkEntry(String id, String title, String url, long createdAt) {
            this.id = id;
            this.title = title;
            this.url = url;
            this.createdAt = createdAt;
        }
    }

    static final class ShortcutEntry {
        final String id;
        final String label;
        final String badge;
        final String url;

        ShortcutEntry(String id, String label, String badge, String url) {
            this.id = id;
            this.label = label;
            this.badge = badge;
            this.url = url;
        }
    }

    static final class DownloadEntry {
        static final String STATUS_IN_PROGRESS = "IN_PROGRESS";
        static final String STATUS_COMPLETED = "COMPLETED";
        static final String STATUS_FAILED = "FAILED";

        final String id;
        final String uri;
        final String filename;
        final String mimeType;
        final String mediaUri;
        final long totalBytes;
        final long downloadedBytes;
        final String status;
        final long createdAt;

        DownloadEntry(
                String id,
                String uri,
                String filename,
                String mimeType,
                String mediaUri,
                long totalBytes,
                long downloadedBytes,
                String status,
                long createdAt
        ) {
            this.id = id;
            this.uri = uri;
            this.filename = filename;
            this.mimeType = mimeType;
            this.mediaUri = mediaUri;
            this.totalBytes = totalBytes;
            this.downloadedBytes = downloadedBytes;
            this.status = status;
            this.createdAt = createdAt;
        }
    }

    private final Storage storage;
    private final ExecutorService asyncWriter;
    private final ArrayList<HistoryEntry> history = new ArrayList<>();
    private final ArrayList<BookmarkEntry> bookmarks = new ArrayList<>();
    private final ArrayList<ShortcutEntry> shortcuts = new ArrayList<>();
    private final ArrayList<String> recentQueries = new ArrayList<>();
    private final ArrayList<DownloadEntry> downloads = new ArrayList<>();
    private boolean shortcutsInitialized;
    private Future<?> lastWriteTask;

    private BrowserStore(Storage storage, boolean asyncPersistence) {
        this.storage = storage;
        this.asyncWriter = asyncPersistence ? Executors.newSingleThreadExecutor() : null;
        load();
    }

    static BrowserStore openAndroid(File filesDir) {
        File target = new File(filesDir, "browser-store.json");
        return new BrowserStore(new AndroidAtomicStorage(target), true);
    }

    static BrowserStore openFile(File jsonFile) {
        return new BrowserStore(new PureFileStorage(jsonFile), false);
    }

    static BrowserStore inMemory() {
        return new BrowserStore(new MemoryStorage(), false);
    }

    synchronized List<HistoryEntry> listHistory() {
        return Collections.unmodifiableList(new ArrayList<>(history));
    }

    synchronized List<HistoryEntry> searchHistory(String query) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) return listHistory();
        ArrayList<HistoryEntry> out = new ArrayList<>();
        for (HistoryEntry entry : history) {
            boolean matchUrl = entry.url != null && entry.url.toLowerCase(Locale.ROOT).contains(q);
            boolean matchTitle = entry.title != null && entry.title.toLowerCase(Locale.ROOT).contains(q);
            if (matchUrl || matchTitle) out.add(entry);
        }
        return Collections.unmodifiableList(out);
    }

    synchronized void recordHistory(String url, String title) {
        if (!isRecordableUrl(url)) return;
        String cleanUrl = url.trim();
        String resolvedTitle = trimToNull(title);
        for (int i = history.size() - 1; i >= 0; i--) {
            HistoryEntry existing = history.get(i);
            if (cleanUrl.equals(existing.url)) {
                if (resolvedTitle == null) resolvedTitle = existing.title;
                history.remove(i);
            }
        }
        history.add(0, new HistoryEntry(newId(), cleanUrl, resolvedTitle, System.currentTimeMillis()));
        while (history.size() > MAX_HISTORY) {
            history.remove(history.size() - 1);
        }
        persistLocked();
    }

    synchronized void updateHistoryTitle(String url, String title) {
        String cleanUrl = trimToNull(url);
        String cleanTitle = trimToNull(title);
        if (cleanUrl == null || cleanTitle == null) return;
        for (HistoryEntry entry : history) {
            if (cleanUrl.equals(entry.url)) {
                if (!cleanTitle.equals(entry.title)) {
                    entry.title = cleanTitle;
                    persistLocked();
                }
                return;
            }
        }
    }

    synchronized boolean deleteHistory(String id) {
        if (id == null) return false;
        for (int i = 0; i < history.size(); i++) {
            if (id.equals(history.get(i).id)) {
                history.remove(i);
                persistLocked();
                return true;
            }
        }
        return false;
    }

    synchronized void clearHistory() {
        if (history.isEmpty() && recentQueries.isEmpty()) return;
        history.clear();
        recentQueries.clear();
        persistLocked();
    }

    synchronized boolean isBookmarked(String url) {
        String cleanUrl = trimToNull(url);
        if (cleanUrl == null) return false;
        for (BookmarkEntry entry : bookmarks) {
            if (cleanUrl.equals(entry.url)) return true;
        }
        return false;
    }

    synchronized boolean toggleBookmark(String url, String title) {
        String cleanUrl = trimToNull(url);
        if (cleanUrl == null || !isRecordableUrl(cleanUrl)) return false;
        for (int i = 0; i < bookmarks.size(); i++) {
            if (cleanUrl.equals(bookmarks.get(i).url)) {
                bookmarks.remove(i);
                persistLocked();
                return false;
            }
        }
        String label = trimToNull(title);
        if (label == null) label = Navigation.hostOf(cleanUrl);
        if (label == null) label = cleanUrl;
        bookmarks.add(0, new BookmarkEntry(newId(), label, cleanUrl, System.currentTimeMillis()));
        persistLocked();
        return true;
    }

    synchronized boolean addBookmark(String title, String url) {
        String cleanUrl = trimToNull(url);
        if (cleanUrl == null || !isRecordableUrl(cleanUrl)) return false;
        for (int i = 0; i < bookmarks.size(); i++) {
            if (cleanUrl.equals(bookmarks.get(i).url)) bookmarks.remove(i);
        }
        String cleanTitle = trimToNull(title);
        if (cleanTitle == null) cleanTitle = Navigation.hostOf(cleanUrl);
        if (cleanTitle == null) cleanTitle = cleanUrl;
        bookmarks.add(0, new BookmarkEntry(newId(), cleanTitle, cleanUrl, System.currentTimeMillis()));
        persistLocked();
        return true;
    }

    synchronized boolean removeBookmark(String idOrUrl) {
        if (idOrUrl == null) return false;
        for (int i = 0; i < bookmarks.size(); i++) {
            BookmarkEntry entry = bookmarks.get(i);
            if (idOrUrl.equals(entry.id) || idOrUrl.equals(entry.url)) {
                bookmarks.remove(i);
                persistLocked();
                return true;
            }
        }
        return false;
    }

    synchronized List<BookmarkEntry> listBookmarks() {
        return Collections.unmodifiableList(new ArrayList<>(bookmarks));
    }

    synchronized List<ShortcutEntry> listShortcuts() {
        return Collections.unmodifiableList(new ArrayList<>(shortcuts));
    }

    synchronized ShortcutEntry addShortcut(String label, String url) {
        String cleanUrl = trimToNull(url);
        if (cleanUrl == null || !isRecordableUrl(cleanUrl)) return null;
        String cleanLabel = trimToNull(label);
        if (cleanLabel == null) cleanLabel = Navigation.hostOf(cleanUrl);
        if (cleanLabel == null) cleanLabel = cleanUrl;
        String badge = deriveBadge(cleanLabel, cleanUrl);
        ShortcutEntry entry = new ShortcutEntry(newId(), cleanLabel, badge, cleanUrl);
        shortcuts.add(entry);
        shortcutsInitialized = true;
        persistLocked();
        return entry;
    }

    synchronized boolean removeShortcut(String id) {
        if (id == null) return false;
        for (int i = 0; i < shortcuts.size(); i++) {
            if (id.equals(shortcuts.get(i).id)) {
                shortcuts.remove(i);
                shortcutsInitialized = true;
                persistLocked();
                return true;
            }
        }
        return false;
    }

    synchronized void recordQuery(String query) {
        String clean = trimToNull(query);
        if (clean == null || !Navigation.isSearchQuery(clean)) return;
        recentQueries.remove(clean);
        recentQueries.add(0, clean);
        while (recentQueries.size() > MAX_RECENT_QUERIES) {
            recentQueries.remove(recentQueries.size() - 1);
        }
        persistLocked();
    }

    synchronized List<String> matchingQueries(String prefix, int limit) {
        String cleanPrefix = trimToNull(prefix);
        if (cleanPrefix == null || limit <= 0) return Collections.emptyList();
        ArrayList<String> out = new ArrayList<>();
        for (String query : recentQueries) {
            if (query.regionMatches(true, 0, cleanPrefix, 0, cleanPrefix.length())) {
                out.add(query);
                if (out.size() >= limit) break;
            }
        }
        return Collections.unmodifiableList(out);
    }

    synchronized void upsertDownload(DownloadEntry entry) {
        if (entry == null || entry.id == null) return;
        for (int i = 0; i < downloads.size(); i++) {
            if (entry.id.equals(downloads.get(i).id)) {
                downloads.set(i, entry);
                persistLocked();
                return;
            }
        }
        downloads.add(0, entry);
        while (downloads.size() > MAX_DOWNLOADS) {
            downloads.remove(downloads.size() - 1);
        }
        persistLocked();
    }

    synchronized List<DownloadEntry> listDownloads() {
        return Collections.unmodifiableList(new ArrayList<>(downloads));
    }

    synchronized boolean removeDownload(String id) {
        if (id == null) return false;
        for (int i = 0; i < downloads.size(); i++) {
            if (id.equals(downloads.get(i).id)) {
                downloads.remove(i);
                persistLocked();
                return true;
            }
        }
        return false;
    }

    void flush() {
        Future<?> pending;
        synchronized (this) {
            pending = lastWriteTask;
        }
        if (pending != null) {
            try {
                pending.get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (ExecutionException ignored) {
            }
        }
    }

    private void load() {
        history.clear();
        bookmarks.clear();
        shortcuts.clear();
        recentQueries.clear();
        downloads.clear();
        shortcutsInitialized = false;

        try {
            byte[] raw = storage.read();
            if (raw != null && raw.length > 0) {
                Object parsed = Json.parse(new String(raw, StandardCharsets.UTF_8));
                if (!(parsed instanceof Map)) {
                    seedDefaultShortcuts();
                    return;
                }
                @SuppressWarnings("unchecked")
                Map<String, Object> root = (Map<String, Object>) parsed;
                shortcutsInitialized = asBoolean(root.get("shortcutsInitialized"), false);

                for (Object item : asList(root.get("history"))) {
                    Map<String, Object> m = asMap(item);
                    if (m == null) continue;
                    String url = trimToNull(asString(m.get("url")));
                    if (!isRecordableUrl(url)) continue;
                    String id = trimToNull(asString(m.get("id")));
                    history.add(new HistoryEntry(
                            id != null ? id : newId(),
                            url,
                            trimToNull(asString(m.get("title"))),
                            asLong(m.get("visitedAt"), 0L)));
                    if (history.size() >= MAX_HISTORY) break;
                }

                for (Object item : asList(root.get("bookmarks"))) {
                    Map<String, Object> m = asMap(item);
                    if (m == null) continue;
                    String url = trimToNull(asString(m.get("url")));
                    if (!isRecordableUrl(url)) continue;
                    String title = trimToNull(asString(m.get("title")));
                    String id = trimToNull(asString(m.get("id")));
                    bookmarks.add(new BookmarkEntry(
                            id != null ? id : newId(),
                            title != null ? title : url,
                            url,
                            asLong(m.get("createdAt"), 0L)));
                }

                for (Object item : asList(root.get("shortcuts"))) {
                    Map<String, Object> m = asMap(item);
                    if (m == null) continue;
                    String url = trimToNull(asString(m.get("url")));
                    String label = trimToNull(asString(m.get("label")));
                    if (!isRecordableUrl(url) || label == null) continue;
                    String id = trimToNull(asString(m.get("id")));
                    String badge = trimToNull(asString(m.get("badge")));
                    shortcuts.add(new ShortcutEntry(
                            id != null ? id : newId(),
                            label,
                            badge != null ? badge : deriveBadge(label, url),
                            url));
                }

                for (Object item : asList(root.get("recentQueries"))) {
                    String q = trimToNull(asString(item));
                    if (q != null && Navigation.isSearchQuery(q)) {
                        recentQueries.add(q);
                        if (recentQueries.size() >= MAX_RECENT_QUERIES) break;
                    }
                }

                boolean reconciledDownloads = false;
                for (Object item : asList(root.get("downloads"))) {
                    Map<String, Object> m = asMap(item);
                    if (m == null) continue;
                    String id = trimToNull(asString(m.get("id")));
                    String filename = trimToNull(asString(m.get("filename")));
                    if (id == null || filename == null) continue;
                    String rawStatus = normalizeStatus(asString(m.get("status")));
                    if (DownloadEntry.STATUS_IN_PROGRESS.equals(rawStatus)) {
                        rawStatus = DownloadEntry.STATUS_FAILED;
                        reconciledDownloads = true;
                    }
                    downloads.add(new DownloadEntry(
                            id,
                            asString(m.get("uri")),
                            filename,
                            asString(m.get("mimeType")),
                            asString(m.get("mediaUri")),
                            asLong(m.get("totalBytes"), -1L),
                            asLong(m.get("downloadedBytes"), 0L),
                            rawStatus,
                            asLong(m.get("createdAt"), 0L)));
                    if (downloads.size() >= MAX_DOWNLOADS) break;
                }
                if (reconciledDownloads) {
                    persistLocked();
                }
            }
        } catch (IOException | RuntimeException ignored) {
            history.clear();
            bookmarks.clear();
            shortcuts.clear();
            recentQueries.clear();
            downloads.clear();
            shortcutsInitialized = false;
        }

        if (!shortcutsInitialized) {
            seedDefaultShortcuts();
        }
    }

    private void seedDefaultShortcuts() {
        shortcuts.clear();
        shortcuts.add(new ShortcutEntry("default-gh", "GitHub", "GH",
                "https://github.com/Tony-Stark-14/Jarvis-Browser/releases"));
        shortcuts.add(new ShortcutEntry("default-wiki", "Wikipedia", "W",
                "https://en.wikipedia.org/"));
        shortcuts.add(new ShortcutEntry("default-dhamma", "Dhamma", "D",
                "https://www.dhamma.org/"));
        shortcutsInitialized = true;
    }

    private void persistLocked() {
        final byte[] snapshot = serializeLocked().getBytes(StandardCharsets.UTF_8);
        if (asyncWriter == null) {
            try {
                storage.write(snapshot);
            } catch (IOException ignored) {
            }
        } else {
            lastWriteTask = asyncWriter.submit(() -> {
                try {
                    storage.write(snapshot);
                } catch (IOException ignored) {
                }
            });
        }
    }

    private String serializeLocked() {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("version", 1);
        root.put("shortcutsInitialized", shortcutsInitialized);

        List<Object> histList = new ArrayList<>(history.size());
        for (HistoryEntry h : history) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", h.id);
            m.put("url", h.url);
            m.put("title", h.title);
            m.put("visitedAt", h.visitedAt);
            histList.add(m);
        }
        root.put("history", histList);

        List<Object> bmList = new ArrayList<>(bookmarks.size());
        for (BookmarkEntry b : bookmarks) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", b.id);
            m.put("title", b.title);
            m.put("url", b.url);
            m.put("createdAt", b.createdAt);
            bmList.add(m);
        }
        root.put("bookmarks", bmList);

        List<Object> scList = new ArrayList<>(shortcuts.size());
        for (ShortcutEntry s : shortcuts) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", s.id);
            m.put("label", s.label);
            m.put("badge", s.badge);
            m.put("url", s.url);
            scList.add(m);
        }
        root.put("shortcuts", scList);

        root.put("recentQueries", new ArrayList<Object>(recentQueries));

        List<Object> dlList = new ArrayList<>(downloads.size());
        for (DownloadEntry d : downloads) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", d.id);
            m.put("uri", d.uri);
            m.put("filename", d.filename);
            m.put("mimeType", d.mimeType);
            m.put("mediaUri", d.mediaUri);
            m.put("totalBytes", d.totalBytes);
            m.put("downloadedBytes", d.downloadedBytes);
            m.put("status", d.status);
            m.put("createdAt", d.createdAt);
            dlList.add(m);
        }
        root.put("downloads", dlList);
        return Json.stringify(root);
    }

    private static boolean isRecordableUrl(String url) {
        if (url == null) return false;
        String trimmed = url.trim();
        if (trimmed.isEmpty()) return false;
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.startsWith("about:") || lower.startsWith("jarvis:")) return false;
        if (Navigation.isGoogleRedirect(trimmed)) return false;
        return Navigation.allows(trimmed);
    }

    private static String normalizeStatus(String status) {
        if (DownloadEntry.STATUS_COMPLETED.equals(status)) return DownloadEntry.STATUS_COMPLETED;
        if (DownloadEntry.STATUS_FAILED.equals(status)) return DownloadEntry.STATUS_FAILED;
        return DownloadEntry.STATUS_IN_PROGRESS;
    }

    private static String deriveBadge(String label, String url) {
        if (label != null) {
            StringBuilder letters = new StringBuilder();
            for (int i = 0; i < label.length() && letters.length() < 2; i++) {
                char ch = label.charAt(i);
                if (Character.isLetterOrDigit(ch)) letters.append(Character.toUpperCase(ch));
            }
            if (letters.length() > 0) return letters.toString();
        }
        String host = Navigation.hostOf(url);
        if (host != null && !host.isEmpty()) return String.valueOf(Character.toUpperCase(host.charAt(0)));
        return "★";
    }

    private static String trimToNull(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String newId() {
        return UUID.randomUUID().toString();
    }

    private static String asString(Object value) {
        return value instanceof String ? (String) value : null;
    }

    private static long asLong(Object value, long fallback) {
        return value instanceof Number ? ((Number) value).longValue() : fallback;
    }

    private static boolean asBoolean(Object value, boolean fallback) {
        return value instanceof Boolean ? (Boolean) value : fallback;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> asList(Object value) {
        return value instanceof List ? (List<Object>) value : Collections.emptyList();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        return value instanceof Map ? (Map<String, Object>) value : null;
    }

    private static final class MemoryStorage implements Storage {
        @Override public byte[] read() { return null; }
        @Override public void write(byte[] data) {}
    }

    private static final class PureFileStorage implements Storage {
        private final File file;

        PureFileStorage(File file) { this.file = file; }

        @Override public byte[] read() throws IOException {
            if (!file.isFile()) return null;
            return Files.readAllBytes(file.toPath());
        }

        @Override public void write(byte[] data) throws IOException {
            File parent = file.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                throw new IOException("Could not create store directory");
            }
            File tmp = File.createTempFile(file.getName(), ".tmp", parent);
            try {
                try (FileOutputStream out = new FileOutputStream(tmp)) {
                    out.write(data);
                    out.flush();
                    out.getFD().sync();
                }
                try {
                    Files.move(tmp.toPath(), file.toPath(),
                            StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException fallback) {
                    Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                if (tmp.exists()) tmp.delete();
            }
        }
    }

    private static final class AndroidAtomicStorage implements Storage {
        private final AtomicFile atomicFile;

        AndroidAtomicStorage(File file) {
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            this.atomicFile = new AtomicFile(file);
        }

        @Override public byte[] read() throws IOException {
            if (!atomicFile.getBaseFile().exists()) return null;
            return atomicFile.readFully();
        }

        @Override public void write(byte[] data) throws IOException {
            FileOutputStream out = atomicFile.startWrite();
            try {
                out.write(data);
                out.flush();
                atomicFile.finishWrite(out);
            } catch (IOException | RuntimeException e) {
                atomicFile.failWrite(out);
                if (e instanceof IOException) throw (IOException) e;
                throw (RuntimeException) e;
            }
        }
    }

    /** Minimal pure-Java JSON codec so JVM smoke tests run without Android runtime stubs. */
    private static final class Json {
        private final String src;
        private int pos;

        private Json(String src) { this.src = src; }

        static Object parse(String text) {
            Json parser = new Json(text);
            Object val = parser.readValue(0);
            parser.skipWs();
            if (parser.pos != parser.src.length()) throw new IllegalArgumentException("Trailing JSON content");
            return val;
        }

        static String stringify(Object value) {
            StringBuilder out = new StringBuilder(256);
            writeValue(out, value);
            return out.toString();
        }

        private Object readValue(int depth) {
            if (depth > 32) throw new IllegalArgumentException("JSON too deep");
            skipWs();
            if (pos >= src.length()) throw new IllegalArgumentException("Unexpected end of JSON");
            char c = src.charAt(pos);
            if (c == '{') return readObject(depth + 1);
            if (c == '[') return readArray(depth + 1);
            if (c == '"') return readString();
            if (c == 't' && src.startsWith("true", pos)) { pos += 4; return Boolean.TRUE; }
            if (c == 'f' && src.startsWith("false", pos)) { pos += 5; return Boolean.FALSE; }
            if (c == 'n' && src.startsWith("null", pos)) { pos += 4; return null; }
            if (c == '-' || (c >= '0' && c <= '9')) return readNumber();
            throw new IllegalArgumentException("Unexpected JSON char");
        }

        private Map<String, Object> readObject(int depth) {
            pos++;
            Map<String, Object> map = new LinkedHashMap<>();
            skipWs();
            if (peek('}')) { pos++; return map; }
            while (true) {
                skipWs();
                if (!peek('"')) throw new IllegalArgumentException("Expected object key");
                String key = readString();
                skipWs();
                expect(':');
                map.put(key, readValue(depth));
                skipWs();
                if (peek(',')) { pos++; continue; }
                if (peek('}')) { pos++; return map; }
                throw new IllegalArgumentException("Expected ',' or '}'");
            }
        }

        private List<Object> readArray(int depth) {
            pos++;
            List<Object> list = new ArrayList<>();
            skipWs();
            if (peek(']')) { pos++; return list; }
            while (true) {
                list.add(readValue(depth));
                skipWs();
                if (peek(',')) { pos++; continue; }
                if (peek(']')) { pos++; return list; }
                throw new IllegalArgumentException("Expected ',' or ']'");
            }
        }

        private String readString() {
            expect('"');
            StringBuilder out = new StringBuilder();
            while (pos < src.length()) {
                char c = src.charAt(pos++);
                if (c == '"') return out.toString();
                if (c < 0x20) throw new IllegalArgumentException("Control char in JSON string");
                if (c == '\\') {
                    if (pos >= src.length()) throw new IllegalArgumentException("Dangling escape");
                    char esc = src.charAt(pos++);
                    switch (esc) {
                        case '"': case '\\': case '/': out.append(esc); break;
                        case 'b': out.append('\b'); break;
                        case 'f': out.append('\f'); break;
                        case 'n': out.append('\n'); break;
                        case 'r': out.append('\r'); break;
                        case 't': out.append('\t'); break;
                        case 'u':
                            if (pos + 4 > src.length()) throw new IllegalArgumentException("Bad unicode escape");
                            out.append((char) Integer.parseInt(src.substring(pos, pos + 4), 16));
                            pos += 4;
                            break;
                        default: throw new IllegalArgumentException("Invalid JSON escape");
                    }
                } else {
                    out.append(c);
                }
            }
            throw new IllegalArgumentException("Unterminated JSON string");
        }

        private Number readNumber() {
            int start = pos;
            if (peek('-')) pos++;
            while (pos < src.length() && src.charAt(pos) >= '0' && src.charAt(pos) <= '9') pos++;
            boolean decimal = false;
            if (peek('.')) {
                decimal = true;
                pos++;
                while (pos < src.length() && src.charAt(pos) >= '0' && src.charAt(pos) <= '9') pos++;
            }
            if (peek('e') || peek('E')) {
                decimal = true;
                pos++;
                if (peek('+') || peek('-')) pos++;
                while (pos < src.length() && src.charAt(pos) >= '0' && src.charAt(pos) <= '9') pos++;
            }
            String token = src.substring(start, pos);
            return decimal ? Double.parseDouble(token) : Long.parseLong(token);
        }

        private void skipWs() {
            while (pos < src.length()) {
                char c = src.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') pos++;
                else break;
            }
        }

        private boolean peek(char ch) { return pos < src.length() && src.charAt(pos) == ch; }

        private void expect(char ch) {
            if (pos >= src.length() || src.charAt(pos) != ch) {
                throw new IllegalArgumentException("Expected '" + ch + "'");
            }
            pos++;
        }

        @SuppressWarnings("unchecked")
        private static void writeValue(StringBuilder out, Object val) {
            if (val == null) {
                out.append("null");
            } else if (val instanceof Boolean || val instanceof Number) {
                out.append(val.toString());
            } else if (val instanceof String) {
                writeString(out, (String) val);
            } else if (val instanceof List) {
                out.append('[');
                List<Object> list = (List<Object>) val;
                for (int i = 0; i < list.size(); i++) {
                    if (i > 0) out.append(',');
                    writeValue(out, list.get(i));
                }
                out.append(']');
            } else if (val instanceof Map) {
                out.append('{');
                boolean first = true;
                for (Map.Entry<String, Object> entry : ((Map<String, Object>) val).entrySet()) {
                    if (!first) out.append(',');
                    first = false;
                    writeString(out, entry.getKey());
                    out.append(':');
                    writeValue(out, entry.getValue());
                }
                out.append('}');
            }
        }

        private static void writeString(StringBuilder out, String s) {
            out.append('"');
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                switch (c) {
                    case '"': out.append("\\\""); break;
                    case '\\': out.append("\\\\"); break;
                    case '\b': out.append("\\b"); break;
                    case '\f': out.append("\\f"); break;
                    case '\n': out.append("\\n"); break;
                    case '\r': out.append("\\r"); break;
                    case '\t': out.append("\\t"); break;
                    default:
                        if (c < 0x20) {
                            out.append(String.format(Locale.US, "\\u%04x", (int) c));
                        } else {
                            out.append(c);
                        }
                }
            }
            out.append('"');
        }
    }
}
