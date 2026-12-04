package dev.jarvis.browser;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import org.json.JSONObject;
import org.mozilla.geckoview.*;

final class PublicBrowser {
    private static GeckoRuntime runtime;
    private static WebExtension.Port activePort;
    private static PublicBrowser foreground;
    private static boolean online;
    private final MainActivity activity;
    private GeckoSession session;
    private GeckoView view;
    private String pending;
    private boolean canGoBack;

    PublicBrowser(MainActivity activity) { this.activity = activity; }

    static boolean allows(String url) { return Navigation.allows(url); }

    static boolean supportsBrowsing() { return true; }

    boolean navigate(String address) {
        if (session == null || !online || !allows(address)) return false;
        session.getSettings().setAllowJavascript(Navigation.isGoogleSearch(address));
        session.loadUri(address);
        return true;
    }

    void open(String address) {
        close();
        foreground = this;
        pending = address;
        if (runtime == null) {
            runtime = GeckoRuntime.create(activity.getApplicationContext(),
                    new GeckoRuntimeSettings.Builder().remoteDebuggingEnabled(false)
                            .extensionsWebAPIEnabled(false).setLnaBlocking(true)
                            .setLnaEnabled(true).build());
            runtime.getWebExtensionController().ensureBuiltIn("resource://android/assets/filter/", "policy@jarvis.invalid")
                    .accept(extension -> extension.setMessageDelegate(new WebExtension.MessageDelegate() {
                        @Override public void onConnect(WebExtension.Port port) {
                            port.setDelegate(new WebExtension.PortDelegate() {
                                @Override public void onPortMessage(Object message, WebExtension.Port sender) {
                                    if (message instanceof JSONObject) {
                                        JSONObject json = (JSONObject) message;
                                        if ("ready".equals(json.optString("type")) && json.optInt("policy") == 2) {
                                            activePort = sender;
                                            online = true;
                                            if (foreground != null) foreground.begin();
                                        }
                                    }
                                }
                                @Override public void onDisconnect(WebExtension.Port sender) {
                                    if (sender == activePort) {
                                        activePort = null;
                                        online = false;
                                        if (foreground != null && foreground.session != null)
                                            foreground.activity.blocked(null, "The request filter disconnected.");
                                    }
                                }
                            });
                        }
                    }, "jarvisPolicy"), error -> {
                        if (foreground != null) foreground.activity.blocked(null, "Could not start the request filter.");
                    });
        }
        if (online) begin();
        activity.getWindow().getDecorView().postDelayed(() -> {
            if (foreground == this && pending != null) {
                activity.blocked(null, "The request filter did not start.");
            }
        }, 15000);
    }

    private void begin() {
        if (pending == null || !online || !allows(pending)) return;
        String target = pending;
        pending = null;
        LinearLayout container = activity.browserContainer(target);
        view = new GeckoView(activity);
        container.addView(view, new LinearLayout.LayoutParams(-1, 0, 1));
        session = new GeckoSession(new GeckoSessionSettings.Builder().allowJavascript(Navigation.isGoogleSearch(target))
                .useTrackingProtection(true).suspendMediaWhenInactive(true).build());
        session.setNavigationDelegate(new GeckoSession.NavigationDelegate() {
            @Override public GeckoResult<AllowOrDeny> onLoadRequest(GeckoSession current, LoadRequest request) {
                String destination = Navigation.resultDestination(request.uri);
                boolean allowed = online && allows(destination);
                if (allowed && request.uri.equals(destination) && request.target != TARGET_WINDOW_NEW) {
                    current.getSettings().setAllowJavascript(Navigation.isGoogleSearch(destination));
                    return GeckoResult.fromValue(AllowOrDeny.ALLOW);
                }
                container.post(() -> {
                    if (session != current) return;
                    if (allowed && online) navigate(destination);
                    else activity.blocked(destination, "This destination is outside the work-site policy.");
                });
                return GeckoResult.fromValue(AllowOrDeny.DENY);
            }
            @Override public GeckoResult<AllowOrDeny> onSubframeLoadRequest(GeckoSession current, LoadRequest request) {
                return GeckoResult.fromValue(AllowOrDeny.DENY);
            }
            @Override public void onCanGoBack(GeckoSession current, boolean allowed) { canGoBack = allowed; }
            @Override public void onLocationChange(GeckoSession current, String location,
                   java.util.List<GeckoSession.PermissionDelegate.ContentPermission> permissions, Boolean gesture) {
                if (session == current && allows(location)) activity.browserLocation(location);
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
            @Override public void onContextMenu(GeckoSession current, int x, int y, ContextElement element) {
                String link = allows(element.linkUri) ? element.linkUri : activity.currentBrowserAddress();
                if (!allows(link)) return;
                new AlertDialog.Builder(activity).setTitle("Page actions")
                        .setItems(new String[]{"Copy link"}, (dialog, position) -> {
                            ClipboardManager clipboard = activity.getSystemService(ClipboardManager.class);
                            if (clipboard != null) clipboard.setPrimaryClip(ClipData.newPlainText("Jarvis link", link));
                        }).show();
            }
            @Override public void onCrash(GeckoSession current) {
                container.post(() -> {
                    if (session == current) activity.blocked(null, "The browser engine stopped.");
                });
            }
        });
        session.open(runtime);
        view.setSession(session);
        session.loadUri(target);
    }

    boolean goBack() {
        if (!canGoBack || !online || session == null) return false;
        session.goBack();
        return true;
    }

    void close() {
        pending = null;
        if (foreground == this) foreground = null;
        if (view != null) {
            view.releaseSession();
            if (view.getParent() instanceof ViewGroup) ((ViewGroup) view.getParent()).removeView(view);
            view = null;
        }
        if (session != null) { session.close(); session = null; }
        canGoBack = false;
    }
}
