package com.sidalchemist.v2;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/** The name badge on the case: title, rainbow stripes and power lamp. */
class BadgeView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    BadgeView(Context context) {
        super(context);
        setContentDescription("SID Alchemist V2");
    }

    @Override
    protected void onDraw(Canvas c) {
        float h = getHeight(), dp = getResources().getDisplayMetrics().density;
        paint.setTypeface(Ui.font(getContext()));
        paint.setTextSize(h * 0.92f);
        paint.setColor(Ui.INK);
        c.drawText("SID ALCHEMIST", 2 * dp, h * 0.78f, paint);
        float start = 2 * dp + paint.measureText("SID ALCHEMIST") + 10 * dp;
        float end = getWidth() - 22 * dp;
        float band = h * 0.62f / Ui.STRIPES.length, top = h * 0.2f, slant = h * 0.3f;
        for (int i = 0; i < Ui.STRIPES.length && end - start > slant; i++) {
            float y = top + i * band, lean = slant * (1 - i / (float) Ui.STRIPES.length);
            path.rewind();
            path.moveTo(start + lean, y);
            path.lineTo(end, y);
            path.lineTo(end, y + band * 0.72f);
            path.lineTo(start + lean - slant * 0.72f / Ui.STRIPES.length, y + band * 0.72f);
            path.close();
            paint.setColor(Ui.STRIPES[i]);
            c.drawPath(path, paint);
        }
        paint.setColor(Ui.LED_ON);
        c.drawCircle(getWidth() - 8 * dp, h * 0.5f, 4.5f * dp, paint);
    }
}
