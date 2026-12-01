package com.armory.downloadmanager;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.PowerManager;
import android.provider.Settings;

/** Asks Android not to slow the app down to save battery. */
final class Battery {
    private Battery() {}

    static boolean unrestricted(Context context) {
        return context.getSystemService(PowerManager.class)
                .isIgnoringBatteryOptimizations(context.getPackageName());
    }

    static void explain(Activity activity) {
        new AlertDialog.Builder(activity)
                .setTitle("Keep downloads fast in the background")
                .setMessage("Battery saving can slow or stop downloads when the screen is off. Allow Armory "
                        + "to run in the background without limits? This can use more battery while downloading.")
                .setNegativeButton("Not now", null)
                .setPositiveButton("Allow", (d, w) -> request(activity))
                .show();
    }

    @SuppressLint("BatteryLife")
    private static void request(Activity activity) {
        try {
            activity.startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + activity.getPackageName())));
        } catch (ActivityNotFoundException | SecurityException e) {
            try {
                activity.startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (ActivityNotFoundException missing) {
                Ui.toast(activity, "Set Armory to Unrestricted in your phone's battery settings");
            }
        }
    }
}
