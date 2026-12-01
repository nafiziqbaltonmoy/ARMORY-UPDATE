package com.armory.downloadmanager;

import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

/**
 * Lets other apps, such as a file manager, play videos in Armory. Only the
 * address of the video is taken from the other app, never any other setting.
 */
public class OpenVideoActivity extends PlayerActivity {
    @Override
    String extra(String key) {
        Uri data = getIntent().getData();
        if (data == null) return "";
        String scheme = String.valueOf(data.getScheme());
        if (!scheme.equals("content") && !scheme.equals("http") && !scheme.equals("https")) return "";
        if (key.equals("uri")) return data.toString();
        if (key.equals("title") && scheme.equals("content")) return displayName(data);
        return "";
    }

    private String displayName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri,
                new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) return c.getString(0);
        } catch (RuntimeException ignored) {
            // some apps do not share a name
        }
        return "";
    }
}
