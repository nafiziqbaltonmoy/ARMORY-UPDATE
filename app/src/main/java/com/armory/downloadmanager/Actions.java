package com.armory.downloadmanager;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;

import com.armory.downloadmanager.core.Names;
import com.armory.downloadmanager.core.Task;

import java.io.IOException;
import java.io.InputStream;

/** Things the user can do with a task, shared by the list and detail screens. */
final class Actions {
    private Actions() {}

    static void open(Activity activity, Task t) {
        if (t.savedUri.isEmpty()) return;
        Uri uri = Uri.parse(t.savedUri);
        String found;
        try (InputStream in = activity.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("unavailable");
            found = Publisher.sniff(in);
        } catch (IOException | RuntimeException e) {
            Ui.toast(activity, "This file was moved or deleted. Remove it from the list and download it again.");
            return;
        }
        String type = Publisher.openType(t.name, t.mime);
        if (type.equals("*/*") && !found.isEmpty()) type = Publisher.openType("file." + found, "");
        String ext = Names.extension(t.name);
        if (found.equals("html") && !ext.startsWith("htm")) {
            new AlertDialog.Builder(activity)
                    .setTitle("This is a web page")
                    .setMessage("The server sent a web page instead of the file. The link probably leads to "
                            + "a download page or needs a sign in. Open the link in the Browser tab, or "
                            + "ask the AI tab to find the direct link.")
                    .setNegativeButton("Close", null)
                    .setPositiveButton("Open anyway", (d, w) -> view(activity, uri, "text/html"))
                    .show();
            return;
        }
        if (type.equals("application/vnd.android.package-archive")) {
            install(activity, uri, type);
        } else if (type.startsWith("video/") || type.startsWith("audio/")) {
            PlayerActivity.open(activity, t.savedUri, t.name, "", "", "");
        } else {
            view(activity, uri, type);
        }
    }

    private static Intent viewIntent(Uri uri, String type) {
        return new Intent(Intent.ACTION_VIEW).setDataAndType(uri, type)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    }

    private static void view(Activity activity, Uri uri, String type) {
        try {
            activity.startActivity(viewIntent(uri, type));
        } catch (ActivityNotFoundException | SecurityException e) {
            openWith(activity, uri);
        }
    }

    /** Lets the person pick any app for the file. */
    static void openWith(Activity activity, Uri uri) {
        try {
            // Web addresses need a media type, or no app is offered.
            String type = String.valueOf(uri.getScheme()).startsWith("http") ? "video/*" : "*/*";
            activity.startActivity(Intent.createChooser(viewIntent(uri, type), "Open with"));
        } catch (ActivityNotFoundException | SecurityException e) {
            Ui.toast(activity, "This file could not be opened in another app");
        }
    }

    static void share(Activity activity, Task t) {
        Intent send = new Intent(Intent.ACTION_SEND)
                .setType(Publisher.openType(t.name, t.mime))
                .putExtra(Intent.EXTRA_STREAM, Uri.parse(t.savedUri))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            activity.startActivity(Intent.createChooser(send, "Share"));
        } catch (ActivityNotFoundException | SecurityException e) {
            Ui.toast(activity, "This file cannot be shared");
        }
    }

    static void showFolder(Activity activity) {
        try {
            activity.startActivity(new Intent(DownloadManager.ACTION_VIEW_DOWNLOADS));
        } catch (ActivityNotFoundException | SecurityException e) {
            Ui.toast(activity, "Open your Files app and look in Download/Armory");
        }
    }

    private static void install(Activity activity, Uri uri, String type) {
        if (activity.getPackageManager().canRequestPackageInstalls()) {
            view(activity, uri, type);
            return;
        }
        new AlertDialog.Builder(activity)
                .setTitle("Allow installing apps")
                .setMessage("Android needs your permission before Armory can open app files. Turn on "
                        + "\"Allow from this source\", come back, and tap Open again. Only install apps "
                        + "from sources you trust.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Open settings", (d, w) -> {
                    try {
                        activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + activity.getPackageName())));
                    } catch (ActivityNotFoundException e) {
                        Ui.toast(activity, "Allow Armory under Settings, Install unknown apps");
                    }
                })
                .show();
    }

    static String mainLabel(Task t) {
        switch (t.status) {
            case RUNNING: return t.stream ? "Stop and save" : "Pause";
            case QUEUED: return "Pause";
            case PAUSED: return "Resume";
            case FAILED: return "Retry";
            case DONE: return "Open";
            default: return "Saving";
        }
    }

    static void main(Activity activity, Task t) {
        Engine engine = ArmoryApp.of(activity).engine();
        switch (t.status) {
            case RUNNING:
                if (t.stream) engine.finishRecording(t);
                else engine.pause(t);
                break;
            case QUEUED: engine.pause(t); break;
            case PAUSED:
            case FAILED: engine.resume(t); break;
            case DONE: open(activity, t); break;
            default: break;
        }
    }

    static boolean canSavePartial(Task t) {
        return t.stream && t.streamBytes > 0
                && (t.status == Task.Status.PAUSED || t.status == Task.Status.FAILED);
    }

    static String summary(Task t) {
        StringBuilder s = new StringBuilder();
        long done = t.downloaded();
        if (t.status == Task.Status.DONE) {
            s.append("Saved to Download/Armory, ").append(Names.size(done));
        } else if (t.stream) {
            s.append("Recorded ").append(Names.duration((long) t.recordedSeconds))
                    .append(", ").append(Names.size(done));
        } else if (t.total > 0) {
            s.append(Names.size(done)).append(" of ").append(Names.size(t.total))
                    .append(" (").append(done * 100 / t.total).append("%)");
        } else {
            s.append(Names.size(done));
        }
        if (t.status == Task.Status.RUNNING) {
            s.append("\n").append(Names.size(t.speed)).append("/s");
            if (!t.stream && t.total > 0 && t.speed > 0) {
                s.append(", ").append(Names.duration((t.total - done) / t.speed)).append(" left");
            }
        } else if (t.status != Task.Status.DONE) {
            String state = t.status.name();
            s.append("\n").append(state.charAt(0)).append(state.substring(1).toLowerCase(java.util.Locale.ROOT));
        }
        if (!t.note.isEmpty()) s.append("\n").append(t.note);
        return s.toString();
    }

    static void confirmRemove(Activity activity, Task t, Runnable after) {
        Engine engine = ArmoryApp.of(activity).engine();
        AlertDialog.Builder b = new AlertDialog.Builder(activity)
                .setTitle("Remove download?")
                .setMessage(t.status == Task.Status.DONE
                        ? t.name : "Unfinished data for " + t.name + " will be deleted.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Remove", (d, w) -> {
                    engine.remove(t, false);
                    after.run();
                });
        if (t.status == Task.Status.DONE) {
            b.setNeutralButton("Delete file too", (d, w) -> {
                engine.remove(t, true);
                after.run();
            });
        }
        b.show();
    }
}
