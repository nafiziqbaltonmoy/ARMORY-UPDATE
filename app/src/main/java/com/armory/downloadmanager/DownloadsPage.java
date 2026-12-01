package com.armory.downloadmanager;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.armory.downloadmanager.core.Names;
import com.armory.downloadmanager.core.Task;

import java.util.ArrayList;
import java.util.List;

final class DownloadsPage extends Page {
    private static final class Row {
        Task task;
        TextView name;
        TextView info;
        ProgressBar bar;
        Button main;
        Button save;
    }

    private final View root;
    private final TextView speed;
    private final TextView counts;
    private final LinearLayout list;
    private final List<Row> rows = new ArrayList<>();
    private String shown = null;

    DownloadsPage(MainActivity activity) {
        super(activity);
        LinearLayout page = Ui.column(activity);
        Ui.add(page, Ui.text(activity, "Armory Download Manager", 22, Ui.TEXT, true), 0);
        LinearLayout total = Ui.card(activity);
        total.setBackground(Ui.round(activity, Ui.ACCENT, 20));
        Ui.add(total, Ui.text(activity, "Total download speed", 13, Ui.BG, true), 0);
        speed = Ui.add(total, Ui.text(activity, "0 B/s", 36, Ui.BG, true), 0);
        counts = Ui.add(total, Ui.text(activity, "", 13, Ui.BG, false), 0);
        Ui.add(page, total, 14);
        Ui.add(page, Ui.button(activity, "Add link", true,
                () -> AddDialog.show(activity, "", "", "", "", "")), 12);
        list = Ui.column(activity);
        Ui.add(page, list, 4);
        root = Ui.scroll(activity, page);
    }

    @Override
    View view() {
        return root;
    }

    @Override
    void refresh() {
        Engine engine = app.engine();
        speed.setText(Names.size(engine.totalSpeed()) + "/s");
        counts.setText(engine.activeCount() + " active, " + engine.tasks.size() + " in list");
        StringBuilder ids = new StringBuilder();
        for (Task t : engine.tasks) ids.append(t.id).append(',');
        if (!ids.toString().equals(shown)) {
            shown = ids.toString();
            rebuild();
        }
        for (Row r : rows) update(r);
    }

    private void rebuild() {
        rows.clear();
        list.removeAllViews();
        if (app.engine().tasks.isEmpty()) {
            Ui.add(list, Ui.text(activity,
                    "No downloads yet. Add a link, or download from the Browser tab.", 14, Ui.MUTED, false), 20);
        }
        for (Task t : app.engine().tasks) {
            Row r = new Row();
            r.task = t;
            LinearLayout card = Ui.card(activity);
            card.setClickable(true);
            card.setFocusable(true);
            card.setOnClickListener(v -> activity.startActivity(
                    new Intent(activity, DetailActivity.class).putExtra("id", t.id)));
            r.name = Ui.add(card, Ui.text(activity, "", 15, Ui.TEXT, true), 0);
            r.bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
            r.bar.setMax(1000);
            r.bar.setProgressTintList(ColorStateList.valueOf(Ui.ACCENT));
            r.bar.setProgressBackgroundTintList(ColorStateList.valueOf(Ui.TRACK));
            r.bar.setIndeterminateTintList(ColorStateList.valueOf(Ui.ACCENT));
            Ui.add(card, r.bar, 6);
            r.info = Ui.add(card, Ui.text(activity, "", 12, Ui.MUTED, false), 4);
            LinearLayout buttons = Ui.row(activity);
            r.main = Ui.share(buttons, Ui.button(activity, "", true, () -> {
                Actions.main(activity, t);
                refresh();
            }));
            r.save = Ui.share(buttons, Ui.button(activity, "Save recording", false, () -> {
                app.engine().finishRecording(t);
                refresh();
            }));
            Ui.share(buttons, Ui.button(activity, "Remove", false,
                    () -> Actions.confirmRemove(activity, t, this::refresh)));
            Ui.add(card, buttons, 10);
            Ui.add(list, card, 12);
            rows.add(r);
        }
    }

    private void update(Row r) {
        Task t = r.task;
        r.name.setText(t.name.isEmpty() ? t.url : t.name);
        boolean unknown = t.status == Task.Status.RUNNING && (t.stream || t.total < 0)
                || t.status == Task.Status.SAVING;
        r.bar.setIndeterminate(unknown);
        if (!unknown) {
            int progress = t.status == Task.Status.DONE ? 1000
                    : t.total > 0 ? (int) (t.downloaded() * 1000 / t.total) : 0;
            r.bar.setProgress(progress);
        }
        r.info.setText(Actions.summary(t));
        r.main.setText(Actions.mainLabel(t));
        r.main.setEnabled(t.status != Task.Status.SAVING);
        r.save.setVisibility(Actions.canSavePartial(t) ? View.VISIBLE : View.GONE);
    }
}
