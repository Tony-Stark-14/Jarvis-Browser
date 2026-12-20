package dev.jarvis.browser;

import android.app.Activity;
import android.app.role.RoleManager;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

public final class MainActivity extends Activity {
    private enum Overlay { NONE, HOME, OPENING, BLOCKED, ERROR, TABS, HISTORY, BOOKMARKS, DOWNLOADS, SETTINGS }

    private static final class TabState {
        TabState opener;
        String address;
        String pendingAddress;
        String title;
        PublicBrowser browser;
        Overlay overlay = Overlay.HOME;
        String overlayAddress;
        String overlayReason;

        void closeBrowser() {
            if (browser != null) {
                browser.close();
                browser = null;
            }
        }
    }

    private static final int REQ_BROWSER_ROLE = 1;
    private static final int REQ_NOTIFICATIONS = 3;

    private BrowserStore store;
    private Downloads downloads;
    private boolean askedNotifications;
    private boolean handledLaunchIntent;
    private int activeDownloadCount;
    private final LinkedHashMap<String, BrowserStore.DownloadEntry> liveDownloads = new LinkedHashMap<>();
    private final ArrayList<PublicBrowser> deferredClosures = new ArrayList<>();
    private final ArrayList<TabState> tabs = new ArrayList<>();
    private int selected;
    private Overlay screen = Overlay.NONE;
    private String historyFilterText = "";
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Runnable pendingSuggestions;

    private LinearLayout omniboxPill;
    private TextView omniboxIcon;
    private EditText addressBar;
    private Button clearAddressButton;
    private Button backButton;
    private Button forwardButton;
    private Button reloadButton;
    private Button tabsButton;
    private ProgressBar progressBar;
    private BrowserDialogs.FindBarController findBar;
    private LinearLayout suggestions;
    private LinearLayout homeSuggestions;
    private EditText homeSearchField;
    private FrameLayout workspace;
    private LinearLayout webLayer;
    private ScrollView overlayScroll;
    private LinearLayout body;

    private LinearLayout dlBanner;
    private TextView dlBannerTitle;
    private TextView dlBannerSub;
    private Button dlBannerAction;
    private BrowserStore.DownloadEntry bannerEntry;
    private PopupWindow activeMenu;
    private final Api33Back backDispatcher = new Api33Back();

    private final class Api33Back {
        private Object callback;
        private boolean registered;

        void sync(boolean enabled) {
            if (Build.VERSION.SDK_INT < 33 || enabled == registered) return;
            if (enabled) {
                if (callback == null) {
                    callback = (android.window.OnBackInvokedCallback) MainActivity.this::handleBackAction;
                }
                getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                        android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                        (android.window.OnBackInvokedCallback) callback);
                registered = true;
            } else if (callback != null) {
                getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(
                        (android.window.OnBackInvokedCallback) callback);
                registered = false;
            }
        }
    }

    private final BrowserOverlays.Host overlayHost = new BrowserOverlays.Host() {
        @Override public EditText buildHomeSearchField(LinearLayout pill, Button clearBtn) {
            homeSearchField = createSearchInput("Search Google", true, hasFocus -> {
                pill.setBackground(BrowserOverlays.roundRect(MainActivity.this,
                        BrowserOverlays.FIELD_BG, 16,
                        hasFocus ? BrowserOverlays.MINT : BrowserOverlays.BORDER,
                        hasFocus ? 2 : 1));
                clearBtn.setVisibility(hasFocus && homeSearchField.getText().length() > 0
                        ? View.VISIBLE : View.GONE);
            }, () -> {
                if (homeSearchField != null) {
                    clearBtn.setVisibility(homeSearchField.hasFocus() && homeSearchField.getText().length() > 0
                            ? View.VISIBLE : View.GONE);
                }
            });
            return homeSearchField;
        }
        @Override public void attachHomeSuggestions(LinearLayout box) { homeSuggestions = box; }
        @Override public void submitHomeQuery() { if (homeSearchField != null) submit(homeSearchField); }
        @Override public void openUrl(String url) { showAddress(url); }
        @Override public void openSettings() { showSettings(); }
        @Override public void openBookmarks() { showBookmarks(); }
        @Override public void showAddShortcut() { addShortcutFlow(); }
        @Override public void removeShortcut(BrowserStore.ShortcutEntry shortcut) {
            if (store.removeShortcut(shortcut.id)) {
                say("Removed shortcut");
                if (screen == Overlay.HOME) home();
                else if (screen == Overlay.BOOKMARKS) showBookmarks();
            }
        }
        @Override public void deleteHistoryEntry(String id, String activeFilter) {
            historyFilterText = activeFilter == null ? "" : activeFilter;
            if (store.deleteHistory(id)) showHistory();
        }
        @Override public void openClearData() { openClearDataDialog(); }
        @Override public void openOrInstallDownload(BrowserStore.DownloadEntry entry) {
            downloads.openOrInstall(MainActivity.this, entry);
        }
        @Override public void deleteDownload(BrowserStore.DownloadEntry entry) {
            downloads.deleteDownload(entry);
            if (bannerEntry != null && Objects.equals(bannerEntry.id, entry.id)) {
                hideDownloadBanner();
            }
            if (screen == Overlay.DOWNLOADS) showDownloads();
        }
        @Override public void newTab() { MainActivity.this.newTab(); }
        @Override public void closeAllTabs() { MainActivity.this.closeAllTabs(); }
        @Override public void selectTab(int index) {
            detachActiveBrowser();
            selected = index;
            restoreTab();
        }
        @Override public void closeTabAt(int index) { MainActivity.this.closeTabAt(index); }
        @Override public void finishBookmarksToHome() { navigateBack(); }
        @Override public void addCurrentBookmark() { toggleCurrentBookmark(); if (screen == Overlay.BOOKMARKS) showBookmarks(); }
        @Override public void removeBookmark(String idOrUrl) {
            if (store.removeBookmark(idOrUrl)) showBookmarks();
        }
        @Override public void requestDefaultBrowser() { requestBrowserRole(); }
        @Override public void reloadAfterError() { reloadCurrent(); }
        @Override public void navigateBack() { MainActivity.this.navigateBack(); }
    };

    private final BrowserDialogs.MenuHost menuHost = new BrowserDialogs.MenuHost() {
        @Override public void goBack() { navigateBack(); }
        @Override public void goForward() { navigateForward(); }
        @Override public void toggleBookmark() { toggleCurrentBookmark(); }
        @Override public void downloadCurrent() {
            String addr = currentPageUrl();
            if (addr != null) downloadFromContextMenu(addr);
        }
        @Override public void shareCurrent() { shareCurrentUrl(); }
        @Override public void newTab() { MainActivity.this.newTab(); }
        @Override public void openBookmarks() { showBookmarks(); }
        @Override public void openDownloads() { showDownloads(); }
        @Override public void openHistory() { showHistory(); }
        @Override public void openFindInPage() { openFindBar(); }
        @Override public void toggleDesktopSite() { MainActivity.this.toggleDesktopSite(); }
        @Override public void openSettings() { showSettings(); }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        store = BrowserStore.openAndroid(getFilesDir());
        downloads = new Downloads(this, store);
        downloads.setListener(this::onDownloadUpdated);
        buildShell();
        if (PublicBrowser.supportsBrowsing()) {
            ui.post(() -> PublicBrowser.warmUp(this));
        }

        ArrayList<String> restored = state == null ? null : state.getStringArrayList("tabs");
        boolean restoredTabs = false;
        if (restored != null && !restored.isEmpty()) {
            for (String url : restored) {
                TabState tab = new TabState();
                tab.address = url;
                tab.overlay = url == null ? Overlay.HOME : Overlay.OPENING;
                tabs.add(tab);
            }
            selected = Math.max(0, Math.min(tabs.size() - 1, state.getInt("tab")));
            restoreTab();
            restoredTabs = true;
        }
        boolean alreadyHandled = state != null && state.getBoolean("handledLaunchIntent", false);
        if (Intent.ACTION_VIEW.equals(getIntent().getAction())
                && getIntent().getDataString() != null && !alreadyHandled) {
            handledLaunchIntent = true;
            if (!restoredTabs) {
                tabs.add(new TabState());
            } else if (tabs.size() < 20) {
                detachActiveBrowser();
                tabs.add(new TabState());
                selected = tabs.size() - 1;
            }
            showAddress(getIntent().getDataString());
        } else if (!restoredTabs) {
            tabs.add(new TabState());
            home();
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getDataString() != null) {
            handledLaunchIntent = true;
            currentTab().opener = null;
            showAddress(intent.getDataString());
        }
    }

    @Override protected void onResume() {
        super.onResume();
        TabState tab = currentTab();
        if (tab != null && screen == Overlay.NONE && tab.browser != null && tab.browser.hasSession()) {
            tab.browser.attach(webLayer);
        }
        updateToolbar();
    }

    @Override protected void onPause() {
        dismissPopupMenu();
        super.onPause();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        ArrayList<String> savedTabs = new ArrayList<>(tabs.size());
        for (TabState tab : tabs) savedTabs.add(tab.address);
        state.putStringArrayList("tabs", savedTabs);
        state.putInt("tab", selected);
        state.putBoolean("handledLaunchIntent", handledLaunchIntent);
        super.onSaveInstanceState(state);
    }

    private TabState currentTab() {
        if (tabs.isEmpty()) tabs.add(new TabState());
        selected = Math.max(0, Math.min(selected, tabs.size() - 1));
        return tabs.get(selected);
    }

    private void buildShell() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BrowserOverlays.BG);
        setContentView(root);
        protectInsets(root);

        // Top toolbar (#172127)
        LinearLayout toolbar = new LinearLayout(this);
        toolbar.setOrientation(LinearLayout.HORIZONTAL);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setBackgroundColor(BrowserOverlays.TOOLBAR_BG);
        toolbar.setPadding(dp(6), dp(6), dp(6), dp(6));
        root.addView(toolbar);

        backButton = tool("⌂", "Home", this::navigateBack);
        toolbar.addView(backButton, new LinearLayout.LayoutParams(dp(34), dp(42)));

        forwardButton = tool("›", "Forward", this::navigateForward);
        forwardButton.setVisibility(View.GONE);
        toolbar.addView(forwardButton, new LinearLayout.LayoutParams(dp(32), dp(42)));

        // Omnibox pill
        omniboxPill = new LinearLayout(this);
        omniboxPill.setOrientation(LinearLayout.HORIZONTAL);
        omniboxPill.setGravity(Gravity.CENTER_VERTICAL);
        omniboxPill.setBackground(BrowserOverlays.roundRect(this, BrowserOverlays.FIELD_BG, 20, BrowserOverlays.BORDER, 1));
        omniboxPill.setPadding(dp(10), 0, dp(6), 0);

        omniboxIcon = new TextView(this);
        omniboxIcon.setText("🔍");
        omniboxIcon.setTextSize(13);
        omniboxIcon.setTextColor(BrowserOverlays.MINT);
        omniboxIcon.setPadding(0, 0, dp(6), 0);
        omniboxPill.addView(omniboxIcon);

        clearAddressButton = tool("×", "Clear address", () -> {
            addressBar.setText("");
            addressBar.requestFocus();
        });
        clearAddressButton.setTextSize(14);
        clearAddressButton.setTextColor(BrowserOverlays.INK);
        clearAddressButton.setBackground(BrowserOverlays.roundRect(this, 0xff334b55, 11, 0, 0));
        clearAddressButton.setVisibility(View.GONE);

        addressBar = createSearchInput("Search Google or enter URL", false, hasFocus -> {
            omniboxPill.setBackground(BrowserOverlays.roundRect(MainActivity.this,
                    BrowserOverlays.FIELD_BG, 20,
                    hasFocus ? BrowserOverlays.MINT : BrowserOverlays.BORDER,
                    hasFocus ? 2 : 1));
            syncClearAddressVisibility();
            updateToolbar();
        }, this::syncClearAddressVisibility);
        omniboxPill.addView(addressBar, new LinearLayout.LayoutParams(0, dp(38), 1));

        LinearLayout.LayoutParams clrLp = new LinearLayout.LayoutParams(dp(22), dp(22));
        clrLp.leftMargin = dp(4);
        omniboxPill.addView(clearAddressButton, clrLp);

        LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(0, dp(40), 1);
        pillLp.leftMargin = dp(4);
        pillLp.rightMargin = dp(4);
        toolbar.addView(omniboxPill, pillLp);

        reloadButton = tool("↻", "Reload", this::onReloadOrStopClicked);
        toolbar.addView(reloadButton, new LinearLayout.LayoutParams(dp(34), dp(42)));

        tabsButton = tool("1", "Tabs", this::showTabs);
        tabsButton.setTextSize(11);
        tabsButton.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        tabsButton.setBackground(buildTabBadgeDrawable());
        toolbar.addView(tabsButton, new LinearLayout.LayoutParams(dp(34), dp(42)));

        Button menu = tool("⋮", "Browser menu", null);
        menu.setTextSize(18);
        menu.setOnClickListener(v -> showMenu(menu));
        toolbar.addView(menu, new LinearLayout.LayoutParams(dp(34), dp(42)));

        // Thin 2.5dp Chrome-like progress bar directly beneath toolbar
        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setProgressDrawable(buildProgressDrawable());
        progressBar.setVisibility(View.GONE);
        root.addView(progressBar, new LinearLayout.LayoutParams(-1, dp(3)));

        // Subtle toolbar bottom divider when progress is hidden
        View divider = new View(this);
        divider.setBackgroundColor(BrowserOverlays.DIVIDER);
        root.addView(divider, new LinearLayout.LayoutParams(-1, 1));

        // Find-in-page bar
        findBar = new BrowserDialogs.FindBarController(this);
        root.addView(findBar.view, new LinearLayout.LayoutParams(-1, -2));

        // Toolbar autocomplete suggestions container
        suggestions = new LinearLayout(this);
        suggestions.setOrientation(LinearLayout.VERTICAL);
        suggestions.setBackgroundColor(0xff18242b);
        suggestions.setVisibility(View.GONE);
        root.addView(suggestions);

        // Main content workspace
        workspace = new FrameLayout(this);
        workspace.setFocusableInTouchMode(true);
        root.addView(workspace, new LinearLayout.LayoutParams(-1, 0, 1));

        webLayer = new LinearLayout(this);
        webLayer.setOrientation(LinearLayout.VERTICAL);
        webLayer.setVisibility(View.GONE);
        workspace.addView(webLayer, new FrameLayout.LayoutParams(-1, -1));

        overlayScroll = new ScrollView(this);
        overlayScroll.setFillViewport(true);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(18), dp(18), dp(18), dp(22));
        overlayScroll.addView(body);
        workspace.addView(overlayScroll, new FrameLayout.LayoutParams(-1, -1));

        // Bottom Chrome-style Download Banner
        dlBanner = buildDownloadBanner();
        root.addView(dlBanner, new LinearLayout.LayoutParams(-1, -2));

        workspace.requestFocus();
    }

    private LinearLayout buildDownloadBanner() {
        LinearLayout banner = new LinearLayout(this);
        banner.setOrientation(LinearLayout.HORIZONTAL);
        banner.setGravity(Gravity.CENTER_VERTICAL);
        banner.setBackground(BrowserOverlays.roundRect(this, 0xff21333b, 0, BrowserOverlays.BORDER, 1));
        banner.setPadding(dp(14), dp(10), dp(8), dp(10));
        banner.setVisibility(View.GONE);

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);

        dlBannerTitle = new TextView(this);
        dlBannerTitle.setTextColor(BrowserOverlays.INK);
        dlBannerTitle.setTextSize(13);
        dlBannerTitle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        dlBannerTitle.setSingleLine(true);
        dlBannerTitle.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(dlBannerTitle);

        dlBannerSub = new TextView(this);
        dlBannerSub.setTextColor(BrowserOverlays.MINT);
        dlBannerSub.setTextSize(11);
        dlBannerSub.setSingleLine(true);
        dlBannerSub.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(dlBannerSub);

        banner.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

        dlBannerAction = new Button(this);
        dlBannerAction.setAllCaps(false);
        dlBannerAction.setTextColor(BrowserOverlays.BG);
        dlBannerAction.setTextSize(12);
        dlBannerAction.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        dlBannerAction.setMinHeight(0);
        dlBannerAction.setMinimumHeight(0);
        dlBannerAction.setPadding(dp(12), dp(6), dp(12), dp(6));
        dlBannerAction.setBackground(BrowserOverlays.roundRect(this, BrowserOverlays.MINT, 8, 0, 0));
        dlBannerAction.setOnClickListener(v -> {
            BrowserStore.DownloadEntry entry = bannerEntry;
            hideDownloadBanner();
            if (entry != null && BrowserStore.DownloadEntry.STATUS_COMPLETED.equals(entry.status)) {
                downloads.openOrInstall(this, entry);
            } else {
                showDownloads();
            }
        });
        LinearLayout.LayoutParams actLp = new LinearLayout.LayoutParams(-2, dp(34));
        actLp.leftMargin = dp(8);
        banner.addView(dlBannerAction, actLp);

        Button dismiss = tool("×", "Dismiss download banner", this::hideDownloadBanner);
        dismiss.setTextColor(BrowserOverlays.MUTED);
        dismiss.setTextSize(16);
        banner.addView(dismiss, new LinearLayout.LayoutParams(dp(34), dp(34)));
        return banner;
    }

    private void hideDownloadBanner() {
        if (dlBanner != null) dlBanner.setVisibility(View.GONE);
    }

    private Drawable buildTabBadgeDrawable() {
        GradientDrawable box = new GradientDrawable();
        box.setColor(Color.TRANSPARENT);
        box.setCornerRadius(dp(4));
        box.setStroke(dp(2), BrowserOverlays.INK);
        LayerDrawable layer = new LayerDrawable(new Drawable[]{box});
        layer.setLayerInset(0, dp(7), dp(11), dp(7), dp(11));
        return layer;
    }

    private Drawable buildProgressDrawable() {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(BrowserOverlays.BG);
        GradientDrawable fg = new GradientDrawable();
        fg.setColor(BrowserOverlays.MINT);
        ClipDrawable clip = new ClipDrawable(fg, Gravity.START, ClipDrawable.HORIZONTAL);
        LayerDrawable layers = new LayerDrawable(new Drawable[]{bg, clip});
        layers.setId(0, android.R.id.background);
        layers.setId(1, android.R.id.progress);
        return layers;
    }

    private EditText createSearchInput(
            String hint,
            boolean isHomeField,
            Consumer<Boolean> onFocusExtras,
            Runnable onTextExtras
    ) {
        EditText field = new EditText(this);
        field.setSingleLine(true);
        field.setTextColor(BrowserOverlays.INK);
        field.setHintTextColor(BrowserOverlays.MUTED);
        field.setTextSize(isHomeField ? 15 : 13);
        field.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        field.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        field.setPadding(isHomeField ? 0 : dp(2), 0, dp(4), 0);
        field.setBackgroundColor(Color.TRANSPARENT);
        field.setHint(hint);
        field.setContentDescription(hint);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        field.setSelectAllOnFocus(!isHomeField);
        field.setImeOptions(EditorInfo.IME_ACTION_GO);
        field.setEnabled(PublicBrowser.supportsBrowsing());

        field.setOnKeyListener((v, keyCode, event) -> {
            if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                if (event.getAction() == KeyEvent.ACTION_UP) submit(field);
                return true;
            }
            return false;
        });
        field.setOnEditorActionListener((v, action, event) -> {
            if (action == EditorInfo.IME_ACTION_GO || action == EditorInfo.IME_ACTION_SEARCH
                    || action == EditorInfo.IME_ACTION_DONE) {
                submit(field);
                return true;
            }
            return false;
        });
        field.setOnFocusChangeListener((v, focusedNow) -> {
            if (focusedNow) suggest(field);
            else clearSuggestions();
            if (onFocusExtras != null) onFocusExtras.accept(focusedNow);
        });
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                if (field.hasFocus()) suggest(field);
                if (onTextExtras != null) onTextExtras.run();
            }
            @Override public void afterTextChanged(Editable text) {}
        });
        return field;
    }

    private void syncClearAddressVisibility() {
        if (clearAddressButton == null || addressBar == null) return;
        boolean show = addressBar.hasFocus() && addressBar.getText().length() > 0;
        clearAddressButton.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private LinearLayout suggestionContainer(EditText field) {
        return field == homeSearchField && homeSuggestions != null ? homeSuggestions : suggestions;
    }

    private boolean hasVisibleSuggestions() {
        return (suggestions != null && suggestions.getVisibility() == View.VISIBLE)
                || (homeSuggestions != null && homeSuggestions.getVisibility() == View.VISIBLE);
    }

    private void clearSuggestions() {
        if (pendingSuggestions != null) ui.removeCallbacks(pendingSuggestions);
        for (LinearLayout box : new LinearLayout[]{suggestions, homeSuggestions}) {
            if (box != null) {
                box.removeAllViews();
                box.setVisibility(View.GONE);
            }
        }
    }

    private void suggest(EditText field) {
        clearSuggestions();
        String query = field.getText().toString().trim();
        if (query.length() < 2 || query.length() > 120 || !Navigation.isSearchQuery(query)) return;
        LinearLayout target = suggestionContainer(field);
        TabState tab = currentTab();
        PublicBrowser suggester = tab.browser != null ? tab.browser : new PublicBrowser(this);
        pendingSuggestions = () -> {
            List<String> localList = store.matchingQueries(query, 5);
            LinkedHashMap<String, Boolean> initial = new LinkedHashMap<>();
            for (String item : localList) initial.put(item, Boolean.TRUE);
            renderSuggestions(field, target, query, initial);

            suggester.suggest(query, remote -> {
                if (isDestroyed() || target != suggestionContainer(field) || !field.hasFocus()
                        || !query.equals(field.getText().toString().trim())) return;
                LinkedHashMap<String, Boolean> merged = new LinkedHashMap<>(initial);
                for (String item : remote) {
                    if (!merged.containsKey(item)) merged.put(item, Boolean.FALSE);
                }
                renderSuggestions(field, target, query, merged);
            });
        };
        ui.postDelayed(pendingSuggestions, 120);
    }

    private void renderSuggestions(EditText field, LinearLayout target, String query, Map<String, Boolean> choices) {
        if (target != suggestionContainer(field) || !field.hasFocus()
                || !query.equals(field.getText().toString().trim())) return;
        target.removeAllViews();
        int count = 0;
        for (Map.Entry<String, Boolean> entry : choices.entrySet()) {
            if (count >= 5) break;
            if (count > 0) {
                View sep = new View(this);
                sep.setBackgroundColor(0xff22343d);
                target.addView(sep, new LinearLayout.LayoutParams(-1, 1));
            }
            final String choice = entry.getKey();
            final boolean isLocal = Boolean.TRUE.equals(entry.getValue());
            Button item = new Button(this);
            item.setText((isLocal ? "⏱  " : "🔍  ") + choice);
            item.setContentDescription("Search " + choice);
            item.setAllCaps(false);
            item.setSingleLine(true);
            item.setEllipsize(TextUtils.TruncateAt.END);
            item.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            item.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
            item.setPadding(dp(14), 0, dp(14), 0);
            item.setMinHeight(dp(48));
            item.setTextColor(BrowserOverlays.INK);
            item.setTextSize(14);
            item.setBackgroundColor(Color.TRANSPARENT);
            item.setOnClickListener(v -> {
                field.setText(choice);
                submit(field);
            });
            target.addView(item, new LinearLayout.LayoutParams(-1, dp(48)));
            count++;
        }
        target.setVisibility(count > 0 ? View.VISIBLE : View.GONE);
        updateBackHandler();
    }

    private void submit(EditText field) {
        String query = field.getText().toString().trim();
        String address = Navigation.addressOrSearch(query);
        if (address == null) return;
        if (Navigation.isSearchQuery(query)) {
            store.recordQuery(query);
        }
        hideKeyboard(field);
        field.clearFocus();
        clearSuggestions();
        workspace.requestFocus();
        currentTab().opener = null;
        showAddress(address);
    }

    private void hideKeyboard(View focus) {
        InputMethodManager keyboard = getSystemService(InputMethodManager.class);
        if (keyboard != null && focus != null) {
            keyboard.hideSoftInputFromWindow(focus.getWindowToken(), 0);
        }
    }

    private void resetOverlay(Overlay next) {
        dismissPopupMenu();
        if (pendingSuggestions != null) ui.removeCallbacks(pendingSuggestions);
        clearSuggestions();
        if (next != Overlay.NONE && findBar != null) findBar.hide();
        screen = next;
        if (addressBar != null) addressBar.clearFocus();
        workspace.requestFocus();
        homeSuggestions = null;
        homeSearchField = null;
        body.removeAllViews();
        if (next == Overlay.NONE) {
            overlayScroll.setVisibility(View.GONE);
            webLayer.setVisibility(View.VISIBLE);
        } else {
            detachActiveBrowser();
            webLayer.setVisibility(View.GONE);
            overlayScroll.setVisibility(View.VISIBLE);
            overlayScroll.scrollTo(0, 0);
        }
        updateToolbar();
    }

    private void dismissPopupMenu() {
        if (activeMenu != null) {
            activeMenu.dismiss();
            activeMenu = null;
        }
    }

    private void detachActiveBrowser() { detachOtherBrowsers(null); }

    private void detachOtherBrowsers(TabState keep) {
        for (TabState tab : tabs) {
            if (tab != keep && tab.browser != null) tab.browser.detach();
        }
    }

    private void updateToolbar() {
        TabState tab = currentTab();
        boolean atRootHome = screen == Overlay.HOME;
        if (backButton != null) {
            backButton.setText(atRootHome ? "⌂" : "‹");
            backButton.setContentDescription(atRootHome ? "Home" : "Back");
        }
        boolean hasBrowser = tab.browser != null && (tab.browser.hasSession() || tab.address != null);
        boolean isLoading = tab.browser != null && screen == Overlay.NONE && tab.browser.isLoading();
        boolean isOpening = screen == Overlay.OPENING;

        boolean showReload = (screen == Overlay.NONE && hasBrowser) || screen == Overlay.ERROR;
        if (reloadButton != null) {
            reloadButton.setVisibility(showReload ? View.VISIBLE : View.GONE);
            reloadButton.setEnabled(showReload);
            reloadButton.setText(isLoading ? "×" : "↻");
            reloadButton.setContentDescription(isLoading ? "Stop loading" : "Reload");
        }

        if (progressBar != null) {
            if (isLoading || isOpening) {
                progressBar.setVisibility(View.VISIBLE);
                int prog = isOpening ? 15 : Math.max(10, tab.browser.progress());
                progressBar.setProgress(Math.min(99, prog));
            } else {
                progressBar.setProgress(0);
                progressBar.setVisibility(View.GONE);
            }
        }

        if (omniboxIcon != null) {
            if ((screen == Overlay.NONE || screen == Overlay.OPENING) && addressBar != null && !addressBar.hasFocus()) {
                boolean secure = tab.browser != null && tab.browser.isSecure();
                omniboxIcon.setText(secure ? "🔒" : "ⓘ");
                omniboxIcon.setTextColor(secure ? BrowserOverlays.MINT : BrowserOverlays.MUTED);
            } else {
                omniboxIcon.setText("🔍");
                omniboxIcon.setTextColor(BrowserOverlays.MINT);
            }
        }

        if (tabsButton != null) tabsButton.setText(String.valueOf(tabs.size()));

        if (addressBar != null && !addressBar.hasFocus()) {
            String shown = null;
            if (screen == Overlay.BLOCKED || screen == Overlay.ERROR) {
                shown = tab.overlayAddress;
            } else if (screen == Overlay.NONE || screen == Overlay.OPENING) {
                shown = tab.pendingAddress != null ? tab.pendingAddress : tab.address;
            }
            if (!Objects.equals(addressBar.getText().toString(), shown == null ? "" : shown)) {
                addressBar.setText(shown);
            }
            syncClearAddressVisibility();
        }
        updateBackHandler();
    }

    private boolean canNavigateBack() {
        if (hasVisibleSuggestions()) return true;
        if (findBar != null && findBar.isVisible()) return true;
        if (screen != Overlay.NONE && screen != Overlay.HOME) return true;
        TabState tab = currentTab();
        return tab.browser != null && (tab.browser.canGoBack() || tab.browser.hasSession() || tab.address != null);
    }

    private void updateBackHandler() {
        backDispatcher.sync(canNavigateBack());
    }

    private void home() {
        TabState tab = currentTab();
        tab.closeBrowser();
        tab.opener = null;
        tab.address = null;
        tab.pendingAddress = null;
        tab.title = null;
        tab.overlay = Overlay.HOME;
        tab.overlayAddress = null;
        tab.overlayReason = null;
        resetOverlay(Overlay.HOME);
        BrowserOverlays.renderHome(this, body, store.listShortcuts(), overlayHost);
    }

    private void showHistory() {
        resetOverlay(Overlay.HISTORY);
        BrowserOverlays.renderHistory(this, body, store.listHistory(), historyFilterText, overlayHost);
    }

    private void showBookmarks() {
        resetOverlay(Overlay.BOOKMARKS);
        String currUrl = currentPageUrl();
        BrowserOverlays.renderBookmarks(this, body, store.listBookmarks(), store.listShortcuts(),
                currUrl, currUrl != null && store.isBookmarked(currUrl), overlayHost);
    }

    private void showDownloads() {
        hideDownloadBanner();
        resetOverlay(Overlay.DOWNLOADS);
        BrowserOverlays.renderDownloads(this, body, mergedDownloads(), overlayHost);
    }

    private void refreshDownloadsList() {
        if (screen != Overlay.DOWNLOADS || body == null) return;
        int scrollY = overlayScroll != null ? overlayScroll.getScrollY() : 0;
        body.removeAllViews();
        BrowserOverlays.renderDownloads(this, body, mergedDownloads(), overlayHost);
        if (overlayScroll != null && scrollY > 0) {
            overlayScroll.post(() -> {
                if (screen == Overlay.DOWNLOADS && overlayScroll != null) {
                    overlayScroll.scrollTo(0, scrollY);
                }
            });
        }
    }

    private List<BrowserStore.DownloadEntry> mergedDownloads() {
        List<BrowserStore.DownloadEntry> stored = store.listDownloads();
        if (liveDownloads.isEmpty()) return stored;
        ArrayList<BrowserStore.DownloadEntry> merged = new ArrayList<>(stored.size());
        for (BrowserStore.DownloadEntry item : stored) {
            BrowserStore.DownloadEntry live = liveDownloads.get(item.id);
            merged.add(live != null ? live : item);
        }
        return merged;
    }

    private void showTabs() {
        resetOverlay(Overlay.TABS);
        ArrayList<BrowserOverlays.TabSummary> list = new ArrayList<>(tabs.size());
        for (int i = 0; i < tabs.size(); i++) {
            TabState t = tabs.get(i);
            list.add(new BrowserOverlays.TabSummary(
                    tabTitle(t), tabSubUrl(t), i == selected,
                    t.browser != null && t.browser.isDesktopMode()));
        }
        BrowserOverlays.renderTabs(this, body, list, overlayHost);
    }

    private void showSettings() {
        resetOverlay(Overlay.SETTINGS);
        BrowserOverlays.renderSettings(this, body, appVersion(), getPackageName(), overlayHost);
    }

    private String appVersion() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            if (info != null && info.versionName != null) return info.versionName;
        } catch (PackageManager.NameNotFoundException ignored) {}
        return "0.4.0";
    }

    private void showMenu(View anchor) {
        dismissPopupMenu();
        TabState tab = currentTab();
        String currUrl = currentPageUrl();
        boolean hasPage = screen == Overlay.NONE && currUrl != null && PublicBrowser.allows(currUrl);
        boolean canBack = canNavigateBack();
        boolean canForward = tab.browser != null && tab.browser.canGoForward();
        boolean bookmarked = currUrl != null && store.isBookmarked(currUrl);
        boolean desktop = tab.browser != null && tab.browser.isDesktopMode();
        activeMenu = BrowserDialogs.showOverflowMenu(
                this, anchor, canBack, canForward, hasPage, bookmarked, desktop, menuHost);
    }

    private void openClearDataDialog() {
        BrowserDialogs.showClearBrowsingDataDialog(this, (clearHist, clearCache, clearCookies) -> {
            if (clearHist) {
                store.clearHistory();
                historyFilterText = "";
                if (screen == Overlay.HISTORY) showHistory();
            }
            if (clearCache || clearCookies) {
                PublicBrowser.clearBrowsingData(clearCache, clearCookies, () -> {
                    if (!isDestroyed()) say("Cleared selected browsing data");
                });
            } else if (clearHist) {
                say("Browsing history cleared");
            }
        });
    }

    private void addShortcutFlow() {
        BrowserDialogs.showAddShortcutDialog(this, (label, url) -> {
            if (store.addShortcut(label, url) != null) {
                say("Shortcut added");
                if (screen == Overlay.HOME) home();
                else if (screen == Overlay.BOOKMARKS) showBookmarks();
            } else {
                say("Could not add blocked shortcut URL");
            }
        });
    }

    private void toggleCurrentBookmark() {
        TabState tab = currentTab();
        String url = currentPageUrl();
        if (url == null || !PublicBrowser.allows(url)) {
            say("Open a webpage first to bookmark it.");
            return;
        }
        boolean added = store.toggleBookmark(url, tab.title);
        say(added ? "Bookmark saved" : "Bookmark removed");
    }

    private void shareCurrentUrl() {
        String url = currentPageUrl();
        if (url == null) return;
        Intent share = new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, url);
        startActivity(Intent.createChooser(share, "Share link"));
    }

    private void openFindBar() {
        TabState tab = currentTab();
        if (tab.browser == null || screen != Overlay.NONE) return;
        findBar.show(new BrowserDialogs.FindDelegate() {
            @Override public void onFind(String query, int flags, Consumer<int[]> result) {
                if (tab.browser != null) tab.browser.findInPage(query, flags, result);
            }
            @Override public void onClear() {
                if (tab.browser != null) tab.browser.clearFindInPage();
            }
        });
    }

    private void toggleDesktopSite() {
        TabState tab = currentTab();
        if (tab.browser == null || !tab.browser.hasSession()) return;
        boolean next = !tab.browser.isDesktopMode();
        tab.browser.setDesktopMode(next);
        say(next ? "Desktop site on" : "Mobile site on");
    }

    private void requestBrowserRole() {
        RoleManager manager = getSystemService(RoleManager.class);
        if (manager == null || !manager.isRoleAvailable(RoleManager.ROLE_BROWSER)) {
            say("Default browser selection is unavailable.");
        } else if (manager.isRoleHeld(RoleManager.ROLE_BROWSER)) {
            say("Jarvis is already the default browser.");
        } else {
            startActivityForResult(manager.createRequestRoleIntent(RoleManager.ROLE_BROWSER), REQ_BROWSER_ROLE);
        }
    }

    private String currentPageUrl() {
        TabState tab = currentTab();
        return tab.address != null ? tab.address : tab.pendingAddress;
    }

    private void newTab() {
        if (tabs.size() >= 20) { say("Close a tab before opening another."); return; }
        detachActiveBrowser();
        tabs.add(new TabState());
        selected = tabs.size() - 1;
        home();
    }

    private void closeAllTabs() {
        for (TabState tab : tabs) tab.closeBrowser();
        tabs.clear();
        tabs.add(new TabState());
        selected = 0;
        home();
    }

    private void closeTabAt(int position) {
        if (position < 0 || position >= tabs.size()) return;
        tabs.get(position).closeBrowser();
        tabs.remove(position);
        if (tabs.isEmpty()) tabs.add(new TabState());
        if (position < selected) selected--;
        selected = Math.max(0, Math.min(selected, tabs.size() - 1));
        showTabs();
    }

    private static String tabTitle(TabState tab) {
        if (tab.title != null && !tab.title.trim().isEmpty()) return tab.title.trim();
        if (tab.address != null) {
            String host = Navigation.hostOf(tab.address);
            return host != null ? host : tab.address;
        }
        if (tab.pendingAddress != null) return tab.pendingAddress;
        if (tab.overlay == Overlay.BLOCKED) return "Blocked";
        if (tab.overlay == Overlay.ERROR) return "Load error";
        return "New tab";
    }

    private static String tabSubUrl(TabState tab) {
        if (tab.address != null) return tab.address;
        if (tab.pendingAddress != null) return tab.pendingAddress;
        if (tab.overlayAddress != null) return tab.overlayAddress;
        return null;
    }

    private void restoreTab() {
        TabState tab = currentTab();
        if (tab.overlay == Overlay.BLOCKED && tab.overlayAddress != null) {
            showBlockedScreen(tab, tab.overlayAddress, tab.overlayReason);
        } else if (tab.overlay == Overlay.ERROR && tab.overlayAddress != null) {
            showErrorScreen(tab, tab.overlayAddress, tab.overlayReason);
        } else if (tab.overlay == Overlay.DOWNLOADS) {
            showDownloads();
        } else if (tab.browser != null && tab.browser.hasSession()) {
            revealActiveWebTab(tab);
        } else if (tab.address != null) {
            showAddress(tab.address);
        } else {
            home();
        }
    }

    private void revealActiveWebTab(TabState tab) {
        if (tab != currentTab() || tab.browser == null) return;
        tab.overlay = Overlay.NONE;
        tab.overlayAddress = null;
        tab.overlayReason = null;
        detachOtherBrowsers(tab);
        tab.browser.attach(webLayer);
        resetOverlay(Overlay.NONE);
    }

    private void navigateBack() {
        handleBackAction();
    }

    private void navigateForward() {
        TabState tab = currentTab();
        if (screen != Overlay.NONE) {
            if (tab.browser != null && tab.browser.hasLoadedPage() && tab.browser.canGoForward()) {
                revealActiveWebTab(tab);
                tab.browser.goForward();
            }
            return;
        }
        if (tab.browser != null) tab.browser.goForward();
    }

    private void onReloadOrStopClicked() {
        TabState tab = currentTab();
        if (screen == Overlay.NONE && tab.browser != null && tab.browser.isLoading()) {
            tab.browser.stopLoading();
            return;
        }
        reloadCurrent();
    }

    private void reloadCurrent() {
        TabState tab = currentTab();
        if (screen == Overlay.ERROR && tab.overlayAddress != null) {
            String retryUrl = tab.overlayAddress;
            if (tab.browser != null && tab.browser.hasLoadedPage() && PublicBrowser.allows(retryUrl)
                    && tab.browser.navigate(retryUrl)) {
                tab.pendingAddress = retryUrl;
                tab.overlay = Overlay.OPENING;
                tab.overlayAddress = null;
                tab.overlayReason = null;
                revealActiveWebTab(tab);
            } else {
                showAddress(retryUrl);
            }
            return;
        }
        if (tab.browser != null && tab.browser.hasSession()) {
            tab.browser.reload();
        } else if (tab.address != null) {
            showAddress(tab.address);
        }
    }

    private void handleBackAction() {
        if (!handleBack()) finish();
    }

    private boolean handleBack() {
        if (activeMenu != null) {
            dismissPopupMenu();
            return true;
        }
        if (hasVisibleSuggestions()) {
            clearSuggestions();
            if (addressBar != null && addressBar.hasFocus()) {
                addressBar.clearFocus();
                workspace.requestFocus();
                updateToolbar();
            } else if (homeSearchField != null && homeSearchField.hasFocus()) {
                homeSearchField.clearFocus();
                workspace.requestFocus();
            }
            return true;
        }
        if (findBar != null && findBar.isVisible()) {
            findBar.hide();
            return true;
        }
        TabState tab = currentTab();
        if (screen != Overlay.NONE && screen != Overlay.HOME) {
            tab.overlay = Overlay.NONE;
            tab.overlayAddress = null;
            tab.overlayReason = null;
            if (tab.browser != null && tab.browser.hasLoadedPage()) {
                revealActiveWebTab(tab);
            } else {
                home();
            }
            return true;
        }
        if (tab.browser != null && tab.browser.goBack()) return true;
        if (tab.opener != null && tabs.contains(tab.opener)) {
            closeChildTab(tab.browser);
            return true;
        }
        if (tab.address != null || (tab.browser != null && tab.browser.hasSession())) {
            home();
            return true;
        }
        return false;
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() {
        if (!handleBack()) super.onBackPressed();
    }

    private void showAddress(String rawAddress) {
        showAddress(rawAddress, true);
    }

    private void showAddress(String rawAddress, boolean allowExternalApp) {
        String address = Navigation.resultDestination(rawAddress);
        TabState tab = currentTab();
        if (!PublicBrowser.supportsBrowsing()) {
            ExternalLinks.Verdict offlineVerdict = ExternalLinks.classify(address);
            if (allowExternalApp && (offlineVerdict == ExternalLinks.Verdict.ROUTE_EXTERNAL_APP
                    || offlineVerdict == ExternalLinks.Verdict.INTENT_URI)) {
                handleExternalNavigation(null, address, false);
                return;
            }
            showBlockedScreen(tab, address, "Public browsing is disabled in the offline build.");
            return;
        }
        ExternalLinks.Verdict verdict = ExternalLinks.classify(address);
        if (verdict == ExternalLinks.Verdict.GOOGLE_REDIRECT) {
            detachActiveBrowser();
            tab.overlay = Overlay.OPENING;
            tab.overlayAddress = null;
            tab.overlayReason = null;
            tab.pendingAddress = address;
            if (tab.browser == null) tab.browser = new PublicBrowser(this);
            resetOverlay(Overlay.OPENING);
            showOpeningLabel();
            tab.browser.resolveGoogleRedirect(address, resolved -> {
                if (isDestroyed() || !tabs.contains(tab)) return;
                handleResolvedRedirect(null, resolved, false);
            });
            return;
        }
        if (allowExternalApp && (verdict == ExternalLinks.Verdict.ROUTE_APP_STORE
                || verdict == ExternalLinks.Verdict.ROUTE_EXTERNAL_APP
                || verdict == ExternalLinks.Verdict.INTENT_URI)) {
            handleExternalNavigation(null, address, false);
            return;
        }
        if (verdict == ExternalLinks.Verdict.BLOCK_WEB || !PublicBrowser.allows(address)) {
            showBlockedScreen(tab, address, "This site is blocked by Jarvis content rules.");
            return;
        }
        boolean bypassAppStore = !allowExternalApp;
        detachOtherBrowsers(tab);
        tab.overlay = Overlay.OPENING;
        tab.overlayAddress = null;
        tab.overlayReason = null;
        tab.pendingAddress = address;
        if (tab.browser == null) tab.browser = new PublicBrowser(this);
        if (tab.browser.navigate(address, bypassAppStore)) {
            revealActiveWebTab(tab);
            return;
        }
        if (!PublicBrowser.isFilterReady()) {
            resetOverlay(Overlay.OPENING);
            showOpeningLabel();
        }
        tab.browser.open(address, bypassAppStore);
    }

    void handleResolvedRedirect(PublicBrowser owner, String resolved, boolean newTab) {
        if (isDestroyed()) return;
        ExternalLinks.Verdict verdict = ExternalLinks.classify(resolved);
        if (verdict == ExternalLinks.Verdict.ALLOW_WEB) {
            if (newTab && owner != null) {
                openNewTab(owner, resolved);
            } else if (owner != null) {
                if (!owner.navigate(resolved)) showAddress(resolved, true);
            } else {
                showAddress(resolved, true);
            }
            return;
        }
        if (verdict == ExternalLinks.Verdict.ROUTE_APP_STORE
                || verdict == ExternalLinks.Verdict.ROUTE_EXTERNAL_APP
                || verdict == ExternalLinks.Verdict.INTENT_URI) {
            handleExternalNavigation(owner, resolved, newTab);
            return;
        }
        if (owner != null) {
            browserBlocked(owner, resolved, "This site is blocked by Jarvis content rules.");
        } else {
            showBlockedScreen(currentTab(), resolved, "This site is blocked by Jarvis content rules.");
        }
    }

    void handleExternalNavigation(PublicBrowser owner, String rawUrl, boolean newTab) {
        if (isDestroyed()) return;
        AppLauncher.Result result = AppLauncher.launch(this, rawUrl);
        TabState ownerTab = owner != null ? findTabByBrowser(owner) : currentTab();
        if (result.status == AppLauncher.Status.LAUNCHED) {
            if (owner != null && ownerTab != null && ownerTab.opener != null && !owner.hasLoadedPage()) {
                closeChildTab(owner, false);
            } else if (owner == null && ownerTab != null && ownerTab.overlay == Overlay.OPENING) {
                if (ownerTab.browser != null && ownerTab.browser.hasLoadedPage()) {
                    revealActiveWebTab(ownerTab);
                } else {
                    home();
                }
            }
            return;
        }
        if (result.status == AppLauncher.Status.FALLBACK_WEB) {
            String webUrl = result.fallbackWebUrl;
            if (newTab && owner != null) {
                openNewTab(owner, webUrl, false);
            } else if (owner != null) {
                if (!owner.navigate(webUrl, true)) showAddress(webUrl, false);
            } else {
                showAddress(webUrl, false);
            }
            return;
        }
        if (result.status == AppLauncher.Status.BLOCKED) {
            if (owner != null) {
                browserBlocked(owner, rawUrl, "This site is blocked by Jarvis content rules.");
            } else {
                showBlockedScreen(currentTab(), rawUrl, "This site is blocked by Jarvis content rules.");
            }
            return;
        }
        say("No app installed to open this link.");
        if (owner != null && ownerTab != null && ownerTab.opener != null && !owner.hasLoadedPage()) {
            closeChildTab(owner, false);
        } else if (ownerTab != null && (owner == null || ownerTab.overlay == Overlay.OPENING)) {
            if (ownerTab.browser != null && ownerTab.browser.hasLoadedPage()) {
                revealActiveWebTab(ownerTab);
            } else {
                showErrorScreen(ownerTab, rawUrl, "No installed app can open this link.");
            }
        }
    }

    private void showOpeningLabel() {
        TextView opening = new TextView(this);
        opening.setText("Opening page…");
        opening.setTextColor(BrowserOverlays.MUTED);
        opening.setTextSize(16);
        opening.setGravity(Gravity.CENTER);
        opening.setPadding(0, dp(40), 0, dp(40));
        body.addView(opening);
    }

    PublicBrowser openChildTab(PublicBrowser source, String initialUrl) {
        if (tabs.size() >= 20) {
            say("Close a tab before opening another.");
            return null;
        }
        TabState parent = findTabByBrowser(source);
        TabState child = new TabState();
        child.opener = parent;
        child.pendingAddress = initialUrl;
        child.overlay = Overlay.OPENING;
        child.browser = new PublicBrowser(this);
        detachActiveBrowser();
        int insertAt = parent != null ? tabs.indexOf(parent) + 1 : tabs.size();
        tabs.add(insertAt, child);
        selected = insertAt;
        updateToolbar();
        attachChildWhenReady(child, 0);
        return child.browser;
    }

    private void attachChildWhenReady(TabState child, int attempt) {
        ui.postDelayed(() -> {
            if (isDestroyed() || child != currentTab() || !tabs.contains(child) || child.browser == null) return;
            if (child.browser.isSessionOpen()) {
                revealActiveWebTab(child);
            } else if (attempt < 25) {
                attachChildWhenReady(child, attempt + 1);
            }
        }, attempt == 0 ? 0 : 25);
    }

    void openNewTab(PublicBrowser source, String address) {
        openNewTab(source, address, true);
    }

    private void openNewTab(PublicBrowser source, String address, boolean allowExternalApp) {
        if (tabs.size() >= 20) {
            showAddress(address, allowExternalApp);
            return;
        }
        TabState parent = findTabByBrowser(source);
        TabState child = new TabState();
        child.opener = parent;
        detachActiveBrowser();
        int insertAt = parent != null ? tabs.indexOf(parent) + 1 : tabs.size();
        tabs.add(insertAt, child);
        selected = insertAt;
        showAddress(address, allowExternalApp);
    }

    void closeChildTab(PublicBrowser source) {
        closeChildTab(source, false);
    }

    private void closeChildTab(PublicBrowser source, boolean deferBrowserClose) {
        TabState tab = findTabByBrowser(source);
        if (tab == null) return;
        TabState opener = tab.opener;
        int removedIndex = tabs.indexOf(tab);
        if (deferBrowserClose && tab.browser != null) {
            tab.browser.detach();
            deferredClosures.add(tab.browser);
            tab.browser = null;
        } else {
            tab.closeBrowser();
        }
        tabs.remove(tab);
        for (TabState remaining : tabs) {
            if (remaining.opener == tab) remaining.opener = opener;
        }
        if (tabs.isEmpty()) tabs.add(new TabState());
        if (opener != null && tabs.contains(opener)) {
            selected = tabs.indexOf(opener);
        } else if (removedIndex < selected) {
            selected--;
        }
        selected = Math.max(0, Math.min(selected, tabs.size() - 1));
        restoreTab();
    }

    private TabState findTabByBrowser(PublicBrowser owner) {
        for (TabState tab : tabs) {
            if (tab.browser == owner) return tab;
        }
        return null;
    }

    private void showBlockedScreen(TabState tab, String address, String reason) {
        tab.overlay = Overlay.BLOCKED;
        tab.overlayAddress = address;
        tab.overlayReason = reason;
        tab.pendingAddress = null;
        if (tab != currentTab()) return;
        resetOverlay(Overlay.BLOCKED);
        BrowserOverlays.renderBlocked(this, body, address, reason, overlayHost);
    }

    private void showErrorScreen(TabState tab, String address, String reason) {
        tab.overlay = Overlay.ERROR;
        tab.overlayAddress = address;
        tab.overlayReason = reason;
        tab.pendingAddress = null;
        if (tab != currentTab()) return;
        resetOverlay(Overlay.ERROR);
        boolean canBackToPage = tab.browser != null && tab.browser.hasLoadedPage();
        BrowserOverlays.renderError(this, body, address, reason, canBackToPage, overlayHost);
    }

    LinearLayout browserContainer(PublicBrowser owner, String address) {
        TabState tab = findTabByBrowser(owner);
        if (tab != null) {
            tab.pendingAddress = address;
            if (tab == currentTab() && (screen == Overlay.OPENING || tab.overlay == Overlay.OPENING)) {
                revealActiveWebTab(tab);
                return webLayer;
            }
        }
        return null;
    }

    void browserBlocked(PublicBrowser owner, String address, String reason) {
        TabState tab = findTabByBrowser(owner);
        if (tab != null) showBlockedScreen(tab, address, reason);
    }

    void browserLoadError(PublicBrowser owner, String address, String reason) {
        TabState tab = findTabByBrowser(owner);
        if (tab != null) showErrorScreen(tab, address, reason);
    }

    void browserLocation(PublicBrowser owner, String address) {
        TabState tab = findTabByBrowser(owner);
        if (tab == null) return;
        tab.address = address;
        tab.pendingAddress = null;
        if (!address.equals(tab.title)) tab.title = null;
        store.recordHistory(address, tab.title);
        if (tab == currentTab()) {
            if (findBar != null && findBar.isVisible()) findBar.hide();
            if (tab.overlay == Overlay.OPENING || tab.overlay == Overlay.ERROR
                    || screen == Overlay.OPENING || screen == Overlay.ERROR) {
                revealActiveWebTab(tab);
            } else {
                updateToolbar();
            }
        }
    }

    void browserTitle(PublicBrowser owner, String title) {
        TabState tab = findTabByBrowser(owner);
        if (tab == null || title == null || title.trim().isEmpty()) return;
        tab.title = title.trim();
        if (tab.address != null) {
            store.updateHistoryTitle(tab.address, tab.title);
        }
    }

    void browserNavigationState(PublicBrowser owner) {
        if (findTabByBrowser(owner) == currentTab()) updateToolbar();
    }

    void browserPageStarted(PublicBrowser owner, String url) {
        if (findTabByBrowser(owner) == currentTab()) updateToolbar();
    }

    void browserPageStopped(PublicBrowser owner, boolean success) {
        if (findTabByBrowser(owner) == currentTab()) updateToolbar();
    }

    void browserProgress(PublicBrowser owner, int progress) {
        if (findTabByBrowser(owner) == currentTab()) updateToolbar();
    }

    void browserSecurity(PublicBrowser owner, boolean isSecure) {
        if (findTabByBrowser(owner) == currentTab()) updateToolbar();
    }

    void downloadFromContextMenu(String rawUrl) {
        String target = Navigation.resultDestination(rawUrl);
        if (!DownloadPolicy.isStreamableDownloadUri(target)) {
            say("Download blocked by Jarvis content rules.");
            return;
        }
        maybeRequestNotificationPermission();
        activeDownloadCount++;
        downloads.enqueueUrl(target, null);
    }

    void handleExternalDownload(
            PublicBrowser owner,
            String uri,
            String contentDisposition,
            String mimeType,
            long contentLength,
            InputStream bodyStream
    ) {
        if (!DownloadPolicy.isStreamableDownloadUri(uri)) {
            if (bodyStream != null) try { bodyStream.close(); } catch (IOException ignored) {}
            return;
        }
        runOnUiThread(() -> {
            if (isDestroyed()) {
                if (bodyStream != null) try { bodyStream.close(); } catch (IOException ignored) {}
                return;
            }
            maybeRequestNotificationPermission();
            activeDownloadCount++;
            downloads.enqueueWebResponse(uri, contentDisposition, mimeType, contentLength, bodyStream);
            TabState tab = findTabByBrowser(owner);
            boolean hasOpener = tab != null && tab.opener != null;
            boolean hasLoadedPage = tab != null && tab.browser != null && tab.browser.hasLoadedPage();
            if (tab != null && tab.browser != null && DownloadPolicy.shouldAutoCloseChildDownloadTab(hasOpener, hasLoadedPage)) {
                closeChildTab(tab.browser, true);
            } else if (tab != null && tab.browser != null && DownloadPolicy.shouldOpenDownloadsOverlay(hasOpener, hasLoadedPage)) {
                tab.browser.detach();
                deferredClosures.add(tab.browser);
                tab.browser = null;
                tab.address = null;
                tab.pendingAddress = null;
                tab.title = null;
                if (tab == currentTab()) {
                    showDownloads();
                } else {
                    tab.overlay = Overlay.DOWNLOADS;
                }
            }
        });
    }

    private void maybeRequestNotificationPermission() {
        if (askedNotifications || Build.VERSION.SDK_INT < 33) return;
        if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            askedNotifications = true;
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFICATIONS);
        }
    }

    private void onDownloadUpdated(BrowserStore.DownloadEntry entry) {
        if (entry == null) return;
        bannerEntry = entry;
        boolean finished = BrowserStore.DownloadEntry.STATUS_COMPLETED.equals(entry.status)
                || BrowserStore.DownloadEntry.STATUS_FAILED.equals(entry.status);
        if (finished) {
            liveDownloads.remove(entry.id);
            activeDownloadCount = Math.max(0, activeDownloadCount - 1);
            if (activeDownloadCount == 0) closeDeferredBrowsers();
        } else {
            liveDownloads.put(entry.id, entry);
        }
        if (screen == Overlay.DOWNLOADS) {
            refreshDownloadsList();
        } else {
            updateDownloadBanner(entry);
        }
    }

    private void updateDownloadBanner(BrowserStore.DownloadEntry entry) {
        if (dlBanner == null) return;
        dlBanner.setVisibility(View.VISIBLE);
        if (BrowserStore.DownloadEntry.STATUS_IN_PROGRESS.equals(entry.status)) {
            dlBannerTitle.setText("Downloading " + entry.filename);
            if (entry.totalBytes > 0) {
                long pct = Math.min(100L, Math.max(0L, (entry.downloadedBytes * 100L) / entry.totalBytes));
                dlBannerSub.setText(pct + "% of " + Downloads.formatSize(entry.totalBytes) + " · Saving to /Downloads");
            } else {
                dlBannerSub.setText("Downloading… " + Downloads.formatSize(entry.downloadedBytes) + " · Saving to /Downloads");
            }
            dlBannerAction.setText("View");
        } else if (BrowserStore.DownloadEntry.STATUS_COMPLETED.equals(entry.status)) {
            dlBannerTitle.setText(entry.filename);
            long sz = entry.downloadedBytes > 0 ? entry.downloadedBytes : entry.totalBytes;
            dlBannerSub.setText(sz > 0 ? "Downloaded (" + Downloads.formatSize(sz) + ")" : "Download complete");
            dlBannerAction.setText(Downloads.isApk(entry) ? "Install" : "Open");
        } else {
            dlBannerTitle.setText(entry.filename);
            dlBannerSub.setText("Download failed");
            dlBannerAction.setText("View");
        }
    }

    private void closeDeferredBrowsers() {
        if (deferredClosures.isEmpty()) return;
        for (PublicBrowser orphan : new ArrayList<>(deferredClosures)) {
            orphan.close();
        }
        deferredClosures.clear();
    }

    String currentBrowserAddress() { return currentTab().address; }

    private Button tool(String value, String description, Runnable action) {
        Button view = new Button(this);
        view.setText(value);
        view.setTextColor(BrowserOverlays.INK);
        view.setContentDescription(description);
        view.setMinWidth(0);
        view.setMinimumWidth(0);
        view.setPadding(0, 0, 0, 0);
        view.setBackgroundColor(Color.TRANSPARENT);
        if (action != null) view.setOnClickListener(v -> action.run());
        return view;
    }

    static void protectInsets(View container) {
        if (Build.VERSION.SDK_INT < 35) return;
        container.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        container.requestApplyInsets();
    }

    @Override protected void onDestroy() {
        dismissPopupMenu();
        backDispatcher.sync(false);
        clearSuggestions();
        closeDeferredBrowsers();
        for (TabState tab : tabs) tab.closeBrowser();
        if (store != null) store.flush();
        super.onDestroy();
    }

    private int dp(int value) { return BrowserOverlays.dp(this, value); }
    private void say(String text) { Toast.makeText(this, text, Toast.LENGTH_SHORT).show(); }
}
