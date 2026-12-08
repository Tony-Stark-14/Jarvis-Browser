package dev.jarvis.browser;

import android.widget.LinearLayout;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

final class PublicBrowser {
    static boolean allows(String address) { return false; }
    static boolean supportsBrowsing() { return false; }
    static boolean isFilterReady() { return false; }
    static void warmUp(android.content.Context context) {}
    PublicBrowser(MainActivity activity) {}
    boolean hasSession() { return false; }
    boolean isSessionOpen() { return false; }
    boolean hasLoadedPage() { return false; }
    boolean canGoBack() { return false; }
    boolean canGoForward() { return false; }
    List<String[]> sessionHistory() { return Collections.emptyList(); }
    int historyIndex() { return -1; }
    boolean navigate(String address) { return false; }
    boolean reload() { return false; }
    boolean gotoHistoryIndex(int index) { return false; }
    boolean attach(LinearLayout container) { return false; }
    void detach() {}
    void resolveGoogleRedirect(String address, Consumer<String> result) { result.accept(address); }
    void suggest(String query, Consumer<List<String>> result) { result.accept(Collections.emptyList()); }
    void open(String address) {}
    void close() {}
    boolean goBack() { return false; }
    boolean goForward() { return false; }
}
