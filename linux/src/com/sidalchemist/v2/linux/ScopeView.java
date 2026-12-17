package com.sidalchemist.v2.linux;

import com.sidalchemist.v2.core.Orchestrator;
import com.sidalchemist.v2.core.Renderer;

import java.awt.*;
import java.awt.geom.Path2D;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.Arrays;
import javax.swing.JComponent;

/** Eight glowing oscilloscopes, one for each SID chip, following the playback position. */
final class ScopeView extends JComponent {
    private static final int SHOWN = 330, SEARCH = 220;

    private final Audio audio;
    private final byte[] window = new byte[(SHOWN + SEARCH) * Orchestrator.CHIPS];
    private final Integer[] order = new Integer[Orchestrator.CHIPS];
    private String[] labels = new String[Orchestrator.CHIPS];
    private RandomAccessFile data;

    ScopeView(Audio audio) {
        this.audio = audio;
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
        repaint();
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
        repaint();
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        if (data != null) {
            try {
                long at = (long) (audio.position() * Renderer.SCOPE_RATE) * Orchestrator.CHIPS;
                Arrays.fill(window, (byte) 0);
                data.seek(Math.min(at, data.length()));
                for (int filled = 0, n; filled < window.length; filled += n) {
                    n = data.read(window, filled, window.length - filled);
                    if (n <= 0) break;
                }
            } catch (IOException e) {
                Arrays.fill(window, (byte) 0);
            }
        }
        Graphics2D g = Ui.smooth(graphics);
        float width = getWidth() / 2f, height = getHeight() / 4f;
        for (int cell = 0; cell < Orchestrator.CHIPS; cell++) {
            int chip = order[cell];
            float left = (cell % 2) * width, top = (cell / 2) * height, middle = top + height / 2;
            g.setColor(Ui.SCREEN_DEEP);
            g.fillRect((int) left + 3, (int) top + 3, (int) width - 6, (int) height - 6);
            int trigger = 0;                                    // hold the wave still on a rising edge
            for (int i = 1; i < SEARCH; i++) {
                if (sample(chip, i - 1) < 0 && sample(chip, i) >= 0) {
                    trigger = i;
                    break;
                }
            }
            Path2D path = new Path2D.Float();
            for (int i = 0; i < SHOWN; i++) {
                float x = left + 8 + i * (width - 16) / SHOWN;
                float y = middle - sample(chip, trigger + i) / 127f * height * 0.42f;
                if (i == 0) path.moveTo(x, y);
                else path.lineTo(x, y);
            }
            Color c = Ui.PARTS[cell];
            g.setColor(new Color(c.getRed(), c.getGreen(), c.getBlue(), 60));
            g.setStroke(new BasicStroke(5, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(path);
            g.setColor(c);
            g.setStroke(new BasicStroke(1.4f));
            g.draw(path);
            g.setColor(new Color(255, 255, 255, 220));
            g.setFont(Ui.pixel(17));
            g.drawString(labels[chip] == null ? "SID " + (cell + 1) : labels[chip], left + 9, top + 18);
        }
        g.dispose();
    }

    private int sample(int chip, int index) {
        return window[index * Orchestrator.CHIPS + chip];
    }
}
