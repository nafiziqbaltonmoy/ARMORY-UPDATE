package com.armory.downloadmanager;

import android.Manifest;
import android.content.ActivityNotFoundException;
import android.content.ContentUris;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.util.LruCache;
import android.util.Size;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import com.armory.downloadmanager.core.Names;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Videos stored on the phone, and live streams. */
final class VideosPage extends Page {
    static final int REQUEST_ACCESS = 30;
    static final int REQUEST_PICK = 31;
    private static final int MAX_VIDEOS = 1000;

    private static final class Video {
        long id;
        String name;
        String details;
    }

    private static final class Holder {
        ImageView picture;
        TextView name;
        TextView details;
        volatile long id;
    }

    private final LinearLayout root;
    private final LinearLayout phone;
    private final LivePage live;
    private final TextView note;
    private final Button access;
    private final List<Video> videos = new ArrayList<>();
    private final ExecutorService loader = Executors.newSingleThreadExecutor();
    private final LruCache<Long, Bitmap> pictures = new LruCache<Long, Bitmap>(3 * 1024 * 1024) {
        @Override
        protected int sizeOf(Long key, Bitmap value) {
            return value.getByteCount();
        }
    };
    private final Adapter adapter = new Adapter();
    private boolean stale = true;
    private boolean loading;
    private long loaded;

    VideosPage(MainActivity activity) {
        super(activity);
        root = Ui.column(activity);
        int pad = Ui.dp(activity, 18);
        live = new LivePage(activity);

        phone = Ui.column(activity);
        phone.setPadding(pad, 0, pad, 0);
        LinearLayout buttons = Ui.row(activity);
        Ui.share(buttons, Ui.button(activity, "Open a file", true, this::pick));
        Ui.share(buttons, Ui.button(activity, "Refresh", false, this::reload));
        Ui.add(phone, buttons, 10);
        access = Ui.add(phone, Ui.button(activity, "Allow access to all videos", false, () ->
                activity.requestPermissions(new String[] {permission()}, REQUEST_ACCESS)), 10);
        note = Ui.add(phone, Ui.text(activity, "", 13, Ui.MUTED, false), 8);
        ListView list = new ListView(activity);
        list.setDivider(null);
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id) -> {
            Video v = videos.get(position);
            PlayerActivity.open(activity, address(v.id).toString(), v.name, "", "", "");
        });
        phone.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        FrameLayout body = new FrameLayout(activity);
        body.addView(phone);
        body.addView(live.view());
        live.view().setVisibility(View.GONE);

        LinearLayout header = Ui.column(activity);
        header.setPadding(pad, pad, pad, 0);
        Ui.add(header, Ui.text(activity, "Videos", 22, Ui.TEXT, true), 0);
        Ui.add(header, Ui.chips(activity, new String[] {"On this phone", "Live stream"}, 0, i -> {
            phone.setVisibility(i == 0 ? View.VISIBLE : View.GONE);
            live.view().setVisibility(i == 1 ? View.VISIBLE : View.GONE);
        }), 10);
        root.addView(header);
        root.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
    }

    private static String permission() {
        return Build.VERSION.SDK_INT >= 33
                ? Manifest.permission.READ_MEDIA_VIDEO : Manifest.permission.READ_EXTERNAL_STORAGE;
    }

    private static Uri address(long id) {
        return ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id);
    }

    private void pick() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*")
                .putExtra(Intent.EXTRA_MIME_TYPES, new String[] {"video/*", "audio/*"});
        try {
            activity.startActivityForResult(intent, REQUEST_PICK);
        } catch (ActivityNotFoundException e) {
            Ui.toast(activity, "No file picker is available");
        }
    }

    /** Called when access or the files may have changed. */
    void reload() {
        stale = true;
        refresh();
    }

    @Override
    void refresh() {
        boolean allowed = activity.checkSelfPermission(permission()) == PackageManager.PERMISSION_GRANTED;
        access.setVisibility(allowed ? View.GONE : View.VISIBLE);
        // New recordings and downloads appear without pressing Refresh.
        if (System.currentTimeMillis() - loaded > 15000) stale = true;
        if (!stale || loading) return;
        stale = false;
        loading = true;
        loader.execute(() -> {
            List<Video> found = query();
            activity.runOnUiThread(() -> {
                loading = false;
                loaded = System.currentTimeMillis();
                if (!same(found)) {
                    videos.clear();
                    videos.addAll(found);
                    adapter.notifyDataSetChanged();
                }
                note.setText(!videos.isEmpty() ? videos.size() + " videos"
                        : allowed ? "No videos found on this phone."
                        : "Videos you downloaded with Armory appear here. Allow access to see the others.");
            });
        });
    }

    private boolean same(List<Video> other) {
        if (other.size() != videos.size()) return false;
        for (int i = 0; i < other.size(); i++) {
            if (other.get(i).id != videos.get(i).id) return false;
        }
        return true;
    }

    private List<Video> query() {
        List<Video> out = new ArrayList<>();
        String[] columns = {MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.DURATION, MediaStore.Video.Media.SIZE,
                MediaStore.Video.Media.BUCKET_DISPLAY_NAME};
        try (Cursor c = activity.getContentResolver().query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                columns, null, null, MediaStore.Video.Media.DATE_ADDED + " DESC")) {
            while (c != null && out.size() < MAX_VIDEOS && c.moveToNext()) {
                Video v = new Video();
                v.id = c.getLong(0);
                v.name = c.getString(1) == null ? "Video" : c.getString(1);
                long millis = c.getLong(2);
                String folder = c.getString(4);
                v.details = (millis > 0 ? Names.duration(millis / 1000) + ", " : "")
                        + Names.size(c.getLong(3)) + (folder == null ? "" : ", " + folder);
                out.add(v);
            }
        } catch (RuntimeException ignored) {
            // access was withdrawn or storage is unavailable
        }
        return out;
    }

    private final class Adapter extends BaseAdapter {
        @Override
        public int getCount() {
            return videos.size();
        }

        @Override
        public Object getItem(int position) {
            return videos.get(position);
        }

        @Override
        public long getItemId(int position) {
            return videos.get(position).id;
        }

        @Override
        public View getView(int position, View old, ViewGroup parent) {
            Holder h;
            View view = old;
            if (view == null) {
                h = new Holder();
                LinearLayout row = Ui.row(activity);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(0, Ui.dp(activity, 8), 0, Ui.dp(activity, 8));
                h.picture = new ImageView(activity);
                h.picture.setScaleType(ImageView.ScaleType.CENTER_CROP);
                h.picture.setBackground(Ui.round(activity, Ui.CARD, 10));
                h.picture.setClipToOutline(true);
                row.addView(h.picture, new LinearLayout.LayoutParams(Ui.dp(activity, 96), Ui.dp(activity, 60)));
                LinearLayout words = Ui.column(activity);
                words.setPadding(Ui.dp(activity, 12), 0, 0, 0);
                h.name = Ui.add(words, Ui.text(activity, "", 14, Ui.TEXT, true), 0);
                h.name.setMaxLines(2);
                h.details = Ui.add(words, Ui.text(activity, "", 12, Ui.MUTED, false), 2);
                Ui.share(row, words);
                row.setTag(h);
                view = row;
            } else {
                h = (Holder) view.getTag();
            }
            Video v = videos.get(position);
            h.id = v.id;
            h.name.setText(v.name);
            h.details.setText(v.details);
            Bitmap picture = pictures.get(v.id);
            h.picture.setImageBitmap(picture);
            if (picture == null) loadPicture(h, v.id);
            return view;
        }

        private void loadPicture(Holder h, long id) {
            loader.execute(() -> {
                if (h.id != id) return;       // the row has scrolled away
                Bitmap made;
                try {
                    made = activity.getContentResolver().loadThumbnail(address(id), new Size(256, 160), null);
                } catch (Exception e) {
                    return;
                }
                activity.runOnUiThread(() -> {
                    pictures.put(id, made);
                    if (h.id == id) h.picture.setImageBitmap(made);
                });
            });
        }
    }

    /** Frees the thumbnails and the worker thread. */
    void destroy() {
        loader.shutdownNow();
        pictures.evictAll();
    }

    @Override
    View view() {
        return root;
    }
}
