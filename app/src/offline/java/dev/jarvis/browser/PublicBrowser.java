package dev.jarvis.browser;

final class PublicBrowser {
    static boolean allows(String address) { return false; }
    static boolean supportsBrowsing() { return false; }
    boolean navigate(String address) { return false; }
    PublicBrowser(MainActivity activity) {}
    void open(String address) {}
    void close() {}
    boolean goBack() { return false; }
}
