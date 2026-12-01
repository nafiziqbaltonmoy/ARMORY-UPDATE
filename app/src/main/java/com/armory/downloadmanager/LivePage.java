package com.armory.downloadmanager;

import android.app.AlertDialog;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;

import com.armory.downloadmanager.core.Names;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Watch and record live streams. */
final class LivePage extends Page {
    private final View root;
    private final LinearLayout saved;

    LivePage(MainActivity activity) {
        super(activity);
        LinearLayout page = Ui.column(activity);
        Ui.add(page, Ui.text(activity, "Live stream", 22, Ui.TEXT, true), 0);
        Ui.add(page, Ui.text(activity,
                "Paste an HLS (.m3u8) link. Record only streams you have permission to save. "
                        + "Protected streams cannot be recorded.", 13, Ui.MUTED, false), 6);
        EditText url = Ui.add(page, Ui.input(activity, "https://example.com/live.m3u8"), 14);
        EditText name = Ui.add(page, Ui.input(activity, "Name (optional)"), 10);
        LinearLayout buttons = Ui.row(activity);
        Ui.share(buttons, Ui.button(activity, "Watch", true, () -> {
            String link = check(url);
            if (link != null) watch(link, title(link, name));
        }));
        Ui.share(buttons, Ui.button(activity, "Record", false, () -> {
            String link = check(url);
            if (link != null) record(link, title(link, name));
        }));
        Ui.add(page, buttons, 12);
        Ui.add(page, Ui.button(activity, "Save to my streams", false, () -> {
            String link = check(url);
            if (link == null) return;
            try {
                JSONArray all = list();
                all.put(new JSONObject().put("url", link).put("name", title(link, name)));
                app.prefs().streams(all.toString());
                url.setText("");
                name.setText("");
                rebuild();
            } catch (JSONException e) {
                Ui.toast(activity, "Could not save the stream");
            }
        }), 10);
        Ui.add(page, Ui.text(activity, "My streams", 15, Ui.TEXT, true), 22);
        saved = Ui.add(page, Ui.column(activity), 0);
        root = Ui.scroll(activity, page);
        rebuild();
    }

    private String check(EditText field) {
        String link = Ui.webAddress(field.getText().toString());
        if (link == null) field.setError("Enter a web address");
        return link;
    }

    private static String title(String link, EditText name) {
        String typed = name.getText().toString().trim();
        return typed.isEmpty() ? Names.fileName(link, null) : Names.clean(typed);
    }

    private void watch(String link, String title) {
        PlayerActivity.open(activity, link, title, "", "", "");
    }

    private void record(String link, String title) {
        app.engine().add(link, title, true, "", "", "", 1, 0);
        Ui.toast(activity, "Recording started. Stop it from the Downloads tab.");
    }

    private JSONArray list() {
        try {
            return new JSONArray(app.prefs().streams());
        } catch (JSONException e) {
            return new JSONArray();
        }
    }

    private void rebuild() {
        saved.removeAllViews();
        JSONArray all = list();
        if (all.length() == 0) {
            Ui.add(saved, Ui.text(activity, "Nothing saved yet.", 13, Ui.MUTED, false), 8);
        }
        for (int i = 0; i < all.length(); i++) {
            JSONObject item = all.optJSONObject(i);
            if (item == null) continue;
            int index = i;
            String link = item.optString("url");
            String title = item.optString("name");
            LinearLayout card = Ui.card(activity);
            Ui.add(card, Ui.text(activity, title, 15, Ui.TEXT, true), 0);
            LinearLayout buttons = Ui.row(activity);
            Ui.share(buttons, Ui.button(activity, "Watch", true, () -> watch(link, title)));
            Ui.share(buttons, Ui.button(activity, "Record", false, () -> record(link, title)));
            Ui.share(buttons, Ui.button(activity, "Delete", false, () -> new AlertDialog.Builder(activity)
                    .setTitle("Delete " + title + "?")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete", (d, w) -> {
                        JSONArray next = list();
                        next.remove(index);
                        app.prefs().streams(next.toString());
                        rebuild();
                    })
                    .show()));
            Ui.add(card, buttons, 10);
            Ui.add(saved, card, 10);
        }
    }

    @Override
    View view() {
        return root;
    }
}
