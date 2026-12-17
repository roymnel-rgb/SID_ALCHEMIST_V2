package com.sidalchemist.v2.linux;

import com.sidalchemist.v2.core.Song;

import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import javax.swing.JComponent;

/** The orchestra seen from above: drag an instrument to move it left, right, near or far. */
final class StageView extends JComponent {
    private Song song;
    private Song.Part held;
    private boolean dragged;

    StageView(Runnable moved) {
        MouseAdapter mouse = new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                held = null;
                dragged = false;
                if (song == null || !isEnabled()) return;
                double best = 30;
                for (Song.Part p : song.parts) {
                    double d = Math.hypot(e.getX() - screenX(p.x), e.getY() - screenY(p.depth));
                    if (d < best) {
                        best = d;
                        held = p;
                    }
                }
                repaint();
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                if (held == null || !isEnabled()) return;
                held.x = Math.max(-1, Math.min(1, (e.getX() - 50.0) / (getWidth() - 100) * 2 - 1));
                double top = 30, bottom = getHeight() - 60;
                held.depth = Math.max(0, Math.min(1, (bottom - e.getY()) / (bottom - top)));
                dragged = true;
                repaint();
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (dragged) moved.run();
                held = null;
                dragged = false;
                repaint();
            }
        };
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
    }

    void setSong(Song song) {
        this.song = song;
        held = null;
        repaint();
    }

    private double screenX(double x) {
        return 50 + (x + 1) / 2 * (getWidth() - 100);
    }

    private double screenY(double depth) {
        double top = 30, bottom = getHeight() - 60;
        return bottom - depth * (bottom - top);
    }

    private static void centred(Graphics2D g, String s, double x, double y) {
        g.drawString(s, (float) (x - g.getFontMetrics().stringWidth(s) / 2.0), (float) y);
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        Graphics2D g = Ui.smooth(graphics);
        double middle = getWidth() / 2.0;
        g.setFont(Ui.pixel(18));
        g.setColor(Ui.SCREEN_DIM);
        centred(g, song == null ? "Load a song to seat your orchestra" : "back of the hall", middle, 16);
        centred(g, "you are here", middle, getHeight() - 8);
        g.setColor(new Color(195, 186, 255, 70));
        for (int ring = 1; ring <= 3; ring++) {
            int r = ring * (getHeight() - 50) / 3;
            g.drawArc((int) middle - r, getHeight() - 26 - r, 2 * r, 2 * r, 0, 180);
        }
        if (song != null) {
            for (int i = 0; i < song.parts.size(); i++) {
                Song.Part p = song.parts.get(i);
                double x = screenX(p.x), y = screenY(p.depth);
                Color c = Ui.PARTS[i % Ui.PARTS.length];
                g.setColor(p.muted ? new Color(c.getRed(), c.getGreen(), c.getBlue(), 60) : c);
                int r = p == held ? 21 : 16;
                g.fillOval((int) x - r, (int) y - r, 2 * r, 2 * r);
                g.setColor(p.muted ? new Color(255, 255, 255, 90) : Color.WHITE);
                centred(g, p.name.length() > 18 ? p.name.substring(0, 17) + "…" : p.name, x, y + 31);
            }
        }
        g.dispose();
    }
}
