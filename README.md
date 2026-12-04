# Jarvis 0.2 Android preview

Jarvis opens to an address bar. Type a URL to navigate or enter words to search Google. Tap the tab count to open, switch or close tabs. Jarvis remembers the last page in each tab while reloading it when you switch back.

The Google results page, example.org and MDN Web Docs are allowed in this preview. Result links and redirects still pass through the fixed work-site policy. Disallowed destinations such as YouTube, Reddit and Instagram show a block page. Site restrictions apply within Jarvis.

Use the browser menu to make Jarvis the default browser or choose **Import ZIP**. A ZIP needs an index.html and its bundled assets. Find imported projects under **Offline apps** and use a project's options to pin it or update from ZIP. Try the sample under test-fixtures/demo-app.

Pinterest timers, Notion and Drive are outside this preview.

## Build

Use JDK 17 or later, Android SDK Platform 37.0, Build Tools 36.0.0 and Gradle 9.3.1. Run gradle :app:assembleBrowserRelease for the GeckoView build. To install alongside a differently signed older APK, add -PsideBySidePreview, then sign the output with your preview key. The original install keeps its local project data.

The offline-only APK can also be built directly against SDK Platform 36 with ./build-apk.sh. Set ANDROID_HOME, JARVIS_KEYSTORE and JARVIS_KEY_ALIAS before running it.

## Verify

Run node tests/filter-smoke.cjs for the extension policy. Compile Navigation.java and tests/NavigationSmoke.java together and run dev.jarvis.browser.NavigationSmoke for URL and search handling.

On Android 11 or later, check that Google results load, an allowed result opens, and a blocked result stays blocked. Switch tabs, then import the offline demo, open it from its shortcut and confirm its counter persists in airplane mode.
