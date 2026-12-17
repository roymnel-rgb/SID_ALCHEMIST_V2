package com.sidalchemist.v2.linux;

import java.awt.*;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.io.IOException;
import java.io.InputStream;
import javax.swing.*;

/** The look: a beige breadbin case, brown keys and a blue screen, after the Commodore 64. */
final class Ui {
    static final Color CASE = new Color(0xC9BEA6), CASE_LIGHT = new Color(0xDDD3BC), BEZEL = new Color(0x2B2723),
            INK = new Color(0x2A241F), SCREEN = new Color(0x40318D), SCREEN_DEEP = new Color(0x33277A),
            SCREEN_TEXT = new Color(0xC3BAFF), SCREEN_DIM = new Color(0x8F83DC), LEGEND = new Color(0xF4EEDF),
            LED_ON = new Color(0xFF4B3E), LED_OFF = new Color(0x5A2A26);
    static final Color[] STRIPES = {new Color(0xD9463B), new Color(0xE8862F), new Color(0xF0C93E),
            new Color(0x5BAA4A), new Color(0x3F8FD0)};
    static final Color[] PARTS = {new Color(0xFF6B6B), new Color(0xFFB04D), new Color(0xFFE66D),
            new Color(0x7CE38B), new Color(0x5EE0E6), new Color(0x6FA8FF), new Color(0xB58CFF), new Color(0xFF8AD8)};

    private static final Font PIXEL = load();

    private static Font load() {
        try (InputStream in = Ui.class.getResourceAsStream("/vt323.ttf")) {
            if (in != null) return Font.createFont(Font.TRUETYPE_FONT, in);
        } catch (IOException | FontFormatException e) {
            // fall back to a plain monospace face
        }
        return new Font(Font.MONOSPACED, Font.PLAIN, 14);
    }

    static Font pixel(float size) {
        return PIXEL.deriveFont(size);
    }

    static Graphics2D smooth(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        return g2;
    }

    static JLabel screenText(String s, float size) {
        JLabel l = new JLabel(s);
        l.setFont(pixel(size));
        l.setForeground(SCREEN_TEXT);
        return l;
    }

    /** A keycap, or an outlined button on the blue screen. */
    static final class Key extends JButton {
        static final int DARK = 0, FUNCTION = 1, BIG = 2, SCREEN_KEY = 3;
        private final int kind;
        private Boolean lamp;

        Key(String label, int kind, Runnable action) {
            super(label);
            this.kind = kind;
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setOpaque(false);
            setRolloverEnabled(true);
            setFont(kind == SCREEN_KEY ? pixel(18) : new Font(Font.SANS_SERIF, Font.BOLD, kind == BIG ? 18 : 14));
            setPreferredSize(new Dimension(getFontMetrics(getFont()).stringWidth(label) + 46,
                    kind == BIG ? 50 : kind == SCREEN_KEY ? 32 : 40));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            if (action != null) addActionListener(e -> action.run());
        }

        void lamp(Boolean on) {
            lamp = on;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = smooth(g);
            int w = getWidth(), h = getHeight();
            boolean down = isEnabled() && (getModel().isPressed() && getModel().isArmed() || isSelected());
            Color legend;
            if (kind == SCREEN_KEY) {
                g2.setColor(getModel().isRollover() && isEnabled() ? SCREEN : SCREEN_DEEP);
                g2.fillRoundRect(0, 0, w - 1, h - 1, 8, 8);
                g2.setColor(SCREEN_DIM);
                g2.drawRoundRect(0, 0, w - 1, h - 1, 8, 8);
                legend = SCREEN_TEXT;
            } else {
                Color side = kind == FUNCTION ? new Color(0x6C6962) : kind == BIG ? new Color(0x8E261E)
                        : new Color(0x2E2620);
                Color top = kind == FUNCTION ? new Color(0xA9A59B) : kind == BIG ? new Color(0xC8392E)
                        : new Color(0x4E4239);
                if (getModel().isRollover() && isEnabled()) top = top.brighter();
                g2.setColor(side);
                g2.fillRoundRect(0, 0, w, h, 14, 14);
                g2.setColor(top);
                g2.fillRoundRect(3, down ? 5 : 2, w - 6, h - 8, 11, 11);
                legend = kind == FUNCTION ? INK : LEGEND;
            }
            g2.setFont(getFont());
            g2.setColor(isEnabled() ? legend : new Color(legend.getRed(), legend.getGreen(), legend.getBlue(), 100));
            FontMetrics m = g2.getFontMetrics();
            int width = m.stringWidth(getText()) + (lamp == null ? 0 : 15);
            int x = (w - width) / 2, y = (h - m.getHeight()) / 2 + m.getAscent() - (kind == SCREEN_KEY ? 0 : 2);
            if (lamp != null) {
                g2.setColor(lamp ? LED_ON : LED_OFF);
                g2.fillOval(x, h / 2 - 6, 9, 9);
                x += 15;
                g2.setColor(isEnabled() ? legend : new Color(legend.getRed(), legend.getGreen(), legend.getBlue(), 100));
            }
            g2.drawString(getText(), x, y);
            if (isFocusOwner()) {
                g2.setColor(new Color(255, 255, 255, 150));
                g2.drawRoundRect(5, 5, w - 11, h - 13, 8, 8);
            }
            g2.dispose();
        }
    }

    /** The name badge on the case. */
    static final class Badge extends JComponent {
        Badge() {
            setPreferredSize(new Dimension(600, 44));
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = smooth(g);
            float h = getHeight();
            g2.setFont(pixel(h));
            g2.setColor(INK);
            g2.drawString("SID ALCHEMIST", 2, h * 0.78f);
            float start = 14 + g2.getFontMetrics().stringWidth("SID ALCHEMIST"), end = getWidth() - 24;
            float band = h * 0.62f / STRIPES.length, top = h * 0.2f, slant = h * 0.3f;
            for (int i = 0; i < STRIPES.length; i++) {
                float y = top + i * band, lean = slant * (1 - i / (float) STRIPES.length);
                Path2D p = new Path2D.Float();
                p.moveTo(start + lean, y);
                p.lineTo(end, y);
                p.lineTo(end, y + band * 0.72f);
                p.lineTo(start + lean - slant * 0.72f / STRIPES.length, y + band * 0.72f);
                p.closePath();
                g2.setColor(STRIPES[i]);
                g2.fill(p);
            }
            g2.setColor(LED_ON);
            g2.fillOval(getWidth() - 13, (int) h / 2 - 5, 10, 10);
            g2.dispose();
        }
    }

    /** The monitor. While the app is working, its border shows rolling tape-loader stripes. */
    static final class Screen extends JPanel {
        private final Timer roll = new Timer(33, e -> repaint());

        Screen() {
            super(new BorderLayout(16, 8));
            setOpaque(false);
            setBorder(BorderFactory.createEmptyBorder(22, 24, 22, 24));
        }

        void setLoading(boolean on) {
            if (on) roll.start();
            else roll.stop();
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = smooth(g);
            int w = getWidth(), h = getHeight(), border = 11;
            g2.setColor(BEZEL);
            g2.fillRoundRect(0, 0, w, h, 30, 30);
            if (roll.isRunning()) {
                Graphics2D s = (Graphics2D) g2.create();
                s.clip(new RoundRectangle2D.Float(4, 4, w - 8, h - 8, 24, 24));
                int band = 13;
                int offset = (int) ((System.currentTimeMillis() % 3000) * band * STRIPES.length / 3000);
                for (int i = 0, y = offset - band * STRIPES.length; y < h; y += band, i++) {
                    s.setColor(STRIPES[i % STRIPES.length]);
                    s.fillRect(0, y, w, band);
                }
                s.dispose();
            }
            g2.setColor(SCREEN);
            g2.fillRoundRect(border, border, w - 2 * border, h - 2 * border, 14, 14);
            g2.dispose();
        }
    }

    private Ui() {}
}
