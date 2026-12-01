package com.armory.downloadmanager;

import android.os.Handler;
import android.os.Looper;
import android.util.AtomicFile;

import com.wireguard.android.backend.GoBackend;
import com.wireguard.android.backend.Statistics;
import com.wireguard.android.backend.Tunnel;
import com.wireguard.config.BadConfigException;
import com.wireguard.config.Config;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** The built in VPN, using the official WireGuard tunnel library. */
final class Vpn {
    private static final class ArmoryTunnel implements Tunnel {
        volatile State state = State.DOWN;

        @Override
        public String getName() {
            return "armory";
        }

        @Override
        public void onStateChange(State next) {
            state = next;
        }
    }

    private final ArmoryApp app;
    private final AtomicFile file;
    private final ArmoryTunnel tunnel = new ArmoryTunnel();
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private GoBackend backend;                 // used only on the worker thread
    volatile boolean busy;
    volatile long received;
    volatile long sent;

    Vpn(ArmoryApp app) {
        this.app = app;
        // The file holds a private key, so it stays in private app storage.
        file = new AtomicFile(new File(app.getFilesDir(), "vpn.conf"));
    }

    boolean hasConfig() {
        return file.getBaseFile().exists();
    }

    boolean isUp() {
        return tunnel.state == Tunnel.State.UP;
    }

    private static Config parse(String text) throws IOException, BadConfigException {
        return Config.parse(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
    }

    /** Checks and stores a WireGuard configuration. Returns an error message, or null. */
    String save(String text) {
        if (text.startsWith("﻿")) text = text.substring(1);
        try {
            if (parse(text).getPeers().isEmpty()) return "The configuration has no [Peer] section";
        } catch (BadConfigException e) {
            return "Not a valid WireGuard configuration (" + e.getReason() + " in " + e.getSection() + ")";
        } catch (IOException e) {
            return "Could not read the configuration";
        }
        FileOutputStream out = null;
        try {
            out = file.startWrite();
            out.write(text.getBytes(StandardCharsets.UTF_8));
            file.finishWrite(out);
            return null;
        } catch (IOException e) {
            if (out != null) file.failWrite(out);
            return "Could not store the configuration";
        }
    }

    void remove() {
        set(false, error -> {});
        file.delete();
    }

    /** Applies the "only this app" choice to the stored text. */
    private String effectiveConfig() throws IOException {
        String text = new String(file.readFully(), StandardCharsets.UTF_8);
        if (!app.prefs().vpnAppOnly()) return text;
        StringBuilder out = new StringBuilder();
        for (String line : text.split("\n")) {
            String key = line.trim().toLowerCase(Locale.ROOT);
            if (key.startsWith("includedapplications") || key.startsWith("excludedapplications")) continue;
            out.append(line).append('\n');
            if (key.startsWith("[interface]")) {
                out.append("IncludedApplications = ").append(app.getPackageName()).append('\n');
            }
        }
        return out.toString();
    }

    /** Connects or disconnects. done receives an error message, or null, on the main thread. */
    void set(boolean up, Consumer<String> done) {
        busy = true;
        worker.execute(() -> {
            String error = null;
            try {
                if (backend == null) backend = new GoBackend(app);
                if (up) backend.setState(tunnel, Tunnel.State.UP, parse(effectiveConfig()));
                else backend.setState(tunnel, Tunnel.State.DOWN, null);
            } catch (Throwable e) {
                String reason = e instanceof com.wireguard.android.backend.BackendException
                        ? String.valueOf(((com.wireguard.android.backend.BackendException) e).getReason())
                        : String.valueOf(e.getMessage());
                error = (up ? "VPN could not connect: " : "VPN could not disconnect: ") + reason;
            }
            busy = false;
            String result = error;
            main.post(() -> done.accept(result));
        });
    }

    void updateStatistics() {
        if (!isUp() || busy) return;
        worker.execute(() -> {
            try {
                if (backend == null || !isUp()) return;
                Statistics s = backend.getStatistics(tunnel);
                received = s.totalRx();
                sent = s.totalTx();
            } catch (Exception ignored) {
                // shown values simply stay as they were
            }
        });
    }
}
