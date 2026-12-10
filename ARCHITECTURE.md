# Jarvis Browser — Technical Architecture (v0.3.2)

Jarvis Browser (`dev.jarvis.browser`, preview package `dev.jarvis.browser.preview3`, `versionCode 5`, `versionName '0.3.2'`) is a native Java Android browser built directly on Android SDK UI views, Mozilla **GeckoView 161** (`org.mozilla.geckoview:geckoview:161.0.20261130185826`), a bundled **Manifest V2 WebExtension** request filter (`policy@jarvis.invalid`), and an isolated **Android System `WebView`** sandbox for offline imported web bundles.

Unlike heavy multi-module browser wrappers, Jarvis uses **zero UI frameworks** (no Kotlin, no Jetpack Compose, no AndroidX, no Room, no external networking libraries). Everything runs in ~2,700 lines of plain Java and vanilla JS across two product flavors (`browser` and `offline`).

---

## 1. Repository & Build Flavor Layout

```text
jarvis-android/
├── build.gradle / settings.gradle / gradle.properties
├── build-apk.sh                             # Standalone offline APK build via aapt2 + javac + d8 + apksigner
├── app/
│   ├── build.gradle                         # AGP 9.1.1, compileSdk 37, minSdk 30, targetSdk 36, Java 17
│   └── src/
│       ├── main/                            # Shared across both flavors
│       │   ├── AndroidManifest.xml          # MainActivity (singleTask, ACTION_VIEW http/https), ProjectActivity
│       │   ├── res/drawable/jarvis.xml      # Vector launcher icon
│       │   └── java/dev/jarvis/browser/
│       │       ├── MainActivity.java        # Shell UI, tabs, overlays, suggestions, history, intents
│       │       ├── Navigation.java          # Strict URL parser, SafeSearch builder, domain blocklist
│       │       ├── Projects.java            # Safe ZIP extractor + atomic versioned storage under files/projects
│       │       └── ProjectActivity.java     # Offline synthetic-origin WebView sandbox for imported ZIP apps
│       ├── browser/                         # Full public-web flavor (GeckoView + WebExtension filter)
│       │   ├── AndroidManifest.xml          # Declares android.permission.INTERNET
│       │   ├── assets/filter/
│       │   │   ├── manifest.json            # Built-in policy@jarvis.invalid MV2 extension (v2.2)
│       │   │   └── policy.js                # Synchronous webRequest.onBeforeRequest blocker + host cache
│       │   └── java/dev/jarvis/browser/
│       │       └── PublicBrowser.java       # GeckoRuntime, GeckoSession delegates, OAuth popups, autocomplete
│       └── offline/                         # No-internet flavor (compiles without GeckoView AAR)
│           └── java/dev/jarvis/browser/
│               └── PublicBrowser.java       # Closed/no-op stubs matching MainActivity contract
├── test-fixtures/demo-app/                  # Sample offline HTML/CSS/JS ZIP fixture
└── tests/
    ├── filter-smoke.cjs                     # Node VM test suite for policy.js request rules
    ├── NavigationSmoke.java                 # Pure Java assertions for Navigation URL parsing & blocklist
    └── ArchiveSmoke.java                    # Tests Projects.extract ZIP traversal & containment checks
```

### Build Variants (`app/build.gradle`)
- **Flavors (`flavorDimensions 'engine'`):**
  - `browser`: Links `org.mozilla.geckoview:geckoview:161.0.20261130185826`, bundles `assets/filter/`, and enables public web browsing (`PublicBrowser.supportsBrowsing() == true`).
  - `offline`: Strips GeckoView completely and stubs `PublicBrowser` so only imported local HTML/CSS/JS ZIP apps can run.
- **Gradle Properties:**
  - `-Parm64Preview`: Limits ABI filters to `arm64-v8a` (omitting `x86_64`) and enables legacy JNI packaging (`jniLibs.useLegacyPackaging = true`).
  - `-PsideBySidePreview` + `-PpreviewAppIdSuffix=.preview3`: Changes `applicationIdSuffix` to `dev.jarvis.browser.preview3` and `jarvisLabel` to `"Jarvis Preview"` for side-by-side device testing.

---

## 2. System Architecture

```mermaid
flowchart TD
    ExtApp["External App / Android Intent"] -->|"ACTION_VIEW http/https (singleTask)"| Main["MainActivity (Native Views + TabState)"]
    Main -->|"URL parsing & Top-level Check"| Nav["Navigation.java (parseWebUrl, allows)"]
    Nav -->|"Blocked host / scheme / /url"| Blocked["Blocked Screen Overlay"]
    Nav -->|"Approved HTTPS / HTTP / Search"| Pub["PublicBrowser (GeckoRuntime + GeckoSession)"]
    Main -->|"Offline Apps / ZIP Shortcut"| Proj["Projects.java -> ProjectActivity (System WebView)"]

    subgraph GeckoEngine["GeckoView 161 Engine (browser flavor)"]
        Pub -->|"open / navigate / prepareChildSession"| Session["GeckoSession(s)"]
        Pub -->|"installBuiltIn('resource://android/assets/filter/')"| Ext["policy@jarvis.invalid (policy.js)"]
        Ext <-->|"connectNative('jarvisPolicy') ready=2 / ack"| Pub
        Session -->|"All main_frame, sub_frame, script, XHR, WS"| Ext
        Ext -->|"webRequest.onBeforeRequest (Blocking)"| Net["Network / Content Processes"]
        Session -->|"onNewSession / onCloseRequest"| Pub
    end
```

---

## 3. Core Components

### A. Native UI Shell & Tab Lifecycle (`MainActivity.java`)
- **Programmatic View Tree (`buildShell`):** Pure Android SDK layout (`LinearLayout`, `FrameLayout`, `ScrollView`, `EditText`, `Button`, `TextView`) without XML layouts or AndroidX dependencies. Applies `WindowInsets` padding on API 35+ (`protectInsets`).
- **UI Regions:**
  - **Top Toolbar:** Back/Home button (`‹` or `⌂`), Forward button (`›`, hidden when no active browser session), single-line `addressBar` (`EditText` with focus border & `IME_ACTION_GO`), Reload button (`↻`), Tab count badge button (`tabsButton`), and `⋮` overflow `PopupMenu`.
  - **Suggestions Containers:** `suggestions` (directly below top toolbar) and `homeSuggestions` (directly below the Home search box).
  - **Workspace (`FrameLayout`):** Holds `webLayer` (active `GeckoView` surface) and `overlayScroll` (scrollable `body` overlay container).
- **`Overlay` State Machine:** `NONE`, `HOME`, `OPENING`, `BLOCKED`, `ERROR`, `TABS`, `HISTORY`, `OFFLINE_APPS`, `SITE_RULES`.
- **Tab Management (`TabState`):**
  - Stores `opener`, `address`, `pendingAddress`, `title`, `PublicBrowser browser`, `overlay`, `overlayAddress`, and `overlayReason` (capped at 20 open tabs).
  - Switching tabs or opening overlays calls `detachOtherBrowsers` / `detachActiveBrowser` (`view.releaseSession()`, `session.setActive(false)`), while navigating within the active tab avoids tearing down the active `GeckoView` surface.
  - `onSaveInstanceState` / `onCreate` preserve open tab URLs, selected tab index, and in-session visited URLs/titles across Android configuration changes or activity recreation.
- **Navigation & Back Handling (`Api33Back` + `onBackPressed`):**
  - Registers `OnBackInvokedCallback` on API 33+ dynamically (`canNavigateBack()`).
  - Priority order on Back: (1) dismiss visible autocomplete suggestions and clear search focus, (2) exit non-`HOME`/`NONE` overlay back to web tab or Home, (3) `tab.browser.goBack()`, (4) if `tab.opener` exists in `tabs`, close child popup tab and restore opener (`closeChildTab`), (5) return to `home()`.
- **Search Autocomplete:**
  - `suggest()` debounces keystrokes (`120ms`), filters in-session `recentQueries`, queries `suggestqueries.google.com/complete/search?client=firefox&q=...` via `PublicBrowser.suggest()`, merges results up to 5 items, and renders `renderSuggestions()`.
- **Default Browser Registration:**
  - Menu `"Make default browser"` invokes `RoleManager.createRequestRoleIntent(RoleManager.ROLE_BROWSER)`.

### B. GeckoView Wrapper, Cookie Persistence & OAuth Popups (`browser/.../PublicBrowser.java`)
`PublicBrowser` manages one `GeckoSession` + `GeckoView` per tab, sharing one static `GeckoRuntime` (`runtime`), WebExtension native port (`activePort`), and readiness state (`online`, `filterStarting`, `WAITING` queue).

#### 1. Cold-Start Pre-Warming & Extension Handshake
- `MainActivity.onCreate()` schedules `PublicBrowser.warmUp(this)` on the main looper.
- `ensureFilterStarted()` initializes `GeckoRuntime` with:
  - `remoteDebuggingEnabled(false)`
  - `extensionsWebAPIEnabled(false)`
  - `loginAutofillEnabled(true)`
  - `translationsOfferPopup(false)`
  - `setLnaBlocking(true)` and `setLnaEnabled(true)` (blocks public pages from hitting local/private network endpoints)
  - `settings.setFetchPriorityEnabled(true)` and `settings.setParallelMarkingEnabled(true)`
- Calls `runtime.warmUp()` to preload Gecko's `CONTENT` child process in advance.
- Installs the built-in request filter via `runtime.getWebExtensionController().installBuiltIn("resource://android/assets/filter/")` (re-resolving the APK path reliably across `adb install -r` app upgrades) and attaches `"jarvisPolicy"` `MessageDelegate`.
- If a URL is opened before `online == true`, the `PublicBrowser` instance queues in `WAITING` with a 20-second watchdog (`"The request filter did not start."`). Once `policy.js` sends `{ type: "ready", policy: 2 }`, Java replies `{ type: "ack" }`, sets `online = true`, and flushes all `WAITING` targets into `begin()`.

#### 2. Persistent Cookies & Google Sign-In Support
GeckoView defaults (`ContentBlocking$Settings` defaults to `CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS` = Total Cookie Protection, plus strict channel annotation in session tracking protection) can partition cross-site OAuth state or clear cookies under bounce/purge heuristics. `PublicBrowser` explicitly configures:
- **`ContentBlocking.Settings`:**
  - `cookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_ALL)` and `cookieBehaviorPrivateMode(ContentBlocking.CookieBehavior.ACCEPT_ALL)`
  - `cookiePurging(false)`
  - `enhancedTrackingProtectionLevel(ContentBlocking.EtpLevel.NONE)`
  - `antiTracking(ContentBlocking.AntiTracking.NONE)`
  - `bounceTrackingProtectionMode(ContentBlocking.BounceTrackingProtectionMode.BOUNCE_TRACKING_PROTECTION_MODE_DISABLED)`
  - `queryParameterStrippingEnabled(false)`
  - `safeBrowsing(ContentBlocking.SafeBrowsing.DEFAULT)`
- **`GeckoSessionSettings`:**
  - `usePrivateMode(false)` (persistent `cookies.sqlite`, `localStorage`, IndexedDB profile storage)
  - `useTrackingProtection(false)`
  - `allowJavascript(true)`, `suspendMediaWhenInactive(true)`
- **`PermissionDelegate.onContentPermissionRequest`:**
  - Grants `PERMISSION_STORAGE_ACCESS` and `PERMISSION_PERSISTENT_STORAGE` when either `permission.uri` or `permission.thirdPartyOrigin` satisfies `allows(...)` (supporting cross-origin `requestStorageAccess()` and durable storage for logins).
  - Rejects Android runtime permissions, media capture permissions, geolocation, desktop notifications, XR, and local device/network permissions.

#### 3. Child Sessions, Popups & OAuth Flows (`onNewSession` + `onCloseRequest`)
- **`NavigationDelegate.onLoadRequest`:**
  - When `request.target == TARGET_WINDOW_NEW`:
    - Allows blank popup bootstrap (`null`, empty, or `about:blank`) if triggered by an allowed `triggerUri`, passing execution to `onNewSession`.
    - Allows direct permitted URLs (`allowed && rawUri.equals(destination)`), triggering `onNewSession`.
    - Intercepts Google `/url` redirects on new windows, resolves them asynchronously via `resolveGoogleRedirect`, and calls `activity.openNewTab(...)` or `activity.browserBlocked(...)`.
  - When same-window (`!= TARGET_WINDOW_NEW`): allows direct permitted URLs or re-navigates decoded `/url` destinations cleanly on the UI thread.
- **`NavigationDelegate.onNewSession`:**
  - Validates non-blank popup URIs against `allows(...)`.
  - Calls `activity.openChildTab(this, destination)` which creates a child `TabState` linked to its `opener`, polls until `isSessionOpen()` succeeds (`attachChildWhenReady`), and returns an **unopened** `GeckoSession` from `child.prepareChildSession(destination)` (preserving `window.opener` and OAuth `postMessage` callbacks).
- **`ContentDelegate.onCloseRequest`:**
  - Calls `activity.closeChildTab(this)` so `window.close()` after OAuth completion closes the popup tab and restores the `opener` tab.
- **`onSubframeLoadRequest` & `onLocationChange`:**
  - Allows `about:blank` / `about:srcdoc` subframes only when `triggerUri` is allowed (or null), and skips transient `about:blank` commits in `onLocationChange` while enforcing `allows(...)` on all real locations.

#### 4. Networking Pools (`SUGGESTIONS` & `REDIRECTS`)
- `SUGGESTIONS`: Single-thread executor querying `https://suggestqueries.google.com/complete/search?client=firefox&q=...` with 2,000ms timeouts and 16 KiB response cap.
- `REDIRECTS`: Fixed 2-thread executor resolving encrypted Google redirect wrappers (`https://www.google.com/url?...&url=CAES...`) up to 3 hops using `HttpURLConnection` `GET` with `setInstanceFollowRedirects(false)` (since Google's `/url` endpoint returns `302 Location` on `GET` and `200` without `Location` on `HEAD`). Both helpers drain small bodies cleanly (`drainQuietly`, up to 4 KiB) rather than calling `disconnect()` on success so underlying TLS connections remain pooled.

### C. Dual-Layer URL & Content Filtering (`Navigation.java` & `policy.js`)
Content filtering is enforced redundantly at **two independent layers**: before GeckoView starts a navigation (`Navigation.java` on Android) and on **every live network request** inside Gecko (`policy.js` WebExtension `<all_urls>` blocking listener).

#### URL Parsing & Search Routing (`Navigation.java`)
- **`addressOrSearch(raw)`:**
  - Hostnames matching `DOMAIN` without whitespace become `https://<input>`.
  - Inputs with a scheme or `://` pass through as URLs.
  - Plain queries encode to `https://www.google.com/search?safe=active&gbv=1&q=<encoded>`. (Using `gbv=1` renders fast mobile search results while preserving predictable DOM/link extraction.)
- **`parseWebUrl(url)`:** Custom manual parser (intentionally replacing strict `java.net.URI` so valid web URLs containing `[ ]`, `|`, `{ }`, spaces, or unescaped Unicode in path/query still open safely instead of failing).
  - Enforces scheme `http` or `https`, length <= 8192, no `\`, no control characters, non-empty authority with no `@` userinfo, valid port `1..65535` or omitted, and path normalization (resolving `.` and `..` via `ArrayDeque`).
- **`resultDestination(address)`:** Unwraps `https://www.google.com/url?...` query parameters (`url=` preferred, falling back to `q=` if containing `:`) directly without a network hop when unencrypted.

#### Blocklist Rules (`Navigation.java` + `policy.js`)
Both Java (`Navigation.isBlockedHost` / `Navigation.allows`) and JS (`isBlockedHost` / `onBeforeRequest`) enforce the exact same policy:
1. **Schemes:** Only `http`/`https` (plus `ws`/`wss` inside `policy.js`); reject userinfo (`user:pass@`), `\`, or unparseable URLs.
2. **Local / Private Network Protection:** Block empty hosts, `localhost`, `.localhost`, `.local`, IPv4 `0.x`, `10.x`, `127.x`, `169.254.x`, `172.16–31.x`, `192.168.x`, invalid octets `> 255`, IPv6 `::1`, link-local `fe80:`, and unique-local `fc`/`fd`.
3. **Top-Level Domains (`BLOCKED_TLDS`):** `.xxx`, `.porn`, `.sex`, `.adult`, `.sexy`.
4. **Domains & Subdomains (`BLOCKED_DOMAINS`, suffix-walked):**
   - YouTube (`youtube.com`, `youtu.be`, `youtube-nocookie.com`, `youtube.googleapis.com`, `youtubekids.com`, `ytimg.com`, `yt3.ggpht.com`, `googlevideo.com`, `y2u.be`)
   - Facebook / Meta (`facebook.com`, `fb.com`, `fb.me`, `fb.watch`, `fbsbx.com`, `fbcdn.net`, `messenger.com`, `threads.net`, `threads.com`)
   - Instagram (`instagram.com`, `instagr.am`, `cdninstagram.com`, `ig.me`)
   - Reddit (`reddit.com`, `redd.it`, `redditmedia.com`, `redditstatic.com`)
   - Extensive adult/porn site & CDN domain set.
5. **Hostname Substrings & Tokens:** Matches known adult substrings (`BLOCKED_HOST_SUBSTRINGS`, compiled into a single `RegExp` in `policy.js`) and `[-_]`-delimited hostname tokens (`BLOCKED_HOST_TOKENS`, e.g., `"youtube"`, `"sex"`, `"porn"` — splitting on label separators prevents false positives like `sussex.ac.uk`).
6. **Redirect Guard:** Explicitly denies `google.com/url` and `*.google.com/url` (checked after path normalization so `/search/../url` cannot bypass filtering) unless decoded/resolved first.
7. **Performance Caching (`policy.js`):** Caches hostnames in bounded `ALLOWED_HOST_CACHE` and `BLOCKED_HOST_CACHE` `Set`s (`MAX_HOST_CACHE = 512`) so repeat subresources (`css`, `js`, images) skip full token/suffix iteration.

### D. Offline Projects Sandbox (`Projects.java` & `ProjectActivity.java`)
Supports importing local static HTML/CSS/JS ZIP bundles (`test-fixtures/demo-app/`):
- **Archive Extraction (`Projects.java`):**
  - Enforces max archive size 50 MiB, max extracted size 200 MiB, max 5,000 ZIP entries.
  - Rejects paths > 400 chars, `\`, leading `/`, `:`, ISO control characters, `> 20` segments, `.`/`..` path traversal, duplicate entries, and canonical path escape.
  - Accepts `index.html` at ZIP root or inside one enclosing directory; skips `__MACOSX` and `.DS_Store`.
  - Stages into a random 32-hex `revision` subfolder and commits atomically via `AtomicFile` (`current`), cleaning old revisions while keeping project IDs stable across `"Update from ZIP"`.
- **Sandboxed Runtime (`ProjectActivity.java`):**
  - `exported="false"` activity launched with `projectId` extra; uses Android System `WebView` with `setBlockNetworkLoads(true)`, `setAllowFileAccess(false)`, `setAllowContentAccess(false)`, `setAllowFileAccessFromFileURLs(false)`, `setAllowUniversalAccessFromFileURLs(false)`, `setJavaScriptCanOpenWindowsAutomatically(false)`, `MIXED_CONTENT_NEVER_ALLOW`, third-party cookies disabled, and all permission/download requests denied.
  - Serves files solely for `https://<id>.jarvis.invalid/*` (`GET` only) via `shouldInterceptRequest`, verifying canonical path containment inside the project folder and injecting strict security headers (`Content-Security-Policy`, `X-Content-Type-Options: nosniff`, `Cache-Control: no-store`).

---

## 4. Verification & Test Suite

1. **WebExtension Policy Tests (`tests/filter-smoke.cjs`):** Runs `policy.js` inside Node `vm` with mocked `browser.webRequest` and `browser.runtime.connectNative`, verifying handshake (`policy === 2`), blocking of social/porn/IP/userinfo/`/url` subframes & main frames, and allowing general sites, `analytics.google.com`, Unicode/bracket queries, and Google Search.
2. **Java URL & Navigation Tests (`tests/NavigationSmoke.java`):** Validates `isSearchQuery`, `addressOrSearch`, `isGoogleRedirect`, `resultDestination`, `hostOf`, and `allows` edge cases (`/search/../url`, `@`, localhost, private IPs, `sussex.ac.uk`, `[0]|b`).
3. **Archive Security Tests (`tests/ArchiveSmoke.java`):** Generates temporary ZIPs via `ZipOutputStream` to verify valid extraction and rejection of `../outside`, `/outside`, `nested/../../outside`, and `nested\outside`.
4. **Gradle Builds & Device Smoke Tests:**
   - `:app:assembleOfflineRelease` and `:app:assembleBrowserRelease` compile both flavors cleanly.
   - `jarvis-toolchain/phone-smoke.sh` verifies cold start, YouTube blocking via external `VIEW` intent, `example.org` loading, live autocomplete suggestions, and Google search results on device/emulator via `adb` + `uiautomator`.

---

## 5. Current Scope, Limitations & Security Boundaries (v0.3.2)

- **Enforcement Boundary:** URL/content rules operate inside Jarvis Browser (including links routed to it as Android's default browser). Standalone third-party apps (e.g., an installed YouTube app with verified App Links or another browser) bypass Jarvis unless restricted at the OS/device-management level.
- **Known Gaps in v0.3.2 (Tracked Separately):**
  - **File Downloads:** `ContentDelegate.onExternalResponse` is not yet wired in `PublicBrowser.java`, so downloadable binaries (such as GitHub Release APKs) do not download yet.
  - **History & UI Polish:** `visitedHistory` and `recentQueries` live only in `MainActivity` memory (cleared on process exit, with no single-item delete or `"Clear history"` controls); suggestion rows currently inherit default `Button` center gravity; long-press menus still mention `"Share link to Notion or Drive"` despite no Notion/Drive sync implementation; and modern browser conveniences (loading progress bar, bookmarks, find in page, desktop site toggle, clear-field `×`, grid tab switcher) are not yet present.
