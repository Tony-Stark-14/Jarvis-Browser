package dev.jarvis.browser;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.view.ViewGroup;
import android.widget.LinearLayout;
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
    private String lastAttemptedUri;
    private boolean canGoBack;
    private boolean canGoForward;
    private boolean loadedAnyPage;
    private final ArrayList<String[]> historyItems = new ArrayList<>();
    private int historyIndex = -1;

    PublicBrowser(MainActivity activity) { this.activity = activity; }

    static boolean allows(String url) { return Navigation.allows(url); }

    static boolean supportsBrowsing() { return true; }

    boolean hasSession() { return session != null || pending != null; }

    boolean hasLoadedPage() { return loadedAnyPage; }

    boolean canGoBack() { return canGoBack && online && session != null; }

    boolean canGoForward() { return canGoForward && online && session != null; }

    List<String[]> sessionHistory() { return new ArrayList<>(historyItems); }

    int historyIndex() { return historyIndex; }

    boolean navigate(String address) {
        if (session == null || !online || !allows(address)) return false;
        lastAttemptedUri = address;
        session.getSettings().setAllowJavascript(true);
        session.loadUri(address);
        return true;
    }

    boolean reload() {
        if (session == null || !online) return false;
        session.reload();
        return true;
    }

    boolean gotoHistoryIndex(int index) {
        if (session == null || !online || index < 0 || index >= historyItems.size()) return false;
        session.gotoHistoryIndex(index);
        return true;
    }

    boolean attach(LinearLayout container) {
        foreground = this;
        if (session == null || container == null) return false;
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
            try {
                String endpoint = "https://suggestqueries.google.com/complete/search?client=firefox&q="
                        + URLEncoder.encode(query, "UTF-8");
                connection = (HttpsURLConnection) new URL(endpoint).openConnection();
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(2500);
                connection.setReadTimeout(2500);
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
                }
            } catch (java.io.IOException | org.json.JSONException ignored) {
                // Search remains available when autocomplete is unreachable.
            } finally {
                if (connection != null) connection.disconnect();
            }
            activity.runOnUiThread(() -> result.accept(choices));
        });
    }

    void open(String address) {
        close();
        foreground = this;
        pending = address;
        lastAttemptedUri = address;
        if (!WAITING.contains(this)) WAITING.add(this);
        if (!online && !filterStarting) {
            ensureFilterStarted();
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

    private void ensureFilterStarted() {
        filterStarting = true;
        if (runtime == null) {
            runtime = GeckoRuntime.create(activity.getApplicationContext(),
                    new GeckoRuntimeSettings.Builder().remoteDebuggingEnabled(false)
                            .extensionsWebAPIEnabled(false).setLnaBlocking(true)
                            .setLnaEnabled(true).build());
        }
        runtime.getWebExtensionController().installBuiltIn("resource://android/assets/filter/")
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

    private void begin() {
        if (pending == null || !online || !allows(pending)) return;
        String target = pending;
        pending = null;
        lastAttemptedUri = target;
        LinearLayout container = activity.browserContainer(this, target);
        session = new GeckoSession(new GeckoSessionSettings.Builder().allowJavascript(true)
                .useTrackingProtection(true).suspendMediaWhenInactive(true).build());
        session.setNavigationDelegate(new GeckoSession.NavigationDelegate() {
            @Override public GeckoResult<AllowOrDeny> onLoadRequest(GeckoSession current, LoadRequest request) {
                String destination = Navigation.resultDestination(request.uri);
                boolean allowed = online && allows(destination);
                if (allowed && request.uri.equals(destination) && request.target != TARGET_WINDOW_NEW) {
                    lastAttemptedUri = destination;
                    current.getSettings().setAllowJavascript(true);
                    return GeckoResult.fromValue(AllowOrDeny.ALLOW);
                }
                activity.runOnUiThread(() -> {
                    if (session != current) return;
                    if (allowed && online) {
                        navigate(destination);
                    } else if (online && Navigation.isGoogleRedirect(destination)) {
                        resolveGoogleRedirect(destination, resolved -> {
                            if (session != current) return;
                            if (online && allows(resolved)) navigate(resolved);
                            else activity.browserBlocked(PublicBrowser.this, resolved,
                                    "This site is blocked by Jarvis content rules.");
                        });
                    } else {
                        activity.browserBlocked(PublicBrowser.this, destination,
                                "This site is blocked by Jarvis content rules.");
                    }
                });
                return GeckoResult.fromValue(AllowOrDeny.DENY);
            }
            @Override public GeckoResult<AllowOrDeny> onSubframeLoadRequest(GeckoSession current, LoadRequest request) {
                String destination = Navigation.resultDestination(request.uri);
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
                if (failedUri == null || "about:blank".equals(failedUri)) return GeckoResult.fromValue(null);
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
        session.setHistoryDelegate(new GeckoSession.HistoryDelegate() {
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
        session.setPermissionDelegate(new GeckoSession.PermissionDelegate() {
            @Override public void onAndroidPermissionsRequest(GeckoSession current, String[] permissions, Callback callback) {
                callback.reject();
            }
            @Override public GeckoResult<Integer> onContentPermissionRequest(GeckoSession current, ContentPermission permission) {
                return GeckoResult.fromValue(ContentPermission.VALUE_DENY);
            }
            @Override public void onMediaPermissionRequest(GeckoSession current, String uri,
                    MediaSource[] videos, MediaSource[] audios, MediaCallback callback) {
                callback.reject();
            }
        });
        session.setContentDelegate(new GeckoSession.ContentDelegate() {
            @Override public void onTitleChange(GeckoSession current, String title) {
                if (session == current) activity.browserTitle(PublicBrowser.this, title);
            }
            @Override public void onContextMenu(GeckoSession current, int x, int y, ContextElement element) {
                String elementLink = element == null ? null : Navigation.resultDestination(element.linkUri);
                if (allows(elementLink)) {
                    showPageActions(elementLink);
                } else if (Navigation.isGoogleRedirect(elementLink)) {
                    resolveGoogleRedirect(elementLink, resolved -> {
                        if (activity.isDestroyed() || session != current) return;
                        if (allows(resolved)) showPageActions(resolved);
                    });
                } else if (element == null || element.linkUri == null) {
                    String currentAddress = activity.currentBrowserAddress();
                    if (allows(currentAddress)) showPageActions(currentAddress);
                }
            }
            @Override public void onCrash(GeckoSession current) {
                activity.runOnUiThread(() -> {
                    if (session == current)
                        activity.browserLoadError(PublicBrowser.this, lastAttemptedUri, "The browser engine stopped.");
                });
            }
        });
        session.open(runtime);
        if (container != null) attach(container);
        else session.setActive(false);
        session.loadUri(target);
    }

    private void showPageActions(String link) {
        if (!allows(link)) return;
        new AlertDialog.Builder(activity).setTitle("Page actions")
                .setItems(new String[]{"Copy link", "Share link to Notion or Drive"}, (dialog, position) -> {
                    if (position == 0) {
                        ClipboardManager clipboard = activity.getSystemService(ClipboardManager.class);
                        if (clipboard != null) clipboard.setPrimaryClip(ClipData.newPlainText("Jarvis link", link));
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
                try {
                    connection = (HttpsURLConnection) new URL(resolved).openConnection();
                    connection.setInstanceFollowRedirects(false);
                    connection.setRequestMethod("GET");
                    connection.setConnectTimeout(4000);
                    connection.setReadTimeout(4000);
                    int code = connection.getResponseCode();
                    if (code >= 300 && code < 400) {
                        String location = connection.getHeaderField("Location");
                        if (location != null && !location.trim().isEmpty()) {
                            String candidate = new URL(new URL(resolved), location.trim()).toString();
                            resolved = Navigation.resultDestination(candidate);
                            continue;
                        }
                    }
                    break;
                } catch (java.io.IOException ignored) {
                    break;
                } finally {
                    if (connection != null) connection.disconnect();
                }
            }
            final String outcome = resolved;
            activity.runOnUiThread(() -> result.accept(outcome));
        });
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
        pending = null;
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
        lastAttemptedUri = null;
        historyItems.clear();
        historyIndex = -1;
    }
}
