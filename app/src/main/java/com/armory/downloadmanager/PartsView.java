package com.armory.downloadmanager;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/** A bar showing which parts of the file have arrived. */
final class PartsView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private List<long[]> parts = new ArrayList<>();
    private long total;

    PartsView(Context context) {
        super(context);
        setContentDescription("Map of downloaded file parts");
    }

    void set(List<long[]> next, long size) {
        parts = next;
        total = size;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        paint.setColor(Ui.TRACK);
        canvas.drawRect(0, 0, getWidth(), getHeight(), paint);
        if (total <= 0) return;
        float scale = (float) getWidth() / total;
        for (long[] p : parts) {
            float left = p[0] * scale;
            paint.setColor(Ui.ACCENT);
            canvas.drawRect(left, 0, left + p[2] * scale, getHeight(), paint);
            paint.setColor(Ui.BG);
            canvas.drawRect(left, 0, left + Ui.dp(getContext(), 1), getHeight(), paint);
        }
    }
}
