package com.sidalchemist.v2;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.widget.LinearLayout;

/** The monitor. While the app is working, its border shows rolling tape-loader stripes. */
class ScreenFrame extends LinearLayout {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private boolean loading;

    ScreenFrame(Context context) {
        super(context);
        setOrientation(VERTICAL);
        setWillNotDraw(false);
        int border = Ui.dp(context, 9);
        setPadding(border + Ui.dp(context, 8), border + Ui.dp(context, 4), border + Ui.dp(context, 8),
                border + Ui.dp(context, 4));
    }

    void setLoading(boolean on) {
        loading = on;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float border = Ui.dp(getContext(), 9), radius = Ui.dp(getContext(), 14);
        rect.set(0, 0, getWidth(), getHeight());
        paint.setColor(Ui.BEZEL);
        c.drawRoundRect(rect, radius, radius, paint);
        if (loading) {
            float band = Ui.dp(getContext(), 11);
            float roll = (System.currentTimeMillis() % 3000) / 3000f * band * Ui.STRIPES.length;
            c.save();
            c.clipRect(border / 3, border / 3, getWidth() - border / 3, getHeight() - border / 3);
            int i = 0;
            for (float y = roll - band * Ui.STRIPES.length; y < getHeight(); y += band, i++) {
                paint.setColor(Ui.STRIPES[i % Ui.STRIPES.length]);
                c.drawRect(0, y, getWidth(), y + band, paint);
            }
            c.restore();
            postInvalidateDelayed(33);
        }
        rect.set(border, border, getWidth() - border, getHeight() - border);
        paint.setColor(Ui.SCREEN);
        c.drawRoundRect(rect, radius / 2, radius / 2, paint);
    }
}
