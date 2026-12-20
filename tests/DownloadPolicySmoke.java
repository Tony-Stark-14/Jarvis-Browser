package dev.jarvis.browser;

public final class DownloadPolicySmoke {
    public static void main(String[] args) {
        // 1. Session health & reopen checks
        require(DownloadPolicy.shouldReopenSession(false, false, false));
        require(DownloadPolicy.shouldReopenSession(true, false, false));
        require(DownloadPolicy.shouldReopenSession(true, true, true));
        require(!DownloadPolicy.shouldReopenSession(true, true, false));

        // 2. Downloads overlay transition vs child tab auto-close
        require(DownloadPolicy.shouldOpenDownloadsOverlay(false, false));
        require(!DownloadPolicy.shouldOpenDownloadsOverlay(true, false));
        require(!DownloadPolicy.shouldOpenDownloadsOverlay(false, true));
        require(DownloadPolicy.shouldAutoCloseChildDownloadTab(true, false));
        require(!DownloadPolicy.shouldAutoCloseChildDownloadTab(false, false));
        require(!DownloadPolicy.shouldAutoCloseChildDownloadTab(true, true));

        // 3. HTTP redirect status & target resolution (301/302/303/307/308)
        require(DownloadPolicy.isRedirectStatus(301));
        require(DownloadPolicy.isRedirectStatus(302));
        require(DownloadPolicy.isRedirectStatus(303));
        require(DownloadPolicy.isRedirectStatus(307));
        require(DownloadPolicy.isRedirectStatus(308));
        require(!DownloadPolicy.isRedirectStatus(200));
        require(!DownloadPolicy.isRedirectStatus(404));

        require("https://release-assets.githubusercontent.com/file.apk".equals(
                DownloadPolicy.resolveRedirectTarget(
                        "https://github.com/Tony-Stark-14/Jarvis-Browser/releases/download/v0.4.0/app.apk",
                        302,
                        "https://release-assets.githubusercontent.com/file.apk",
                        0)));
        require("https://github.com/org/repo/releases/download/v2/app.apk".equals(
                DownloadPolicy.resolveRedirectTarget(
                        "https://github.com/org/repo/releases/latest",
                        307,
                        "/org/repo/releases/download/v2/app.apk",
                        3)));
        require("https://example.org/next.zip".equals(
                DownloadPolicy.resolveRedirectTarget(
                        "https://example.org/old",
                        308,
                        "https://example.org/next.zip",
                        9)));
        // Max hops reached (hop >= 10)
        require(DownloadPolicy.resolveRedirectTarget(
                "https://example.org/old",
                302,
                "https://example.org/next.zip",
                10) == null);
        // Blocked / dangerous redirect targets
        require(DownloadPolicy.resolveRedirectTarget(
                "https://example.org/old",
                302,
                "https://youtube.com/watch?v=1",
                0) == null);
        require(DownloadPolicy.resolveRedirectTarget(
                "https://example.org/old",
                302,
                "file:///etc/passwd",
                0) == null);
        require(DownloadPolicy.resolveRedirectTarget(
                "https://example.org/old",
                302,
                "javascript:alert(1)",
                0) == null);

        // 4. Streamable download URI rules (HTTP/HTTPS, safe blob:, data: in onExternalResponse)
        require(DownloadPolicy.isStreamableDownloadUri(
                "https://release-assets.githubusercontent.com/Jarvis-0.4.0.apk"));
        require(DownloadPolicy.isStreamableDownloadUri(
                "blob:https://chatgpt.com/550e8400-e29b-41d4-a716-446655440000"));
        require(DownloadPolicy.isStreamableDownloadUri(
                "data:text/plain;base64,SGVsbG8="));
        require(!DownloadPolicy.isStreamableDownloadUri(
                "blob:https://youtube.com/550e8400-e29b-41d4-a716-446655440000"));
        require(!DownloadPolicy.isStreamableDownloadUri(
                "blob:https://pornhub.com/1234"));
        require(!DownloadPolicy.isStreamableDownloadUri("javascript:alert(1)"));
        require(!DownloadPolicy.isStreamableDownloadUri("file:///sdcard/Download/a.apk"));
        require(!DownloadPolicy.isStreamableDownloadUri(null));

        // 5. MediaStore MIME normalization & fallback
        require("application/vnd.android.package-archive".equals(
                DownloadPolicy.normalizeMediaStoreMime("Jarvis-0.4.1.apk", "application/octet-stream")));
        require("application/octet-stream".equals(
                DownloadPolicy.normalizeMediaStoreMime("archive.bin", null)));
        require("application/octet-stream".equals(
                DownloadPolicy.normalizeMediaStoreMime("archive.bin", "bad mime/type\n")));
        require("application/pdf".equals(
                DownloadPolicy.normalizeMediaStoreMime("doc.pdf", "application/pdf; charset=utf-8")));

        System.out.println("DownloadPolicy checks passed");
    }

    private static void require(boolean value) {
        if (!value) throw new AssertionError("DownloadPolicy assertion failed");
    }
}
