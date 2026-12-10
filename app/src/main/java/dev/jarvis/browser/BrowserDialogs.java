package dev.jarvis.browser;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;
import android.widget.Toast;
import java.util.function.Consumer;

final class BrowserDialogs {
    interface MenuHost {
        void goBack();
        void goForward();
        void toggleBookmark();
        void downloadCurrent();
        void shareCurrent();
        void newTab();
        void openBookmarks();
        void openDownloads();
        void openHistory();
        void openFindInPage();
        void toggleDesktopSite();
        void openSettings();
    }

    interface ClearCallback {
        void onClear(boolean clearHistory, boolean clearCache, boolean clearCookies);
    }

    interface ShortcutCallback {
        void onAdd(String label, String url);
    }

    interface FindDelegate {
        void onFind(String query, int flags, Consumer<int[]> result);
        void onClear();
    }

    static final class FindBarController {
        final LinearLayout view;
        private final EditText input;
        private final TextView counter;
        private FindDelegate delegate;

        FindBarController(Context c) {
            int padH = BrowserOverlays.dp(c, 10);
            int padV = BrowserOverlays.dp(c, 6);
            view = new LinearLayout(c);
            view.setOrientation(LinearLayout.HORIZONTAL);
            view.setGravity(Gravity.CENTER_VERTICAL);
            view.setBackgroundColor(0xff1d2b32);
            view.setPadding(padH, padV, padH, padV);
            view.setVisibility(View.GONE);

            input = new EditText(c);
            input.setSingleLine(true);
            input.setHint("Find in page");
            input.setHintTextColor(BrowserOverlays.SUBTLE);
            input.setTextColor(BrowserOverlays.INK);
            input.setTextSize(13);
            input.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            input.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
            input.setPadding(BrowserOverlays.dp(c, 10), 0, BrowserOverlays.dp(c, 10), 0);
            input.setBackground(BrowserOverlays.roundRect(c, BrowserOverlays.BG, 8, BrowserOverlays.BORDER, 1));
            input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
            input.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                    runFind(PublicBrowser.FIND_FORWARD);
                }
                @Override public void afterTextChanged(Editable s) {}
            });
            input.setOnEditorActionListener((v, actionId, event) -> {
                runFind(PublicBrowser.FIND_FORWARD);
                return true;
            });
            input.setOnKeyListener((v, keyCode, event) -> {
                if ((keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)
                        && event.getAction() == KeyEvent.ACTION_UP) {
                    runFind(PublicBrowser.FIND_FORWARD);
                    return true;
                }
                return false;
            });
            view.addView(input, new LinearLayout.LayoutParams(0, BrowserOverlays.dp(c, 36), 1));

            counter = new TextView(c);
            counter.setText("0/0");
            counter.setTextColor(BrowserOverlays.MUTED);
            counter.setTextSize(12);
            counter.setPadding(BrowserOverlays.dp(c, 10), 0, BrowserOverlays.dp(c, 6), 0);
            view.addView(counter);

            view.addView(findBtn(c, "↑", "Previous match", () -> runFind(PublicBrowser.FIND_BACKWARDS)),
                    new LinearLayout.LayoutParams(BrowserOverlays.dp(c, 34), BrowserOverlays.dp(c, 36)));
            view.addView(findBtn(c, "↓", "Next match", () -> runFind(PublicBrowser.FIND_FORWARD)),
                    new LinearLayout.LayoutParams(BrowserOverlays.dp(c, 34), BrowserOverlays.dp(c, 36)));
            view.addView(findBtn(c, "×", "Close find bar", this::hide),
                    new LinearLayout.LayoutParams(BrowserOverlays.dp(c, 34), BrowserOverlays.dp(c, 36)));
        }

        void show(FindDelegate delegate) {
            this.delegate = delegate;
            view.setVisibility(View.VISIBLE);
            input.requestFocus();
            InputMethodManager imm = view.getContext().getSystemService(InputMethodManager.class);
            if (imm != null) imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
            if (input.getText().length() > 0) runFind(PublicBrowser.FIND_FORWARD);
            else counter.setText("0/0");
        }

        void hide() {
            boolean wasVisible = view.getVisibility() == View.VISIBLE;
            view.setVisibility(View.GONE);
            input.clearFocus();
            counter.setText("0/0");
            InputMethodManager imm = view.getContext().getSystemService(InputMethodManager.class);
            if (imm != null) imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
            if (wasVisible && delegate != null) delegate.onClear();
        }

        boolean isVisible() {
            return view.getVisibility() == View.VISIBLE;
        }

        private void runFind(int flags) {
            if (delegate == null) return;
            String q = input.getText().toString();
            if (q.isEmpty()) {
                counter.setText("0/0");
                delegate.onClear();
                return;
            }
            delegate.onFind(q, flags, counts -> {
                if (view.getVisibility() == View.VISIBLE && q.equals(input.getText().toString())) {
                    int cur = counts != null && counts.length > 0 ? counts[0] : 0;
                    int tot = counts != null && counts.length > 1 ? counts[1] : 0;
                    counter.setText(cur + "/" + tot);
                }
            });
        }

        private static Button findBtn(Context c, String label, String desc, Runnable action) {
            Button b = new Button(c);
            b.setText(label);
            b.setTextColor(BrowserOverlays.INK);
            b.setTextSize(15);
            b.setContentDescription(desc);
            b.setMinWidth(0);
            b.setMinimumWidth(0);
            b.setPadding(0, 0, 0, 0);
            b.setBackgroundColor(Color.TRANSPARENT);
            b.setOnClickListener(v -> action.run());
            return b;
        }
    }

    private BrowserDialogs() {}

    static PopupWindow showOverflowMenu(
            Context c,
            View anchor,
            boolean canBack,
            boolean canForward,
            boolean hasPage,
            boolean bookmarked,
            boolean desktopSite,
            MenuHost host
    ) {
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(BrowserOverlays.roundRect(c, 0xff1e2d34, 16, 0xff304752, 1));
        card.setPadding(0, BrowserOverlays.dp(c, 6), 0, BrowserOverlays.dp(c, 6));
        card.setElevation(BrowserOverlays.dp(c, 12));

        PopupWindow popup = new PopupWindow(
                card,
                BrowserOverlays.dp(c, 238),
                LinearLayout.LayoutParams.WRAP_CONTENT,
                true);
        popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        popup.setOutsideTouchable(true);

        // Quick action icon strip
        LinearLayout strip = new LinearLayout(c);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        strip.setPadding(BrowserOverlays.dp(c, 8), BrowserOverlays.dp(c, 4),
                BrowserOverlays.dp(c, 8), BrowserOverlays.dp(c, 6));
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(0, BrowserOverlays.dp(c, 38), 1);
        strip.addView(stripIcon(c, "←", "Back", canBack, () -> { popup.dismiss(); host.goBack(); }),
                new LinearLayout.LayoutParams(iconLp));
        strip.addView(stripIcon(c, "→", "Forward", canForward, () -> { popup.dismiss(); host.goForward(); }),
                new LinearLayout.LayoutParams(iconLp));
        strip.addView(stripIcon(c, bookmarked ? "★" : "☆", "Bookmark", hasPage,
                () -> { popup.dismiss(); host.toggleBookmark(); }), new LinearLayout.LayoutParams(iconLp));
        strip.addView(stripIcon(c, "↓", "Download page", hasPage,
                () -> { popup.dismiss(); host.downloadCurrent(); }), new LinearLayout.LayoutParams(iconLp));
        strip.addView(stripIcon(c, "↗", "Share", hasPage, () -> { popup.dismiss(); host.shareCurrent(); }),
                new LinearLayout.LayoutParams(iconLp));
        card.addView(strip);

        View topDiv = new View(c);
        topDiv.setBackgroundColor(0xff2a3f49);
        card.addView(topDiv, new LinearLayout.LayoutParams(-1, 1));

        card.addView(menuRow(c, "＋", "New tab", true, null, () -> { popup.dismiss(); host.newTab(); }));
        card.addView(menuRow(c, "★", "Bookmarks", true, null, () -> { popup.dismiss(); host.openBookmarks(); }));
        card.addView(menuRow(c, "↓", "Downloads", true, null, () -> { popup.dismiss(); host.openDownloads(); }));
        card.addView(menuRow(c, "⏱", "History", true, null, () -> { popup.dismiss(); host.openHistory(); }));
        card.addView(menuRow(c, "🔍", "Find in page", hasPage, null,
                () -> { popup.dismiss(); host.openFindInPage(); }));
        card.addView(menuRow(c, "🖥", "Desktop site", hasPage, desktopSite ? "✓" : "",
                () -> { popup.dismiss(); host.toggleDesktopSite(); }));

        View bottomDiv = new View(c);
        bottomDiv.setBackgroundColor(0xff2a3f49);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(-1, 1);
        divLp.topMargin = BrowserOverlays.dp(c, 4);
        divLp.bottomMargin = BrowserOverlays.dp(c, 4);
        card.addView(bottomDiv, divLp);

        card.addView(menuRow(c, "⚙", "Settings & Site rules", true, null,
                () -> { popup.dismiss(); host.openSettings(); }));

        popup.showAsDropDown(anchor, 0, BrowserOverlays.dp(c, 4), Gravity.END);
        return popup;
    }

    static void showClearBrowsingDataDialog(Context c, ClearCallback callback) {
        LinearLayout panel = new LinearLayout(c);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(BrowserOverlays.dp(c, 20), BrowserOverlays.dp(c, 12),
                BrowserOverlays.dp(c, 20), BrowserOverlays.dp(c, 4));

        CheckBox historyCheck = new CheckBox(c);
        historyCheck.setText("Browsing history");
        historyCheck.setChecked(true);
        panel.addView(historyCheck);

        CheckBox cacheCheck = new CheckBox(c);
        cacheCheck.setText("Cached images & files");
        cacheCheck.setChecked(true);
        panel.addView(cacheCheck);

        CheckBox cookiesCheck = new CheckBox(c);
        cookiesCheck.setText("Cookies & site logins");
        cookiesCheck.setChecked(false);
        panel.addView(cookiesCheck);

        TextView note = new TextView(c);
        note.setText("Leave cookies unchecked to stay signed in to your accounts.");
        note.setTextSize(12);
        note.setTextColor(0xff6b7280);
        note.setPadding(BrowserOverlays.dp(c, 8), BrowserOverlays.dp(c, 6), 0, 0);
        panel.addView(note);

        new AlertDialog.Builder(c)
                .setTitle("Clear browsing data")
                .setView(panel)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Clear selected", (d, w) -> callback.onClear(
                        historyCheck.isChecked(),
                        cacheCheck.isChecked(),
                        cookiesCheck.isChecked()))
                .show();
    }

    static void showAddShortcutDialog(Context c, ShortcutCallback callback) {
        LinearLayout panel = new LinearLayout(c);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(BrowserOverlays.dp(c, 20), BrowserOverlays.dp(c, 12),
                BrowserOverlays.dp(c, 20), BrowserOverlays.dp(c, 4));

        EditText nameInput = new EditText(c);
        nameInput.setSingleLine(true);
        nameInput.setHint("Shortcut name (e.g. Docs)");
        nameInput.setFilters(new InputFilter[]{new InputFilter.LengthFilter(24)});
        panel.addView(nameInput);

        EditText urlInput = new EditText(c);
        urlInput.setSingleLine(true);
        urlInput.setHint("https://example.org");
        urlInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        panel.addView(urlInput);

        new AlertDialog.Builder(c)
                .setTitle("Add shortcut")
                .setView(panel)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Add", (d, w) -> {
                    String rawUrl = urlInput.getText().toString().trim();
                    String resolved = Navigation.addressOrSearch(rawUrl);
                    if (resolved == null || !PublicBrowser.allows(resolved) || Navigation.isSearchQuery(rawUrl)) {
                        Toast.makeText(c, "Enter a valid, allowed website URL.", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    String label = nameInput.getText().toString().trim();
                    if (label.isEmpty()) label = Navigation.hostOf(resolved);
                    callback.onAdd(label, resolved);
                })
                .show();
    }

    private static Button stripIcon(Context c, String glyph, String desc, boolean enabled, Runnable action) {
        Button b = new Button(c);
        b.setText(glyph);
        b.setContentDescription(desc);
        b.setTextColor(BrowserOverlays.INK);
        b.setTextSize(16);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(0, 0, 0, 0);
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setEnabled(enabled);
        b.setAlpha(enabled ? 1f : 0.32f);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    private static LinearLayout menuRow(
            Context c,
            String icon,
            String label,
            boolean enabled,
            String badge,
            Runnable action
    ) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(BrowserOverlays.dp(c, 16), BrowserOverlays.dp(c, 11),
                BrowserOverlays.dp(c, 16), BrowserOverlays.dp(c, 11));
        row.setEnabled(enabled);
        row.setAlpha(enabled ? 1f : 0.4f);
        if (enabled) row.setOnClickListener(v -> action.run());

        TextView iconView = new TextView(c);
        iconView.setText(icon);
        iconView.setTextColor(BrowserOverlays.MINT);
        iconView.setTextSize(14);
        iconView.setGravity(Gravity.CENTER);
        row.addView(iconView, new LinearLayout.LayoutParams(BrowserOverlays.dp(c, 22), -2));

        TextView labelView = new TextView(c);
        labelView.setText(label);
        labelView.setTextColor(BrowserOverlays.INK);
        labelView.setTextSize(13);
        labelView.setPadding(BrowserOverlays.dp(c, 12), 0, 0, 0);
        row.addView(labelView, new LinearLayout.LayoutParams(0, -2, 1));

        if (badge != null && !badge.isEmpty()) {
            TextView badgeView = new TextView(c);
            badgeView.setText(badge);
            badgeView.setTextColor(BrowserOverlays.MINT);
            badgeView.setTextSize(13);
            badgeView.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            row.addView(badgeView);
        }
        return row;
    }
}
