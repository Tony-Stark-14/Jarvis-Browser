package dev.jarvis.browser;

import android.app.*;
import android.app.role.RoleManager;
import android.content.*;
import android.content.pm.*;
import android.graphics.Typeface;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import java.util.ArrayList;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.WindowInsets;
import android.widget.*;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final int PICK_PROJECT = 2;
    private static final ExecutorService IMPORTS = Executors.newSingleThreadExecutor();
    private Projects projects;
    private LinearLayout body;
    private String updateId;
    private String projectTitle;
    private boolean importing;
    private PublicBrowser browser;
    private String browserAddress;
    private EditText addressBar;
    private LinearLayout page;
    private final ArrayList<String> tabs = new ArrayList<>();
    private int selected;
    private boolean secondaryScreen;

    private static final int BACKGROUND = 0xff101522;
    private static final int SURFACE = 0xff202b3a;
    private static final int MINT = 0xff9af1ce;
    private static final int INK = 0xfff0f4ff;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        projects = new Projects(getFilesDir());
        browser = new PublicBrowser(this);
        if (state != null) {
            updateId = state.getString("update");
            projectTitle = state.getString("title");
        }
        ArrayList<String> restored = state == null ? null : state.getStringArrayList("tabs");
        if (restored != null && !restored.isEmpty()) {
            tabs.addAll(restored);
            selected = Math.max(0, Math.min(tabs.size() - 1, state.getInt("tab")));
            restoreTab();
        } else if (Intent.ACTION_VIEW.equals(getIntent().getAction())) {
            tabs.add(null);
            showAddress(getIntent().getDataString());
        } else {
            tabs.add(null);
            home();
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (Intent.ACTION_VIEW.equals(intent.getAction())) showAddress(intent.getDataString());
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putString("update", updateId);
        state.putString("title", projectTitle);
        state.putStringArrayList("tabs", tabs);
        state.putInt("tab", selected);
        super.onSaveInstanceState(state);
    }

    private void chrome(String address) {
        secondaryScreen = false;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BACKGROUND);
        setContentView(root);
        protectInsets(root);
        LinearLayout toolbar = new LinearLayout(this);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setPadding(dp(8), dp(5), dp(8), dp(5));
        root.addView(toolbar);
        Button back = tool("‹", "Back", this::navigateBack);
        toolbar.addView(back, new LinearLayout.LayoutParams(dp(44), dp(48)));
        addressBar = new EditText(this);
        addressBar.setSingleLine(true);
        addressBar.setTextColor(INK);
        addressBar.setHintTextColor(0xffb9c5d3);
        addressBar.setTextSize(15);
        addressBar.setPadding(dp(14), 0, dp(14), 0);
        addressBar.setBackground(shape(SURFACE, 15));
        addressBar.setHint(PublicBrowser.supportsBrowsing() ? "Search Google or enter URL" : "Public browsing unavailable");
        addressBar.setContentDescription("Address and search");
        addressBar.setSelectAllOnFocus(true);
        addressBar.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        addressBar.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_GO);
        addressBar.setText(address);
        addressBar.setOnEditorActionListener((v, action, event) -> {
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_GO) return false;
            submit(v.getText().toString());
            return true;
        });
        toolbar.addView(addressBar, new LinearLayout.LayoutParams(0, dp(48), 1));
        toolbar.addView(tool(String.valueOf(tabs.size()), "Tabs", this::showTabs),
                new LinearLayout.LayoutParams(dp(42), dp(48)));
        Button menu = tool("⋮", "Browser menu", null);
        menu.setOnClickListener(v -> showMenu(menu));
        toolbar.addView(menu, new LinearLayout.LayoutParams(dp(42), dp(48)));
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setFocusableInTouchMode(true);
        root.addView(page, new LinearLayout.LayoutParams(-1, 0, 1));
        page.requestFocus();
    }

    private void submit(String input) {
        String address = Navigation.addressOrSearch(input);
        if (address == null) return;
        InputMethodManager keyboard = getSystemService(InputMethodManager.class);
        if (keyboard != null) keyboard.hideSoftInputFromWindow(addressBar.getWindowToken(), 0);
        addressBar.clearFocus();
        showAddress(address);
    }

    private void content() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(22), dp(26), dp(22), dp(24));
        scroll.addView(body);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    }

    private void title(String heading) {
        label(heading, 32, MINT).setTypeface(Typeface.DEFAULT, Typeface.BOLD);
    }

    private void home() {
        browser.close();
        browserAddress = null;
        tabs.set(selected, null);
        chrome(null);
        content();
        title("Jarvis");
        button("Offline apps", this::offlineApps);
        if (PublicBrowser.supportsBrowsing()) button("MDN Web Docs", () -> showAddress("https://developer.mozilla.org/"));
    }

    private void showMenu(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add("New tab").setOnMenuItemClickListener(item -> { newTab(); return true; });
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
        browser.close();
        chrome(null);
        secondaryScreen = true;
        content();
        title("Offline apps");
        button("Import ZIP", () -> choose(null, null));
        java.util.List<Projects.Project> all = projects.list();
        if (all.isEmpty()) label("Import a ZIP containing index.html and its assets.", 15, 0xffd3d9e8);
        for (Projects.Project project : all) {
            button(project.title(), () -> startActivity(projectIntent(project.id())));
            button("Options for " + project.title(), () -> options(project));
        }
    }

    private void newTab() {
        if (tabs.size() >= 20) { say("Close a tab before opening another."); return; }
        tabs.add(null);
        selected = tabs.size() - 1;
        home();
    }

    private void showTabs() {
        browser.close();
        chrome(null);
        secondaryScreen = true;
        content();
        title("Tabs");
        button("New tab", this::newTab);
        for (int index = 0; index < tabs.size(); index++) {
            final int position = index;
            String url = tabs.get(index);
            String name = url == null ? "New tab" : url;
            button((index == selected ? "• " : "") + name, () -> {
                selected = position;
                restoreTab();
            });
            button("Close tab " + (index + 1), () -> {
                tabs.remove(position);
                if (tabs.isEmpty()) tabs.add(null);
                if (position < selected) selected--;
                selected = Math.min(selected, tabs.size() - 1);
                showTabs();
            });
        }
    }

    private void restoreTab() {
        browser.close();
        String address = tabs.get(selected);
        if (address == null) home(); else showAddress(address);
    }

    private void navigateBack() {
        if (!browser.goBack()) {
            if (secondaryScreen && tabs.get(selected) != null) restoreTab();
            else home();
        }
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

    private void showAddress(String address) {
        if (!PublicBrowser.allows(address)) {
            blocked(address, PublicBrowser.supportsBrowsing()
                    ? "This site is outside the work-site policy."
                    : "Public browsing is closed in this build.");
            return;
        }
        if (browser.navigate(address)) return;
        chrome(address);
        content();
        label("Opening page…", 18, INK);
        browser.open(address);
    }

    void blocked(String address, String reason) {
        browser.close();
        chrome(address);
        secondaryScreen = true;
        content();
        title("Link blocked");
        label(reason, 16, INK);
        if (address != null) {
            try {
                String host = new java.net.URI(address).getHost();
                if (host != null) label(host, 15, 0xffb9c5d3);
            } catch (java.net.URISyntaxException ignored) {}
        }
        button("Back to browsing", this::navigateBack);
    }

    LinearLayout browserContainer(String address) {
        chrome(address);
        return page;
    }

    void browserLocation(String address) {
        browserAddress = address;
        tabs.set(selected, address);
        if (addressBar != null && !addressBar.hasFocus()) addressBar.setText(address);
    }

    String currentBrowserAddress() { return browserAddress; }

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
        browser.close();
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
