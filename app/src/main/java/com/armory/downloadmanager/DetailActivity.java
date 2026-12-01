package com.armory.downloadmanager;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.armory.downloadmanager.core.Names;
import com.armory.downloadmanager.core.Task;

import java.util.List;

public class DetailActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Task task;
    private TextView speed;
    private TextView info;
    private TextView partsInfo;
    private SpeedGraphView graph;
    private PartsView parts;
    private Button main;
    private Button save;
    private LinearLayout fileActions;

    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            update();
            graph.add(task.status == Task.Status.RUNNING ? task.speed : 0);
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Accent.apply(this);
        task = ArmoryApp.of(this).engine().find(getIntent().getLongExtra("id", 0));
        if (task == null) {
            finish();
            return;
        }
        LinearLayout page = Ui.column(this);
        Ui.add(page, Ui.button(this, "Back", false, this::finish), 0);
        Ui.add(page, Ui.text(this, task.name.isEmpty() ? task.url : task.name, 18, Ui.TEXT, true), 16);
        speed = Ui.add(page, Ui.text(this, "", 44, Ui.ACCENT, true), 8);
        info = Ui.add(page, Ui.text(this, "", 14, Ui.MUTED, false), 4);
        graph = new SpeedGraphView(this);
        page.addView(graph, spaced(110));
        parts = new PartsView(this);
        page.addView(parts, spaced(28));
        partsInfo = Ui.add(page, Ui.text(this, "", 13, Ui.MUTED, false), 6);
        if (task.stream) parts.setVisibility(View.GONE);
        main = Ui.add(page, Ui.button(this, "", true, () -> {
            Actions.main(this, task);
            update();
        }), 20);
        save = Ui.add(page, Ui.button(this, "Save recording", false, () -> {
            ArmoryApp.of(this).engine().finishRecording(task);
            update();
        }), 10);
        fileActions = Ui.add(page, Ui.column(this), 0);
        Ui.add(fileActions, Ui.button(this, "Open with another app", false,
                () -> Actions.openWith(this, Uri.parse(task.savedUri))), 10);
        Ui.add(fileActions, Ui.button(this, "Share", false, () -> Actions.share(this, task)), 10);
        Ui.add(fileActions, Ui.button(this, "Show in Downloads", false, () -> Actions.showFolder(this)), 10);
        Ui.add(page, Ui.button(this, "Preview from the web", false, () -> PlayerActivity.open(
                this, task.url, task.name, task.userAgent, task.cookie, task.referer)), 10);
        Ui.add(page, Ui.button(this, "Copy link", false, () -> {
            getSystemService(ClipboardManager.class)
                    .setPrimaryClip(ClipData.newPlainText("link", task.url));
            Ui.toast(this, "Link copied");
        }), 10);
        Ui.add(page, Ui.button(this, "Remove", false,
                () -> Actions.confirmRemove(this, task, this::finish)), 10);
        View root = Ui.scroll(this, page);
        root.setBackgroundColor(Ui.BG);
        setContentView(root);
    }

    private LinearLayout.LayoutParams spaced(int height) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, height));
        p.topMargin = Ui.dp(this, 16);
        return p;
    }

    private void update() {
        speed.setText(Names.size(task.status == Task.Status.RUNNING ? task.speed : 0) + "/s");
        info.setText(Actions.summary(task));
        if (!task.stream) {
            List<long[]> snapshot = task.segmentSnapshot();
            parts.set(snapshot, task.total);
            partsInfo.setText(task.status == Task.Status.RUNNING
                    ? snapshot.size() + " parts, " + task.activeConnections + " connections active"
                    : task.status == Task.Status.DONE ? "Complete" : snapshot.size() + " parts");
        }
        main.setText(Actions.mainLabel(task));
        main.setEnabled(task.status != Task.Status.SAVING);
        save.setVisibility(Actions.canSavePartial(task) ? View.VISIBLE : View.GONE);
        fileActions.setVisibility(task.status == Task.Status.DONE && !task.savedUri.isEmpty()
                ? View.VISIBLE : View.GONE);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (task != null) handler.post(refresh);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(refresh);
        super.onPause();
    }
}
