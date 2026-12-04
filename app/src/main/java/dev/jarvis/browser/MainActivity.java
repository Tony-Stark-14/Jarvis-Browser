package dev.jarvis.browser;

import android.app.*;
import android.app.role.RoleManager;
import android.content.*;
import android.content.pm.*;
import android.graphics.Typeface;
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

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        projects = new Projects(getFilesDir());
        browser = new PublicBrowser(this);
        if (state != null) {
            updateId = state.getString("update");
            projectTitle = state.getString("title");
        }
        Intent intent = getIntent();
        if (Intent.ACTION_VIEW.equals(intent.getAction())) showAddress(intent.getDataString());
        else home();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putString("update", updateId);
        state.putString("title", projectTitle);
        super.onSaveInstanceState(state);
    }

    private void screen(String heading, String subtitle) {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(22), dp(26), dp(22), dp(30));
        body.setBackgroundColor(0xff101522);
        scroll.addView(body);
        setContentView(scroll);
        protectInsets(scroll);
        TextView title = label(heading, 34, 0xff9af1ce);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        label(subtitle, 16, 0xffd3d9e8);
    }

    private void home() {
        browser.close();
        addressBar = null;
        screen("Jarvis", "Offline web apps");
        if (PublicBrowser.allows("https://example.org/")) {
            button("Browse work sites", () -> showAddress("https://example.org/"));
        }
        button("Make default browser", () -> {
            RoleManager manager = getSystemService(RoleManager.class);
            if (manager != null && manager.isRoleAvailable(RoleManager.ROLE_BROWSER)) {
                if (manager.isRoleHeld(RoleManager.ROLE_BROWSER)) say("Jarvis is already the default browser.");
                else startActivityForResult(manager.createRequestRoleIntent(RoleManager.ROLE_BROWSER), 1);
            } else say("Default browser selection is unavailable.");
        });
        button("Import ZIP", () -> choose(null, null));
        label("Projects", 22, 0xfff0f4ff);
        java.util.List<Projects.Project> all = projects.list();
        if (all.isEmpty()) label("Import a ZIP containing index.html and its assets.", 15, 0xffd3d9e8);
        for (Projects.Project project : all) {
            button(project.title(), () -> startActivity(projectIntent(project.id())));
            button("Options for " + project.title(), () -> options(project));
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
                runOnUiThread(() -> { importing = false; if (!isDestroyed()) { home(); say("Project ready."); } });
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
        if (PublicBrowser.allows(address)) {
            screen("Opening page", "Starting the request filter…");
            button("Home", this::home);
            browser.open(address);
        } else {
            blocked(address, PublicBrowser.allows("https://example.org/")
                    ? "This destination is outside the work-site policy."
                    : "Public browsing is closed in this build.");
        }
    }

    void blocked(String address, String reason) {
        browser.close();
        addressBar = null;
        String host = null;
        try { host = new java.net.URI(address).getHost(); } catch (Exception ignored) {}
        screen("Link blocked", reason);
        if (host != null) label(host, 18, 0xfff0f4ff);
        button("Back", this::finish);
        button("Home", this::home);
    }

    LinearLayout browserContainer(String address) {
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        setContentView(body);
        protectInsets(body);
        LinearLayout toolbar = new LinearLayout(this);
        toolbar.setOrientation(LinearLayout.HORIZONTAL);
        body.addView(toolbar);
        Button back = new Button(this);
        back.setText("‹");
        back.setContentDescription("Back");
        back.setOnClickListener(v -> { if (!browser.goBack()) home(); });
        toolbar.addView(back);
        addressBar = new EditText(this);
        addressBar.setSingleLine(true);
        addressBar.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        addressBar.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_GO);
        addressBar.setOnEditorActionListener((v, action, event) -> {
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_GO) return false;
            String input = v.getText().toString().trim();
            showAddress(input.contains("://") ? input : "https://" + input);
            return true;
        });
        toolbar.addView(addressBar, new LinearLayout.LayoutParams(0, -2, 1));
        Button home = new Button(this);
        home.setText("Home");
        home.setOnClickListener(v -> home());
        toolbar.addView(home);
        browserLocation(address);
        return body;
    }

    void browserLocation(String address) { browserAddress = address; if (addressBar != null) addressBar.setText(address); }
    String currentBrowserAddress() { return browserAddress; }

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
        button.setOnClickListener(v -> action.run());
        body.addView(button, new LinearLayout.LayoutParams(-1, -2));
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private void say(String text) { Toast.makeText(this, text, Toast.LENGTH_SHORT).show(); }
}
