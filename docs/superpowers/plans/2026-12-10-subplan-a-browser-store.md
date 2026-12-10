# Sub-Plan A: Persistent Storage (`BrowserStore.java`)

> **Worktree:** `.worktrees/v0.4.0-browser-upgrade` (`feat/v0.4.0-browser-upgrade`)
> **Constraint:** Zero external dependencies (plain Java 17 + custom pure-Java JSON codec so JVM smoke tests run without `android.jar` `Stub!` `org.json` traps).

## Goal
Implement atomic, corrupt-tolerant, pure-Java JSON persistence for History (max `1000`), Bookmarks, Home Quick Shortcuts (defaulting to GitHub, Wikipedia, Dhamma — no MDN), Recent Search Queries (max `40`), and Downloads index (max `200`). Separate pure JSON/data operations from Android `AtomicFile` I/O so `tests/BrowserStoreSmoke.java` runs 100% on the host JVM.

## Exact Signatures (`app/src/main/java/dev/jarvis/browser/BrowserStore.java`)
- `interface Storage` (`byte[] read() throws IOException`, `void write(byte[] data) throws IOException`)
- Model classes:
  - `HistoryEntry(String id, String url, String title, long visitedAt)`
  - `BookmarkEntry(String id, String title, String url, long createdAt)`
  - `ShortcutEntry(String id, String label, String badge, String url)`
  - `DownloadEntry(String id, String uri, String filename, String mimeType, String mediaUri, long totalBytes, long downloadedBytes, String status, long createdAt)`
    - Status constants: `STATUS_IN_PROGRESS`, `STATUS_COMPLETED`, `STATUS_FAILED`
- Factories:
  - `static BrowserStore openAndroid(File filesDir)` (uses `android.util.AtomicFile` inside serialized background executor `Executors.newSingleThreadExecutor()`, never runs blocking disk I/O on UI thread)
  - `static BrowserStore openFile(File jsonFile)` (pure-Java temp file + `fd.sync()` + `Files.move(..., REPLACE_EXISTING)`, synchronous writes for deterministic JVM unit tests)
  - `static BrowserStore inMemory()`
- Public API:
  - History: `recordHistory(String url, String title)`, `updateHistoryTitle(String url, String title)`, `listHistory()`, `searchHistory(String query)`, `deleteHistory(String id)`, `clearHistory()`
  - Bookmarks: `isBookmarked(String url)`, `toggleBookmark(String url, String title)`, `addBookmark(String title, String url)`, `removeBookmark(String idOrUrl)`, `listBookmarks()`
  - Shortcuts: `listShortcuts()`, `addShortcut(String label, String url)`, `removeShortcut(String id)`
  - Queries: `recordQuery(String query)`, `matchingQueries(String prefix, int limit)`
  - Downloads: `upsertDownload(DownloadEntry entry)`, `listDownloads()`, `removeDownload(String id)`
  - Lifecycle: `void flush()` (blocks until pending async writes complete)

## Tasks
1. **RED (`tests/BrowserStoreSmoke.java`):** Write comprehensive pure-Java TDD assertions covering:
   - History recording/dedup/1,000-entry cap
   - Ignoring `about:blank`, `jarvis://foo`, `https://youtube.com/`, and `https://www.google.com/url?url=...`
   - Single-item delete by ID & `clearHistory()` preserving bookmarks and shortcuts
   - Bookmark add/toggle/remove
   - Default shortcuts (GitHub, Wikipedia, Dhamma; no MDN) + add/remove custom shortcut persistence
   - Downloads record add/update/list/remove & recent queries prefix matching
   - Fresh `BrowserStore.openFile(file)` reload verification & corrupt-JSON fallback recovery without throwing
   Verify `javac`/`java` FAILS (RED) before creating `BrowserStore.java`.
2. **GREEN (`BrowserStore.java`):** Implement minimal, clean pure-Java JSON codec, `Storage` abstraction, `AtomicFile` Android backend, and store operations.
3. **VERIFY:** Run `BrowserStoreSmoke`, `NavigationSmoke`, `ArchiveSmoke`, `node tests/filter-smoke.cjs`, and `:app:assembleOfflineRelease :app:assembleBrowserRelease`.
4. **REVIEW & COMMIT:** Check `git diff`, confirm zero UI-thread disk writes and no regressions, commit `feat(store): add atomic BrowserStore with persistent history, bookmarks, shortcuts, and downloads`.
