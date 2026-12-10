package dev.jarvis.browser;

import android.app.*;
import android.app.role.RoleManager;
import android.content.*;
import android.content.pm.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Icon;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private enum Overlay { NONE, HOME, OPENING, BLOCKED, ERROR, TABS, HISTORY, OFFLINE_APPS, SITE_RULES }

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

    private static final class HistoryEntry {
        final String url;
        String title;

        HistoryEntry(String url, String title) {
            this.url = url;
            this.title = title;
        }
    }

    private static final int PICK_PROJECT = 2;
    private static final int REQ_NOTIFICATIONS = 3;
    private static final ExecutorService IMPORTS = Executors.newSingleThreadExecutor();
    private Projects projects;
    private BrowserStore store;
    private Downloads downloads;
    private boolean askedNotifications;
    private int activeDownloadCount;
    private final ArrayList<PublicBrowser> deferredClosures = new ArrayList<>();
    private String updateId;
    private String projectTitle;
    private boolean importing;
    private final ArrayList<TabState> tabs = new ArrayList<>();
    private final ArrayList<HistoryEntry> visitedHistory = new ArrayList<>();
    private int selected;
    private Overlay screen = Overlay.NONE;
    private final LinkedHashSet<String> recentQueries = new LinkedHashSet<>();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Runnable pendingSuggestions;
    private Button backButton;
    private Button forwardButton;
    private EditText addressBar;
    private Button reloadButton;
    private Button tabsButton;
    private LinearLayout suggestions;
    private LinearLayout homeSuggestions;
    private EditText homeSearchField;
    private FrameLayout workspace;
    private LinearLayout webLayer;
    private ScrollView overlayScroll;
    private LinearLayout body;
    private final Api33Back backDispatcher = new Api33Back();

    private static final int BACKGROUND = 0xff131b20;
    private static final int SURFACE = 0xff263940;
    private static final int MINT = 0xff9bd9e5;
    private static final int INK = 0xffecf1f5;

    private final class Api33Back {
        private Object callback;
        private boolean registered;

        void sync(boolean enabled) {
            if (Build.VERSION.SDK_INT < 33) return;
            if (enabled == registered) return;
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

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        projects = new Projects(getFilesDir());
        store = BrowserStore.openAndroid(getFilesDir());
        downloads = new Downloads(this, store);
        downloads.setListener(this::onDownloadUpdated);
        buildShell();
        if (PublicBrowser.supportsBrowsing()) {
            ui.post(() -> PublicBrowser.warmUp(this));
        }
        if (state != null) {
            updateId = state.getString("update");
            projectTitle = state.getString("title");
            ArrayList<String> urls = state.getStringArrayList("visitedUrls");
            ArrayList<String> titles = state.getStringArrayList("visitedTitles");
            if (urls != null) {
                for (int i = 0; i < urls.size(); i++) {
                    String title = titles != null && i < titles.size() ? titles.get(i) : null;
                    visitedHistory.add(new HistoryEntry(urls.get(i), title));
                }
            }
        }
        ArrayList<String> restored = state == null ? null : state.getStringArrayList("tabs");
        if (restored != null && !restored.isEmpty()) {
            for (String url : restored) {
                TabState tab = new TabState();
                tab.address = url;
                tab.overlay = url == null ? Overlay.HOME : Overlay.OPENING;
                tabs.add(tab);
            }
            selected = Math.max(0, Math.min(tabs.size() - 1, state.getInt("tab")));
            restoreTab();
        } else if (Intent.ACTION_VIEW.equals(getIntent().getAction())) {
            tabs.add(new TabState());
            showAddress(getIntent().getDataString());
        } else {
            tabs.add(new TabState());
            home();
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (Intent.ACTION_VIEW.equals(intent.getAction())) {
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

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putString("update", updateId);
        state.putString("title", projectTitle);
        ArrayList<String> savedTabs = new ArrayList<>(tabs.size());
        for (TabState tab : tabs) savedTabs.add(tab.address);
        state.putStringArrayList("tabs", savedTabs);
        state.putInt("tab", selected);
        ArrayList<String> urls = new ArrayList<>(visitedHistory.size());
        ArrayList<String> titles = new ArrayList<>(visitedHistory.size());
        for (HistoryEntry entry : visitedHistory) {
            urls.add(entry.url);
            titles.add(entry.title);
        }
        state.putStringArrayList("visitedUrls", urls);
        state.putStringArrayList("visitedTitles", titles);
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
        root.setBackgroundColor(BACKGROUND);
        setContentView(root);
        protectInsets(root);

        LinearLayout toolbar = new LinearLayout(this);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setPadding(dp(8), dp(5), dp(8), dp(5));
        root.addView(toolbar);

        backButton = tool("⌂", "Home", this::navigateBack);
        toolbar.addView(backButton, new LinearLayout.LayoutParams(dp(36), dp(48)));
        forwardButton = tool("›", "Forward", this::navigateForward);
        toolbar.addView(forwardButton, new LinearLayout.LayoutParams(dp(36), dp(48)));
        addressBar = searchField("Search or enter address", false);
        toolbar.addView(addressBar, new LinearLayout.LayoutParams(0, dp(48), 1));
        reloadButton = tool("↻", "Reload", this::reloadCurrent);
        toolbar.addView(reloadButton, new LinearLayout.LayoutParams(dp(36), dp(48)));
        tabsButton = tool("1", "Tabs", this::showTabs);
        toolbar.addView(tabsButton, new LinearLayout.LayoutParams(dp(38), dp(48)));
        Button menu = tool("⋮", "Browser menu", null);
        menu.setOnClickListener(v -> showMenu(menu));
        toolbar.addView(menu, new LinearLayout.LayoutParams(dp(38), dp(48)));

        suggestions = new LinearLayout(this);
        suggestions.setOrientation(LinearLayout.VERTICAL);
        suggestions.setVisibility(View.GONE);
        root.addView(suggestions);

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
        body.setPadding(dp(22), dp(26), dp(22), dp(24));
        overlayScroll.addView(body);
        workspace.addView(overlayScroll, new FrameLayout.LayoutParams(-1, -1));
        workspace.requestFocus();
    }

    private EditText searchField(String hint, boolean centerSearch) {
        EditText field = new EditText(this);
        field.setSingleLine(true);
        field.setTextColor(INK);
        field.setHintTextColor(0xffadbdc6);
        field.setTextSize(15);
        field.setPadding(dp(14), 0, dp(14), 0);
        StateListDrawable background = new StateListDrawable();
        GradientDrawable focused = shape(SURFACE, 13);
        focused.setStroke(dp(2), MINT);
        background.addState(new int[]{android.R.attr.state_focused}, focused);
        background.addState(new int[]{}, shape(SURFACE, 13));
        field.setBackground(background);
        field.setHint(hint);
        field.setContentDescription(hint);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        field.setSelectAllOnFocus(!centerSearch);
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
            updateToolbar();
        });
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                if (field.hasFocus()) suggest(field);
            }
            @Override public void afterTextChanged(Editable text) {}
        });
        return field;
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
            LinkedHashSet<String> local = new LinkedHashSet<>();
            for (String previous : recentQueries) {
                if (previous.regionMatches(true, 0, query, 0, query.length())) local.add(previous);
            }
            renderSuggestions(field, target, query, local);
            suggester.suggest(query, remote -> {
                if (isDestroyed() || target != suggestionContainer(field) || !field.hasFocus()
                        || !query.equals(field.getText().toString().trim())) return;
                LinkedHashSet<String> merged = new LinkedHashSet<>(remote);
                merged.addAll(local);
                renderSuggestions(field, target, query, merged);
            });
        };
        ui.postDelayed(pendingSuggestions, 120);
    }

    private void renderSuggestions(EditText field, LinearLayout target, String query, Iterable<String> choices) {
        if (target != suggestionContainer(field) || !field.hasFocus() || !query.equals(field.getText().toString().trim())) return;
        target.removeAllViews();
        for (String choice : choices) {
            if (target.getChildCount() == 5) break;
            Button item = tool(choice, "Search " + choice, () -> {
                field.setText(choice);
                submit(field);
            });
            item.setAllCaps(false);
            target.addView(item, new LinearLayout.LayoutParams(-1, dp(45)));
        }
        target.setVisibility(target.getChildCount() > 0 ? View.VISIBLE : View.GONE);
        updateBackHandler();
    }

    private void submit(EditText field) {
        String query = field.getText().toString().trim();
        String address = Navigation.addressOrSearch(query);
        if (address == null) return;
        if (Navigation.isSearchQuery(query)) {
            recentQueries.add(query);
            if (recentQueries.size() > 40) recentQueries.remove(recentQueries.iterator().next());
        }
        InputMethodManager keyboard = getSystemService(InputMethodManager.class);
        if (keyboard != null) keyboard.hideSoftInputFromWindow(field.getWindowToken(), 0);
        field.clearFocus();
        clearSuggestions();
        workspace.requestFocus();
        currentTab().opener = null;
        showAddress(address);
    }

    private void resetOverlay(Overlay next) {
        if (pendingSuggestions != null) ui.removeCallbacks(pendingSuggestions);
        clearSuggestions();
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
        boolean canForward = tab.browser != null && screen == Overlay.NONE && tab.browser.canGoForward();
        if (forwardButton != null) {
            forwardButton.setVisibility(hasBrowser || screen == Overlay.NONE && tab.address != null ? View.VISIBLE : View.GONE);
            forwardButton.setEnabled(canForward);
            forwardButton.setAlpha(canForward ? 1f : 0.35f);
        }
        boolean showReload = (screen == Overlay.NONE && hasBrowser) || screen == Overlay.ERROR;
        if (reloadButton != null) {
            reloadButton.setVisibility(showReload ? View.VISIBLE : View.GONE);
            reloadButton.setEnabled(showReload);
        }
        if (tabsButton != null) tabsButton.setText(String.valueOf(tabs.size()));
        if (addressBar != null && !addressBar.hasFocus()) {
            String shown = null;
            if (screen == Overlay.BLOCKED || screen == Overlay.ERROR) {
                shown = tab.overlayAddress;
            } else if (screen == Overlay.NONE || screen == Overlay.OPENING) {
                shown = tab.pendingAddress != null ? tab.pendingAddress : tab.address;
            }
            if (!java.util.Objects.equals(addressBar.getText().toString(), shown == null ? "" : shown)) {
                addressBar.setText(shown);
            }
        }
        updateBackHandler();
    }

    private boolean canNavigateBack() {
        if (hasVisibleSuggestions()) return true;
        if (screen != Overlay.NONE && screen != Overlay.HOME) return true;
        TabState tab = currentTab();
        return tab.browser != null && (tab.browser.canGoBack() || tab.browser.hasSession() || tab.address != null);
    }

    private void updateBackHandler() {
        backDispatcher.sync(canNavigateBack());
    }

    private void title(String heading) {
        label(heading, 32, MINT).setTypeface(Typeface.DEFAULT, Typeface.BOLD);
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
        TextView brand = label("Jarvis", 47, MINT);
        brand.setGravity(Gravity.CENTER);
        brand.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        brand.setPadding(0, dp(44), 0, dp(16));
        if (PublicBrowser.supportsBrowsing()) {
            LinearLayout search = new LinearLayout(this);
            search.setGravity(Gravity.CENTER_VERTICAL);
            homeSearchField = searchField("Search Google", true);
            search.addView(homeSearchField, new LinearLayout.LayoutParams(0, dp(51), 1));
            search.addView(tool("→", "Search Google", () -> submit(homeSearchField)),
                    new LinearLayout.LayoutParams(dp(44), dp(48)));
            body.addView(search);

            homeSuggestions = new LinearLayout(this);
            homeSuggestions.setOrientation(LinearLayout.VERTICAL);
            homeSuggestions.setVisibility(View.GONE);
            LinearLayout.LayoutParams sugLayout = new LinearLayout.LayoutParams(-1, -2);
            sugLayout.topMargin = dp(4);
            body.addView(homeSuggestions, sugLayout);
        }
        LinearLayout shortcuts = new LinearLayout(this);
        shortcuts.setPadding(0, dp(20), 0, 0);
        if (PublicBrowser.supportsBrowsing()) shortcuts.addView(
                tool("MDN", "MDN Web Docs", () -> showAddress("https://developer.mozilla.org/")),
                new LinearLayout.LayoutParams(0, dp(60), 1));
        shortcuts.addView(tool("Offline apps", "Offline apps", this::offlineApps),
                new LinearLayout.LayoutParams(0, dp(60), 1));
        shortcuts.addView(tool("Site rules", "Site rules", this::siteRules),
                new LinearLayout.LayoutParams(0, dp(60), 1));
        body.addView(shortcuts);
    }

    private void siteRules() {
        resetOverlay(Overlay.SITE_RULES);
        title("Site rules");
        label("General websites and Google Search (SafeSearch) are allowed.", 16, INK);
        label("Porn/adult sites, YouTube, Facebook, Instagram, and Reddit are blocked.", 14, 0xffadbdc6);
        String version = "0.3.2";
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            if (info != null && info.versionName != null) version = info.versionName;
        } catch (PackageManager.NameNotFoundException ignored) {}
        label("Version " + version + " (" + getPackageName() + ")", 13, 0xff8ea2ae);
    }

    private void showMenu(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        TabState tab = currentTab();
        menu.getMenu().add("New tab").setOnMenuItemClickListener(item -> { newTab(); return true; });
        if (tab.browser != null && tab.browser.canGoForward()) {
            menu.getMenu().add("Forward").setOnMenuItemClickListener(item -> { navigateForward(); return true; });
        }
        if ((screen == Overlay.NONE && tab.browser != null) || screen == Overlay.ERROR) {
            menu.getMenu().add("Reload").setOnMenuItemClickListener(item -> { reloadCurrent(); return true; });
        }
        menu.getMenu().add("History").setOnMenuItemClickListener(item -> { showHistory(); return true; });
        menu.getMenu().add("Home").setOnMenuItemClickListener(item -> { home(); return true; });
        menu.getMenu().add("Offline apps").setOnMenuItemClickListener(item -> { offlineApps(); return true; });
        menu.getMenu().add("Import ZIP").setOnMenuItemClickListener(item -> { choose(null, null); return true; });
        menu.getMenu().add("Make default browser").setOnMenuItemClickListener(item -> { requestBrowserRole(); return true; });
        menu.show();
    }

    private void requestBrowserRole() {
        RoleManager manager = getSystemService(RoleManager.class);
        if (manager == null || !manager.isRoleAvailable(RoleManager.ROLE_BROWSER)) {
            say("Default browser selection is unavailable.");
        } else if (manager.isRoleHeld(RoleManager.ROLE_BROWSER)) {
            say("Jarvis is already the default browser.");
        } else {
            startActivityForResult(manager.createRequestRoleIntent(RoleManager.ROLE_BROWSER), 1);
        }
    }

    private void offlineApps() {
        resetOverlay(Overlay.OFFLINE_APPS);
        title("Offline apps");
        button("Import ZIP", () -> choose(null, null));
        java.util.List<Projects.Project> all = projects.list();
        if (all.isEmpty()) label("Import a ZIP containing index.html and its assets.", 15, 0xffd3d9e8);
        for (Projects.Project project : all) {
            button(project.title(), () -> startActivity(projectIntent(project.id())));
            button("Options for " + project.title(), () -> options(project));
        }
    }

    private void showHistory() {
        resetOverlay(Overlay.HISTORY);
        title("History");
        TabState tab = currentTab();
        if (tab.browser != null) {
            List<String[]> sessionEntries = tab.browser.sessionHistory();
            int currentIdx = tab.browser.historyIndex();
            if (!sessionEntries.isEmpty()) {
                label("Current tab", 16, MINT);
                for (int i = sessionEntries.size() - 1; i >= 0; i--) {
                    final int targetIndex = i;
                    String[] pair = sessionEntries.get(i);
                    String entryLabel = (i == currentIdx ? "• " : "") + formatEntryLabel(pair[1], pair[0]);
                    button(entryLabel, () -> {
                        if (tab.browser != null && tab.browser.gotoHistoryIndex(targetIndex)) {
                            revealActiveWebTab(tab);
                        }
                    });
                }
            }
        }
        if (!visitedHistory.isEmpty()) {
            label("Visited pages", 16, MINT);
            for (int i = visitedHistory.size() - 1; i >= 0; i--) {
                final String url = visitedHistory.get(i).url;
                final String label = formatEntryLabel(visitedHistory.get(i).title, url);
                button(label, () -> showAddress(url));
            }
        } else if (tab.browser == null || tab.browser.sessionHistory().isEmpty()) {
            label("No visited pages yet.", 15, 0xffd3d9e8);
        }
    }

    private static String formatEntryLabel(String title, String url) {
        if (title != null && !title.trim().isEmpty() && !title.equals(url)) {
            return title.trim() + " — " + url;
        }
        return url;
    }

    private void newTab() {
        if (tabs.size() >= 20) { say("Close a tab before opening another."); return; }
        detachActiveBrowser();
        tabs.add(new TabState());
        selected = tabs.size() - 1;
        home();
    }

    private void showTabs() {
        resetOverlay(Overlay.TABS);
        title("Tabs");
        button("New tab", this::newTab);
        for (int index = 0; index < tabs.size(); index++) {
            final int position = index;
            TabState tab = tabs.get(index);
            String name = tabDisplayName(tab);
            button((index == selected ? "• " : "") + name, () -> {
                detachActiveBrowser();
                selected = position;
                restoreTab();
            });
            button("Close tab " + (index + 1), () -> {
                tabs.get(position).closeBrowser();
                tabs.remove(position);
                if (tabs.isEmpty()) tabs.add(new TabState());
                if (position < selected) selected--;
                selected = Math.min(selected, tabs.size() - 1);
                showTabs();
            });
        }
    }

    private static String tabDisplayName(TabState tab) {
        if (tab.address != null) return formatEntryLabel(tab.title, tab.address);
        if (tab.pendingAddress != null) return tab.pendingAddress;
        if (tab.overlay == Overlay.BLOCKED && tab.overlayAddress != null) {
            return "Blocked: " + tab.overlayAddress;
        }
        if (tab.overlay == Overlay.ERROR && tab.overlayAddress != null) {
            return "Offline: " + tab.overlayAddress;
        }
        return "New tab";
    }

    private void restoreTab() {
        TabState tab = currentTab();
        if (tab.overlay == Overlay.BLOCKED && tab.overlayAddress != null) {
            showBlockedScreen(tab, tab.overlayAddress, tab.overlayReason);
        } else if (tab.overlay == Overlay.ERROR && tab.overlayAddress != null) {
            showErrorScreen(tab, tab.overlayAddress, tab.overlayReason);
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

    private void reloadCurrent() {
        TabState tab = currentTab();
        if (screen == Overlay.ERROR && tab.overlayAddress != null) {
            String retryUrl = tab.overlayAddress;
            if (tab.browser != null && tab.browser.hasLoadedPage() && PublicBrowser.allows(retryUrl) && tab.browser.navigate(retryUrl)) {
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

    private Intent projectIntent(String id) {
        return new Intent(this, ProjectActivity.class).setAction("dev.jarvis.browser.OPEN_PROJECT")
                .putExtra("projectId", id);
    }

    private void options(Projects.Project project) {
        new AlertDialog.Builder(this).setTitle(project.title())
                .setItems(new String[]{"Add to Home Screen", "Update from ZIP"}, (dialog, choice) -> {
                    if (choice == 0) pin(project);
                    else choose(project.id(), project.title());
                }).show();
    }

    private void pin(Projects.Project project) {
        ShortcutManager shortcuts = getSystemService(ShortcutManager.class);
        if (shortcuts == null || !shortcuts.isRequestPinShortcutSupported()) {
            say("Your launcher does not support pinned shortcuts.");
            return;
        }
        ShortcutInfo info = new ShortcutInfo.Builder(this, "project-" + project.id())
                .setShortLabel(project.title()).setIcon(Icon.createWithResource(this, R.drawable.jarvis))
                .setIntent(projectIntent(project.id())).build();
        if (!shortcuts.requestPinShortcut(info, null)) say("The launcher declined the shortcut request.");
    }

    private void choose(String id, String oldTitle) {
        if (importing) { say("An import is already running."); return; }
        if (id != null) {
            pick(id, oldTitle);
            return;
        }
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(48)});
        input.setHint("Project name");
        new AlertDialog.Builder(this).setTitle("Name your app").setView(input)
                .setNegativeButton("Cancel", null).setPositiveButton("Choose ZIP", (dialog, action) -> {
                    String title = input.getText().toString().trim();
                    pick(null, title.isEmpty() ? "Offline project" : title);
                }).show();
    }

    private void pick(String id, String title) {
        updateId = id;
        projectTitle = title;
        Intent selection = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*");
        startActivityForResult(selection, PICK_PROJECT);
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != PICK_PROJECT || result != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        final String id = updateId;
        final String title = projectTitle == null ? "Offline project" : projectTitle;
        importing = true;
        say("Importing…");
        IMPORTS.execute(() -> {
            try {
                projects.install(getContentResolver(), uri, title, id);
                runOnUiThread(() -> { importing = false; if (!isDestroyed()) { offlineApps(); say("Project ready."); } });
            } catch (IOException | RuntimeException e) {
                runOnUiThread(() -> {
                    importing = false;
                    if (!isDestroyed()) new AlertDialog.Builder(this).setTitle("Could not import ZIP")
                            .setMessage(e instanceof IOException ? e.getMessage() : "Could not read the selected file.")
                            .setPositiveButton("OK", null).show();
                });
            }
        });
    }

    private void showAddress(String rawAddress) {
        String address = Navigation.resultDestination(rawAddress);
        TabState tab = currentTab();
        if (!PublicBrowser.allows(address)) {
            if (Navigation.isGoogleRedirect(address) && PublicBrowser.supportsBrowsing()) {
                detachActiveBrowser();
                tab.overlay = Overlay.OPENING;
                tab.overlayAddress = null;
                tab.overlayReason = null;
                tab.pendingAddress = address;
                if (tab.browser == null) tab.browser = new PublicBrowser(this);
                resetOverlay(Overlay.OPENING);
                label("Opening page…", 18, INK);
                tab.browser.resolveGoogleRedirect(address, resolved -> {
                    if (isDestroyed() || !tabs.contains(tab)) return;
                    if (PublicBrowser.allows(resolved)) {
                        if (tab == currentTab()) showAddress(resolved);
                        else tab.address = resolved;
                    } else {
                        showBlockedScreen(tab, resolved, "This site is blocked by Jarvis content rules.");
                    }
                });
                return;
            }
            showBlockedScreen(tab, address, PublicBrowser.supportsBrowsing()
                    ? "This site is blocked by Jarvis content rules."
                    : "Public browsing is closed in this build.");
            return;
        }
        detachOtherBrowsers(tab);
        tab.overlay = Overlay.OPENING;
        tab.overlayAddress = null;
        tab.overlayReason = null;
        tab.pendingAddress = address;
        if (tab.browser == null) tab.browser = new PublicBrowser(this);
        if (tab.browser.navigate(address)) {
            revealActiveWebTab(tab);
            return;
        }
        if (!PublicBrowser.isFilterReady()) {
            resetOverlay(Overlay.OPENING);
            label("Opening page…", 18, INK);
        }
        tab.browser.open(address);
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
        if (tabs.size() >= 20) {
            showAddress(address);
            return;
        }
        TabState parent = findTabByBrowser(source);
        TabState child = new TabState();
        child.opener = parent;
        detachActiveBrowser();
        int insertAt = parent != null ? tabs.indexOf(parent) + 1 : tabs.size();
        tabs.add(insertAt, child);
        selected = insertAt;
        showAddress(address);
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
        title("Link blocked");
        label(reason, 16, INK);
        String host = Navigation.hostOf(address);
        if (host != null) label(host, 15, 0xffb9c5d3);
        button("Back to browsing", this::navigateBack);
    }

    private void showErrorScreen(TabState tab, String address, String reason) {
        tab.overlay = Overlay.ERROR;
        tab.overlayAddress = address;
        tab.overlayReason = reason;
        tab.pendingAddress = null;
        if (tab != currentTab()) return;
        resetOverlay(Overlay.ERROR);
        title("Page didn't load");
        label(reason == null ? "Could not load this page right now." : reason, 16, INK);
        if (address != null) label(address, 14, 0xffb9c5d3);
        button("Try again", this::reloadCurrent);
        button(tab.browser != null && tab.browser.hasLoadedPage() ? "Back to browsing" : "Home", this::navigateBack);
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
        recordVisited(address, tab.title);
        if (tab == currentTab()) {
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
            for (int i = visitedHistory.size() - 1; i >= 0; i--) {
                HistoryEntry entry = visitedHistory.get(i);
                if (tab.address.equals(entry.url)) {
                    entry.title = tab.title;
                    break;
                }
            }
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
        if (!PublicBrowser.allows(target)) {
            say("Download blocked by Jarvis content rules.");
            return;
        }
        maybeRequestNotificationPermission();
        downloads.enqueueUrl(target, null);
    }

    void handleExternalDownload(
            PublicBrowser owner,
            String uri,
            String contentDisposition,
            String mimeType,
            long contentLength,
            java.io.InputStream body
    ) {
        if (!PublicBrowser.allows(uri)) {
            if (body != null) try { body.close(); } catch (IOException ignored) {}
            return;
        }
        runOnUiThread(() -> {
            if (isDestroyed()) {
                if (body != null) try { body.close(); } catch (IOException ignored) {}
                return;
            }
            maybeRequestNotificationPermission();
            activeDownloadCount++;
            downloads.enqueueWebResponse(uri, contentDisposition, mimeType, contentLength, body);
            TabState tab = findTabByBrowser(owner);
            if (tab != null && tab.opener != null && tab.browser != null && !tab.browser.hasLoadedPage()) {
                closeChildTab(tab.browser, true);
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
        if (BrowserStore.DownloadEntry.STATUS_IN_PROGRESS.equals(entry.status) && entry.downloadedBytes == 0L) {
            say("Downloading " + entry.filename);
        } else if (BrowserStore.DownloadEntry.STATUS_COMPLETED.equals(entry.status)) {
            activeDownloadCount = Math.max(0, activeDownloadCount - 1);
            if (activeDownloadCount == 0) closeDeferredBrowsers();
            say("Downloaded " + entry.filename);
        } else if (BrowserStore.DownloadEntry.STATUS_FAILED.equals(entry.status)) {
            activeDownloadCount = Math.max(0, activeDownloadCount - 1);
            if (activeDownloadCount == 0) closeDeferredBrowsers();
            say("Download failed: " + entry.filename);
        }
    }

    private void closeDeferredBrowsers() {
        if (deferredClosures.isEmpty()) return;
        for (PublicBrowser orphan : new ArrayList<>(deferredClosures)) {
            orphan.close();
        }
        deferredClosures.clear();
    }

    private void recordVisited(String url, String title) {
        if (url == null || !PublicBrowser.allows(url)) return;
        String resolvedTitle = title;
        for (int i = visitedHistory.size() - 1; i >= 0; i--) {
            HistoryEntry existing = visitedHistory.get(i);
            if (url.equals(existing.url)) {
                if (resolvedTitle == null || resolvedTitle.isEmpty()) resolvedTitle = existing.title;
                visitedHistory.remove(i);
            }
        }
        visitedHistory.add(new HistoryEntry(url, resolvedTitle));
        if (visitedHistory.size() > 100) visitedHistory.remove(0);
    }

    String currentBrowserAddress() { return currentTab().address; }

    private Button tool(String value, String description, Runnable action) {
        Button view = new Button(this);
        view.setText(value);
        view.setTextColor(INK);
        view.setContentDescription(description);
        view.setMinWidth(0);
        view.setMinimumWidth(0);
        view.setPadding(0, 0, 0, 0);
        view.setBackgroundColor(Color.TRANSPARENT);
        if (action != null) view.setOnClickListener(v -> action.run());
        return view;
    }

    private GradientDrawable shape(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    static void protectInsets(android.view.View container) {
        if (android.os.Build.VERSION.SDK_INT < 35) return;
        container.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        container.requestApplyInsets();
    }

    @Override protected void onDestroy() {
        backDispatcher.sync(false);
        clearSuggestions();
        closeDeferredBrowsers();
        for (TabState tab : tabs) tab.closeBrowser();
        if (store != null) store.flush();
        super.onDestroy();
    }

    private TextView label(String text, int size, int color) {
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextColor(color);
        label.setTextSize(size);
        label.setPadding(0, dp(8), 0, dp(8));
        body.addView(label);
        return label;
    }

    private void button(String text, Runnable action) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setText(text);
        button.setTextColor(INK);
        button.setBackground(shape(SURFACE, 12));
        button.setPadding(dp(12), dp(10), dp(12), dp(10));
        button.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.topMargin = dp(8);
        body.addView(button, layout);
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private void say(String text) { Toast.makeText(this, text, Toast.LENGTH_SHORT).show(); }
}
