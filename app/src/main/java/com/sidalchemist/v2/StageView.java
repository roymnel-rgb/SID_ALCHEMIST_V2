package com.sidalchemist.v2;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;

import com.sidalchemist.v2.core.Song;

/** The orchestra seen from above: drag an instrument to move it left, right, near or far. */
class StageView extends View {
    static final int[] COLOURS = {0xFFFF6B6B, 0xFFFFB04D, 0xFFFFE66D, 0xFF7CE38B, 0xFF5EE0E6, 0xFF6FA8FF,
            0xFFB58CFF, 0xFFFF8AD8};

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Runnable moved;
    private final float density;
    private Song song;
    private Song.Part held;
    private boolean dragged;

    StageView(Context context, Runnable moved) {
        super(context);
        this.moved = moved;
        density = getResources().getDisplayMetrics().density;
    }

    void setSong(Song song) {
        this.song = song;
        held = null;
        invalidate();
    }

    private float screenX(double x) {
        float margin = 34 * density;
        return (float) (margin + (x + 1) / 2 * (getWidth() - 2 * margin));
    }

    private float screenY(double depth) {
        float top = 24 * density, bottom = getHeight() - 52 * density;
        return (float) (bottom - depth * (bottom - top));
    }

    @Override
    protected void onDraw(Canvas c) {
        paint.setStyle(Paint.Style.FILL);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(12 * density);
        paint.setTypeface(Ui.font(getContext()));
        paint.setTextSize(16 * density);
        paint.setColor(Ui.SCREEN_DIM);
        float middle = getWidth() / 2f;
        c.drawText(song == null ? "Load a song to seat your orchestra" : "back of the hall", middle, 12 * density, paint);
        c.drawText("▲ you are here", middle, getHeight() - 6 * density, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(density);
        paint.setColor(Color.argb(80, 195, 186, 255));
        for (int ring = 1; ring <= 3; ring++) {
            float radius = ring * (getHeight() - 40 * density) / 3;
            c.drawCircle(middle, getHeight() - 20 * density, radius, paint);
        }
        paint.setStyle(Paint.Style.FILL);
        if (song == null) return;
        for (int i = 0; i < song.parts.size(); i++) {
            Song.Part p = song.parts.get(i);
            float x = screenX(p.x), y = screenY(p.depth);
            paint.setColor(COLOURS[i % COLOURS.length]);
            paint.setAlpha(p.muted ? 60 : 255);
            c.drawCircle(x, y, (p == held ? 22 : 17) * density, paint);
            paint.setColor(0xFFFFFFFF);
            paint.setAlpha(p.muted ? 90 : 255);
            String name = p.name.length() > 14 ? p.name.substring(0, 13) + "…" : p.name;
            c.drawText(name, x, y + 31 * density, paint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (song == null || !isEnabled()) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                held = null;
                dragged = false;
                double best = 34 * density;
                for (Song.Part p : song.parts) {
                    double d = Math.hypot(e.getX() - screenX(p.x), e.getY() - screenY(p.depth));
                    if (d < best) {
                        best = d;
                        held = p;
                    }
                }
                break;
            case MotionEvent.ACTION_MOVE:
                if (held == null) break;
                float margin = 34 * density;
                float top = 24 * density, bottom = getHeight() - 52 * density;
                held.x = Math.max(-1, Math.min(1, (e.getX() - margin) / (getWidth() - 2 * margin) * 2 - 1));
                held.depth = Math.max(0, Math.min(1, (bottom - e.getY()) / (bottom - top)));
                dragged = true;
                break;
            default:
                if (dragged) moved.run();
                held = null;
                dragged = false;
        }
        invalidate();
        return true;
    }
}
