package com.armory.downloadmanager;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import com.armory.downloadmanager.core.Names;

import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.util.VLCVideoLayout;

import java.io.IOException;
import java.util.ArrayList;

/** The VLC based player for saved files, local videos, web videos and live streams. */
public class PlayerActivity extends Activity {
    private static final float[] SPEEDS = {0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f};
    private static final long HIDE_AFTER = 4000;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private LibVLC vlc;
    private MediaPlayer player;
    private ParcelFileDescriptor file;
    private VLCVideoLayout video;
    private TextView status;
    private TextView time;
    private SeekBar seek;
    private Button play;
    private LinearLayout top;
    private LinearLayout bottom;
    private AudioManager audio;
    private AudioFocusRequest focus;
    private long position;
    private long length;
    private long resumeAt;
    private float rate = 1f;
    private int scale;
    private boolean userPaused;
    private boolean needsReload = true;
    private boolean dragging;
    private boolean visible;

    private final Runnable hide = () -> showControls(false);

    private final BroadcastReceiver unplugged = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            pause();      // headphones were removed
        }
    };

    static void open(Context context, String uri, String title, String userAgent, String cookie, String referer) {
        context.startActivity(new Intent(context, PlayerActivity.class)
                .putExtra("uri", uri).putExtra("title", title)
                .putExtra("ua", userAgent).putExtra("cookie", cookie).putExtra("referer", referer));
    }

    String extra(String key) {
        String value = getIntent().getStringExtra(key);
        return value == null ? "" : value;
    }

    private boolean remote() {
        String uri = extra("uri");
        return uri.startsWith("http://") || uri.startsWith("https://");
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Accent.apply(this);
        if (extra("uri").isEmpty()) {
            finish();
            return;
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (saved != null) {
            position = saved.getLong("position");
            length = saved.getLong("length");
            userPaused = saved.getBoolean("paused");
        }
        audio = getSystemService(AudioManager.class);
        buildScreen();
        try {
            ArrayList<String> options = new ArrayList<>();
            options.add("--audio-time-stretch");
            vlc = new LibVLC(this, options);
            player = new MediaPlayer(vlc);
            player.setEventListener((MediaPlayer.EventListener) this::onPlayerEvent);
        } catch (RuntimeException | LinkageError e) {
            fail("The video engine could not start on this phone");
        }
    }

    private void buildScreen() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        video = new VLCVideoLayout(this);
        root.addView(video, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        View touch = new View(this);
        touch.setContentDescription("Show or hide controls");
        touch.setOnClickListener(v -> showControls(bottom.getVisibility() != View.VISIBLE));
        root.addView(touch, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        status = Ui.text(this, "Loading", 14, Ui.TEXT, false);
        status.setGravity(Gravity.CENTER);
        root.addView(status, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        int pad = Ui.dp(this, 10);
        top = Ui.row(this);
        top.setBackgroundColor(0xB0000000);
        top.setPadding(pad, pad, pad, pad);
        top.setGravity(Gravity.CENTER_VERTICAL);
        String title = extra("title");
        TextView name = Ui.text(this, title.isEmpty() ? Names.fileName(extra("uri"), null) : title,
                14, Ui.TEXT, true);
        name.setMaxLines(2);
        Ui.share(top, name);
        String uri = extra("uri");
        if (remote() && AddDialog.looksLikeStream(uri)) {
            top.addView(Ui.button(this, "Record", true, () -> {
                String stream = title.isEmpty() ? Names.fileName(uri, null) : Names.clean(title);
                ArmoryApp.of(this).engine().add(uri, stream, true, extra("ua"), extra("cookie"),
                        extra("referer"), 1, 0);
                Ui.toast(this, "Recording started. Stop it from the Downloads tab.");
            }));
        }
        top.addView(Ui.button(this, "Open with", false, () -> {
            pause();
            Actions.openWith(this, Uri.parse(uri));
        }));
        root.addView(top, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));

        bottom = Ui.column(this);
        bottom.setBackgroundColor(0xB0000000);
        bottom.setPadding(pad, pad / 2, pad, pad);
        time = Ui.add(bottom, Ui.text(this, "", 12, Ui.TEXT, false), 0);
        seek = new SeekBar(this);
        seek.setMax(1000);
        seek.setEnabled(false);
        seek.setProgressTintList(ColorStateList.valueOf(Ui.ACCENT));
        seek.setThumbTintList(ColorStateList.valueOf(Ui.ACCENT));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                if (fromUser && length > 0) showTime(length * value / 1000);
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
                dragging = true;
                handler.removeCallbacks(hide);
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                dragging = false;
                if (length > 0) seekTo(length * bar.getProgress() / 1000);
                showControls(true);
            }
        });
        Ui.add(bottom, seek, 4);
        LinearLayout main = Ui.row(this);
        small(main, "-10s", () -> seekTo(position - 10000));
        play = small(main, "Pause", this::togglePlay);
        small(main, "+10s", () -> seekTo(position + 10000));
        small(main, "Rotate", this::rotate);
        Ui.add(bottom, main, 4);
        LinearLayout more = Ui.row(this);
        small(more, "Audio", () -> chooseTrack(true));
        small(more, "Subtitles", () -> chooseTrack(false));
        small(more, "Speed", this::chooseSpeed);
        small(more, "Screen", this::nextScale);
        Ui.add(bottom, more, 6);
        root.addView(bottom, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        setContentView(root);
    }

    private Button small(LinearLayout row, String label, Runnable action) {
        Button b = Ui.button(this, label, false, () -> {
            action.run();
            showControls(true);
        });
        b.setPadding(0, 0, 0, 0);
        b.setTextSize(12);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        return Ui.share(row, b);
    }

    private void showControls(boolean show) {
        handler.removeCallbacks(hide);
        int state = show ? View.VISIBLE : View.GONE;
        top.setVisibility(state);
        bottom.setVisibility(state);
        if (show && player != null && player.isPlaying()) handler.postDelayed(hide, HIDE_AFTER);
    }

    /** Opens the video again, for example after the app was in the background. */
    private void load() {
        if (player == null) return;
        status.setText("Loading");
        status.setVisibility(View.VISIBLE);
        // Live streams have no length and always start at the live position.
        resumeAt = length > 0 ? position : 0;
        try {
            player.stop();
            Media media;
            Uri uri = Uri.parse(extra("uri"));
            if ("content".equals(uri.getScheme())) {
                closeFile();
                file = getContentResolver().openFileDescriptor(uri, "r");
                if (file == null) throw new IOException("unavailable");
                media = new Media(vlc, file.getFileDescriptor());
            } else {
                media = new Media(vlc, uri);
            }
            media.setHWDecoderEnabled(true, false);
            if (remote()) {
                media.addOption(":network-caching=1500");
                if (!extra("ua").isEmpty()) media.addOption(":http-user-agent=" + extra("ua"));
                if (!extra("referer").isEmpty()) media.addOption(":http-referrer=" + extra("referer"));
            }
            player.setMedia(media);
            media.release();
            needsReload = false;
            startPlaying();
        } catch (IOException | RuntimeException e) {
            fail("This file cannot be opened. It may have been moved or deleted.");
        }
    }

    private void startPlaying() {
        if (focus == null) {
            focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                            .build())
                    .setOnAudioFocusChangeListener(change -> {
                        if (change < 0) pause();
                    })
                    .build();
        }
        audio.requestAudioFocus(focus);
        userPaused = false;
        player.play();
    }

    private void pause() {
        if (player == null || !player.isPlaying()) return;
        userPaused = true;
        player.pause();
    }

    private void togglePlay() {
        if (player == null) return;
        if (player.isPlaying()) pause();
        else if (needsReload) load();
        else startPlaying();
    }

    private void seekTo(long target) {
        if (player == null || length <= 0) return;
        position = Math.max(0, Math.min(length - 500, target));
        if (!needsReload) player.setTime(position);
        showTime(position);
    }

    private void onPlayerEvent(MediaPlayer.Event event) {
        if (player == null) return;
        switch (event.type) {
            case MediaPlayer.Event.Playing:
                status.setVisibility(View.GONE);
                play.setText("Pause");
                if (resumeAt > 1000) player.setTime(resumeAt);
                resumeAt = 0;
                player.setRate(rate);
                showControls(true);
                break;
            case MediaPlayer.Event.Paused:
                play.setText("Play");
                showControls(true);
                break;
            case MediaPlayer.Event.LengthChanged:
                length = player.getLength();
                seek.setEnabled(length > 0);
                break;
            case MediaPlayer.Event.TimeChanged:
                position = player.getTime();
                if (!dragging) {
                    showTime(position);
                    if (length > 0) seek.setProgress((int) (position * 1000 / length));
                }
                break;
            case MediaPlayer.Event.EndReached:
                position = 0;
                needsReload = true;
                play.setText("Play again");
                showControls(true);
                break;
            case MediaPlayer.Event.EncounteredError:
                needsReload = true;
                fail(remote() ? "This video could not be loaded. Check the link and your connection."
                        : "This file cannot be played. It may be damaged or unfinished.");
                break;
            default:
                break;
        }
    }

    private void fail(String message) {
        status.setText(message);
        status.setVisibility(View.VISIBLE);
        play.setText("Try again");
        showControls(true);
    }

    private void showTime(long at) {
        String text = Names.duration(at / 1000);
        time.setText(length > 0 ? text + " / " + Names.duration(length / 1000) : text + "  (live)");
    }

    private void chooseTrack(boolean sound) {
        if (player == null) return;
        MediaPlayer.TrackDescription[] tracks = sound ? player.getAudioTracks() : player.getSpuTracks();
        if (tracks == null || tracks.length == 0) {
            Ui.toast(this, sound ? "No audio tracks found" : "This video has no subtitles");
            return;
        }
        int current = sound ? player.getAudioTrack() : player.getSpuTrack();
        String[] names = new String[tracks.length];
        for (int i = 0; i < tracks.length; i++) {
            names[i] = (tracks[i].id == current ? "✓ " : "") + tracks[i].name;
        }
        new AlertDialog.Builder(this)
                .setTitle(sound ? "Audio track" : "Subtitles")
                .setItems(names, (d, which) -> {
                    if (sound) player.setAudioTrack(tracks[which].id);
                    else player.setSpuTrack(tracks[which].id);
                })
                .show();
    }

    private void chooseSpeed() {
        String[] names = new String[SPEEDS.length];
        for (int i = 0; i < SPEEDS.length; i++) {
            names[i] = (SPEEDS[i] == rate ? "✓ " : "") + SPEEDS[i] + "x";
        }
        new AlertDialog.Builder(this)
                .setTitle("Playback speed")
                .setItems(names, (d, which) -> {
                    rate = SPEEDS[which];
                    if (player != null) player.setRate(rate);
                })
                .show();
    }

    private void nextScale() {
        if (player == null) return;
        scale = (scale + 1) % 3;
        player.setVideoScale(scale == 0 ? MediaPlayer.ScaleType.SURFACE_BEST_FIT
                : scale == 1 ? MediaPlayer.ScaleType.SURFACE_FIT_SCREEN
                : MediaPlayer.ScaleType.SURFACE_FILL);
        Ui.toast(this, scale == 0 ? "Fit" : scale == 1 ? "Crop to screen" : "Stretch");
    }

    private void rotate() {
        boolean wide = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        setRequestedOrientation(wide ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
    }

    private void closeFile() {
        if (file == null) return;
        try {
            file.close();
        } catch (IOException ignored) {
            // nothing else to do
        }
        file = null;
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (player == null) return;
        player.attachViews(video, null, true, false);
        visible = true;
        registerReceiver(unplugged, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
        if (userPaused) {
            status.setText("Paused");
            status.setVisibility(View.VISIBLE);
            play.setText("Play");
            showControls(true);
        } else {
            load();
        }
    }

    @Override
    protected void onStop() {
        if (visible) {
            visible = false;
            unregisterReceiver(unplugged);
            boolean paused = userPaused;
            // Stopping frees the decoder; playback resumes from the same place.
            player.stop();
            needsReload = true;
            userPaused = paused;
            player.detachViews();
            if (focus != null) audio.abandonAudioFocusRequest(focus);
        }
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (player != null) {
            player.setEventListener((MediaPlayer.EventListener) null);
            player.release();
            player = null;
        }
        if (vlc != null) vlc.release();
        closeFile();
        super.onDestroy();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putLong("position", position);
        out.putLong("length", length);
        out.putBoolean("paused", userPaused);
    }
}
