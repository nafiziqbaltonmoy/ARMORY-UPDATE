package com.armory.downloadmanager;

import android.app.AlertDialog;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.armory.downloadmanager.core.AdBlocker;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

final class SettingsPage extends Page {
    private static final String LIST =
            "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts";
    private static final int[] CONNECTIONS = {4, 8, 16, 32};
    private static final int[] PARALLEL = {1, 2, 3, 5, 8};
    private static final long[] LIMITS = {0, 500_000, 1_000_000, 2_000_000, 5_000_000};

    private final View root;
    private final TextView listSize;
    private Button update;
    private final Button battery;

    SettingsPage(MainActivity activity) {
        super(activity);
        Prefs prefs = app.prefs();
        LinearLayout page = Ui.column(activity);
        Ui.add(page, Ui.text(activity, "Settings", 22, Ui.TEXT, true), 0);

        heading(page, "Accent color");
        accentPicker(page);

        heading(page, "Connections per new download");
        int selected = 2;
        for (int i = 0; i < CONNECTIONS.length; i++) if (CONNECTIONS[i] == prefs.connections()) selected = i;
        Ui.add(page, Ui.chips(activity, new String[] {"4", "8", "16", "32"}, selected,
                i -> prefs.connections(CONNECTIONS[i])), 8);

        heading(page, "Downloads at once");
        selected = 2;
        for (int i = 0; i < PARALLEL.length; i++) if (PARALLEL[i] == prefs.parallel()) selected = i;
        Ui.add(page, Ui.chips(activity, new String[] {"1", "2", "3", "5", "8"}, selected, i -> {
            prefs.parallel(PARALLEL[i]);
            app.engine().settingsChanged();
        }), 8);

        heading(page, "Speed limit (per second)");
        selected = 0;
        for (int i = 0; i < LIMITS.length; i++) if (LIMITS[i] == prefs.speedLimit()) selected = i;
        Ui.add(page, Ui.chips(activity, new String[] {"Off", "500 KB", "1 MB", "2 MB", "5 MB"}, selected, i -> {
            prefs.speedLimit(LIMITS[i]);
            app.engine().settingsChanged();
        }), 8);

        Ui.add(page, Ui.toggle(activity, "Download on Wi-Fi only", prefs.wifiOnly(), on -> {
            prefs.wifiOnly(on);
            app.engine().settingsChanged();
        }), 16);

        heading(page, "Background downloading");
        battery = Ui.add(page, Ui.button(activity, "", false, () -> {
            if (Battery.unrestricted(activity)) {
                Ui.toast(activity, "Armory can already download without battery limits");
            } else {
                Battery.explain(activity);
            }
        }), 8);

        heading(page, "Browser");
        Ui.add(page, Ui.toggle(activity, "Block ads and trackers", prefs.adBlock(), prefs::adBlock), 8);
        listSize = Ui.add(page, Ui.text(activity, "", 13, Ui.MUTED, false), 10);
        update = Ui.add(page, Ui.button(activity, "Update ad block list", false, this::updateList), 8);
        Ui.add(page, Ui.text(activity,
                "Downloads the community hosts list by Steven Black from GitHub.", 12, Ui.MUTED, false), 6);
        Ui.add(page, Ui.button(activity, "Clear browsing data", false, () ->
                new AlertDialog.Builder(activity)
                        .setTitle("Clear cookies, site data and cache?")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Clear", (d, w) -> {
                            CookieManager.getInstance().removeAllCookies(null);
                            WebStorage.getInstance().deleteAllData();
                            WebView temporary = new WebView(activity);
                            temporary.clearCache(true);
                            temporary.destroy();
                            Ui.toast(activity, "Browsing data cleared");
                        })
                        .show()), 14);
        root = Ui.scroll(activity, page);
    }

    private void accentPicker(LinearLayout page) {
        int selected = Accent.selected(app);
        LinearLayout row = null;
        for (int i = 0; i < Accent.COLORS.length; i++) {
            if (i % 4 == 0) row = Ui.add(page, Ui.row(activity), 8);
            int index = i;
            boolean chosen = i == selected;
            Button swatch = Ui.button(activity, (chosen ? "\u2713 " : "") + Accent.NAMES[i], true, () -> {
                if (index == Accent.selected(app)) return;
                app.prefs().accent(index);
                activity.recreate();       // redraw every screen in the new color
            });
            GradientDrawable shape = Ui.round(activity, Accent.COLORS[i], 14);
            if (chosen) shape.setStroke(Ui.dp(activity, 3), Ui.TEXT);
            swatch.setBackground(shape);
            swatch.setTextSize(12);
            swatch.setPadding(0, 0, 0, 0);
            swatch.setMinWidth(0);
            swatch.setMinimumWidth(0);
            swatch.setContentDescription(Accent.NAMES[i] + (chosen ? " accent color, selected" : " accent color"));
            Ui.share(row, swatch);
        }
    }

    private void heading(LinearLayout page, String label) {
        Ui.add(page, Ui.text(activity, label, 15, Ui.TEXT, true), 20);
    }

    private void updateList() {
        update.setEnabled(false);
        update.setText("Downloading list");
        new Thread(() -> {
            String message;
            File temp = new File(app.getFilesDir(), "hosts.tmp");
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(LIST).openConnection();
                c.setConnectTimeout(20000);
                c.setReadTimeout(20000);
                if (c.getResponseCode() != 200) throw new IllegalStateException("server error");
                try (InputStream in = c.getInputStream()) {
                    Files.copy(in, temp.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
                AdBlocker check = new AdBlocker();
                try (Reader r = new InputStreamReader(Files.newInputStream(temp.toPath()), StandardCharsets.UTF_8)) {
                    check.load(r);
                }
                if (check.size() < 1000) throw new IllegalStateException("unexpected content");
                Files.move(temp.toPath(), app.downloadedBlocklist().toPath(), StandardCopyOption.REPLACE_EXISTING);
                app.loadBlocklist();
                message = "Ad block list updated";
            } catch (Exception e) {
                message = "Update failed. Check your connection and try again.";
            } finally {
                if (c != null) c.disconnect();
                temp.delete();
            }
            String result = message;
            activity.runOnUiThread(() -> {
                update.setEnabled(true);
                update.setText("Update ad block list");
                Ui.toast(activity, result);
                refresh();
            });
        }, "armory-list").start();
    }

    @Override
    View view() {
        return root;
    }

    @Override
    void refresh() {
        app.needBlocklist();
        battery.setText(Battery.unrestricted(activity)
                ? "Battery limits are off" : "Allow downloading without battery limits");
        listSize.setText(app.blocker.size() + " domains on the block list");
    }
}
