# Jarvis 0.1 — Android preview

Jarvis 0.1 is the offline-project and link-blocking milestone. Install the signed preview on Android 11 or later. Open Jarvis, choose **Import ZIP**, name the project and select a ZIP with an index.html and bundled assets. To pin it, open the project's options and choose **Add to Home Screen**. ZIP updates keep the project's shortcut and origin. The source contains a small demo under test-fixtures/demo-app.

The preview can be selected as Android's default browser and displays a native blocked screen for incoming web links. The preview has no Internet permission. Public GeckoView browsing, Pinterest, Notion and Google Drive are outside this APK. See the Jarvis-Browser repository's ARCHITECTURE.md for the complete plan.

## Build

Use JDK 17 or later, Android SDK Platform 36 and Build Tools 36.0.0. Set ANDROID_HOME, JARVIS_KEYSTORE and JARVIS_KEY_ALIAS, then run ./build-apk.sh. The script prompts for the signing password and writes build/direct/Jarvis-0.1-Preview.apk. A future update installed over the preview needs the same signing key. The preview signing key is separate from the source.

## Test on Android

1. Import the demo, open it and check that its CSS and JavaScript load.
2. Tap Add one and reopen the project in airplane mode. Confirm the count persists.
3. Pin the project and repeat using its launcher shortcut.
4. Update the project from a ZIP and confirm the shortcut and saved count survive.
5. Set the default browser and open a YouTube URL from another app. Confirm a native block page and no network access by Jarvis.

## Experimental GeckoView build

The browser Gradle flavor adds a single GeckoView session, an address bar, native navigation rules, a bundled request-blocking extension and a copy-link action. Its fixed example allowlist contains example.org and developer.mozilla.org, with JavaScript disabled. It requires a separate device-level verification pass before daily use. This flavor does not implement Pinterest or provider sign-in.

Build it with JDK 17 or later, Android SDK Platform 37.0, Build Tools 36.0.0 and Gradle 9.3.1 using gradle :app:assembleBrowserDebug. The offline preview uses the direct SDK build command above. Run node tests/filter-smoke.cjs to check the extension policy without GeckoView. This check cannot establish how Android processes the extension, navigation or network requests.
