package com.armory.downloadmanager;

import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.AtomicFile;

import com.armory.downloadmanager.core.FatalException;
import com.armory.downloadmanager.core.HlsRecorder;
import com.armory.downloadmanager.core.Http;
import com.armory.downloadmanager.core.RunControl;
import com.armory.downloadmanager.core.Segment;
import com.armory.downloadmanager.core.SegmentedDownloader;
import com.armory.downloadmanager.core.SpeedLimiter;
import com.armory.downloadmanager.core.Task;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The download queue. All public methods must be called on the main thread. */
final class Engine {
    private static final int MAX_RETRIES = 8;

    final List<Task> tasks = new CopyOnWriteArrayList<>();
    private final ArmoryApp app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final SpeedLimiter limiter = new SpeedLimiter();
    private final Map<Long, RunControl> running = new HashMap<>();
    private final Map<Long, Long> lastBytes = new HashMap<>();
    private final ExecutorService disk = Executors.newSingleThreadExecutor();
    private final AtomicFile state;
    private final ConnectivityManager connectivity;
    private final PowerManager.WakeLock wakeLock;
    private final WifiManager.WifiLock wifiLock;
    private Network network;
    private long lastTick = SystemClock.elapsedRealtime();
    private int ticks;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            tick();
            // Checks less often when there is nothing to do.
            main.postDelayed(this, hasWork() ? 1000 : 10000);
        }
    };

    Engine(ArmoryApp app) {
        this.app = app;
        state = new AtomicFile(new File(app.getFilesDir(), "tasks.json"));
        load();
        limiter.setLimit(app.prefs().speedLimit());
        wakeLock = app.getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "armory:download");
        wakeLock.setReferenceCounted(false);
        wifiLock = wifiLock(app);
        connectivity = app.getSystemService(ConnectivityManager.class);
        try {
            connectivity.registerDefaultNetworkCallback(new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network available) {
                    main.post(() -> networkChanged(available));
                }
            });
        } catch (RuntimeException ignored) {
            // the regular check still notices the network, only later
        }
        main.postDelayed(ticker, 200);
    }

    @SuppressWarnings("deprecation")
    private static WifiManager.WifiLock wifiLock(Context context) {
        WifiManager wifi = context.getSystemService(WifiManager.class);
        if (wifi == null) return null;
        WifiManager.WifiLock lock = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "armory:wifi");
        lock.setReferenceCounted(false);
        return lock;
    }

    /** Moves running downloads to the new network at once instead of waiting for timeouts. */
    private void networkChanged(Network available) {
        boolean switched = network != null && !network.equals(available);
        network = available;
        for (Task t : tasks) {
            t.retryAt = 0;
            t.retries = 0;
            RunControl c = running.get(t.id);
            if (switched && c != null && t.status == Task.Status.RUNNING && (t.ranges || t.stream)) {
                c.stop = true;
                t.status = Task.Status.QUEUED;
            }
        }
        wake();
    }

    private void wake() {
        schedule();
        main.removeCallbacks(ticker);
        main.postDelayed(ticker, 1000);
    }

    /** Keeps the processor and Wi-Fi awake only while a download needs them. */
    private void power() {
        boolean needed = !running.isEmpty();
        if (!needed && Net.online(app) && (!app.prefs().wifiOnly() || Net.unmetered(app))) {
            for (Task t : tasks) {
                if (t.status == Task.Status.QUEUED && t.retryAt > 0) needed = true;
            }
        }
        try {
            if (needed) {
                wakeLock.acquire(10 * 60 * 1000L);      // renewed every second
                if (wifiLock != null) wifiLock.acquire();
            } else {
                if (wakeLock.isHeld()) wakeLock.release();
                if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
            }
        } catch (RuntimeException ignored) {
            // a download still works without the lock
        }
    }

    Task add(String url, String name, boolean stream, String userAgent, String cookie, String referer,
             int connections, int maxHeight) {
        Task t = new Task();
        t.id = System.currentTimeMillis();
        while (find(t.id) != null) t.id++;
        t.url = url;
        t.name = name;
        t.stream = stream;
        t.userAgent = userAgent;
        t.cookie = cookie;
        t.referer = referer;
        t.connections = connections;
        t.maxHeight = maxHeight;
        tasks.add(0, t);
        save();
        startService();
        wake();
        return t;
    }

    Task find(long id) {
        for (Task t : tasks) if (t.id == id) return t;
        return null;
    }

    void pause(Task t) {
        if (t.status != Task.Status.RUNNING && t.status != Task.Status.QUEUED) return;
        RunControl c = running.get(t.id);
        if (c != null) c.stop = true;
        t.status = Task.Status.PAUSED;
        t.note = "";
        t.speed = 0;
        save();
        power();
    }

    void pauseAll() {
        for (Task t : tasks) pause(t);
    }

    void resume(Task t) {
        if (t.status != Task.Status.PAUSED && t.status != Task.Status.FAILED) return;
        t.status = Task.Status.QUEUED;
        t.note = "";
        t.retries = 0;
        t.retryAt = 0;
        save();
        startService();
        wake();
    }

    /** Ends a recording and keeps what was captured. */
    void finishRecording(Task t) {
        if (!t.stream || t.status == Task.Status.DONE || t.status == Task.Status.SAVING) return;
        RunControl c = running.get(t.id);
        if (c != null) {
            if (c.stop) return;       // still pausing: try again in a moment
            c.finish = true;
            t.note = "Finishing recording";
        } else if (t.streamBytes > 0) {
            startService();
            start(t, true);
            wake();
        }
    }

    void remove(Task t, boolean deleteSaved) {
        tasks.remove(t);
        RunControl c = running.get(t.id);
        if (c != null) c.stop = true;
        else delete(partFile(t));
        if (deleteSaved && !t.savedUri.isEmpty()) {
            try {
                app.getContentResolver().delete(Uri.parse(t.savedUri), null, null);
            } catch (RuntimeException ignored) {
                // already removed by another app
            }
        }
        save();
        power();
    }

    boolean hasWork() {
        if (!running.isEmpty()) return true;
        for (Task t : tasks) if (t.status == Task.Status.QUEUED) return true;
        return false;
    }

    boolean isBusy() {
        return !running.isEmpty();
    }

    int activeCount() {
        return running.size();
    }

    long totalSpeed() {
        long sum = 0;
        for (Task t : tasks) if (t.status == Task.Status.RUNNING) sum += t.speed;
        return sum;
    }

    void settingsChanged() {
        limiter.setLimit(app.prefs().speedLimit());
        wake();
    }

    private File partFile(Task t) {
        File dir = app.getExternalFilesDir("partial");
        if (dir == null) dir = new File(app.getFilesDir(), "partial");
        if (!dir.exists()) dir.mkdirs();
        return new File(dir, t.id + ".part");
    }

    private static void delete(File f) {
        if (f.exists()) f.delete();
    }

    private void startService() {
        try {
            app.startForegroundService(new Intent(app, DownloadService.class));
        } catch (RuntimeException ignored) {
            // Android forbids this from the background; downloads continue while the app lives
        }
    }

    /** Bytes received so far, for measuring speed. */
    private static long received(Task t) {
        return t.stream ? t.transferred : t.downloaded();
    }

    private void tick() {
        long time = SystemClock.elapsedRealtime();
        long elapsed = Math.max(250, time - lastTick);
        lastTick = time;
        for (Task t : tasks) {
            if (t.status != Task.Status.RUNNING) {
                t.speed = 0;
                continue;
            }
            long now = received(t);
            Long before = lastBytes.put(t.id, now);
            long delta = before == null ? 0 : Math.max(0, now - before);
            long rate = delta * 1000 / elapsed;
            t.speed = t.speed == 0 ? rate : (t.speed * 7 + rate * 3) / 10;
            if (delta > 0) t.retries = 0;
        }
        schedule();
        if (++ticks % 5 == 0 && !running.isEmpty()) save();
    }

    private void schedule() {
        boolean online = Net.online(app);
        boolean wifiBlocked = online && app.prefs().wifiOnly() && !Net.unmetered(app);
        if (wifiBlocked) {
            for (Task t : tasks) {
                RunControl c = running.get(t.id);
                if (c != null && t.status == Task.Status.RUNNING) {
                    c.stop = true;
                    t.status = Task.Status.QUEUED;
                }
            }
        }
        // oldest first
        for (int i = tasks.size() - 1; i >= 0; i--) {
            Task t = tasks.get(i);
            if (t.status != Task.Status.QUEUED || running.containsKey(t.id)) continue;
            if (!online) {
                t.note = "Waiting for network";
            } else if (wifiBlocked) {
                t.note = "Waiting for Wi-Fi";
            } else if (running.size() >= app.prefs().parallel()) {
                t.note = "Waiting in queue";
            } else if (t.retryAt <= System.currentTimeMillis()) {
                startService();
                start(t, false);
            }
        }
        power();
    }

    private void start(Task t, boolean saveOnly) {
        RunControl control = new RunControl();
        running.put(t.id, control);
        t.status = saveOnly ? Task.Status.SAVING : Task.Status.RUNNING;
        t.note = "";
        long before = t.downloaded();
        lastBytes.put(t.id, received(t));
        // Parallel downloads share a total budget of connections to save memory.
        t.connectionLimit = Math.max(4, 32 / Math.max(1, app.prefs().parallel()));
        File file = partFile(t);
        new Thread(() -> {
            Exception error = null;
            boolean saved = false;
            try {
                if (!saveOnly) {
                    if (t.stream) new HlsRecorder().record(t, file, control, limiter);
                    else new SegmentedDownloader().download(t, file, control, limiter);
                }
                if (!control.stop) {
                    if (t.stream && t.streamBytes == 0) throw new FatalException("Nothing was recorded");
                    t.status = Task.Status.SAVING;
                    t.name = Publisher.fixName(file, t.name, t.mime);
                    t.savedUri = Publisher.publish(app, file, t.name);
                    delete(file);
                    saved = true;
                }
            } catch (Exception e) {
                error = e;
            }
            Exception failure = error;
            boolean success = saved;
            main.post(() -> finished(t, control, failure, success, saveOnly, before));
        }, "armory-task-" + t.id).start();
    }

    private void finished(Task t, RunControl control, Exception error, boolean saved,
                          boolean saveOnly, long before) {
        running.remove(t.id);
        lastBytes.remove(t.id);
        t.speed = 0;
        if (!tasks.contains(t)) {
            delete(partFile(t));
            return;
        }
        if (saved) {
            t.status = Task.Status.DONE;
            t.note = "";
            compact(t);
        } else if (control.stop) {
            if (t.status == Task.Status.RUNNING || t.status == Task.Status.SAVING) {
                t.status = Task.Status.PAUSED;
            }
        } else if (error != null) {
            String message = error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
            // A refusal after real progress is usually temporary, so it is retried.
            boolean refused = error instanceof Http.StatusException
                    && ((Http.StatusException) error).permanent() && t.downloaded() <= before;
            boolean exhausted = t.retries >= MAX_RETRIES && Net.online(app);
            if (saveOnly || error instanceof FatalException || refused
                    || error instanceof RuntimeException || exhausted) {
                t.status = Task.Status.FAILED;
                t.note = message;
                if (!saveOnly && t.stream && t.streamBytes > 0) {
                    start(t, true);      // keep what was recorded
                }
            } else {
                t.retries++;
                t.retryAt = System.currentTimeMillis() + Math.min(60, 5 * t.retries) * 1000L;
                t.status = Task.Status.QUEUED;
                t.note = "Retrying soon: " + message;
            }
        }
        save();
        schedule();
    }

    /** A finished file no longer needs the list of its parts. */
    private static void compact(Task t) {
        synchronized (t) {
            if (t.stream || t.segments.size() < 2) return;
            long size = t.downloaded();
            t.segments.clear();
            t.segments.add(new Segment(0, size - 1, size));
        }
    }

    private void save() {
        List<Task> copy = new ArrayList<>(tasks);
        disk.execute(() -> {
            FileOutputStream out = null;
            try {
                JSONArray all = new JSONArray();
                for (Task t : copy) all.put(toJson(t));
                byte[] bytes = all.toString().getBytes(StandardCharsets.UTF_8);
                out = state.startWrite();
                out.write(bytes);
                state.finishWrite(out);
            } catch (Exception e) {
                if (out != null) state.failWrite(out);
            }
        });
    }

    private static JSONObject toJson(Task t) throws Exception {
        synchronized (t) {
            JSONObject o = new JSONObject();
            o.put("id", t.id).put("url", t.url).put("name", t.name).put("stream", t.stream);
            o.put("ua", t.userAgent).put("cookie", t.cookie).put("referer", t.referer);
            o.put("connections", t.connections).put("maxHeight", t.maxHeight);
            o.put("status", t.status.name()).put("note", t.note).put("total", t.total);
            o.put("validator", t.validator).put("ranges", t.ranges);
            o.put("mime", t.mime).put("saved", t.savedUri);
            o.put("streamBytes", t.streamBytes).put("sequence", t.lastSequence);
            o.put("seconds", t.recordedSeconds);
            JSONArray parts = new JSONArray();
            for (Segment s : t.segments) {
                parts.put(new JSONArray().put(s.start).put(s.end).put(s.done));
            }
            o.put("parts", parts);
            return o;
        }
    }

    private void load() {
        try {
            JSONArray all = new JSONArray(new String(state.readFully(), StandardCharsets.UTF_8));
            for (int i = 0; i < all.length(); i++) {
                JSONObject o = all.getJSONObject(i);
                Task t = new Task();
                t.id = o.getLong("id");
                t.url = o.getString("url");
                t.name = o.optString("name");
                t.stream = o.optBoolean("stream");
                t.userAgent = o.optString("ua");
                t.cookie = o.optString("cookie");
                t.referer = o.optString("referer");
                t.connections = o.optInt("connections", 16);
                t.maxHeight = o.optInt("maxHeight");
                t.status = Task.Status.valueOf(o.getString("status"));
                t.note = o.optString("note");
                t.total = o.optLong("total", -1);
                t.validator = o.optString("validator");
                t.ranges = o.optBoolean("ranges");
                t.mime = o.optString("mime");
                t.savedUri = o.optString("saved");
                t.streamBytes = o.optLong("streamBytes");
                t.lastSequence = o.optLong("sequence", -1);
                t.recordedSeconds = o.optDouble("seconds", 0);
                JSONArray parts = o.optJSONArray("parts");
                for (int j = 0; parts != null && j < parts.length(); j++) {
                    JSONArray p = parts.getJSONArray(j);
                    t.segments.add(new Segment(p.getLong(0), p.getLong(1), p.getLong(2)));
                }
                if (t.status == Task.Status.SAVING && t.stream) {
                    t.status = Task.Status.PAUSED;
                    t.note = "Interrupted while saving. Tap Save recording";
                } else if (t.status == Task.Status.RUNNING || t.status == Task.Status.SAVING) {
                    t.status = Task.Status.QUEUED;       // carries on by itself
                    t.note = "";
                }
                if (t.status == Task.Status.DONE) compact(t);
                tasks.add(t);
            }
        } catch (Exception ignored) {
            // first start, or an unreadable list
        }
    }
}
