# Sub-Plan B: Real File & APK Downloads (`DownloadFilenames.java`, `Downloads.java`, `AndroidManifest.xml`)

> **Prerequisite:** Sub-Plan A committed and verified green.

## Goal
Support real browser downloads (GitHub Releases APKs, PDFs, ZIPs, general files) via GeckoView `ContentDelegate.onExternalResponse` and long-press `Download link`, saving into `MediaStore.Downloads` with live progress, completion notifications (API 33+ runtime `POST_NOTIFICATIONS`), persistent `BrowserStore` metadata, and safe APK install launching (`REQUEST_INSTALL_PACKAGES`).

## Exact Signatures & Components
1. `app/src/main/java/dev/jarvis/browser/DownloadFilenames.java` (pure Java, JVM-testable):
   - `static String resolveFilename(String contentDisposition, String url, String mimeType)`
   - `static String sanitizeFilename(String candidate)`
   - `static String inferExtension(String mimeType)`
   - `static String headerIgnoreCase(Map<String, String> headers, String targetName)`
2. `app/src/main/java/dev/jarvis/browser/Downloads.java`:
   - `interface Listener { void onDownloadUpdated(BrowserStore.DownloadEntry entry); }`
   - `Downloads(Context appContext, BrowserStore store)`
   - `void setListener(Listener listener)`
   - `void enqueueWebResponse(String uri, String contentDisposition, String mimeType, long contentLength, InputStream body)`
   - `void enqueueUrl(String url, String hintedMimeType)` (validates `Navigation.allows`, resolves redirects cleanly keeping only allowed hops, streams via `HttpsURLConnection`)
   - `void openOrInstall(Context context, BrowserStore.DownloadEntry entry)` (handles `.apk` `canRequestPackageInstalls()` check + `ACTION_MANAGE_UNKNOWN_APP_SOURCES` fallback vs `ACTION_VIEW` install intent)
   - `void deleteEntry(String id)`
3. `app/src/browser/AndroidManifest.xml`:
   - Add `<uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES"/>`
   - Add `<uses-permission android:name="android.permission.POST_NOTIFICATIONS"/>`
4. Minimal wiring in `browser/PublicBrowser.java` (`ContentDelegate.onExternalResponse`) and `offline/PublicBrowser.java` / `MainActivity.java` stub/bridge hook (`handleExternalDownload`) for end-to-end compilation:
   - Enforce `Navigation.allows(response.uri)` BEFORE reading bytes (`closeQuietly(response.body)` if blocked).
   - Guard against `response.body == null` (hand off to `enqueueUrl` fallback or close silently if disallowed).
   - Auto-close empty popup tabs (`opener != null && !hasLoadedPage()`) immediately upon download dispatch.

## Tasks
1. **RED (`tests/DownloadFilenamesSmoke.java`):** Test RFC 5987 `filename*=UTF-8''release%20notes%20(v2).pdf`, quoted `filename="Jarvis-0.4.0.apk"`, traversal attacks `../../evil.apk` and `a/b\\c.zip`, empty header + URI fallback, unknown extension fallback (`.bin` / preserved base). Watch it FAIL before writing `DownloadFilenames.java`.
2. **GREEN (`DownloadFilenames.java`):** Implement minimal RFC 5987 + path-traversal sanitization + MIME extension helper until tests pass.
3. **IMPLEMENT (`Downloads.java`, `app/src/browser/AndroidManifest.xml`, `onExternalResponse` hook):**
   - `MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)` with `IS_PENDING = 1` -> `0`, delete pending row on exception/failure.
   - Safe `Content-Length <= 0` indeterminate handling (no division by zero).
   - Dedicated background executor, notification channel `jarvis_downloads`, `POST_NOTIFICATIONS` runtime check.
4. **VERIFY & REVIEW & COMMIT:** Run all smoke tests + compile `:app:assembleOfflineRelease :app:assembleBrowserRelease`, inspect `git diff`, commit `feat(downloads): implement DownloadFilenames, MediaStore Downloads manager, and onExternalResponse`.
