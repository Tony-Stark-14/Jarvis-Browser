package dev.jarvis.browser;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.function.Consumer;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONArray;
import org.json.JSONObject;
import org.mozilla.geckoview.*;

final class PublicBrowser {
    static final int FIND_FORWARD = GeckoSession.FINDER_FIND_FORWARD;
    static final int FIND_BACKWARDS = GeckoSession.FINDER_FIND_BACKWARDS;

    private static final ThreadPoolExecutor SUGGESTIONS = (ThreadPoolExecutor) Executors.newFixedThreadPool(1);
    private static final ThreadPoolExecutor REDIRECTS = (ThreadPoolExecutor) Executors.newFixedThreadPool(2);
    private static final List<PublicBrowser> WAITING = new ArrayList<>();
    private static GeckoRuntime runtime;
    private static WebExtension.Port activePort;
    private static PublicBrowser foreground;
    private static boolean online;
    private static boolean filterStarting;
    private final MainActivity activity;
    private GeckoSession session;
    private GeckoView view;
    private String pending;
    private boolean pendingBypassAppStore;
    private String allowWebOnce;
    private String lastAttemptedUri;
    private boolean canGoBack;
    private boolean canGoForward;
    private boolean loadedAnyPage;
    private boolean loading;
    private int loadProgress;
    private boolean secure;
    private boolean desktopMode;
    private int findGeneration;
    private String activeFindQuery;
    private final ArrayList<String[]> historyItems = new ArrayList<>();
    private int historyIndex = -1;

    PublicBrowser(MainActivity activity) { this.activity = activity; }

    static boolean allows(String url) { return Navigation.allows(url); }

    static boolean supportsBrowsing() { return true; }

    static boolean isFilterReady() { return online; }

    static void warmUp(Context context) {
        if (context == null) return;
        if (!online && !filterStarting) {
            ensureFilterStarted(context.getApplicationContext());
        } else if (runtime != null) {
            runtime.warmUp();
        }
    }

    boolean hasSession() { return session != null || pending != null; }

    boolean isSessionOpen() { return session != null && session.isOpen(); }

    boolean hasLoadedPage() { return loadedAnyPage; }

    boolean canGoBack() { return canGoBack && online && session != null; }

    boolean canGoForward() { return canGoForward && online && session != null; }

    boolean isLoading() { return loading; }

    int progress() { return loadProgress; }

    boolean isSecure() { return secure; }

    boolean isDesktopMode() { return desktopMode; }

    List<String[]> sessionHistory() { return new ArrayList<>(historyItems); }

    int historyIndex() { return historyIndex; }

    static Downloads.UrlFetcher createUrlFetcher() {
        return url -> {
            GeckoRuntime activeRuntime = runtime;
            if (activeRuntime != null) {
                WebRequest request = new WebRequest.Builder(url)
                        .header("Accept", "*/*")
                        .build();
                try {
                    WebResponse response = new GeckoWebExecutor(activeRuntime)
                            .fetch(request, GeckoWebExecutor.FETCH_FLAGS_NO_REDIRECTS)
                            .poll(30000L);
                    if (response != null) {
                        String location = DownloadFilenames.headerIgnoreCase(response.headers, "Location");
                        String disp = DownloadFilenames.headerIgnoreCase(response.headers, "Content-Disposition");
                        String mime = DownloadFilenames.headerIgnoreCase(response.headers, "Content-Type");
                        long len = parseContentLength(
                                DownloadFilenames.headerIgnoreCase(response.headers, "Content-Length"));
                        return new Downloads.FetchedResponse(
                                response.statusCode, location, disp, mime, len, response.body, null);
                    }
                } catch (Throwable ignored) {
                    // Fall back cleanly to HttpURLConnection below.
                }
            }
            return Downloads.fetchViaHttpUrlConnection(url);
        };
    }

    boolean navigate(String address) {
        return navigate(address, false);
    }

    boolean navigate(String address, boolean bypassAppStore) {
        if (DownloadPolicy.shouldReopenSession(session != null, session != null && session.isOpen(), false)
                || !online || !allows(address)) {
            return false;
        }
        clearFindInPage();
        allowWebOnce = bypassAppStore ? address : null;
        lastAttemptedUri = address;
        session.getSettings().setAllowJavascript(true);
        session.loadUri(address);
        return true;
    }

    boolean reload() {
        if (session == null || !online) return false;
        clearFindInPage();
        session.reload();
        return true;
    }

    void stopLoading() {
        if (session != null && online) session.stop();
    }

    boolean setDesktopMode(boolean enabled) {
        if (desktopMode == enabled) return false;
        desktopMode = enabled;
        if (session != null) {
            applyDesktopSettings(session);
            if (online && session.isOpen()) {
                clearFindInPage();
                session.reload();
            }
        }
        return true;
    }

    void findInPage(String query, int flags, Consumer<int[]> result) {
        if (session == null || !online || query == null || query.isEmpty()) {
            clearFindInPage();
            if (result != null) activity.runOnUiThread(() -> result.accept(new int[]{0, 0}));
            return;
        }
        final int gen = ++findGeneration;
        activeFindQuery = query;
        final GeckoSession targetSession = session;
        SessionFinder finder = targetSession.getFinder();
        finder.setDisplayFlags(GeckoSession.FINDER_DISPLAY_HIGHLIGHT_ALL);
        finder.find(query, flags).accept(found -> {
            if (session != targetSession || gen != findGeneration || !query.equals(activeFindQuery)) return;
            int current = (found != null && found.found) ? found.current : 0;
            int total = found != null ? found.total : 0;
            if (result != null) {
                activity.runOnUiThread(() -> {
                    if (session == targetSession && gen == findGeneration && query.equals(activeFindQuery)) {
                        result.accept(new int[]{current, total});
                    }
                });
            }
        }, error -> {
            if (result != null && session == targetSession && gen == findGeneration) {
                activity.runOnUiThread(() -> result.accept(new int[]{0, 0}));
            }
        });
    }

    void clearFindInPage() {
        findGeneration++;
        activeFindQuery = null;
        if (session != null) session.getFinder().clear();
    }

    static void clearBrowsingData(boolean clearCache, boolean clearCookies, Runnable onDone) {
        final Handler main = new Handler(Looper.getMainLooper());
        long flags = 0L;
        if (clearCache) flags |= StorageController.ClearFlags.ALL_CACHES;
        if (clearCookies) flags |= StorageController.ClearFlags.COOKIES | StorageController.ClearFlags.SITE_DATA;
        if (runtime == null || flags == 0L) {
            if (onDone != null) main.post(onDone);
            return;
        }
        runtime.getStorageController().clearData(flags).accept(
                ignored -> { if (onDone != null) main.post(onDone); },
                ignored -> { if (onDone != null) main.post(onDone); });
    }

    boolean gotoHistoryIndex(int index) {
        if (session == null || !online || index < 0 || index >= historyItems.size()) return false;
        clearFindInPage();
        session.gotoHistoryIndex(index);
        return true;
    }

    boolean attach(LinearLayout container) {
        foreground = this;
        if (session == null || !session.isOpen() || container == null) return false;
        if (view == null) {
            view = new GeckoView(activity);
            container.addView(view, new LinearLayout.LayoutParams(-1, 0, 1));
        } else if (view.getParent() != container) {
            if (view.getParent() instanceof ViewGroup) ((ViewGroup) view.getParent()).removeView(view);
            container.addView(view, new LinearLayout.LayoutParams(-1, 0, 1));
        }
        view.setSession(session);
        session.setActive(true);
        return true;
    }

    void detach() {
        clearFindInPage();
        if (view != null) {
            view.releaseSession();
            if (view.getParent() instanceof ViewGroup) ((ViewGroup) view.getParent()).removeView(view);
            view = null;
        }
        if (session != null) session.setActive(false);
    }

    void suggest(String query, Consumer<List<String>> result) {
        SUGGESTIONS.getQueue().clear();
        SUGGESTIONS.execute(() -> {
            List<String> choices = new ArrayList<>();
            HttpsURLConnection connection = null;
            boolean disconnect = false;
            try {
                String endpoint = "https://suggestqueries.google.com/complete/search?client=firefox&q="
                        + URLEncoder.encode(query, "UTF-8");
                connection = (HttpsURLConnection) new URL(endpoint).openConnection();
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(2000);
                connection.setReadTimeout(2000);
                if (connection.getResponseCode() == 200) {
                    try (InputStream input = connection.getInputStream()) {
                        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                        byte[] buffer = new byte[1024];
                        int count;
                        while ((count = input.read(buffer)) != -1 && bytes.size() + count <= 16384) {
                            bytes.write(buffer, 0, count);
                        }
                        JSONArray payload = new JSONArray(new String(bytes.toByteArray(), StandardCharsets.UTF_8))
                                .getJSONArray(1);
                        for (int i = 0; i < payload.length() && choices.size() < 5; i++) {
                            String suggestion = payload.optString(i).trim();
                            if (suggestion.length() <= 120 && Navigation.isSearchQuery(suggestion)) choices.add(suggestion);
                        }
                    }
                } else {
                    drainQuietly(connection.getErrorStream());
                }
            } catch (java.io.IOException | org.json.JSONException ignored) {
                disconnect = true;
                // Search remains available when autocomplete is unreachable.
            } finally {
                if (disconnect && connection != null) connection.disconnect();
            }
            activity.runOnUiThread(() -> result.accept(choices));
        });
    }

    void open(String address) {
        open(address, false);
    }

    void open(String address, boolean bypassAppStore) {
        close();
        foreground = this;
        pending = address;
        pendingBypassAppStore = bypassAppStore;
        lastAttemptedUri = address;
        if (!WAITING.contains(this)) WAITING.add(this);
        if (!online && !filterStarting) {
            ensureFilterStarted(activity.getApplicationContext());
        }
        if (online) {
            WAITING.remove(this);
            begin();
        } else {
            activity.getWindow().getDecorView().postDelayed(() -> {
                if (pending != null && !online) {
                    String failed = pending;
                    WAITING.remove(this);
                    pending = null;
                    filterStarting = false;
                    activity.browserLoadError(this, failed, "The request filter did not start.");
                }
            }, 20000);
        }
    }

    private static void ensureFilterStarted(Context appContext) {
        filterStarting = true;
        if (runtime == null) {
            ContentBlocking.Settings contentBlocking = new ContentBlocking.Settings.Builder()
                    .cookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_ALL)
                    .cookieBehaviorPrivateMode(ContentBlocking.CookieBehavior.ACCEPT_ALL)
                    .cookiePurging(false)
                    .enhancedTrackingProtectionLevel(ContentBlocking.EtpLevel.NONE)
                    .antiTracking(ContentBlocking.AntiTracking.NONE)
                    .bounceTrackingProtectionMode(
                            ContentBlocking.BounceTrackingProtectionMode.BOUNCE_TRACKING_PROTECTION_MODE_DISABLED)
                    .queryParameterStrippingEnabled(false)
                    .safeBrowsing(ContentBlocking.SafeBrowsing.DEFAULT)
                    .build();
            GeckoRuntimeSettings settings = new GeckoRuntimeSettings.Builder()
                    .remoteDebuggingEnabled(false)
                    .extensionsWebAPIEnabled(false)
                    .contentBlocking(contentBlocking)
                    .loginAutofillEnabled(true)
                    .translationsOfferPopup(false)
                    .setLnaBlocking(true)
                    .setLnaEnabled(true)
                    .build();
            settings.setFetchPriorityEnabled(true);
            settings.setParallelMarkingEnabled(true);
            runtime = GeckoRuntime.create(appContext, settings);
            runtime.warmUp();
        }
        runtime.getWebExtensionController()
                .installBuiltIn("resource://android/assets/filter/")
                .accept(extension -> extension.setMessageDelegate(new WebExtension.MessageDelegate() {
                    @Override public void onConnect(WebExtension.Port port) {
                        port.setDelegate(new WebExtension.PortDelegate() {
                            @Override public void onPortMessage(Object message, WebExtension.Port sender) {
                                if (message instanceof JSONObject) {
                                    JSONObject json = (JSONObject) message;
                                    if ("ready".equals(json.optString("type")) && json.optInt("policy") == 2) {
                                        activePort = sender;
                                        online = true;
                                        filterStarting = false;
                                        try {
                                            sender.postMessage(new JSONObject().put("type", "ack"));
                                        } catch (org.json.JSONException ignored) {}
                                        List<PublicBrowser> readyTargets = new ArrayList<>(WAITING);
                                        WAITING.clear();
                                        for (PublicBrowser target : readyTargets) target.begin();
                                    }
                                }
                            }
                            @Override public void onDisconnect(WebExtension.Port sender) {
                                if (sender == activePort) {
                                    activePort = null;
                                    online = false;
                                    filterStarting = false;
                                }
                            }
                        });
                    }
                }, "jarvisPolicy"), error -> {
                    filterStarting = false;
                    List<PublicBrowser> failedTargets = new ArrayList<>(WAITING);
                    WAITING.clear();
                    for (PublicBrowser target : failedTargets) {
                        String failed = target.pending != null ? target.pending : target.lastAttemptedUri;
                        target.pending = null;
                        target.activity.browserLoadError(target, failed, "Could not start the request filter.");
                    }
                });
    }

    private GeckoSessionSettings defaultSessionSettings() {
        return new GeckoSessionSettings.Builder()
                .usePrivateMode(false)
                .allowJavascript(true)
                .useTrackingProtection(false)
                .suspendMediaWhenInactive(true)
                .userAgentMode(desktopMode
                        ? GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
                        : GeckoSessionSettings.USER_AGENT_MODE_MOBILE)
                .viewportMode(desktopMode
                        ? GeckoSessionSettings.VIEWPORT_MODE_DESKTOP
                        : GeckoSessionSettings.VIEWPORT_MODE_MOBILE)
                .build();
    }

    private void applyDesktopSettings(GeckoSession targetSession) {
        if (targetSession == null) return;
        GeckoSessionSettings s = targetSession.getSettings();
        s.setUserAgentMode(desktopMode
                ? GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
                : GeckoSessionSettings.USER_AGENT_MODE_MOBILE);
        s.setViewportMode(desktopMode
                ? GeckoSessionSettings.VIEWPORT_MODE_DESKTOP
                : GeckoSessionSettings.VIEWPORT_MODE_MOBILE);
    }

    GeckoSession prepareChildSession(String initialUri) {
        close();
        foreground = this;
        lastAttemptedUri = initialUri;
        session = new GeckoSession(defaultSessionSettings());
        configureSession(session);
        return session;
    }

    private void begin() {
        if (pending == null || !online || !allows(pending)) return;
        String target = pending;
        boolean bypassAppStore = pendingBypassAppStore;
        pending = null;
        pendingBypassAppStore = false;
        allowWebOnce = bypassAppStore ? target : null;
        lastAttemptedUri = target;
        LinearLayout container = activity.browserContainer(this, target);
        session = new GeckoSession(defaultSessionSettings());
        configureSession(session);
        session.open(runtime);
        if (container != null) attach(container);
        else session.setActive(false);
        session.loadUri(target);
    }

    private void configureSession(GeckoSession targetSession) {
        targetSession.setNavigationDelegate(new GeckoSession.NavigationDelegate() {
            @Override public GeckoResult<AllowOrDeny> onLoadRequest(GeckoSession current, LoadRequest request) {
                if (session != current) return GeckoResult.fromValue(AllowOrDeny.DENY);
                String rawUri = request.uri;
                String rawTrimmed = rawUri == null ? "" : rawUri.trim();
                boolean blankUri = rawTrimmed.isEmpty() || "about:blank".equalsIgnoreCase(rawTrimmed);
                if (request.target == TARGET_WINDOW_NEW) {
                    boolean triggerOk = request.triggerUri == null || allows(request.triggerUri);
                    if (online && blankUri && triggerOk) {
                        return GeckoResult.fromValue(AllowOrDeny.ALLOW);
                    }
                    String destination = Navigation.resultDestination(rawUri);
                    if (!online) {
                        activity.runOnUiThread(() -> {
                            if (session == current) {
                                activity.browserBlocked(PublicBrowser.this, destination,
                                        "This site is blocked by Jarvis content rules.");
                            }
                        });
                        return GeckoResult.fromValue(AllowOrDeny.DENY);
                    }
                    ExternalLinks.Verdict verdict = ExternalLinks.classify(destination);
                    if (verdict == ExternalLinks.Verdict.ALLOW_WEB && rawUri != null && rawUri.equals(destination)) {
                        return GeckoResult.fromValue(AllowOrDeny.ALLOW);
                    }
                    activity.runOnUiThread(() -> {
                        if (session != current) return;
                        if (verdict == ExternalLinks.Verdict.ALLOW_WEB) {
                            activity.openNewTab(PublicBrowser.this, destination);
                        } else if (verdict == ExternalLinks.Verdict.GOOGLE_REDIRECT) {
                            resolveGoogleRedirect(destination, resolved -> {
                                if (session != current) return;
                                activity.handleResolvedRedirect(PublicBrowser.this, resolved, true);
                            });
                        } else if (verdict == ExternalLinks.Verdict.ROUTE_APP_STORE
                                || verdict == ExternalLinks.Verdict.ROUTE_EXTERNAL_APP
                                || verdict == ExternalLinks.Verdict.INTENT_URI) {
                            activity.handleExternalNavigation(PublicBrowser.this, destination, true);
                        } else {
                            activity.browserBlocked(PublicBrowser.this, destination,
                                    "This site is blocked by Jarvis content rules.");
                        }
                    });
                    return GeckoResult.fromValue(AllowOrDeny.DENY);
                }
                if (online && blankUri && (request.triggerUri == null || allows(request.triggerUri))) {
                    return GeckoResult.fromValue(AllowOrDeny.ALLOW);
                }
                String destination = Navigation.resultDestination(rawUri);
                if (!online) {
                    activity.runOnUiThread(() -> {
                        if (session == current) {
                            activity.browserBlocked(PublicBrowser.this, destination,
                                    "This site is blocked by Jarvis content rules.");
                        }
                    });
                    return GeckoResult.fromValue(AllowOrDeny.DENY);
                }
                if (allowWebOnce != null && allowWebOnce.equals(destination)) {
                    allowWebOnce = null;
                    if (allows(destination)) {
                        lastAttemptedUri = destination;
                        current.getSettings().setAllowJavascript(true);
                        return GeckoResult.fromValue(AllowOrDeny.ALLOW);
                    }
                }
                ExternalLinks.Verdict verdict = ExternalLinks.classify(destination);
                if (verdict == ExternalLinks.Verdict.ALLOW_WEB && rawUri != null && rawUri.equals(destination)) {
                    lastAttemptedUri = destination;
                    current.getSettings().setAllowJavascript(true);
                    return GeckoResult.fromValue(AllowOrDeny.ALLOW);
                }
                activity.runOnUiThread(() -> {
                    if (session != current) return;
                    if (verdict == ExternalLinks.Verdict.ALLOW_WEB) {
                        navigate(destination);
                    } else if (verdict == ExternalLinks.Verdict.GOOGLE_REDIRECT) {
                        resolveGoogleRedirect(destination, resolved -> {
                            if (session != current) return;
                            activity.handleResolvedRedirect(PublicBrowser.this, resolved, false);
                        });
                    } else if (verdict == ExternalLinks.Verdict.ROUTE_APP_STORE
                            || verdict == ExternalLinks.Verdict.ROUTE_EXTERNAL_APP
                            || verdict == ExternalLinks.Verdict.INTENT_URI) {
                        activity.handleExternalNavigation(PublicBrowser.this, destination, false);
                    } else {
                        activity.browserBlocked(PublicBrowser.this, destination,
                                "This site is blocked by Jarvis content rules.");
                    }
                });
                return GeckoResult.fromValue(AllowOrDeny.DENY);
            }
            @Override public GeckoResult<GeckoSession> onNewSession(GeckoSession current, String uri) {
                if (session != current || !online || activity.isDestroyed()) {
                    return GeckoResult.fromValue(null);
                }
                String raw = uri == null ? "" : uri.trim();
                boolean blankPopup = raw.isEmpty() || "about:blank".equalsIgnoreCase(raw);
                String destination = blankPopup ? null : Navigation.resultDestination(raw);
                if (!blankPopup) {
                    ExternalLinks.Verdict verdict = ExternalLinks.classify(destination);
                    if (verdict == ExternalLinks.Verdict.GOOGLE_REDIRECT) {
                        resolveGoogleRedirect(destination, resolved -> {
                            if (session != current) return;
                            activity.handleResolvedRedirect(PublicBrowser.this, resolved, true);
                        });
                        return GeckoResult.fromValue(null);
                    }
                    if (verdict == ExternalLinks.Verdict.ROUTE_APP_STORE
                            || verdict == ExternalLinks.Verdict.ROUTE_EXTERNAL_APP
                            || verdict == ExternalLinks.Verdict.INTENT_URI) {
                        activity.handleExternalNavigation(PublicBrowser.this, destination, true);
                        return GeckoResult.fromValue(null);
                    }
                    if (verdict != ExternalLinks.Verdict.ALLOW_WEB) {
                        activity.browserBlocked(PublicBrowser.this, destination,
                                "This site is blocked by Jarvis content rules.");
                        return GeckoResult.fromValue(null);
                    }
                }
                PublicBrowser child = activity.openChildTab(PublicBrowser.this, destination);
                if (child == null) return GeckoResult.fromValue(null);
                return GeckoResult.fromValue(child.prepareChildSession(destination));
            }
            @Override public GeckoResult<AllowOrDeny> onSubframeLoadRequest(GeckoSession current, LoadRequest request) {
                String raw = request.uri == null ? "" : request.uri.trim();
                if (online && ("about:blank".equalsIgnoreCase(raw) || "about:srcdoc".equalsIgnoreCase(raw))
                        && (request.triggerUri == null || allows(request.triggerUri))) {
                    return GeckoResult.fromValue(AllowOrDeny.ALLOW);
                }
                String destination = Navigation.resultDestination(raw);
                return GeckoResult.fromValue(online && allows(destination) ? AllowOrDeny.ALLOW : AllowOrDeny.DENY);
            }
            @Override public void onCanGoBack(GeckoSession current, boolean allowed) {
                if (session == current) {
                    canGoBack = allowed;
                    activity.browserNavigationState(PublicBrowser.this);
                }
            }
            @Override public void onCanGoForward(GeckoSession current, boolean allowed) {
                if (session == current) {
                    canGoForward = allowed;
                    activity.browserNavigationState(PublicBrowser.this);
                }
            }
            @Override public void onLocationChange(GeckoSession current, String location,
                   java.util.List<GeckoSession.PermissionDelegate.ContentPermission> permissions, Boolean gesture) {
                if (session != current || location == null) return;
                String destination = Navigation.resultDestination(location);
                if ("about:blank".equalsIgnoreCase(destination)) return;
                if (!allows(destination)) {
                    activity.browserBlocked(PublicBrowser.this, destination,
                            "This site is blocked by Jarvis content rules.");
                    return;
                }
                current.getSettings().setAllowJavascript(true);
                loadedAnyPage = true;
                activity.browserLocation(PublicBrowser.this, destination);
            }
            @Override public GeckoResult<String> onLoadError(GeckoSession current, String uri, WebRequestError error) {
                if (session != current) return GeckoResult.fromValue(null);
                String failedUri = uri != null ? Navigation.resultDestination(uri) : lastAttemptedUri;
                if (failedUri == null || "about:blank".equalsIgnoreCase(failedUri)) return GeckoResult.fromValue(null);
                activity.runOnUiThread(() -> {
                    if (session != current) return;
                    if (!allows(failedUri)) {
                        activity.browserBlocked(PublicBrowser.this, failedUri,
                                "This site is blocked by Jarvis content rules.");
                    } else {
                        activity.browserLoadError(PublicBrowser.this, failedUri, describeError(error));
                    }
                });
                return GeckoResult.fromValue(null);
            }
        });
        targetSession.setHistoryDelegate(new GeckoSession.HistoryDelegate() {
            @Override public void onHistoryStateChange(GeckoSession current, HistoryList list) {
                if (session != current || list == null) return;
                historyItems.clear();
                for (HistoryItem item : list) {
                    String itemUri = item.getUri();
                    String itemTitle = item.getTitle();
                    historyItems.add(new String[]{itemUri == null ? "" : itemUri, itemTitle == null ? "" : itemTitle});
                }
                historyIndex = list.getCurrentIndex();
            }
        });
        targetSession.setPermissionDelegate(new GeckoSession.PermissionDelegate() {
            @Override public void onAndroidPermissionsRequest(GeckoSession current, String[] permissions, Callback callback) {
                callback.reject();
            }
            @Override public GeckoResult<Integer> onContentPermissionRequest(GeckoSession current, ContentPermission permission) {
                if (permission != null && (allows(permission.uri)
                        || (permission.thirdPartyOrigin != null && allows(permission.thirdPartyOrigin)))
                        && (permission.permission == GeckoSession.PermissionDelegate.PERMISSION_STORAGE_ACCESS
                                || permission.permission == GeckoSession.PermissionDelegate.PERMISSION_PERSISTENT_STORAGE)) {
                    return GeckoResult.fromValue(ContentPermission.VALUE_ALLOW);
                }
                return GeckoResult.fromValue(ContentPermission.VALUE_DENY);
            }
            @Override public void onMediaPermissionRequest(GeckoSession current, String uri,
                    MediaSource[] videos, MediaSource[] audios, MediaCallback callback) {
                callback.reject();
            }
        });
        targetSession.setContentDelegate(new GeckoSession.ContentDelegate() {
            @Override public void onTitleChange(GeckoSession current, String title) {
                if (session == current) activity.browserTitle(PublicBrowser.this, title);
            }
            @Override public void onCloseRequest(GeckoSession current) {
                if (session == current) {
                    activity.runOnUiThread(() -> {
                        if (session == current && !activity.isDestroyed()) {
                            activity.closeChildTab(PublicBrowser.this);
                        }
                    });
                }
            }
            @Override public void onContextMenu(GeckoSession current, int x, int y, ContextElement element) {
                String elementLink = element == null ? null : Navigation.resultDestination(element.linkUri);
                String srcLink = (elementLink == null && element != null)
                        ? Navigation.resultDestination(element.srcUri) : null;
                String candidate = elementLink != null ? elementLink : srcLink;
                if (allows(candidate)) {
                    showPageActions(candidate);
                } else if (Navigation.isGoogleRedirect(candidate)) {
                    resolveGoogleRedirect(candidate, resolved -> {
                        if (activity.isDestroyed() || session != current) return;
                        if (allows(resolved)) showPageActions(resolved);
                    });
                } else if (element == null || (element.linkUri == null && element.srcUri == null)) {
                    String currentAddress = activity.currentBrowserAddress();
                    if (allows(currentAddress)) showPageActions(currentAddress);
                }
            }
            @Override public void onExternalResponse(GeckoSession current, WebResponse response) {
                if (session != current || response == null) {
                    closeResponseQuietly(response);
                    return;
                }
                String destination = Navigation.resultDestination(response.uri);
                if (!online || !DownloadPolicy.isStreamableDownloadUri(destination)) {
                    closeResponseQuietly(response);
                    activity.runOnUiThread(() -> {
                        if (session == current && !activity.isDestroyed()) {
                            activity.browserBlocked(PublicBrowser.this, destination,
                                    "This site is blocked by Jarvis content rules.");
                        }
                    });
                    return;
                }
                response.setReadTimeoutMillis(30000L);
                String disp = DownloadFilenames.headerIgnoreCase(response.headers, "Content-Disposition");
                String mime = DownloadFilenames.headerIgnoreCase(response.headers, "Content-Type");
                long length = parseContentLength(
                        DownloadFilenames.headerIgnoreCase(response.headers, "Content-Length"));
                activity.handleExternalDownload(
                        PublicBrowser.this, destination, disp, mime, length, response.body);
            }
            @Override public void onCrash(GeckoSession current) {
                activity.runOnUiThread(() -> {
                    if (session == current) {
                        session = null;
                        loading = false;
                        loadProgress = 0;
                        activity.browserLoadError(PublicBrowser.this, lastAttemptedUri, "The browser engine stopped.");
                    }
                });
            }
            @Override public void onKill(GeckoSession current) {
                activity.runOnUiThread(() -> {
                    if (session == current) {
                        session = null;
                        loading = false;
                        loadProgress = 0;
                        if (view != null && foreground == PublicBrowser.this) {
                            activity.browserLoadError(PublicBrowser.this, lastAttemptedUri,
                                    "The tab was suspended. Tap Try again to reload.");
                        }
                    }
                });
            }
        });
        targetSession.setProgressDelegate(new GeckoSession.ProgressDelegate() {
            @Override public void onPageStart(GeckoSession current, String url) {
                if (session != current) return;
                clearFindInPage();
                loading = true;
                loadProgress = 10;
                activity.browserPageStarted(PublicBrowser.this, Navigation.resultDestination(url));
            }
            @Override public void onPageStop(GeckoSession current, boolean success) {
                if (session != current) return;
                loading = false;
                loadProgress = 100;
                activity.browserPageStopped(PublicBrowser.this, success);
            }
            @Override public void onProgressChange(GeckoSession current, int progress) {
                if (session != current) return;
                loadProgress = Math.max(0, Math.min(100, progress));
                activity.browserProgress(PublicBrowser.this, loadProgress);
            }
            @Override public void onSecurityChange(GeckoSession current, SecurityInformation securityInfo) {
                if (session != current) return;
                secure = securityInfo != null && securityInfo.isSecure;
                activity.browserSecurity(PublicBrowser.this, secure);
            }
        });
    }

    private static void closeResponseQuietly(WebResponse response) {
        if (response == null || response.body == null) return;
        try {
            response.body.close();
        } catch (java.io.IOException ignored) {}
    }

    private static long parseContentLength(String header) {
        if (header == null || header.trim().isEmpty()) return -1L;
        try {
            return Long.parseLong(header.trim());
        } catch (NumberFormatException ignored) {
            return -1L;
        }
    }

    private void showPageActions(String link) {
        if (!allows(link)) return;
        boolean canOpenInApp = AppLauncher.canOpenInApp(activity, link);
        ArrayList<String> labels = new ArrayList<>();
        if (canOpenInApp) labels.add("Open in app");
        labels.add("Open in new tab");
        labels.add("Download link");
        labels.add("Copy link address");
        labels.add("Share link");
        new AlertDialog.Builder(activity).setTitle(link)
                .setItems(labels.toArray(new String[0]),
                        (dialog, position) -> {
                            String chosen = labels.get(position);
                            if ("Open in app".equals(chosen)) {
                                activity.handleExternalNavigation(PublicBrowser.this, link, false);
                            } else if ("Open in new tab".equals(chosen)) {
                                activity.openNewTab(PublicBrowser.this, link);
                            } else if ("Download link".equals(chosen)) {
                                activity.downloadFromContextMenu(link);
                            } else if ("Copy link address".equals(chosen)) {
                                ClipboardManager clipboard = activity.getSystemService(ClipboardManager.class);
                                if (clipboard != null) {
                                    clipboard.setPrimaryClip(ClipData.newPlainText("Jarvis link", link));
                                }
                                Toast.makeText(activity, "Link copied", Toast.LENGTH_SHORT).show();
                            } else {
                                Intent share = new Intent(Intent.ACTION_SEND).setType("text/plain")
                                        .putExtra(Intent.EXTRA_TEXT, link);
                                activity.startActivity(Intent.createChooser(share, "Share link"));
                            }
                        }).show();
    }

    void resolveGoogleRedirect(String address, Consumer<String> result) {
        if (!Navigation.isGoogleRedirect(address)) {
            activity.runOnUiThread(() -> result.accept(address));
            return;
        }
        REDIRECTS.execute(() -> {
            String resolved = address;
            for (int hop = 0; hop < 3 && Navigation.isGoogleRedirect(resolved); hop++) {
                HttpsURLConnection connection = null;
                boolean disconnect = false;
                try {
                    connection = (HttpsURLConnection) new URL(resolved).openConnection();
                    connection.setInstanceFollowRedirects(false);
                    connection.setRequestMethod("GET");
                    connection.setConnectTimeout(2500);
                    connection.setReadTimeout(2500);
                    int code = connection.getResponseCode();
                    if (code >= 300 && code < 400) {
                        String location = connection.getHeaderField("Location");
                        if (!drainQuietly(connection.getInputStream())) disconnect = true;
                        if (location != null && !location.trim().isEmpty()) {
                            String candidate = Navigation.resolveLocation(resolved, location);
                            if (candidate == null) break;
                            resolved = Navigation.resultDestination(candidate);
                            continue;
                        }
                    } else {
                        if (!drainQuietly(code >= 400 ? connection.getErrorStream() : connection.getInputStream())) {
                            disconnect = true;
                        }
                    }
                    break;
                } catch (java.io.IOException ignored) {
                    disconnect = true;
                    break;
                } finally {
                    if (disconnect && connection != null) connection.disconnect();
                }
            }
            final String outcome = resolved;
            activity.runOnUiThread(() -> result.accept(outcome));
        });
    }

    private static boolean drainQuietly(InputStream input) {
        if (input == null) return true;
        try {
            byte[] discard = new byte[512];
            int total = 0;
            int read;
            while (total < 4096 && (read = input.read(discard)) != -1) {
                total += read;
            }
            return input.read() == -1;
        } catch (java.io.IOException ignored) {
            return false;
        } finally {
            try { input.close(); } catch (java.io.IOException ignored) {}
        }
    }

    private static String describeError(WebRequestError error) {
        if (error == null) return "The page could not be reached.";
        if (error.code == WebRequestError.ERROR_OFFLINE) return "You are offline. Reconnect and try again.";
        if (error.code == WebRequestError.ERROR_UNKNOWN_HOST) return "Could not reach the server. Check your network connection.";
        if (error.code == WebRequestError.ERROR_NET_TIMEOUT) return "The connection timed out.";
        if (error.code == WebRequestError.ERROR_REDIRECT_LOOP) return "Too many redirects occurred.";
        if (error.category == WebRequestError.ERROR_CATEGORY_SECURITY) return "Secure connection verification failed.";
        return "Could not load this page right now.";
    }

    boolean goBack() {
        if (!canGoBack || !online || session == null) return false;
        session.goBack();
        return true;
    }

    boolean goForward() {
        if (!canGoForward || !online || session == null) return false;
        session.goForward();
        return true;
    }

    void close() {
        clearFindInPage();
        pending = null;
        pendingBypassAppStore = false;
        allowWebOnce = null;
        WAITING.remove(this);
        if (foreground == this) foreground = null;
        if (view != null) {
            view.releaseSession();
            if (view.getParent() instanceof ViewGroup) ((ViewGroup) view.getParent()).removeView(view);
            view = null;
        }
        if (session != null) { session.close(); session = null; }
        canGoBack = false;
        canGoForward = false;
        loadedAnyPage = false;
        loading = false;
        loadProgress = 0;
        secure = false;
        lastAttemptedUri = null;
        historyItems.clear();
        historyIndex = -1;
    }
}
