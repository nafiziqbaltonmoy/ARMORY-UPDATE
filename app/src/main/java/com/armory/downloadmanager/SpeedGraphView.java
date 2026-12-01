package com.armory.downloadmanager;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/** Speed over the last 60 seconds. */
final class SpeedGraphView extends View {
    private final long[] samples = new long[60];
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    SpeedGraphView(Context context) {
        super(context);
        setContentDescription("Graph of download speed over the last 60 seconds");
    }

    void add(long value) {
        System.arraycopy(samples, 1, samples, 0, samples.length - 1);
        samples[samples.length - 1] = value;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        long max = 1;
        for (long s : samples) max = Math.max(max, s);
        float inset = Ui.dp(getContext(), 3);
        float width = getWidth() - 2 * inset;
        float height = getHeight() - 2 * inset;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Ui.dp(getContext(), 1));
        paint.setColor(Ui.TRACK);
        canvas.drawLine(0, getHeight() / 2f, getWidth(), getHeight() / 2f, paint);
        path.reset();
        for (int i = 0; i < samples.length; i++) {
            float x = inset + width * i / (samples.length - 1);
            float y = inset + height - height * samples[i] / max;
            if (i == 0) path.moveTo(x, y);
            else path.lineTo(x, y);
        }
        paint.setStrokeWidth(Ui.dp(getContext(), 3));
        paint.setColor(Ui.ACCENT);
        canvas.drawPath(path, paint);
    }
}
