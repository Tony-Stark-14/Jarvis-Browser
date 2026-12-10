# Sub-Plan C: GeckoView Engine Upgrades (`browser/PublicBrowser.java` + `offline/PublicBrowser.java`)

> **Prerequisite:** Sub-Plan B committed and verified green.

## Goal
Expose modern Chrome-essential engine controls cleanly through `PublicBrowser` while maintaining 100% signature parity in `offline/PublicBrowser.java` and keeping Notion/Drive strings out of the context menu.

## Exact Additions to `PublicBrowser` Contract (Both `browser` and `offline`)
- Progress & security state getters & commands:
  - `boolean isLoading()`
  - `int progress()`
  - `boolean isSecure()`
  - `boolean isDesktopMode()`
  - `void stopLoading()`
  - `boolean setDesktopMode(boolean enabled)` (updates BOTH `USER_AGENT_MODE_DESKTOP` and `VIEWPORT_MODE_DESKTOP`, or `MOBILE` equivalents, and triggers `session.reload()`)
  - `void findInPage(String query, boolean backwards, Consumer<int[]> result)` (`result` receives `{current, total}`; ignores stale async `GeckoResult<FinderResult>` if query token changed or closed)
  - `void clearFindInPage()` (called automatically on navigation, reload, tab detach, close, and find bar dismissal)
  - `static void clearBrowsingData(boolean clearCache, boolean clearCookies, Runnable onDone)` (never clears cookies unless `clearCookies == true`; uses `StorageController.ClearFlags.ALL_CACHES` vs `COOKIES | SITE_DATA`)

## Context Menu & Delegates (`browser/PublicBrowser.java`)
- Implement `ProgressDelegate` (`onPageStart`, `onPageStop`, `onProgressChange`, `onSecurityChange`) calling `activity.browserPageStarted`, `activity.browserPageStopped`, `activity.browserProgress`, `activity.browserSecurity`.
- Update `showPageActions(String link)` to remove `"Share link to Notion or Drive"` and offer:
  1. `"Open in new tab"`
  2. `"Download link"`
  3. `"Copy link address"`
  4. `"Share link"`
- Ensure `NavigationDelegate` clears active finder highlights on new navigation (`clearFindInPage()`).
- Ensure OAuth popups (`onNewSession` / `onCloseRequest`), ContentBlocking `ACCEPT_ALL` cookie persistence, and Google `/url` resolution remain intact.

## Tasks
1. Add empty/safe callback receivers in `MainActivity.java` (so `browser/PublicBrowser` compiles cleanly ahead of full UI wiring in Sub-Plan D).
2. Implement `ProgressDelegate`, `stopLoading()`, `findInPage()`, `clearFindInPage()`, `setDesktopMode()`, `clearBrowsingData()`, and updated `showPageActions()` in `app/src/browser/java/dev/jarvis/browser/PublicBrowser.java`.
3. Mirror every new method/signature in `app/src/offline/java/dev/jarvis/browser/PublicBrowser.java`.
4. **VERIFY & REVIEW & COMMIT:** Run all smoke tests + `:app:assembleOfflineRelease :app:assembleBrowserRelease`, verify `git diff` confirms zero `Notion`/`Drive` references and zero cookie wipe when `clearCookies == false`, commit `feat(engine): add GeckoView progress, finder, desktop mode, clearData, and clean context menu`.
