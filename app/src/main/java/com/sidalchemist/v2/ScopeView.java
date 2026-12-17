package com.sidalchemist.v2;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.media.MediaPlayer;
import android.view.View;

import com.sidalchemist.v2.core.Orchestrator;
import com.sidalchemist.v2.core.Renderer;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.Arrays;
import java.util.function.Supplier;

/** Eight glowing oscilloscopes, one for each SID chip, following the playback position. */
class ScopeView extends View {
    private static final int SHOWN = 330, SEARCH = 220;         // samples: 30 ms, plus room to trigger

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Supplier<MediaPlayer> player;
    private final float density;
    private final byte[] window = new byte[(SHOWN + SEARCH) * Orchestrator.CHIPS];
    private final Integer[] order = new Integer[Orchestrator.CHIPS];
    private String[] labels = new String[Orchestrator.CHIPS];
    private RandomAccessFile data;

    ScopeView(Context context, Supplier<MediaPlayer> player) {
        super(context);
        this.player = player;
        density = getResources().getDisplayMetrics().density;
        for (int i = 0; i < order.length; i++) order[i] = i;
    }

    void load(File file, Orchestrator.Result arrangement) {
        clear();
        try {
            data = new RandomAccessFile(file, "r");
        } catch (IOException e) {
            data = null;                                        // the scopes simply stay flat
        }
        labels = arrangement.label.clone();
        Arrays.sort(order, (a, b) -> Double.compare(arrangement.pan[a], arrangement.pan[b]));
        invalidate();
    }

    void clear() {
        if (data != null) {
            try {
                data.close();
            } catch (IOException ignored) {
                // nothing to do
            }
            data = null;
        }
        Arrays.fill(window, (byte) 0);
        labels = new String[Orchestrator.CHIPS];
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        boolean playing = false;
        MediaPlayer p = player.get();
        if (p != null && data != null) {
            try {
                playing = p.isPlaying();
                long at = (long) p.getCurrentPosition() * Renderer.SCOPE_RATE / 1000 * Orchestrator.CHIPS;
                Arrays.fill(window, (byte) 0);
                data.seek(Math.min(at, data.length()));
                for (int filled = 0, n; filled < window.length; filled += n) {
                    n = data.read(window, filled, window.length - filled);
                    if (n <= 0) break;
                }
            } catch (IOException | IllegalStateException e) {
                playing = false;
            }
        }
        setKeepScreenOn(playing);
        float width = getWidth() / 2f, height = getHeight() / 4f;
        float gap = 2 * density;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Ui.SCREEN_DEEP);
        for (int cell = 0; cell < Orchestrator.CHIPS; cell++) {
            float x = (cell % 2) * width, y = (cell / 2) * height;
            c.drawRect(x + gap, y + gap, x + width - gap, y + height - gap, paint);
        }
        for (int cell = 0; cell < Orchestrator.CHIPS; cell++) {
            int chip = order[cell];
            float left = (cell % 2) * width, middle = (cell / 2) * height + height / 2;
            int trigger = 0;                                    // hold the wave still on a rising edge
            for (int i = 1; i < SEARCH; i++) {
                if (sample(chip, i - 1) < 0 && sample(chip, i) >= 0) {
                    trigger = i;
                    break;
                }
            }
            path.rewind();
            for (int i = 0; i < SHOWN; i++) {
                float x = left + 4 * density + i * (width - 8 * density) / SHOWN;
                float y = middle - sample(chip, trigger + i) / 127f * height * 0.42f;
                if (i == 0) path.moveTo(x, y);
                else path.lineTo(x, y);
            }
            int colour = StageView.COLOURS[cell];
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(colour);
            paint.setAlpha(60);
            paint.setStrokeWidth(5 * density);                  // glow
            c.drawPath(path, paint);
            paint.setAlpha(255);
            paint.setStrokeWidth(1.4f * density);
            c.drawPath(path, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setTypeface(Ui.font(getContext()));
            paint.setTextSize(15 * density);
            paint.setColor(Color.argb(220, 255, 255, 255));
            String name = labels[chip] == null ? "SID " + (cell + 1) : labels[chip];
            c.drawText(name, left + 6 * density, (cell / 2) * height + 12 * density, paint);
        }
        if (playing) postInvalidateOnAnimation();
    }

    private int sample(int chip, int index) {
        return window[index * Orchestrator.CHIPS + chip];
    }
}
