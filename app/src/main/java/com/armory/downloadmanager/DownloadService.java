package com.armory.downloadmanager;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import com.armory.downloadmanager.core.Names;

/** Keeps the app alive and shows progress while downloads are active. */
public class DownloadService extends Service {
    private static final String PAUSE_ALL = "com.armory.downloadmanager.PAUSE_ALL";
    private static final int ID = 1;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private String shown = "";

    private final Runnable update = new Runnable() {
        @Override
        public void run() {
            Engine engine = ArmoryApp.of(DownloadService.this).engine();
            if (!engine.hasWork()) {
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf();
                return;
            }
            if (!text(engine).equals(shown)) show();
            handler.postDelayed(this, engine.isBusy() ? 1000 : 3000);
        }
    };

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // intent is null when Android restarts the service after closing the app
        if (!show()) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (intent != null && PAUSE_ALL.equals(intent.getAction())) {
            ArmoryApp.of(this).engine().pauseAll();
        }
        handler.removeCallbacks(update);
        handler.postDelayed(update, 1000);
        return START_STICKY;
    }

    private static String text(Engine engine) {
        return engine.isBusy()
                ? engine.activeCount() + " active, " + Names.size(engine.totalSpeed()) + "/s"
                : "Waiting";
    }

    /** Returns false if Android does not allow the notification right now. */
    private boolean show() {
        shown = text(ArmoryApp.of(this).engine());
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent pause = PendingIntent.getService(this, 1,
                new Intent(this, DownloadService.class).setAction(PAUSE_ALL), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, ArmoryApp.CHANNEL)
                .setSmallIcon(R.drawable.ic_stat)
                .setColor(Ui.ACCENT)
                .setContentTitle("Armory Download Manager")
                .setContentText(shown)
                .setContentIntent(open)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "Pause all", pause).build())
                .build();
        try {
            startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(update);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
