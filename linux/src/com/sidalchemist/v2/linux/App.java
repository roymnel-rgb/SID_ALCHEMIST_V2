package com.sidalchemist.v2.linux;

import com.sidalchemist.v2.core.*;
import com.sidalchemist.v2.core.Renderer;

import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.*;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Locale;
import javax.sound.sampled.LineUnavailableException;
import javax.swing.*;

/** SID Alchemist V2 for the Linux desktop. Same music engine as the Android app. */
public final class App {
    private final JFrame window = new JFrame("SID Alchemist V2");
    private final Audio audio = new Audio();
    private final File work;

    private Song song;
    private String title = "";
    private boolean stale = true, busy, seeking;
    private volatile boolean cancelled;
    private int chipModel = Renderer.MIXED;
    private Style style = Style.SYMPHONY;
    private boolean conductor = true;
    private Downloads downloads;
    private javax.swing.Timer watcher;
    private long watchUntil;

    private final JTextField query = new JTextField();
    private final JLabel songLabel = Ui.screenText(" ", 24);
    private final JTextArea status = new JTextArea("Ready.", 2, 20);
    private final JProgressBar progress = new JProgressBar(0, 1000);
    private final JPanel parts = new JPanel();
    private final Ui.Screen screen = new Ui.Screen();
    private final CardLayout cards = new CardLayout();
    private final JPanel pages = new JPanel(cards);
    private final StageView stage = new StageView(this::changed);
    private final ScopeView scopes = new ScopeView(audio);
    private final JSlider seek = new JSlider(0, 1000, 0);
    private final Ui.Key find = new Ui.Key("Find MIDI online", Ui.Key.SCREEN_KEY, this::search);
    private final Ui.Key open = new Ui.Key("Open a file", Ui.Key.SCREEN_KEY, this::choose);
    private final Ui.Key stageTab = new Ui.Key("SID Stage", Ui.Key.FUNCTION, () -> show("stage"));
    private final Ui.Key scopeTab = new Ui.Key("Scopes", Ui.Key.FUNCTION, () -> show("scopes"));
    private final JComboBox<Style> styles = new JComboBox<>(Style.values());
    private final Ui.Key conduct = new Ui.Key("Conductor", Ui.Key.DARK, this::toggleConductor);
    private final Ui.Key[] chips = new Ui.Key[3];
    private final int[] models = {Renderer.MIXED, 8580, 6581};
    private final Ui.Key create = new Ui.Key("Orchestrate", Ui.Key.BIG, this::orchestrateOrCancel);
    private final Ui.Key play = new Ui.Key("Play", Ui.Key.BIG, this::togglePlay);
    private final Ui.Key saveMp3 = new Ui.Key("Save MP3", Ui.Key.DARK, () -> save(".mp3"));
    private final Ui.Key saveWav = new Ui.Key("Save WAV", Ui.Key.DARK, () -> save(".wav"));

    private App() throws IOException {
        work = Files.createTempDirectory("sidalchemist").toFile();
        // Remove the rendered audio however the app ends.
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            File[] files = work.listFiles();
            if (files != null) for (File f : files) f.delete();
            work.delete();
        }));
    }

    public static void main(String[] args) {
        System.setProperty("awt.useSystemAAFontSettings", "on");
        SwingUtilities.invokeLater(() -> {
            try {
                App app = new App();
                app.build();
                if (args.length > 0) app.load(new File(args[0]));
            } catch (IOException | UnsatisfiedLinkError e) {
                JOptionPane.showMessageDialog(null, "SID Alchemist could not start: " + e.getMessage());
                System.exit(1);
            }
        });
    }

    // ---------------------------------------------------------------- layout
    private void build() {
        JPanel root = new JPanel(new BorderLayout(0, 10));
        root.setBackground(Ui.CASE);
        root.setBorder(BorderFactory.createEmptyBorder(10, 16, 14, 16));
        root.add(new Ui.Badge(), BorderLayout.NORTH);

        // ---- the screen: song and parts on the left, stage or scopes on the right
        query.setFont(Ui.pixel(24));
        query.setOpaque(false);
        query.setForeground(Color.WHITE);
        query.setCaretColor(Color.WHITE);
        query.setBorder(BorderFactory.createMatteBorder(0, 0, 2, 0, Ui.SCREEN_DIM));
        query.addActionListener(e -> search());
        JPanel finder = clear(new BorderLayout(0, 6));
        JPanel entry = clear(new BorderLayout(10, 0));
        entry.add(Ui.screenText("Song and artist:", 22), BorderLayout.WEST);
        entry.add(query);
        finder.add(entry, BorderLayout.NORTH);
        finder.add(row(find, open), BorderLayout.CENTER);
        songLabel.setForeground(Color.WHITE);
        songLabel.setPreferredSize(new Dimension(300, 30));
        finder.add(songLabel, BorderLayout.SOUTH);

        parts.setOpaque(false);
        parts.setLayout(new BoxLayout(parts, BoxLayout.Y_AXIS));
        JPanel top = clear(new BorderLayout());
        top.add(parts, BorderLayout.NORTH);
        JScrollPane scroll = new JScrollPane(top, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        scroll.setBorder(null);
        scroll.getVerticalScrollBar().setUnitIncrement(20);
        // Repaint the whole screen when scrolling, or see-through panels leave trails.
        scroll.getViewport().addChangeListener(e -> screen.repaint());

        JPanel left = clear(new BorderLayout(0, 8));
        left.add(finder, BorderLayout.NORTH);
        left.add(scroll, BorderLayout.CENTER);
        left.setPreferredSize(new Dimension(420, 300));

        pages.setOpaque(false);
        pages.add(stage, "stage");
        pages.add(scopes, "scopes");
        screen.add(left, BorderLayout.WEST);
        screen.add(pages, BorderLayout.CENTER);

        status.setEditable(false);
        status.setFocusable(false);
        status.setOpaque(false);
        status.setLineWrap(true);
        status.setWrapStyleWord(true);
        status.setFont(Ui.pixel(20));
        status.setForeground(Ui.SCREEN_TEXT);
        progress.setBorderPainted(false);
        progress.setBackground(Ui.SCREEN_DEEP);
        progress.setForeground(Color.WHITE);
        progress.setPreferredSize(new Dimension(200, 8));
        JPanel foot = clear(new BorderLayout(0, 4));
        foot.add(status, BorderLayout.CENTER);
        foot.add(progress, BorderLayout.SOUTH);
        screen.add(foot, BorderLayout.SOUTH);
        root.add(screen, BorderLayout.CENTER);

        // ---- the keyboard
        styles.setFont(Ui.pixel(21));
        styles.setBackground(Ui.CASE_LIGHT);
        styles.setForeground(Ui.INK);
        styles.setSelectedItem(style);
        styles.setPreferredSize(new Dimension(420, 40));
        styles.getAccessibleContext().setAccessibleName("Arranger style");
        styles.addActionListener(e -> {
            if (style == styles.getSelectedItem()) return;
            style = (Style) styles.getSelectedItem();
            changed();
            refresh();
        });
        for (int i = 0; i < models.length; i++) {
            final int model = models[i];
            chips[i] = new Ui.Key(model == Renderer.MIXED ? "Mixed chips" : model == 8580 ? "8580 clean"
                    : "6581 gritty", Ui.Key.DARK, () -> {
                chipModel = model;
                changed();
                refresh();
            });
        }
        seek.setOpaque(false);
        seek.getAccessibleContext().setAccessibleName("Playback position");
        seek.addChangeListener(e -> {
            if (seeking || seek.getValueIsAdjusting()) return;
            try {
                audio.seek(seek.getValue() / 1000.0 * audio.length());
            } catch (IOException | LineUnavailableException x) {
                say("Could not play: " + x.getMessage());
            }
            scopes.repaint();
        });

        JPanel options = clear(new BorderLayout(10, 0));
        options.add(styles, BorderLayout.WEST);
        options.add(row(conduct, chips[0], chips[1], chips[2]), BorderLayout.CENTER);
        JPanel transport = clear(new BorderLayout(10, 0));
        create.setPreferredSize(new Dimension(230, 50));
        play.setPreferredSize(new Dimension(120, 50));
        transport.add(row(create, play), BorderLayout.WEST);
        transport.add(seek, BorderLayout.CENTER);
        transport.add(row(stageTab, scopeTab, saveMp3, saveWav), BorderLayout.EAST);
        JPanel keyboard = clear(new GridLayout(2, 1, 0, 8));
        keyboard.add(options);
        keyboard.add(transport);
        root.add(keyboard, BorderLayout.SOUTH);

        root.setTransferHandler(drop());
        window.setContentPane(root);
        window.setIconImage(icon());
        window.setMinimumSize(new Dimension(1100, 700));
        window.setSize(1220, 800);
        window.setLocationRelativeTo(null);
        window.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        window.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent e) {
                cancelled = true;
                audio.stop();
                System.exit(0);
            }
        });

        new javax.swing.Timer(33, e -> tick()).start();
        listParts();
        show("stage");
        refresh();
        window.setVisible(true);
        root.requestFocusInWindow();
    }

    private static Image icon() {
        java.net.URL url = App.class.getResource("/icon.png");
        return url == null ? null : new ImageIcon(url).getImage();
    }

    private static JPanel clear(LayoutManager layout) {
        JPanel p = new JPanel(layout);
        p.setOpaque(false);
        return p;
    }

    private static JPanel row(JComponent... items) {
        JPanel p = clear(new FlowLayout(FlowLayout.LEFT, 0, 0));
        for (int i = 0; i < items.length; i++) {
            if (i > 0) p.add(Box.createHorizontalStrut(8));
            p.add(items[i]);
        }
        return p;
    }

    private void show(String page) {
        cards.show(pages, page);
        stageTab.setSelected(page.equals("stage"));
        stageTab.lamp(page.equals("stage"));
        scopeTab.setSelected(page.equals("scopes"));
        scopeTab.lamp(page.equals("scopes"));
        screen.repaint();
    }

    private void listParts() {
        parts.removeAll();
        if (song == null) {
            for (String line : new String[]{"**** SID ALCHEMIST V2 ****", "8 SID SYSTEM   24 VOICES FREE", " ",
                    "Search for a song, open a .mid file,", "or drop one onto this window.", " ",
                    "Use files for your own listening:", "a free download does not make the",
                    "song yours to share."}) {
                parts.add(Ui.screenText(line, 21));
            }
        } else {
            for (int i = 0; i < song.parts.size(); i++) {
                Song.Part p = song.parts.get(i);
                JCheckBox on = new JCheckBox(String.format(Locale.US, "%s  (%d notes)", p.name, p.notes.size()),
                        !p.muted);
                on.setOpaque(false);
                on.setFont(Ui.pixel(20));
                on.setForeground(Ui.PARTS[i % Ui.PARTS.length]);
                on.setFocusPainted(false);
                on.setEnabled(!busy);
                on.addActionListener(e -> {
                    p.muted = !on.isSelected();
                    stage.repaint();
                    changed();
                });
                Ui.Key sound = new Ui.Key(p.patch.name, Ui.Key.SCREEN_KEY, null);
                sound.setPreferredSize(new Dimension(150, 30));
                sound.setEnabled(!p.drums && !busy);
                sound.addActionListener(e -> {
                    JPopupMenu menu = new JPopupMenu();
                    for (Patch patch : Patch.CHOICES) {
                        menu.add(patch.name).addActionListener(x -> {
                            p.patch = patch;
                            changed();
                            listParts();
                        });
                    }
                    menu.show(sound, 0, sound.getHeight());
                });
                JPanel line = clear(new BorderLayout(8, 0));
                line.setBorder(BorderFactory.createEmptyBorder(3, 0, 3, 14));
                line.add(on, BorderLayout.CENTER);
                line.add(sound, BorderLayout.EAST);
                line.setMaximumSize(new Dimension(Integer.MAX_VALUE, 38));
                parts.add(line);
            }
        }
        parts.revalidate();
        screen.repaint();
    }

    // ---------------------------------------------------------------- finding and opening
    private void search() {
        String q = query.getText().trim();
        if (q.isEmpty()) {
            say("Type a song name first.");
            return;
        }
        File folder = Downloads.folder();
        downloads = new Downloads(folder);
        watchUntil = System.currentTimeMillis() + 15 * 60_000;
        if (watcher == null) watcher = new javax.swing.Timer(1500, e -> checkDownloads());
        watcher.start();
        String url = "https://duckduckgo.com/?q=" + URLEncoder.encode(q + " midi download", StandardCharsets.UTF_8);
        try {
            new ProcessBuilder("xdg-open", url).redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            say("Your web browser is opening. Download a MIDI file and it will load here. Watching " + folder + ".");
        } catch (IOException e) {
            say("Could not open the web browser. Search for \"" + q + " midi\" yourself, then use Open a file.");
        }
    }

    private void checkDownloads() {
        if (System.currentTimeMillis() > watchUntil) {
            watcher.stop();
            return;
        }
        if (busy) return;
        File f = downloads.poll();
        if (f != null) load(f);
    }

    private void choose() {
        FileDialog dialog = new FileDialog(window, "Open a MIDI file", FileDialog.LOAD);
        dialog.setDirectory(Downloads.folder().getPath());
        dialog.setVisible(true);
        if (dialog.getFile() != null) load(new File(dialog.getDirectory(), dialog.getFile()));
    }

    private TransferHandler drop() {
        return new TransferHandler() {
            @Override
            public boolean canImport(TransferSupport s) {
                return !busy && s.isDataFlavorSupported(DataFlavor.javaFileListFlavor);
            }

            @Override
            public boolean importData(TransferSupport s) {
                if (!canImport(s)) return false;
                try {
                    List<?> files = (List<?>) s.getTransferable().getTransferData(DataFlavor.javaFileListFlavor);
                    if (files.isEmpty()) return false;
                    load((File) files.get(0));
                    return true;
                } catch (UnsupportedFlavorException | IOException e) {
                    return false;
                }
            }
        };
    }

    private void load(File file) {
        background("Reading " + file.getName(), () -> {
            Song result = Midi.parse(Downloads.midiBytes(file));
            SwingUtilities.invokeLater(() -> {
                audio.stop();
                song = result;
                title = file.getName().replaceAll("(?i)\\.(mid|midi|kar|rmi|zip)$", "");
                stale = true;
                songLabel.setText(String.format(Locale.US, "%s  (%d:%02d, %d parts)", title,
                        (int) song.duration / 60, (int) song.duration % 60, song.parts.size()));
                stage.setSong(song);
                scopes.clear();
                show("stage");
                progress.setValue(0);
                say("Ready. Press Orchestrate.");
            });
        });
    }

    // ---------------------------------------------------------------- making music
    private void orchestrateOrCancel() {
        if (busy) {
            cancelled = true;
            return;
        }
        audio.stop();
        Song s = song;
        int model = chipModel;
        Style chosen = style;
        boolean build = conductor && chosen != Style.CLASSIC;
        scopes.clear();
        stale = true;
        File wav = wav(), scope = new File(work, "scope.bin");
        background("Playing it through 8 SID chips...", () -> {
            Orchestrator.Result arrangement = Orchestrator.arrange(s, chosen, build);
            if (arrangement.placed == 0) throw new IOException("All parts are switched off");
            boolean done = Renderer.render(arrangement, model, wav, scope, fraction -> {
                SwingUtilities.invokeLater(() -> progress.setValue((int) (fraction * 1000)));
                return !cancelled;
            });
            SwingUtilities.invokeLater(() -> {
                stale = !done;
                if (done) {
                    audio.open(wav);
                    scopes.load(scope, arrangement);
                    show("scopes");
                }
                say(!done ? "Cancelled." : "Done. " + arrangement.placed + " notes on 24 voices"
                        + (arrangement.dropped > 0 ? ", " + arrangement.dropped + " left out in the busiest passages" : "")
                        + ". Press Play.");
            });
        });
    }

    private void toggleConductor() {
        conductor = !conductor;
        changed();
        refresh();
    }

    private void togglePlay() {
        try {
            if (audio.playing()) audio.pause();
            else audio.play();
        } catch (IOException | LineUnavailableException | IllegalArgumentException e) {
            say("Could not play: " + e.getMessage() + ". Saving still works.");
        }
    }

    private void tick() {
        boolean playing = audio.playing();
        String label = playing ? "Pause" : "Play";
        if (!label.equals(play.getText())) {
            play.setText(label);
            play.repaint();
        }
        if (audio.length() > 0 && !seek.getValueIsAdjusting()) {
            seeking = true;
            seek.setValue((int) (audio.position() / audio.length() * 1000));
            seeking = false;
        }
        if (playing && scopes.isShowing()) scopes.repaint();
    }

    private void save(String extension) {
        FileDialog dialog = new FileDialog(window, "Save " + extension.substring(1).toUpperCase(Locale.ROOT),
                FileDialog.SAVE);
        File music = new File(System.getProperty("user.home"), "Music");
        if (music.isDirectory()) dialog.setDirectory(music.getPath());
        dialog.setFile(title + " (8 SID)" + extension);
        dialog.setVisible(true);
        if (dialog.getFile() == null) return;
        String name = dialog.getFile();
        if (!name.toLowerCase(Locale.ROOT).endsWith(extension)) name += extension;
        saveTo(new File(dialog.getDirectory(), name));
    }

    private void saveTo(File target) {
        background("Saving...", () -> {
            if (target.getName().toLowerCase(Locale.ROOT).endsWith(".mp3")) {
                try (OutputStream out = new BufferedOutputStream(new FileOutputStream(target))) {
                    Mp3.fromWav(wav(), out);
                }
            } else {
                Files.copy(wav().toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            SwingUtilities.invokeLater(() -> say("Saved " + target));
        });
    }

    private File wav() {
        return new File(work, "orchestra.wav");
    }

    private void changed() {
        if (song == null || stale) return;
        stale = true;
        audio.stop();
        say("Settings changed. Press Orchestrate again.");
        refresh();
    }

    private void say(String message) {
        status.setText(message);
        screen.repaint();
    }

    private interface Job {
        void run() throws Exception;
    }

    private void background(String message, Job job) {
        if (busy) {
            say("Still working. Wait, or press Cancel.");
            return;
        }
        busy = true;
        cancelled = false;
        say(message);
        refresh();
        Thread worker = new Thread(() -> {
            String error = null;
            try {
                job.run();
            } catch (OutOfMemoryError e) {
                error = "This song is too big for the memory available.";
            } catch (Exception e) {
                error = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            }
            String failed = error;
            // Queued after whatever the job itself queued, so the song is in place.
            SwingUtilities.invokeLater(() -> {
                busy = false;
                if (failed != null) say(failed);
                refresh();
            });
        }, "worker");
        worker.setDaemon(true);
        worker.start();
    }

    private void refresh() {
        boolean ready = !busy && song != null && !stale;
        create.setText(busy ? "Cancel" : "Orchestrate");
        create.setEnabled(busy || song != null);
        find.setEnabled(!busy);
        open.setEnabled(!busy);
        play.setEnabled(ready);
        saveMp3.setEnabled(ready);
        saveWav.setEnabled(ready);
        seek.setEnabled(ready);
        styles.setEnabled(!busy);
        stage.setEnabled(!busy);
        conduct.setEnabled(!busy && style != Style.CLASSIC);
        conduct.lamp(conductor && style != Style.CLASSIC);
        for (int i = 0; i < chips.length; i++) {
            chips[i].setEnabled(!busy);
            chips[i].lamp(models[i] == chipModel);
        }
        screen.setLoading(busy);
        listParts();
    }
}
