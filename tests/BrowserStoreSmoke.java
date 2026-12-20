package dev.jarvis.browser;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class BrowserStoreSmoke {
    public static void main(String[] args) throws Exception {
        Path tempDir = Files.createTempDirectory("jarvis-store-smoke");
        Path storeFile = tempDir.resolve("browser-store.json");

        BrowserStore store = BrowserStore.openFile(storeFile.toFile());

        // 1. Default shortcuts (GitHub, Wikipedia, Dhamma; no MDN or Offline apps)
        List<BrowserStore.ShortcutEntry> defaults = store.listShortcuts();
        require(defaults.size() == 3);
        require(containsShortcutLabel(defaults, "GitHub"));
        require(containsShortcutLabel(defaults, "Wikipedia"));
        require(containsShortcutLabel(defaults, "Dhamma"));
        require(!containsShortcutLabel(defaults, "MDN"));
        require(!containsShortcutLabel(defaults, "Offline apps"));

        // 2. Ignore special/blocked/redirect URLs in history
        store.recordHistory(null, "Null");
        store.recordHistory("about:blank", "Blank");
        store.recordHistory("jarvis://settings", "Settings");
        store.recordHistory("https://www.youtube.com/watch?v=dQw4w9WgXcQ", "YouTube");
        store.recordHistory("https://www.google.com/url?sa=t&url=CAESX&uoh=2", "Google Redirect");
        store.recordHistory("https://www.google.com/url?url=https%3A%2F%2Fexample.org%2F", "Unwrapped Redirect");
        require(store.listHistory().isEmpty());

        // 3. Record, order newest-first, deduplicate, preserve title when blank, update title
        store.recordHistory("https://example.org/", "Example Domain");
        store.recordHistory("https://www.dhamma.org/", "Dhamma");
        store.recordHistory("https://example.org/", "Example Updated");
        List<BrowserStore.HistoryEntry> hist = store.listHistory();
        require(hist.size() == 2);
        require("https://example.org/".equals(hist.get(0).url));
        require("Example Updated".equals(hist.get(0).title));
        require("https://www.dhamma.org/".equals(hist.get(1).url));

        store.recordHistory("https://example.org/", "");
        require("Example Updated".equals(store.listHistory().get(0).title));

        store.updateHistoryTitle("https://www.dhamma.org/", "Vipassana Meditation");
        List<BrowserStore.HistoryEntry> found = store.searchHistory("vipassana");
        require(found.size() == 1 && "https://www.dhamma.org/".equals(found.get(0).url));

        // 4. Single delete by ID
        String dhammaHistId = found.get(0).id;
        require(store.deleteHistory(dhammaHistId));
        require(!store.deleteHistory("missing-id"));
        require(store.listHistory().size() == 1);
        require("https://example.org/".equals(store.listHistory().get(0).url));

        // 5. History cap at 1,000 entries
        for (int i = 0; i < 1050; i++) {
            store.recordHistory("https://site" + i + ".example/page", "Site " + i);
        }
        List<BrowserStore.HistoryEntry> capped = store.listHistory();
        require(capped.size() == 1000);
        require("https://site1049.example/page".equals(capped.get(0).url));
        require("https://site50.example/page".equals(capped.get(999).url));

        // 6. Bookmarks & shortcuts & queries & clearHistory isolation
        require(store.toggleBookmark("https://example.org/", "Example Site"));
        require(store.isBookmarked("https://example.org/"));
        require(!store.toggleBookmark("https://example.org/", "Example Site"));
        require(!store.isBookmarked("https://example.org/"));

        require(store.addBookmark("Vipassana", "https://www.dhamma.org/"));
        require(!store.addBookmark("Blocked", "https://www.youtube.com/"));
        require(store.listBookmarks().size() == 1);

        BrowserStore.ShortcutEntry customShortcut = store.addShortcut("Wikibooks", "https://en.wikibooks.org/");
        require(customShortcut != null && "Wikibooks".equals(customShortcut.label));
        require(store.addShortcut("Blocked", "https://facebook.com/") == null);
        String dhammaShortcutId = findShortcutId(store.listShortcuts(), "Dhamma");
        require(dhammaShortcutId != null && store.removeShortcut(dhammaShortcutId));
        require(store.listShortcuts().size() == 3);

        for (int i = 0; i < 45; i++) {
            store.recordQuery("vipassana query " + i);
        }
        List<String> matches = store.matchingQueries("vipassana", 5);
        require(matches.size() == 5);
        require("vipassana query 44".equals(matches.get(0)));

        // Clear history must wipe history & queries while keeping bookmarks & shortcuts
        store.clearHistory();
        require(store.listHistory().isEmpty());
        require(store.matchingQueries("vipassana", 5).isEmpty());
        require(store.listBookmarks().size() == 1);
        require(store.listShortcuts().size() == 3);

        // 7. Re-add history, upsert downloads, flush & reload into a fresh BrowserStore
        store.recordHistory("https://en.wikipedia.org/", "Wikipedia");
        BrowserStore.DownloadEntry dlStart = new BrowserStore.DownloadEntry(
                "dl-1",
                "https://github.com/Tony-Stark-14/Jarvis-Browser/releases/download/v0.4.0/Jarvis.apk",
                "Jarvis.apk",
                "application/vnd.android.package-archive",
                "content://media/external/downloads/99",
                1024L,
                256L,
                BrowserStore.DownloadEntry.STATUS_IN_PROGRESS,
                123456L
        );
        store.upsertDownload(dlStart);
        BrowserStore.DownloadEntry dlDone = new BrowserStore.DownloadEntry(
                "dl-1",
                dlStart.uri,
                dlStart.filename,
                dlStart.mimeType,
                dlStart.mediaUri,
                1024L,
                1024L,
                BrowserStore.DownloadEntry.STATUS_COMPLETED,
                123456L
        );
        store.upsertDownload(dlDone);
        require(store.listDownloads().size() == 1);
        require(BrowserStore.DownloadEntry.STATUS_COMPLETED.equals(store.listDownloads().get(0).status));
        store.flush();

        BrowserStore reloaded = BrowserStore.openFile(storeFile.toFile());
        require(reloaded.listHistory().size() == 1);
        require("https://en.wikipedia.org/".equals(reloaded.listHistory().get(0).url));
        require("Wikipedia".equals(reloaded.listHistory().get(0).title));
        require(reloaded.listBookmarks().size() == 1);
        require(reloaded.isBookmarked("https://www.dhamma.org/"));
        require(reloaded.listShortcuts().size() == 3);
        require(!containsShortcutLabel(reloaded.listShortcuts(), "Dhamma"));
        require(containsShortcutLabel(reloaded.listShortcuts(), "Wikibooks"));
        require(reloaded.listDownloads().size() == 1);
        require(reloaded.listDownloads().get(0).downloadedBytes == 1024L);
        require(reloaded.removeDownload("dl-1"));
        require(reloaded.listDownloads().isEmpty());

        // 8. Cold-start reconciliation marks leftover IN_PROGRESS downloads as FAILED
        BrowserStore.DownloadEntry stuck = new BrowserStore.DownloadEntry(
                "dl-stuck",
                "https://github.com/Tony-Stark-14/Jarvis-Browser/releases/download/v0.4.1/Jarvis.apk",
                "Jarvis.apk",
                "application/vnd.android.package-archive",
                null,
                1024L,
                512L,
                BrowserStore.DownloadEntry.STATUS_IN_PROGRESS,
                123457L
        );
        reloaded.upsertDownload(stuck);
        reloaded.flush();
        BrowserStore restarted = BrowserStore.openFile(storeFile.toFile());
        require(restarted.listDownloads().size() == 1);
        require(BrowserStore.DownloadEntry.STATUS_FAILED.equals(restarted.listDownloads().get(0).status));

        // 9. Corrupt JSON recovery (falls back safely without crashing)
        Files.writeString(storeFile, "{corrupt json [:::\u0000", StandardCharsets.UTF_8);
        BrowserStore recovered = BrowserStore.openFile(storeFile.toFile());
        require(recovered.listHistory().isEmpty());
        require(recovered.listBookmarks().isEmpty());
        require(recovered.listDownloads().isEmpty());
        require(recovered.listShortcuts().size() == 3);

        System.out.println("BrowserStore checks passed");
    }

    private static boolean containsShortcutLabel(List<BrowserStore.ShortcutEntry> items, String label) {
        for (BrowserStore.ShortcutEntry item : items) {
            if (label.equals(item.label)) return true;
        }
        return false;
    }

    private static String findShortcutId(List<BrowserStore.ShortcutEntry> items, String label) {
        for (BrowserStore.ShortcutEntry item : items) {
            if (label.equals(item.label)) return item.id;
        }
        return null;
    }

    private static void require(boolean value) {
        if (!value) throw new AssertionError("BrowserStore assertion failed");
    }
}
