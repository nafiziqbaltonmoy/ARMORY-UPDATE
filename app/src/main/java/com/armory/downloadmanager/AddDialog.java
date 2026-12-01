package com.armory.downloadmanager;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import com.armory.downloadmanager.core.Names;

import java.util.Locale;

/** The "add link" window for files and streams. */
final class AddDialog {
    private static final int[] CONNECTIONS = {4, 8, 16, 32};
    private static final int[] HEIGHTS = {0, 1080, 720, 480};

    private AddDialog() {}

    static boolean looksLikeStream(String url) {
        return url.toLowerCase(Locale.ROOT).contains(".m3u8");
    }

    static void show(Activity activity, String url, String name, String userAgent, String cookie, String referer) {
        ArmoryApp app = ArmoryApp.of(activity);
        LinearLayout body = Ui.column(activity);
        int pad = Ui.dp(activity, 20);
        body.setPadding(pad, pad / 2, pad, 0);

        EditText address = Ui.add(body, Ui.input(activity, "https://example.com/video.mp4"), 0);
        address.setText(url);
        EditText fileName = Ui.add(body, Ui.input(activity, "File name (optional)"), 10);
        fileName.setText(name);
        CheckBox stream = new CheckBox(activity);
        stream.setText("This is a live stream (HLS .m3u8)");
        stream.setTextColor(Ui.TEXT);
        stream.setChecked(looksLikeStream(url));
        Ui.add(body, stream, 8);

        int[] connections = {app.prefs().connections()};
        int[] height = {0};
        LinearLayout fileOptions = Ui.column(activity);
        Ui.add(fileOptions, Ui.text(activity, "Connections", 13, Ui.MUTED, false), 0);
        int selected = 2;
        for (int i = 0; i < CONNECTIONS.length; i++) if (CONNECTIONS[i] == connections[0]) selected = i;
        Ui.add(fileOptions, Ui.chips(activity, new String[] {"4", "8", "16", "32"}, selected,
                i -> connections[0] = CONNECTIONS[i]), 6);
        Ui.add(body, fileOptions, 8);

        LinearLayout streamOptions = Ui.column(activity);
        Ui.add(streamOptions, Ui.text(activity, "Recording quality", 13, Ui.MUTED, false), 0);
        Ui.add(streamOptions, Ui.chips(activity, new String[] {"Best", "1080p", "720p", "480p"}, 0,
                i -> height[0] = HEIGHTS[i]), 6);
        Ui.add(body, streamOptions, 8);

        Runnable showOptions = () -> {
            fileOptions.setVisibility(stream.isChecked() ? View.GONE : View.VISIBLE);
            streamOptions.setVisibility(stream.isChecked() ? View.VISIBLE : View.GONE);
        };
        showOptions.run();
        stream.setOnCheckedChangeListener((b, checked) -> showOptions.run());
        address.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                if (looksLikeStream(s.toString())) stream.setChecked(true);
            }
        });

        ScrollView scroll = new ScrollView(activity);
        scroll.addView(body);
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle("Add link")
                .setView(scroll)
                .setPositiveButton("Start", null)
                .setNeutralButton("Watch", null)
                .setNegativeButton("Cancel", null)
                .create();
        dialog.show();
        // Set here so an invalid address keeps the window open.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String link = Ui.webAddress(address.getText().toString());
            if (link == null) {
                address.setError("Enter a web address");
                return;
            }
            String typed = fileName.getText().toString().trim();
            String finalName = typed.isEmpty() ? "" : Names.clean(typed);
            if (stream.isChecked() && finalName.isEmpty()) finalName = Names.fileName(link, null);
            app.engine().add(link, finalName, stream.isChecked(), userAgent, cookie, referer,
                    connections[0], height[0]);
            Ui.toast(activity, stream.isChecked() ? "Recording added" : "Download added");
            dialog.dismiss();
        });
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            String link = Ui.webAddress(address.getText().toString());
            if (link == null) {
                address.setError("Enter a web address");
                return;
            }
            PlayerActivity.open(activity, link, fileName.getText().toString(), userAgent, cookie, referer);
            dialog.dismiss();
        });
    }
}
