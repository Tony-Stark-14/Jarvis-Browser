package dev.jarvis.browser;

import android.os.Handler;
import android.os.Looper;
import android.widget.LinearLayout;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

final class PublicBrowser {
    static final int FIND_FORWARD = 0;
    static final int FIND_BACKWARDS = 1;

    static boolean allows(String address) { return false; }
    static boolean supportsBrowsing() { return false; }
    static boolean isFilterReady() { return false; }
    static void warmUp(android.content.Context context) {}
    static Downloads.UrlFetcher createUrlFetcher() {
        return url -> { throw new java.io.IOException("Public browsing is disabled in the offline build."); };
    }
    static void clearBrowsingData(boolean clearCache, boolean clearCookies, Runnable onDone) {
        if (onDone != null) new Handler(Looper.getMainLooper()).post(onDone);
    }

    PublicBrowser(MainActivity activity) {}
    boolean hasSession() { return false; }
    boolean isSessionOpen() { return false; }
    boolean hasLoadedPage() { return false; }
    boolean canGoBack() { return false; }
    boolean canGoForward() { return false; }
    boolean isLoading() { return false; }
    int progress() { return 0; }
    boolean isSecure() { return false; }
    boolean isDesktopMode() { return false; }
    List<String[]> sessionHistory() { return Collections.emptyList(); }
    int historyIndex() { return -1; }
    boolean navigate(String address) { return false; }
    boolean navigate(String address, boolean bypassAppStore) { return false; }
    boolean reload() { return false; }
    void stopLoading() {}
    boolean setDesktopMode(boolean enabled) { return false; }
    void findInPage(String query, int flags, Consumer<int[]> result) {
        if (result != null) result.accept(new int[]{0, 0});
    }
    void clearFindInPage() {}
    boolean gotoHistoryIndex(int index) { return false; }
    boolean attach(LinearLayout container) { return false; }
    void detach() {}
    void resolveGoogleRedirect(String address, Consumer<String> result) { result.accept(address); }
    void suggest(String query, Consumer<List<String>> result) { result.accept(Collections.emptyList()); }
    void open(String address) {}
    void open(String address, boolean bypassAppStore) {}
    void close() {}
    boolean goBack() { return false; }
    boolean goForward() { return false; }
}
