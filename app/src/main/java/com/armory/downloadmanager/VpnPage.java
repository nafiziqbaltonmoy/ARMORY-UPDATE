package com.armory.downloadmanager;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.VpnService;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.armory.downloadmanager.core.Names;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

final class VpnPage extends Page {
    static final int REQUEST_PERMISSION = 20;
    static final int REQUEST_FILE = 21;

    private final View root;
    private final TextView state;
    private final TextView traffic;
    private final Button connect;
    private final Button remove;

    VpnPage(MainActivity activity) {
        super(activity);
        LinearLayout page = Ui.column(activity);
        Ui.add(page, Ui.text(activity, "VPN", 22, Ui.TEXT, true), 0);
        LinearLayout card = Ui.card(activity);
        state = Ui.add(card, Ui.text(activity, "", 28, Ui.TEXT, true), 0);
        traffic = Ui.add(card, Ui.text(activity, "", 13, Ui.MUTED, false), 4);
        Ui.add(page, card, 14);
        connect = Ui.add(page, Ui.button(activity, "Connect", true, this::toggle), 12);
        Ui.add(page, Ui.toggle(activity, "Use VPN for Armory only", app.prefs().vpnAppOnly(), on -> {
            app.prefs().vpnAppOnly(on);
            if (app.vpn().isUp()) connectNow();     // reconnect with the new choice
        }), 12);
        Ui.add(page, Ui.button(activity, "Import .conf file", false, this::pickFile), 12);
        Ui.add(page, Ui.button(activity, "Paste configuration", false, this::paste), 10);
        remove = Ui.add(page, Ui.button(activity, "Remove configuration", false, () ->
                new AlertDialog.Builder(activity)
                        .setTitle("Remove VPN configuration?")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Remove", (d, w) -> {
                            app.vpn().remove();
                            refresh();
                        })
                        .show()), 10);
        TextView help = Ui.text(activity,
                "Armory does not include a VPN server. Get a WireGuard configuration file from a VPN "
                        + "provider (for example, Proton VPN offers them on its free plan) or from your "
                        + "own server, then import it here.\n\n"
                        + "There is no kill switch: if the VPN stops, traffic uses your normal connection.",
                13, Ui.MUTED, false);
        help.setGravity(Gravity.START);
        Ui.add(page, help, 18);
        root = Ui.scroll(activity, page);
    }

    private void toggle() {
        if (app.vpn().isUp()) {
            app.vpn().set(false, this::report);
            refresh();
            return;
        }
        if (!app.vpn().hasConfig()) {
            Ui.toast(activity, "Import a WireGuard configuration first");
            return;
        }
        Intent permission = VpnService.prepare(activity);
        if (permission != null) activity.startActivityForResult(permission, REQUEST_PERMISSION);
        else connectNow();
    }

    private void connectNow() {
        app.vpn().set(true, this::report);
        refresh();
    }

    private void report(String error) {
        if (error != null) Ui.toast(activity, error);
        refresh();
    }

    private void pickFile() {
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        try {
            activity.startActivityForResult(pick, REQUEST_FILE);
        } catch (ActivityNotFoundException e) {
            Ui.toast(activity, "No file picker found. Use Paste configuration.");
        }
    }

    private void paste() {
        EditText box = Ui.input(activity, "[Interface]\nPrivateKey = ...");
        box.setSingleLine(false);
        box.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        box.setMinLines(8);
        box.setGravity(Gravity.TOP);
        new AlertDialog.Builder(activity)
                .setTitle("Paste WireGuard configuration")
                .setView(box)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", (d, w) -> store(box.getText().toString()))
                .show();
    }

    private void store(String text) {
        String error = app.vpn().save(text);
        Ui.toast(activity, error == null ? "VPN configuration saved" : error);
        if (error == null && app.vpn().isUp()) connectNow();
        refresh();
    }

    void result(int request, int result, Intent data) {
        if (result != Activity.RESULT_OK) return;
        if (request == REQUEST_PERMISSION) {
            connectNow();
        } else if (data != null && data.getData() != null) {
            try (InputStream in = activity.getContentResolver().openInputStream(data.getData())) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buffer = new byte[4096];
                int n;
                while ((n = in.read(buffer)) >= 0) {
                    bytes.write(buffer, 0, n);
                    if (bytes.size() > 65536) throw new IllegalStateException("too large");
                }
                store(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
            } catch (Exception e) {
                Ui.toast(activity, "Could not read that file");
            }
        }
    }

    @Override
    View view() {
        return root;
    }

    @Override
    void refresh() {
        Vpn vpn = app.vpn();
        vpn.updateStatistics();
        boolean up = vpn.isUp();
        state.setText(vpn.busy ? "Please wait" : up ? "Connected" : "Not connected");
        state.setTextColor(up ? Ui.ACCENT : Ui.TEXT);
        traffic.setText(up ? "Received " + Names.size(vpn.received) + ", sent " + Names.size(vpn.sent)
                : vpn.hasConfig() ? "Configuration ready" : "No configuration yet");
        connect.setText(up ? "Disconnect" : "Connect");
        connect.setEnabled(!vpn.busy);
        remove.setVisibility(vpn.hasConfig() ? View.VISIBLE : View.GONE);
    }
}
