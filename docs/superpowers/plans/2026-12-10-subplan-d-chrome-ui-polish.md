# Sub-Plan D: Clean Chrome-Style UI (`BrowserOverlays.java`, `BrowserDialogs.java`, `MainActivity.java`, `app/build.gradle`)

> **Prerequisite:** Sub-Plan C committed and verified green.

## Goal
Refactor `MainActivity.java` into a thin coordinator paired with `BrowserOverlays.java` (screen builders) and `BrowserDialogs.java` (overflow menu, dialogs, find bar), matching `jarvis_browser_ui_preview.html` dark teal tokens (`#131b20`, `#172127`, `#22323a`, `#9bd9e5`, `#ecf1f5`), fixing left-aligned suggestions, removing Offline Apps / Import ZIP / MDN / Notion / Drive clutter from browser UI, and bumping version to `versionCode 6`, `versionName '0.4.0'`.

## Clean Module Responsibilities
1. `BrowserOverlays.java`:
   - `Host` interface implemented by `MainActivity` to trigger actions without circular spaghetti.
   - Builders for:
     - `renderHome(...)`: clean `"Jarvis"` title + subtitle `"SafeSearch · Logged-in sessions persisted"`, search bar (`content-desc="Search Google"`), flush-left `homeSuggestions` container, 4-column customizable Quick Shortcuts grid (with long-press remove for custom/any shortcut + `"+"` Add tile + `"Manage"` link), compact Blocklist/Settings shield pill.
     - `renderHistory(...)`: live filter `EditText`, per-item delete `"×"`, `"Clear history…"` action, and current-tab/persisted sections.
     - `renderDownloads(...)`: live progress + size + `"Open"`/`"Install"` + `"×"` delete rows, `Saved to /Downloads` header.
     - `renderTabs(...)`: `+ New tab`, `Close all`, 2-column grid of tab cards with active teal border, title/domain, and per-card `"×"` button.
     - `renderBookmarks(...)`: saved bookmarks list with tap to open and `"×"` remove button + add/manage shortcuts hint.
     - `renderSettings(...)`: Default browser app (`RoleManager`), Clear browsing data (`Clear…`), Persistent logins & cookies (`Always On`), Content rules summary, and `Version 0.4.0`.
     - `renderBlocked(...)` & `renderError(...)` (`"Link blocked"` heading preserved for `phone-smoke.sh`).
2. `BrowserDialogs.java`:
   - `showOverflowMenu(...)`: top quick icon strip (`←`, `→`, `☆/★`, `↓`, `↗`) + `New tab`, `Bookmarks`, `Downloads`, `History`, `Find in page`, `Desktop site [✓]`, `Settings & Site rules`.
   - `showClearBrowsingDataDialog(...)`: checkboxes for History (default checked), Cache (default checked), Cookies & site logins (default unchecked — stays signed in unless checked!).
   - `showAddShortcutDialog(...)`: label + URL dialog adding shortcut via `BrowserStore.addShortcut` (validated via `Navigation.addressOrSearch` + `Navigation.allows`).
   - `FindBarController`: collapsible find-in-page bar directly below progress bar (`query`, `current/total`, `↑`, `↓`, `×`).
3. `MainActivity.java`:
   - Thin coordinator holding `TabState`, `BrowserStore`, `Downloads`, toolbar + rounded omnibox pill (leading `🔒`/`ⓘ`/`🔍`, `EditText`, focused clear `×`), `2.5dp` progress bar, Stop/Reload button, square `[N]` tab badge, left-aligned suggestions (`Gravity.START | Gravity.CENTER_VERTICAL`, `setAllCaps(false)`, `SingleLine(true)`, `TruncateAt.END`, `>= 48dp` row height, leading `"⏱  "`/`"🔍  "`, `content-desc="Search <choice>"`), bottom download banner, API 33+ `POST_NOTIFICATIONS` permission check triggered ONLY when a download starts, and `handleExternalDownload(...)`.
4. `app/build.gradle`:
   - Bump `versionCode 6`, `versionName '0.4.0'`.

## Tasks
1. Create `BrowserOverlays.java` with clean dark teal programmatic helper methods and all screen views.
2. Create `BrowserDialogs.java` with overflow menu popup, clear data dialog, add shortcut dialog, and `FindBarController`.
3. Update `MainActivity.java` to integrate `BrowserStore`, `Downloads`, `BrowserOverlays`, `BrowserDialogs`, left-aligned suggestions, omnibox clear `×`, progress bar, stop/reload toggle, download banner, and runtime `POST_NOTIFICATIONS` request on first download.
4. Update `app/build.gradle` to `versionCode 6`, `versionName '0.4.0'`.
5. **FULL VERIFICATION & E2E:** Run all unit tests, both Gradle flavor builds, `jarvis-toolchain/phone-smoke.sh`, and every emulator E2E scenario required by Iron Law #2. Commit `feat(ui): Chrome-style browser UI, left-aligned suggestions, downloads banner, and v0.4.0`.
