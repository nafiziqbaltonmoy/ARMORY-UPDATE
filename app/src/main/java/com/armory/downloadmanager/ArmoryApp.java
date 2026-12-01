package com.armory.downloadmanager;

import android.app.Application;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;

import com.armory.downloadmanager.core.AdBlocker;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;

public class ArmoryApp extends Application {
    static final String CHANNEL = "downloads";

    final AdBlocker blocker = new AdBlocker();
    private Prefs prefs;
    private Engine engine;
    private Vpn vpn;
    private Assistant assistant;
    private boolean blocklistStarted;

    static ArmoryApp of(Context context) {
        return (ArmoryApp) context.getApplicationContext();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        Accent.load(this);
        NotificationChannel channel =
                new NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
    }

    /** Loads the ad block list the first time something needs it. */
    synchronized void needBlocklist() {
        if (blocklistStarted) return;
        blocklistStarted = true;
        new Thread(this::loadBlocklist, "armory-blocklist").start();
    }

    File downloadedBlocklist() {
        return new File(getFilesDir(), "hosts.txt");
    }

    void loadBlocklist() {
        try (Reader r = new InputStreamReader(getAssets().open("adblock_hosts.txt"), StandardCharsets.UTF_8)) {
            blocker.load(r);
        } catch (Exception ignored) {
            // the browser still works without the list
        }
        File extra = downloadedBlocklist();
        if (!extra.exists()) return;
        try (InputStream in = new FileInputStream(extra);
             Reader r = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            blocker.load(r);
        } catch (Exception ignored) {
            // a damaged update is simply skipped
        }
    }

    synchronized Prefs prefs() {
        if (prefs == null) prefs = new Prefs(this);
        return prefs;
    }

    synchronized Engine engine() {
        if (engine == null) engine = new Engine(this);
        return engine;
    }

    synchronized Assistant assistant() {
        if (assistant == null) assistant = new Assistant(this);
        return assistant;
    }

    synchronized Vpn vpn() {
        if (vpn == null) vpn = new Vpn(this);
        return vpn;
    }
}
