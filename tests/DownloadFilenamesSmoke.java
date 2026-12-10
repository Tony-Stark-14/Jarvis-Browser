package dev.jarvis.browser;

import java.util.LinkedHashMap;
import java.util.Map;

public final class DownloadFilenamesSmoke {
    public static void main(String[] args) {
        // 1. Standard quoted filename
        require("Jarvis-0.4.0.apk".equals(DownloadFilenames.resolveFilename(
                "attachment; filename=\"Jarvis-0.4.0.apk\"",
                "https://github.com/Tony-Stark-14/Jarvis-Browser/releases/download/v0.4.0/raw",
                "application/octet-stream")));

        // 2. RFC 5987 UTF-8 filename*= encoding (preserving '+' and spaces)
        require("release notes (v2).pdf".equals(DownloadFilenames.resolveFilename(
                "attachment; filename=\"fallback.pdf\"; filename*=UTF-8''release%20notes%20(v2).pdf",
                "https://example.org/dl",
                "application/pdf")));

        require("my+archive.zip".equals(DownloadFilenames.resolveFilename(
                "inline; filename=\"my+archive.zip\"",
                "https://example.org/archive",
                "application/zip")));

        // 3. Malicious path-traversal and separator headers
        String evil1 = DownloadFilenames.resolveFilename(
                "attachment; filename=\"../../evil.apk\"",
                "https://example.org/file",
                "application/vnd.android.package-archive");
        require("evil.apk".equals(evil1));
        assertSafeName(evil1);

        String evil2 = DownloadFilenames.resolveFilename(
                "attachment; filename=\"a/b\\c.zip\"",
                "https://example.org/file",
                "application/zip");
        require(!evil2.contains("/") && !evil2.contains("\\") && !evil2.contains(".."));
        require(evil2.endsWith(".zip"));
        assertSafeName(evil2);

        String dotOnly = DownloadFilenames.resolveFilename(
                "attachment; filename=\"../..\"",
                "https://example.org/releases/app-arm64.apk",
                "application/vnd.android.package-archive");
        require("app-arm64.apk".equals(dotOnly));
        assertSafeName(dotOnly);

        String controlChars = DownloadFilenames.resolveFilename(
                "attachment; filename=\"report\u0000\u0007.pdf\"",
                "https://example.org/",
                "application/pdf");
        require("report.pdf".equals(controlChars));
        assertSafeName(controlChars);

        // 4. Empty header + URI fallback + query/fragment stripping
        require("Jarvis-0.4.0-arm64.apk".equals(DownloadFilenames.resolveFilename(
                "",
                "https://github.com/Tony-Stark-14/Jarvis-Browser/releases/download/v0.4.0/Jarvis-0.4.0-arm64.apk?download=1#asset",
                "application/vnd.android.package-archive")));

        require("annual report 2026.pdf".equals(DownloadFilenames.resolveFilename(
                null,
                "https://example.org/docs/annual%20report%202026.pdf?token=abc",
                null)));

        // 5. Missing extension inferred from MIME type & unknown extension fallback
        require("download.apk".equals(DownloadFilenames.resolveFilename(
                null,
                "https://example.org/",
                "application/vnd.android.package-archive")));

        require("export.pdf".equals(DownloadFilenames.resolveFilename(
                null,
                "https://example.org/export?id=5",
                "application/pdf")));

        require("download.bin".equals(DownloadFilenames.resolveFilename(
                null,
                "https://example.org/",
                "application/x-unknown-binary")));

        require("payload.bin".equals(DownloadFilenames.resolveFilename(
                null,
                "https://example.org/payload",
                null)));

        // 6. Case-insensitive header lookup helper
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Disposition", "attachment; filename=\"test.apk\"");
        headers.put("content-type", "application/vnd.android.package-archive");
        headers.put("Content-Length", "4096");
        require("attachment; filename=\"test.apk\"".equals(
                DownloadFilenames.headerIgnoreCase(headers, "content-disposition")));
        require("application/vnd.android.package-archive".equals(
                DownloadFilenames.headerIgnoreCase(headers, "Content-Type")));
        require("4096".equals(DownloadFilenames.headerIgnoreCase(headers, "CONTENT-LENGTH")));

        System.out.println("DownloadFilenames checks passed");
    }

    private static void assertSafeName(String name) {
        require(name != null && !name.isEmpty());
        require(!name.contains("/") && !name.contains("\\") && !name.contains(".."));
        require(!name.startsWith("."));
        for (int i = 0; i < name.length(); i++) {
            require(!Character.isISOControl(name.charAt(i)));
        }
    }

    private static void require(boolean value) {
        if (!value) throw new AssertionError("DownloadFilenames assertion failed");
    }
}
