package dev.jarvis.browser;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.text.DateFormat;
import java.util.Date;
import java.util.List;

final class BrowserOverlays {
    static final int BG = 0xff131b20;
    static final int TOOLBAR_BG = 0xff172127;
    static final int CARD = 0xff19252b;
    static final int CARD_ACTIVE = 0xff1e2d34;
    static final int FIELD_BG = 0xff22323a;
    static final int BTN_SURFACE = 0xff263940;
    static final int BORDER = 0xff2f4650;
    static final int DIVIDER = 0xff22333b;
    static final int MINT = 0xff9bd9e5;
    static final int INK = 0xffecf1f5;
    static final int MUTED = 0xff9cb0bc;
    static final int SUBTLE = 0xff8ea2ae;
    static final int DANGER_BG = 0xff3b1d24;
    static final int DANGER_BORDER = 0xff7f3946;
    static final int DANGER_INK = 0xfffecaca;
    static final int OK_BG = 0xff133329;
    static final int OK_INK = 0xff6ee7b7;

    interface Host {
        EditText buildHomeSearchField(LinearLayout pill, Button clearBtn);
        void attachHomeSuggestions(LinearLayout box);
        void submitHomeQuery();
        void openUrl(String url);
        void openSettings();
        void openBookmarks();
        void showAddShortcut();
        void removeShortcut(BrowserStore.ShortcutEntry shortcut);
        void deleteHistoryEntry(String id, String activeFilter);
        void openClearData();
        void openOrInstallDownload(BrowserStore.DownloadEntry entry);
        void deleteDownload(BrowserStore.DownloadEntry entry);
        void newTab();
        void closeAllTabs();
        void selectTab(int index);
        void closeTabAt(int index);
        void finishBookmarksToHome();
        void addCurrentBookmark();
        void removeBookmark(String idOrUrl);
        void requestDefaultBrowser();
        void reloadAfterError();
        void navigateBack();
    }

    static final class TabSummary {
        final String title;
        final String url;
        final boolean active;
        final boolean desktop;

        TabSummary(String title, String url, boolean active, boolean desktop) {
            this.title = title;
            this.url = url;
            this.active = active;
            this.desktop = desktop;
        }
    }

    private BrowserOverlays() {}

    static GradientDrawable roundRect(Context c, int fill, int radiusDp, int strokeColor, int strokeDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(c, radiusDp));
        if (strokeDp > 0) d.setStroke(dp(c, strokeDp), strokeColor);
        return d;
    }

    static int dp(Context c, int value) {
        return Math.round(value * c.getResources().getDisplayMetrics().density);
    }

    static void renderHome(
            Context c,
            LinearLayout body,
            List<BrowserStore.ShortcutEntry> shortcuts,
            Host host
    ) {
        TextView brand = new TextView(c);
        brand.setText("Jarvis");
        brand.setTextSize(42);
        brand.setTextColor(MINT);
        brand.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        brand.setGravity(Gravity.CENTER);
        brand.setPadding(0, dp(c, 28), 0, dp(c, 2));
        body.addView(brand);

        TextView subtitle = new TextView(c);
        subtitle.setText("SafeSearch · Logged-in sessions persisted");
        subtitle.setTextSize(12);
        subtitle.setTextColor(SUBTLE);
        subtitle.setGravity(Gravity.CENTER);
        subtitle.setPadding(0, 0, 0, dp(c, 20));
        body.addView(subtitle);

        if (PublicBrowser.supportsBrowsing()) {
            LinearLayout pill = new LinearLayout(c);
            pill.setOrientation(LinearLayout.HORIZONTAL);
            pill.setGravity(Gravity.CENTER_VERTICAL);
            pill.setBackground(roundRect(c, FIELD_BG, 16, BORDER, 1));
            pill.setPadding(dp(c, 14), 0, dp(c, 8), 0);

            TextView icon = new TextView(c);
            icon.setText("🔍");
            icon.setTextSize(15);
            icon.setTextColor(MINT);
            icon.setPadding(0, 0, dp(c, 10), 0);
            pill.addView(icon);

            Button clearBtn = iconButton(c, "×", "Clear search", MUTED, 14, null);
            clearBtn.setVisibility(View.GONE);
            clearBtn.setBackground(roundRect(c, 0xff334b55, 11, 0, 0));

            EditText field = host.buildHomeSearchField(pill, clearBtn);
            pill.addView(field, new LinearLayout.LayoutParams(0, dp(c, 50), 1));

            clearBtn.setOnClickListener(v -> {
                field.setText("");
                field.requestFocus();
            });
            LinearLayout.LayoutParams clearLp = new LinearLayout.LayoutParams(dp(c, 22), dp(c, 22));
            clearLp.rightMargin = dp(c, 4);
            pill.addView(clearBtn, clearLp);

            Button goBtn = iconButton(c, "→", "Search Google", MINT, 18, host::submitHomeQuery);
            pill.addView(goBtn, new LinearLayout.LayoutParams(dp(c, 38), dp(c, 44)));

            body.addView(pill, new LinearLayout.LayoutParams(-1, dp(c, 52)));

            LinearLayout homeSug = new LinearLayout(c);
            homeSug.setOrientation(LinearLayout.VERTICAL);
            homeSug.setBackground(roundRect(c, 0xff1b2830, 14, 0xff2a3f4a, 1));
            homeSug.setVisibility(View.GONE);
            LinearLayout.LayoutParams sugLp = new LinearLayout.LayoutParams(-1, -2);
            sugLp.topMargin = dp(c, 6);
            body.addView(homeSug, sugLp);
            host.attachHomeSuggestions(homeSug);

            // Quick Shortcuts header
            LinearLayout scHead = new LinearLayout(c);
            scHead.setGravity(Gravity.CENTER_VERTICAL);
            scHead.setPadding(dp(c, 2), dp(c, 22), dp(c, 2), dp(c, 10));
            TextView scLabel = new TextView(c);
            scLabel.setText("Quick shortcuts");
            scLabel.setTextSize(12);
            scLabel.setTextColor(MUTED);
            scHead.addView(scLabel, new LinearLayout.LayoutParams(0, -2, 1));
            TextView manageLink = new TextView(c);
            manageLink.setText("Manage");
            manageLink.setTextSize(12);
            manageLink.setTextColor(MINT);
            manageLink.setPadding(dp(c, 8), dp(c, 4), dp(c, 2), dp(c, 4));
            manageLink.setOnClickListener(v -> host.openBookmarks());
            scHead.addView(manageLink);
            body.addView(scHead);

            renderShortcutGrid(c, body, shortcuts, host);
        }

        // Compact shield pill
        LinearLayout shield = new LinearLayout(c);
        shield.setOrientation(LinearLayout.HORIZONTAL);
        shield.setGravity(Gravity.CENTER_VERTICAL);
        shield.setBackground(roundRect(c, CARD, 14, BTN_SURFACE, 1));
        shield.setPadding(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12));
        shield.setOnClickListener(v -> host.openSettings());

        TextView shieldLeft = new TextView(c);
        shieldLeft.setText("🛡  Adult sites, YouTube, FB, IG, Reddit blocked");
        shieldLeft.setTextSize(12);
        shieldLeft.setTextColor(0xffcfe0e8);
        shield.addView(shieldLeft, new LinearLayout.LayoutParams(0, -2, 1));

        TextView rulesRight = new TextView(c);
        rulesRight.setText("Rules ›");
        rulesRight.setTextSize(12);
        rulesRight.setTextColor(MINT);
        shield.addView(rulesRight);

        LinearLayout.LayoutParams shieldLp = new LinearLayout.LayoutParams(-1, -2);
        shieldLp.topMargin = dp(c, 18);
        body.addView(shield, shieldLp);
    }

    private static void renderShortcutGrid(
            Context c,
            LinearLayout parent,
            List<BrowserStore.ShortcutEntry> shortcuts,
            Host host
    ) {
        int totalTiles = shortcuts.size() + 1;
        LinearLayout row = null;
        for (int i = 0; i < totalTiles; i++) {
            if (i % 4 == 0) {
                row = new LinearLayout(c);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, -2);
                rowLp.bottomMargin = dp(c, 6);
                parent.addView(row, rowLp);
            }
            if (i < shortcuts.size()) {
                BrowserStore.ShortcutEntry item = shortcuts.get(i);
                LinearLayout tile = shortcutTile(c, item.badge, item.label, false);
                tile.setOnClickListener(v -> host.openUrl(item.url));
                tile.setOnLongClickListener(v -> {
                    new AlertDialog.Builder(c)
                            .setTitle(item.label)
                            .setMessage("Remove shortcut for " + item.url + "?")
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Remove", (d, w) -> host.removeShortcut(item))
                            .show();
                    return true;
                });
                row.addView(tile, new LinearLayout.LayoutParams(0, -2, 1));
            } else {
                LinearLayout addTile = shortcutTile(c, "+", "Add", true);
                addTile.setOnClickListener(v -> host.showAddShortcut());
                row.addView(addTile, new LinearLayout.LayoutParams(0, -2, 1));
            }
        }
        int remainder = totalTiles % 4;
        if (remainder != 0 && row != null) {
            for (int pad = remainder; pad < 4; pad++) {
                row.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1));
            }
        }
    }

    private static LinearLayout shortcutTile(Context c, String badge, String label, boolean dashedLook) {
        LinearLayout tile = new LinearLayout(c);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER_HORIZONTAL);
        tile.setPadding(dp(c, 4), dp(c, 8), dp(c, 4), dp(c, 8));

        TextView circle = new TextView(c);
        circle.setText(badge);
        circle.setTextColor(MINT);
        circle.setTextSize(dashedLook ? 18 : 13);
        circle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        circle.setGravity(Gravity.CENTER);
        circle.setBackground(roundRect(c, dashedLook ? 0xff1a272d : BTN_SURFACE, 21,
                dashedLook ? 0xff3b5661 : 0xff344e58, 1));
        tile.addView(circle, new LinearLayout.LayoutParams(dp(c, 42), dp(c, 42)));

        TextView text = new TextView(c);
        text.setText(label);
        text.setTextSize(11);
        text.setTextColor(dashedLook ? MUTED : 0xffdce6ec);
        text.setSingleLine(true);
        text.setEllipsize(TextUtils.TruncateAt.END);
        text.setGravity(Gravity.CENTER);
        text.setPadding(0, dp(c, 6), 0, 0);
        tile.addView(text);
        return tile;
    }

    static void renderHistory(
            Context c,
            LinearLayout body,
            List<BrowserStore.HistoryEntry> entries,
            String initialFilter,
            Host host
    ) {
        LinearLayout header = new LinearLayout(c);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = headingView(c, "History");
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));

        Button clearBtn = pillButton(c, "Clear history…", DANGER_BG, DANGER_BORDER, DANGER_INK, host::openClearData);
        header.addView(clearBtn);
        body.addView(header);

        EditText filter = new EditText(c);
        filter.setSingleLine(true);
        filter.setHint("Search history");
        filter.setHintTextColor(SUBTLE);
        filter.setTextColor(INK);
        filter.setTextSize(13);
        filter.setPadding(dp(c, 14), 0, dp(c, 14), 0);
        filter.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        filter.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        filter.setBackground(roundRect(c, FIELD_BG, 12, BORDER, 1));
        if (initialFilter != null && !initialFilter.isEmpty()) {
            filter.setText(initialFilter);
            filter.setSelection(initialFilter.length());
        }
        LinearLayout.LayoutParams filterLp = new LinearLayout.LayoutParams(-1, dp(c, 42));
        filterLp.topMargin = dp(c, 12);
        filterLp.bottomMargin = dp(c, 12);
        body.addView(filter, filterLp);

        LinearLayout listBox = new LinearLayout(c);
        listBox.setOrientation(LinearLayout.VERTICAL);
        body.addView(listBox);

        Runnable populate = () -> {
            listBox.removeAllViews();
            String q = filter.getText().toString().trim().toLowerCase();
            int shown = 0;
            for (BrowserStore.HistoryEntry entry : entries) {
                if (!q.isEmpty()) {
                    boolean matchUrl = entry.url != null && entry.url.toLowerCase().contains(q);
                    boolean matchTitle = entry.title != null && entry.title.toLowerCase().contains(q);
                    if (!matchUrl && !matchTitle) continue;
                }
                shown++;
                LinearLayout card = new LinearLayout(c);
                card.setGravity(Gravity.CENTER_VERTICAL);
                card.setBackground(roundRect(c, CARD, 12, 0xff253841, 1));
                card.setPadding(dp(c, 12), dp(c, 10), dp(c, 8), dp(c, 10));

                LinearLayout textCol = new LinearLayout(c);
                textCol.setOrientation(LinearLayout.VERTICAL);
                textCol.setOnClickListener(v -> host.openUrl(entry.url));

                String displayTitle = (entry.title != null && !entry.title.trim().isEmpty())
                        ? entry.title.trim() : safeHostOrUrl(entry.url);
                TextView tView = new TextView(c);
                tView.setText(displayTitle);
                tView.setTextColor(INK);
                tView.setTextSize(13);
                tView.setSingleLine(true);
                tView.setEllipsize(TextUtils.TruncateAt.END);
                textCol.addView(tView);

                String meta = entry.url + (entry.visitedAt > 0 ? " · " + formatTime(entry.visitedAt) : "");
                TextView uView = new TextView(c);
                uView.setText(meta);
                uView.setTextColor(SUBTLE);
                uView.setTextSize(11);
                uView.setSingleLine(true);
                uView.setEllipsize(TextUtils.TruncateAt.END);
                uView.setPadding(0, dp(c, 2), 0, 0);
                textCol.addView(uView);
                card.addView(textCol, new LinearLayout.LayoutParams(0, -2, 1));

                Button del = iconButton(c, "×", "Remove " + displayTitle, MUTED, 16,
                        () -> host.deleteHistoryEntry(entry.id, filter.getText().toString()));
                card.addView(del, new LinearLayout.LayoutParams(dp(c, 36), dp(c, 36)));

                LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(-1, -2);
                cardLp.bottomMargin = dp(c, 8);
                listBox.addView(card, cardLp);
            }
            if (shown == 0) {
                listBox.addView(emptyState(c, "No browsing history."));
            }
        };

        filter.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { populate.run(); }
            @Override public void afterTextChanged(Editable s) {}
        });
        populate.run();
    }

    static void renderDownloads(
            Context c,
            LinearLayout body,
            List<BrowserStore.DownloadEntry> entries,
            Host host
    ) {
        LinearLayout header = new LinearLayout(c);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, 0, 0, dp(c, 14));
        header.addView(headingView(c, "Downloads"), new LinearLayout.LayoutParams(0, -2, 1));
        TextView sub = new TextView(c);
        sub.setText("Saved to /Downloads");
        sub.setTextSize(12);
        sub.setTextColor(SUBTLE);
        header.addView(sub);
        body.addView(header);

        if (entries.isEmpty()) {
            body.addView(emptyState(c, "No downloads yet."));
            return;
        }
        for (BrowserStore.DownloadEntry entry : entries) {
            LinearLayout card = new LinearLayout(c);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setBackground(roundRect(c, CARD, 12, 0xff253841, 1));
            card.setPadding(dp(c, 12), dp(c, 11), dp(c, 8), dp(c, 11));

            LinearLayout info = new LinearLayout(c);
            info.setOrientation(LinearLayout.VERTICAL);

            TextView name = new TextView(c);
            name.setText(entry.filename);
            name.setTextColor(INK);
            name.setTextSize(13);
            name.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            info.addView(name);

            TextView detail = new TextView(c);
            detail.setText(formatDownloadStatus(entry));
            detail.setTextColor(BrowserStore.DownloadEntry.STATUS_FAILED.equals(entry.status) ? DANGER_INK : MINT);
            detail.setTextSize(11);
            detail.setPadding(0, dp(c, 2), 0, 0);
            info.addView(detail);
            card.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

            if (BrowserStore.DownloadEntry.STATUS_COMPLETED.equals(entry.status)) {
                String actionText = Downloads.isApk(entry) ? "Install" : "Open";
                Button action = pillButton(c, actionText, MINT, 0, BG, () -> host.openOrInstallDownload(entry));
                action.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
                LinearLayout.LayoutParams actLp = new LinearLayout.LayoutParams(-2, dp(c, 34));
                actLp.leftMargin = dp(c, 8);
                card.addView(action, actLp);
            }

            Button remove = iconButton(c, "×", "Delete download record", MUTED, 16, () -> host.deleteDownload(entry));
            card.addView(remove, new LinearLayout.LayoutParams(dp(c, 34), dp(c, 36)));

            LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(-1, -2);
            cardLp.bottomMargin = dp(c, 8);
            body.addView(card, cardLp);
        }
    }

    static void renderTabs(Context c, LinearLayout body, List<TabSummary> summaries, Host host) {
        LinearLayout actions = new LinearLayout(c);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        actions.setPadding(0, 0, 0, dp(c, 14));

        Button newBtn = pillButton(c, "+ New tab", MINT, 0, BG, host::newTab);
        newBtn.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        actions.addView(newBtn);

        actions.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1));
        actions.addView(pillButton(c, "Close all", BTN_SURFACE, BORDER, INK, host::closeAllTabs));
        body.addView(actions);

        LinearLayout row = null;
        for (int i = 0; i < summaries.size(); i++) {
            final int index = i;
            TabSummary tab = summaries.get(i);
            if (i % 2 == 0) {
                row = new LinearLayout(c);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, -2);
                rowLp.bottomMargin = dp(c, 10);
                body.addView(row, rowLp);
            }

            LinearLayout card = new LinearLayout(c);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(roundRect(c, tab.active ? CARD_ACTIVE : CARD, 14,
                    tab.active ? MINT : BORDER, tab.active ? 2 : 1));
            card.setPadding(dp(c, 12), dp(c, 10), dp(c, 8), dp(c, 12));
            card.setOnClickListener(v -> host.selectTab(index));

            LinearLayout top = new LinearLayout(c);
            top.setGravity(Gravity.CENTER_VERTICAL);

            TextView title = new TextView(c);
            String titlePrefix = tab.desktop ? "🖥 " : "";
            title.setText(titlePrefix + tab.title);
            title.setTextColor(INK);
            title.setTextSize(13);
            title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            top.addView(title, new LinearLayout.LayoutParams(0, -2, 1));

            Button close = iconButton(c, "×", "Close tab " + (index + 1), MUTED, 16,
                    () -> host.closeTabAt(index));
            top.addView(close, new LinearLayout.LayoutParams(dp(c, 32), dp(c, 32)));
            card.addView(top);

            TextView hostLabel = new TextView(c);
            hostLabel.setText(tab.url != null ? tab.url : "Start page");
            hostLabel.setTextColor(SUBTLE);
            hostLabel.setTextSize(11);
            hostLabel.setMaxLines(2);
            hostLabel.setEllipsize(TextUtils.TruncateAt.END);
            hostLabel.setPadding(0, dp(c, 6), 0, 0);
            card.addView(hostLabel);

            LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(0, dp(c, 92), 1);
            if (i % 2 == 0) cardLp.rightMargin = dp(c, 5);
            else cardLp.leftMargin = dp(c, 5);
            row.addView(card, cardLp);
        }
        if (summaries.size() % 2 == 1 && row != null) {
            LinearLayout.LayoutParams spacerLp = new LinearLayout.LayoutParams(0, 1, 1);
            spacerLp.leftMargin = dp(c, 5);
            row.addView(new View(c), spacerLp);
        }
    }

    static void renderBookmarks(
            Context c,
            LinearLayout body,
            List<BrowserStore.BookmarkEntry> bookmarks,
            List<BrowserStore.ShortcutEntry> shortcuts,
            String currentUrl,
            boolean currentBookmarked,
            Host host
    ) {
        LinearLayout header = new LinearLayout(c);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, 0, 0, dp(c, 14));
        header.addView(headingView(c, "Bookmarks"), new LinearLayout.LayoutParams(0, -2, 1));
        if (currentUrl != null && PublicBrowser.allows(currentUrl) && !currentBookmarked) {
            Button addCurr = pillButton(c, "+ Add page", MINT, 0, BG, host::addCurrentBookmark);
            addCurr.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(-2, dp(c, 36));
            addLp.rightMargin = dp(c, 8);
            header.addView(addCurr, addLp);
        }
        header.addView(pillButton(c, "Done", BTN_SURFACE, BORDER, INK, host::finishBookmarksToHome));
        body.addView(header);

        if (bookmarks.isEmpty()) {
            body.addView(emptyState(c, "No bookmarks saved yet."));
        } else {
            for (BrowserStore.BookmarkEntry bm : bookmarks) {
                LinearLayout card = new LinearLayout(c);
                card.setGravity(Gravity.CENTER_VERTICAL);
                card.setBackground(roundRect(c, CARD, 12, 0xff253841, 1));
                card.setPadding(dp(c, 12), dp(c, 10), dp(c, 8), dp(c, 10));

                LinearLayout col = new LinearLayout(c);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setOnClickListener(v -> host.openUrl(bm.url));

                TextView t = new TextView(c);
                t.setText(bm.title);
                t.setTextColor(INK);
                t.setTextSize(13);
                t.setSingleLine(true);
                t.setEllipsize(TextUtils.TruncateAt.END);
                col.addView(t);

                TextView u = new TextView(c);
                u.setText(bm.url);
                u.setTextColor(SUBTLE);
                u.setTextSize(11);
                u.setSingleLine(true);
                u.setEllipsize(TextUtils.TruncateAt.END);
                col.addView(u);
                card.addView(col, new LinearLayout.LayoutParams(0, -2, 1));

                card.addView(iconButton(c, "×", "Remove bookmark", MUTED, 16,
                        () -> host.removeBookmark(bm.id)),
                        new LinearLayout.LayoutParams(dp(c, 36), dp(c, 36)));

                LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(-1, -2);
                cardLp.bottomMargin = dp(c, 8);
                body.addView(card, cardLp);
            }
        }

        // Home Quick Shortcuts management section
        LinearLayout scHeader = new LinearLayout(c);
        scHeader.setGravity(Gravity.CENTER_VERTICAL);
        scHeader.setPadding(0, dp(c, 18), 0, dp(c, 10));
        TextView scTitle = new TextView(c);
        scTitle.setText("Home shortcuts");
        scTitle.setTextColor(MINT);
        scTitle.setTextSize(15);
        scTitle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        scHeader.addView(scTitle, new LinearLayout.LayoutParams(0, -2, 1));
        scHeader.addView(pillButton(c, "+ Add shortcut", BTN_SURFACE, BORDER, INK, host::showAddShortcut));
        body.addView(scHeader);

        for (BrowserStore.ShortcutEntry sc : shortcuts) {
            LinearLayout card = new LinearLayout(c);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setBackground(roundRect(c, CARD, 12, 0xff253841, 1));
            card.setPadding(dp(c, 12), dp(c, 9), dp(c, 8), dp(c, 9));

            LinearLayout col = new LinearLayout(c);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setOnClickListener(v -> host.openUrl(sc.url));

            TextView t = new TextView(c);
            t.setText(sc.label);
            t.setTextColor(INK);
            t.setTextSize(13);
            col.addView(t);

            TextView u = new TextView(c);
            u.setText(sc.url);
            u.setTextColor(SUBTLE);
            u.setTextSize(11);
            u.setSingleLine(true);
            u.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(u);
            card.addView(col, new LinearLayout.LayoutParams(0, -2, 1));

            card.addView(iconButton(c, "×", "Remove shortcut", MUTED, 16, () -> host.removeShortcut(sc)),
                    new LinearLayout.LayoutParams(dp(c, 36), dp(c, 36)));

            LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(-1, -2);
            cardLp.bottomMargin = dp(c, 8);
            body.addView(card, cardLp);
        }
    }

    static void renderSettings(Context c, LinearLayout body, String version, String packageName, Host host) {
        TextView title = headingView(c, "Settings");
        title.setPadding(0, 0, 0, dp(c, 14));
        body.addView(title);

        LinearLayout panel = new LinearLayout(c);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(roundRect(c, CARD, 16, BTN_SURFACE, 1));
        body.addView(panel);

        addSettingActionRow(c, panel, "Default browser app", "Open external links in Jarvis",
                "Check", host::requestDefaultBrowser);
        addDivider(c, panel);
        addSettingActionRow(c, panel, "Clear browsing data", "Remove history, cache, or cookies",
                "Clear…", host::openClearData);
        addDivider(c, panel);

        LinearLayout cookiesRow = new LinearLayout(c);
        cookiesRow.setGravity(Gravity.CENTER_VERTICAL);
        cookiesRow.setPadding(dp(c, 14), dp(c, 14), dp(c, 14), dp(c, 14));
        LinearLayout cookiesText = twoLineText(c, "Persistent logins & cookies",
                "Keep signed-in accounts across restarts");
        cookiesRow.addView(cookiesText, new LinearLayout.LayoutParams(0, -2, 1));

        TextView alwaysOn = new TextView(c);
        alwaysOn.setText("Always On");
        alwaysOn.setTextColor(OK_INK);
        alwaysOn.setTextSize(11);
        alwaysOn.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        alwaysOn.setBackground(roundRect(c, OK_BG, 8, 0, 0));
        alwaysOn.setPadding(dp(c, 8), dp(c, 4), dp(c, 8), dp(c, 4));
        cookiesRow.addView(alwaysOn);
        panel.addView(cookiesRow);
        addDivider(c, panel);

        LinearLayout rulesRow = new LinearLayout(c);
        rulesRow.setOrientation(LinearLayout.VERTICAL);
        rulesRow.setPadding(dp(c, 14), dp(c, 14), dp(c, 14), dp(c, 14));
        TextView rTitle = new TextView(c);
        rTitle.setText("Content rules (SafeSearch + Blocklist)");
        rTitle.setTextColor(INK);
        rTitle.setTextSize(13);
        rTitle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        rulesRow.addView(rTitle);

        TextView rSub = new TextView(c);
        rSub.setText("Google SafeSearch enabled. Porn/adult sites, YouTube, Facebook, Instagram, and Reddit blocked.");
        rSub.setTextColor(0xffadbdc6);
        rSub.setTextSize(12);
        rSub.setPadding(0, dp(c, 4), 0, 0);
        rulesRow.addView(rSub);
        panel.addView(rulesRow);
        addDivider(c, panel);

        TextView verRow = new TextView(c);
        verRow.setText("Version " + version + " (" + packageName + ")");
        verRow.setTextColor(SUBTLE);
        verRow.setTextSize(12);
        verRow.setPadding(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12));
        panel.addView(verRow);
    }

    static void renderBlocked(Context c, LinearLayout body, String address, String reason, Host host) {
        TextView heading = headingView(c, "Link blocked");
        heading.setPadding(0, dp(c, 8), 0, dp(c, 10));
        body.addView(heading);

        TextView msg = new TextView(c);
        msg.setText(reason != null ? reason : "This site is blocked by Jarvis content rules.");
        msg.setTextColor(INK);
        msg.setTextSize(15);
        msg.setPadding(0, 0, 0, dp(c, 8));
        body.addView(msg);

        String domain = Navigation.hostOf(address);
        if (domain != null) {
            TextView hostText = new TextView(c);
            hostText.setText(domain);
            hostText.setTextColor(SUBTLE);
            hostText.setTextSize(14);
            hostText.setPadding(0, 0, 0, dp(c, 18));
            body.addView(hostText);
        }

        body.addView(pillButton(c, "Back to browsing", BTN_SURFACE, BORDER, INK, host::navigateBack));
    }

    static void renderError(Context c, LinearLayout body, String address, String reason, boolean canBackToPage, Host host) {
        TextView heading = headingView(c, "Page didn't load");
        heading.setPadding(0, dp(c, 8), 0, dp(c, 10));
        body.addView(heading);

        TextView msg = new TextView(c);
        msg.setText(reason != null ? reason : "Could not load this page right now.");
        msg.setTextColor(INK);
        msg.setTextSize(15);
        msg.setPadding(0, 0, 0, dp(c, 8));
        body.addView(msg);

        if (address != null) {
            TextView addr = new TextView(c);
            addr.setText(address);
            addr.setTextColor(SUBTLE);
            addr.setTextSize(13);
            addr.setPadding(0, 0, 0, dp(c, 18));
            body.addView(addr);
        }

        Button retry = pillButton(c, "Try again", MINT, 0, BG, host::reloadAfterError);
        retry.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(-1, dp(c, 46));
        lp1.bottomMargin = dp(c, 10);
        body.addView(retry, lp1);

        Button back = pillButton(c, canBackToPage ? "Back to browsing" : "Home", BTN_SURFACE, BORDER, INK, host::navigateBack);
        body.addView(back, new LinearLayout.LayoutParams(-1, dp(c, 46)));
    }

    private static void addSettingActionRow(
            Context c,
            LinearLayout panel,
            String title,
            String subtitle,
            String cta,
            Runnable action
    ) {
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(c, 14), dp(c, 14), dp(c, 14), dp(c, 14));
        row.addView(twoLineText(c, title, subtitle), new LinearLayout.LayoutParams(0, -2, 1));
        Button btn = pillButton(c, cta, BTN_SURFACE, BORDER, MINT, action);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(c, 34));
        lp.leftMargin = dp(c, 10);
        row.addView(btn, lp);
        panel.addView(row);
    }

    private static LinearLayout twoLineText(Context c, String title, String subtitle) {
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(c);
        t.setText(title);
        t.setTextColor(INK);
        t.setTextSize(13);
        t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        col.addView(t);

        TextView s = new TextView(c);
        s.setText(subtitle);
        s.setTextColor(SUBTLE);
        s.setTextSize(12);
        s.setPadding(0, dp(c, 2), 0, 0);
        col.addView(s);
        return col;
    }

    private static void addDivider(Context c, LinearLayout panel) {
        View v = new View(c);
        v.setBackgroundColor(DIVIDER);
        panel.addView(v, new LinearLayout.LayoutParams(-1, 1));
    }

    private static TextView headingView(Context c, String text) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(26);
        t.setTextColor(MINT);
        t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return t;
    }

    private static TextView emptyState(Context c, String message) {
        TextView t = new TextView(c);
        t.setText(message);
        t.setTextSize(14);
        t.setTextColor(SUBTLE);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(c, 32), 0, dp(c, 32));
        return t;
    }

    private static Button iconButton(Context c, String glyph, String desc, int color, int sizeSp, Runnable action) {
        Button b = new Button(c);
        b.setText(glyph);
        b.setTextColor(color);
        b.setTextSize(sizeSp);
        b.setContentDescription(desc);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(0, 0, 0, 0);
        b.setBackgroundColor(Color.TRANSPARENT);
        if (action != null) b.setOnClickListener(v -> action.run());
        return b;
    }

    private static Button pillButton(Context c, String label, int bg, int border, int ink, Runnable action) {
        Button b = new Button(c);
        b.setAllCaps(false);
        b.setText(label);
        b.setTextColor(ink);
        b.setTextSize(12);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(dp(c, 12), dp(c, 6), dp(c, 12), dp(c, 6));
        b.setBackground(roundRect(c, bg, 10, border, border == 0 ? 0 : 1));
        b.setOnClickListener(v -> action.run());
        return b;
    }

    private static String safeHostOrUrl(String url) {
        String host = Navigation.hostOf(url);
        return host != null ? host : url;
    }

    private static String formatTime(long timestampMs) {
        long diff = Math.max(0L, System.currentTimeMillis() - timestampMs);
        if (diff < 60_000L) return "Just now";
        if (diff < 3_600_000L) return (diff / 60_000L) + "m ago";
        if (diff < 86_400_000L) return (diff / 3_600_000L) + "h ago";
        return DateFormat.getDateInstance(DateFormat.SHORT).format(new Date(timestampMs));
    }

    private static String formatDownloadStatus(BrowserStore.DownloadEntry entry) {
        if (BrowserStore.DownloadEntry.STATUS_IN_PROGRESS.equals(entry.status)) {
            if (entry.totalBytes > 0) {
                long pct = Math.min(100L, Math.max(0L, (entry.downloadedBytes * 100L) / entry.totalBytes));
                return pct + "% · " + Downloads.formatSize(entry.downloadedBytes)
                        + " / " + Downloads.formatSize(entry.totalBytes);
            }
            return "Downloading… " + Downloads.formatSize(entry.downloadedBytes);
        }
        if (BrowserStore.DownloadEntry.STATUS_COMPLETED.equals(entry.status)) {
            long sz = entry.downloadedBytes > 0 ? entry.downloadedBytes : entry.totalBytes;
            return sz > 0 ? "Completed · " + Downloads.formatSize(sz) : "Completed";
        }
        return "Failed";
    }
}
