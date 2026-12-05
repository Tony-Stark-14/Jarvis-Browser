# Jarvis 0.3 Android preview

Jarvis opens to a centered search field and a rounded address bar. Type a URL to navigate or enter words to search Google. Search suggestions appear directly below the active search field. Tap the tab count to open, switch or close tabs; Jarvis keeps live tab sessions, back/forward history, reload, and history controls across tabs.

The browser build requests Google search suggestions as query text is typed and uses recent in-session queries when the service is unavailable. General websites and SafeSearch Google results are allowed, while result links and redirects pass through Jarvis's blocklist rules. Porn/adult sites, YouTube, Facebook, Instagram, and Reddit show a block page while preserving the previous page when going back. Site restrictions apply within Jarvis.

Use the browser menu to make Jarvis the default browser or choose **Import ZIP**. A ZIP needs an index.html and its bundled assets. Find imported projects under **Offline apps** and use a project's options to pin it or update from ZIP. Try the sample under test-fixtures/demo-app.

Long-press an approved link to copy it or open Android’s share sheet. Available share destinations depend on the apps installed on the phone. Direct Notion saves, Drive uploads and Pinterest timers are outside this preview.

## Build

Use JDK 17 or later, Android SDK Platform 37.0, Build Tools 36.0.0 and Gradle 9.3.1. Run `gradle :app:assembleBrowserRelease` for the GeckoView build. For a smaller USB test APK on an ARM64 phone, add `-Parm64Preview`. To install alongside a differently signed older preview, add `-PsideBySidePreview -PpreviewAppIdSuffix=.preview3` and sign the result with your test key. The original install keeps its local project data.

The offline-only APK can also be built directly against SDK Platform 36 with ./build-apk.sh. Set ANDROID_HOME, JARVIS_KEYSTORE and JARVIS_KEY_ALIAS before running it.

## Verify

Run node tests/filter-smoke.cjs for the extension policy. Compile Navigation.java and tests/NavigationSmoke.java together and run dev.jarvis.browser.NavigationSmoke for URL and search handling.

On Android 11 or later, check that Google results load, an allowed result opens, and a blocked result stays blocked. Switch tabs, then import the offline demo, open it from its shortcut and confirm its counter persists in airplane mode.
