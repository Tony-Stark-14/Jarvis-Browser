package dev.jarvis.browser;

import android.app.Activity;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.*;
import android.widget.*;
import java.io.*;
import java.net.URI;
import java.util.*;

public final class ProjectActivity extends Activity {
    private WebView view;
    private static final String CSP = "default-src 'none'; script-src 'self' 'unsafe-inline'; " +
            "style-src 'self' 'unsafe-inline'; img-src 'self' data:; media-src 'self'; " +
            "font-src 'self' data:; connect-src 'self'; frame-ancestors 'none'; " +
            "base-uri 'none'; form-action 'none'; worker-src 'none'";
    private static final Map<String, String> TYPES = Map.ofEntries(
            Map.entry("html","text/html"), Map.entry("htm","text/html"),
            Map.entry("js","text/javascript"), Map.entry("mjs","text/javascript"),
            Map.entry("css","text/css"), Map.entry("json","application/json"),
            Map.entry("png","image/png"), Map.entry("jpg","image/jpeg"), Map.entry("jpeg","image/jpeg"),
            Map.entry("webp","image/webp"), Map.entry("gif","image/gif"), Map.entry("svg","image/svg+xml"),
            Map.entry("ico","image/x-icon"), Map.entry("woff","font/woff"), Map.entry("woff2","font/woff2"),
            Map.entry("mp4","video/mp4"), Map.entry("webm","video/webm"), Map.entry("mp3","audio/mpeg"),
            Map.entry("txt","text/plain"), Map.entry("wasm","application/wasm"));

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        Projects.Project project = new Projects(getFilesDir()).get(getIntent().getStringExtra("projectId"));
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        setContentView(layout);
        MainActivity.protectInsets(layout);
        Button back = new Button(this);
        back.setText(project == null ? "Project unavailable · Back" : "‹  " + project.title());
        back.setOnClickListener(v -> finish());
        layout.addView(back);
        if (project == null) return;
        String host = project.id() + ".jarvis.invalid";
        view = new WebView(this);
        view.setWebChromeClient(new WebChromeClient() {
            @Override public void onPermissionRequest(PermissionRequest request) { request.deny(); }
        });
        WebSettings settings = view.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setBlockNetworkLoads(true);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setSupportMultipleWindows(false);
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, false);
        view.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView w, WebResourceRequest request) {
                return !request.isForMainFrame() || !local(request.getUrl(), host);
            }
            @Override public WebResourceResponse shouldInterceptRequest(WebView w, WebResourceRequest request) {
                if (!"GET".equals(request.getMethod()) || !local(request.getUrl(), host)) return deny();
                try {
                    String path = request.getUrl().getPath();
                    if (path == null || !path.startsWith("/") || path.contains("\\")) return deny();
                    File file = new File(project.directory(), path.substring(1)).getCanonicalFile();
                    if (!file.toPath().startsWith(project.directory().getCanonicalFile().toPath())) return deny();
                    if (file.isDirectory()) file = new File(file, "index.html");
                    if (!file.isFile()) return deny();
                    String name = file.getName();
                    int dot = name.lastIndexOf('.');
                    String type = dot < 0 ? "application/octet-stream" :
                            TYPES.getOrDefault(name.substring(dot + 1).toLowerCase(Locale.ROOT), "application/octet-stream");
                    return new WebResourceResponse(type, type.startsWith("text/") ? "UTF-8" : null,
                            200, "OK", Map.of("Content-Security-Policy", CSP,
                                    "X-Content-Type-Options", "nosniff", "Cache-Control", "no-store"),
                            new FileInputStream(file));
                } catch (IOException | IllegalArgumentException e) { return deny(); }
            }
        });
        view.setDownloadListener((url, agent, disposition, type, length) -> {});
        layout.addView(view, new LinearLayout.LayoutParams(-1, 0, 1));
        view.loadUrl("https://" + host + "/index.html");
    }

    private static boolean local(Uri uri, String host) {
        try {
            URI strict = new URI(uri.toString());
            return "https".equals(strict.getScheme()) && host.equals(strict.getRawAuthority());
        } catch (Exception e) { return false; }
    }

    private static WebResourceResponse deny() {
        return new WebResourceResponse("text/plain", "UTF-8", 403, "Blocked",
                Map.of("Content-Security-Policy", "default-src 'none'"), new ByteArrayInputStream(new byte[0]));
    }

    @Override protected void onDestroy() {
        if (view != null) {
            ((android.view.ViewGroup) view.getParent()).removeView(view);
            view.destroy();
        }
        super.onDestroy();
    }
}
