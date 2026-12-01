package com.armory.downloadmanager;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;
import android.webkit.MimeTypeMap;

import com.armory.downloadmanager.core.FatalException;
import com.armory.downloadmanager.core.Names;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Moves a finished file into the public Download/Armory folder. */
final class Publisher {
    private Publisher() {}

    private static final String APK = "application/vnd.android.package-archive";
    // Endings of web scripts, which say nothing about the file they sent.
    private static final List<String> SCRIPTS =
            Arrays.asList("php", "asp", "aspx", "jsp", "cgi", "bin", "do", "ashx");

    private static boolean specific(String type) {
        return type != null && !type.isEmpty() && !type.equals("application/octet-stream")
                && !type.equals("binary/octet-stream") && !type.equals("application/force-download")
                && !type.equals("application/download") && type.indexOf('/') > 0;
    }

    private static String knownType(String ext) {
        if (ext.equals("apk")) return APK;
        if (ext.equals("ts")) return "video/mp2t";
        if (ext.equals("mkv")) return "video/x-matroska";
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
    }

    /** The type used to open a saved file, "*&#47;*" if nothing is known about it. */
    static String openType(String name, String serverType) {
        String known = knownType(Names.extension(name));
        if (known != null) return known;
        return specific(serverType) ? serverType.toLowerCase(Locale.ROOT) : "*/*";
    }

    /** Reads the start of a stream. */
    static String sniff(InputStream in) throws IOException {
        byte[] head = new byte[4096];
        int length = 0;
        int n;
        while (length < head.length && (n = in.read(head, length, head.length - length)) >= 0) length += n;
        return Names.sniff(head, length);
    }

    /** Gives a file the right ending when the link did not, so that other apps can open it. */
    static String fixName(File file, String name, String serverType) {
        String ext = Names.extension(name);
        if (!ext.isEmpty() && !ext.matches("[0-9]+") && !SCRIPTS.contains(ext)) return name;
        String found = "";
        try (InputStream in = new FileInputStream(file)) {
            found = sniff(in);
        } catch (IOException ignored) {
            // publishing will report a file that cannot be read
        }
        if (found.isEmpty() && specific(serverType)) {
            String guess = MimeTypeMap.getSingleton().getExtensionFromMimeType(serverType);
            if (guess != null) found = guess;
        }
        return found.isEmpty() || found.equals(ext) ? name : Names.clean(name + "." + found);
    }

    static String publish(Context context, File file, String name) throws FatalException {
        ContentResolver resolver = context.getContentResolver();
        String type = knownType(Names.extension(name));
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        // A type that matches the extension stops Android renaming the file.
        values.put(MediaStore.MediaColumns.MIME_TYPE, type != null ? type : "application/octet-stream");
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Armory");
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri uri = null;
        try {
            uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri == null) throw new IllegalStateException("storage refused the file");
            try (OutputStream out = resolver.openOutputStream(uri)) {
                if (out == null) throw new IllegalStateException("storage is not available");
                Files.copy(file.toPath(), out);
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            resolver.update(uri, done, null, null);
            return uri.toString();
        } catch (Exception e) {
            if (uri != null) resolver.delete(uri, null, null);
            throw new FatalException("Could not save to Downloads. Check free storage. " + e.getMessage());
        }
    }
}
