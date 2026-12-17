package com.sidalchemist.v2;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;

import com.sidalchemist.v2.core.Midi;
import com.sidalchemist.v2.core.Mp3;
import com.sidalchemist.v2.core.Orchestrator;
import com.sidalchemist.v2.core.Patch;
import com.sidalchemist.v2.core.Renderer;
import com.sidalchemist.v2.core.Song;
import com.sidalchemist.v2.core.Style;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final int OPEN = 1, SEARCH = 2, SAVE_MP3 = 3, SAVE_WAV = 4;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());

    private Song song;
    private String title = "";
    private boolean stale = true;               // the rendered WAV does not match the settings
    private volatile boolean cancelled;
    private boolean busy;
    private int chipModel = Renderer.MIXED;
    private Style style = Style.SYMPHONY;
    private boolean conductor = true;
    private MediaPlayer player;

    private EditText query;
    private TextView status, songLabel;
    private ProgressBar progress;
    private LinearLayout parts;
    private View partsPage;
    private StageView stage;
    private ScopeView scopes;
    private Button[] tabs;
    private Spinner styles;
    private LinearLayout chips;
    private ScreenFrame monitor;
    private Button create, play, saveMp3, saveWav, cancel, find, open, conduct;
    private SeekBar seek;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        setContentView(build());
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        refresh();
        if (saved == null) handle(getIntent());
        if (saved == null && getResources().getBoolean(R.bool.demo_hook)) demo();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handle(intent);
    }

    /** Only in screenshot builds: loads demo.mid and shows the requested page. */
    private void demo() {
        int page = getIntent().getIntExtra("page", -1);
        if (page < 0) return;
        File file = new File(getFilesDir(), "demo.mid");
        background("Reading demo", () -> {
            try (InputStream in = new FileInputStream(file)) {
                loaded(Midi.parse(readAll(in)), "He's a Demo");
            }
        });
        ui.postDelayed(() -> {
            if (page > 0) {
                orchestrate();
                ui.postDelayed(() -> {
                    show(page == 3 ? 0 : page);
                    if (page == 2) togglePlay();
                }, 25000);
            }
        }, 2000);
    }

    private void handle(Intent intent) {
        if (intent != null && Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) {
            load(intent.getData());
        }
    }

    // ---------------------------------------------------------------- layout
    private View build() {
        LinearLayout root = column();
        root.setFitsSystemWindows(true);
        root.setBackgroundColor(Ui.CASE);
        root.setFocusableInTouchMode(true);     // no keyboard until the search box is tapped
        root.setPadding(dp(10), dp(6), dp(10), dp(8));
        root.addView(new BadgeView(this), new LinearLayout.LayoutParams(-1, dp(36)));

        // ---- the screen
        ScreenFrame screen = new ScreenFrame(this);
        monitor = screen;
        LinearLayout.LayoutParams fill = new LinearLayout.LayoutParams(-1, 0, 1);
        fill.topMargin = dp(6);
        root.addView(screen, fill);

        query = new EditText(this);
        query.setHint("Song and artist");
        query.setTypeface(Ui.font(this));
        query.setTextSize(22);
        query.setTextColor(Color.WHITE);
        query.setHintTextColor(Ui.SCREEN_DIM);
        query.setBackgroundTintList(ColorStateList.valueOf(Ui.SCREEN_DIM));
        query.setSingleLine(true);
        query.setInputType(InputType.TYPE_CLASS_TEXT);
        query.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        query.setOnEditorActionListener((v, action, event) -> {
            search();
            return true;
        });
        screen.addView(query);
        find = Ui.screenButton(this, "Find MIDI online", v -> search());
        open = Ui.screenButton(this, "Open a file", v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");                       // providers disagree about MIDI's MIME type
            startActivityForResult(i, OPEN);
        });
        screen.addView(row(36, find, open));

        songLabel = Ui.screenText(this, "", 19);
        songLabel.setTextColor(Color.WHITE);
        songLabel.setSingleLine(true);
        songLabel.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        songLabel.setPadding(0, dp(4), 0, dp(2));
        screen.addView(songLabel);

        parts = column();
        ScrollView scroll = new ScrollView(this);
        scroll.addView(parts);
        partsPage = scroll;
        stage = new StageView(this, this::changed);
        scopes = new ScopeView(this, () -> player);
        FrameLayout pages = new FrameLayout(this);
        pages.addView(partsPage);
        pages.addView(stage);
        pages.addView(scopes);
        screen.addView(pages, new LinearLayout.LayoutParams(-1, 0, 1));

        status = Ui.screenText(this, "Ready.", 18);
        status.setMinLines(2);
        status.setMaxLines(3);
        screen.addView(status);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(1000);
        progress.setProgressTintList(ColorStateList.valueOf(Color.WHITE));
        progress.setProgressBackgroundTintList(ColorStateList.valueOf(Ui.SCREEN_DIM));
        screen.addView(progress, new LinearLayout.LayoutParams(-1, dp(8)));

        // ---- the keyboard
        tabs = new Button[]{Ui.functionKey(this, "Parts", v -> show(0)),
                Ui.functionKey(this, "SID Stage", v -> show(1)), Ui.functionKey(this, "Scopes", v -> show(2))};
        root.addView(spaced(row(38, tabs)));

        styles = new Spinner(this);
        styles.setAdapter(styleAdapter());
        GradientDrawable field = Ui.box(this, Ui.CASE_LIGHT, 7);
        field.setStroke(dp(1), 0x55000000);
        styles.setBackground(field);
        styles.setPopupBackgroundDrawable(Ui.box(this, Ui.SCREEN_DEEP, 8));
        styles.setContentDescription("Arranger style");
        styles.setSelection(style.ordinal());
        styles.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> list, View v, int position, long id) {
                if (style == Style.values()[position]) return;
                style = Style.values()[position];
                changed();
                refresh();
            }

            @Override
            public void onNothingSelected(AdapterView<?> list) {
            }
        });
        conduct = Ui.key(this, "Conductor", v -> {
            conductor = !conductor;
            changed();
            refresh();
        });
        LinearLayout arranging = new LinearLayout(this);
        arranging.addView(styles, new LinearLayout.LayoutParams(0, dp(46), 1));
        LinearLayout.LayoutParams beside = new LinearLayout.LayoutParams(dp(124), dp(46));
        beside.leftMargin = dp(6);
        arranging.addView(conduct, beside);
        root.addView(spaced(arranging));

        final int[] models = {Renderer.MIXED, 8580, 6581};
        final Button[] choice = new Button[models.length];
        for (int i = 0; i < models.length; i++) {
            final int model = models[i];
            choice[i] = Ui.key(this, model == Renderer.MIXED ? "Mixed chips" : model == 8580 ? "8580 clean"
                    : "6581 gritty", v -> {
                chipModel = model;
                for (int k = 0; k < choice.length; k++) Ui.lamp(choice[k], models[k] == model);
                changed();
            });
            Ui.lamp(choice[i], model == chipModel);
        }
        chips = row(38, choice);
        root.addView(spaced(chips));

        create = Ui.bigKey(this, "Orchestrate", v -> orchestrate());
        cancel = Ui.bigKey(this, "Cancel", v -> cancelled = true);
        play = Ui.key(this, "Play", v -> togglePlay());
        play.setTextSize(19);
        LinearLayout transport = new LinearLayout(this);
        transport.addView(create, new LinearLayout.LayoutParams(0, dp(52), 2));
        transport.addView(cancel, new LinearLayout.LayoutParams(0, dp(52), 2));
        transport.addView(play, new LinearLayout.LayoutParams(0, dp(52), 1));
        root.addView(spaced(transport));
        seek = new SeekBar(this);
        seek.setProgressTintList(ColorStateList.valueOf(Ui.INK));
        seek.setThumbTintList(ColorStateList.valueOf(Ui.LED_ON));
        seek.setProgressBackgroundTintList(ColorStateList.valueOf(Ui.INK));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                if (fromUser && player != null) {
                    player.seekTo(value);
                    scopes.invalidate();
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
            }
        });
        root.addView(spaced(seek));
        saveMp3 = Ui.key(this, "Save MP3", v -> save(SAVE_MP3, "audio/mpeg", ".mp3"));
        saveWav = Ui.key(this, "Save WAV", v -> save(SAVE_WAV, "audio/wav", ".wav"));
        root.addView(spaced(row(40, saveMp3, saveWav)));
        show(0);
        return root;
    }

    private ArrayAdapter<Style> styleAdapter() {
        return new ArrayAdapter<Style>(this, 0, Style.values()) {
            @Override
            public View getView(int position, View reuse, android.view.ViewGroup parent) {
                TextView t = Ui.screenText(MainActivity.this, Style.values()[position].label + "  \u25BE", 20);
                t.setTextColor(Ui.INK);
                t.setSingleLine(true);
                t.setGravity(Gravity.CENTER_VERTICAL);
                t.setPadding(dp(12), 0, dp(6), 0);
                t.setLayoutParams(new android.view.ViewGroup.LayoutParams(-1, -1));
                return t;
            }

            @Override
            public View getDropDownView(int position, View reuse, android.view.ViewGroup parent) {
                Style s = Style.values()[position];
                LinearLayout item = column();
                item.setPadding(dp(14), dp(8), dp(14), dp(8));
                TextView name = Ui.screenText(MainActivity.this, s.label, 22);
                name.setTextColor(Color.WHITE);
                item.addView(name);
                item.addView(Ui.screenText(MainActivity.this, s.hint, 17));
                return item;
            }
        };
    }

    private void show(int page) {
        View[] pages = {partsPage, stage, scopes};
        for (int i = 0; i < pages.length; i++) {
            pages[i].setVisibility(i == page ? View.VISIBLE : View.GONE);
            tabs[i].setSelected(i == page);
            Ui.lamp(tabs[i], i == page);
        }
    }

    private void listParts() {
        parts.removeAllViews();
        if (song == null) {
            TextView boot = Ui.screenText(this, "**** SID ALCHEMIST V2 ****\n8 SID SYSTEM   24 VOICES FREE", 19);
            boot.setGravity(Gravity.CENTER_HORIZONTAL);
            boot.setPadding(0, dp(14), 0, dp(14));
            parts.addView(boot);
            parts.addView(Ui.screenText(this, "Search for a song, or open a .mid file you already have.\n\n"
                    + "Use files for your own listening: a free download does not make the song yours to share.", 18));
            return;
        }
        for (int i = 0; i < song.parts.size(); i++) {
            Song.Part p = song.parts.get(i);
            CheckBox on = new CheckBox(this);
            on.setText(String.format(Locale.US, "%s\n%d notes", p.name, p.notes.size()));
            on.setTypeface(Ui.font(this));
            on.setTextSize(18);
            on.setTextColor(Color.WHITE);
            on.setButtonTintList(ColorStateList.valueOf(StageView.COLOURS[i % StageView.COLOURS.length]));
            on.setChecked(!p.muted);
            on.setOnCheckedChangeListener((b, checked) -> {
                p.muted = !checked;
                stage.invalidate();
                changed();
            });
            Button sound = Ui.screenButton(this, p.patch.name, null);
            sound.setClickable(!p.drums);
            if (!p.drums) sound.setOnClickListener(v -> {
                String[] names = new String[Patch.CHOICES.length];
                for (int k = 0; k < names.length; k++) names[k] = Patch.CHOICES[k].name;
                new AlertDialog.Builder(this).setTitle(p.name).setItems(names, (d, which) -> {
                    p.patch = Patch.CHOICES[which];
                    sound.setText(p.patch.name);
                    changed();
                }).show();
            });
            else sound.setAlpha(0.55f);
            LinearLayout line = new LinearLayout(this);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setPadding(0, dp(3), 0, dp(3));
            line.addView(on, new LinearLayout.LayoutParams(0, -2, 1));
            line.addView(sound, new LinearLayout.LayoutParams(dp(132), dp(36)));
            parts.addView(line);
        }
    }

    // ---------------------------------------------------------------- actions
    private void search() {
        String q = query.getText().toString().trim();
        if (q.isEmpty()) {
            status.setText("Type a song name first.");
            return;
        }
        startActivityForResult(new Intent(this, SearchActivity.class).putExtra(SearchActivity.QUERY, q), SEARCH);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null) return;
        if (request == OPEN) {
            load(data.getData());
        } else if (request == SEARCH) {
            File f = new File(getCacheDir(), SearchActivity.DOWNLOAD);
            String name = data.getStringExtra(SearchActivity.NAME);
            background("Reading " + name, () -> {
                try (InputStream in = new FileInputStream(f)) {
                    loaded(Midi.parse(readAll(in)), name);
                }
            });
        } else if (request == SAVE_MP3 || request == SAVE_WAV) {
            Uri target = data.getData();
            background("Saving…", () -> {
                try (OutputStream out = getContentResolver().openOutputStream(target, "wt")) {
                    if (out == null) throw new IOException("Could not open that location");
                    if (request == SAVE_MP3) {
                        Mp3.fromWav(wav(), out);
                    } else {
                        try (InputStream in = new FileInputStream(wav())) {
                            copy(in, out);
                        }
                    }
                }
                ui.post(() -> status.setText("Saved."));
            });
        }
    }

    private void load(Uri uri) {
        String name = displayName(uri);
        background("Reading " + name, () -> {
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("Could not open the file");
                loaded(Midi.parse(readAll(in)), name);
            }
        });
    }

    private void loaded(Song result, String name) {
        ui.post(() -> {
            stopPlayer();
            song = result;
            title = name.replaceAll("(?i)\\.(mid|midi|kar|rmi|zip)$", "");
            stale = true;
            songLabel.setText(String.format(Locale.US, "%s  (%d:%02d, %d parts)", title,
                    (int) song.duration / 60, (int) song.duration % 60, song.parts.size()));
            listParts();
            stage.setSong(song);
            scopes.clear();
            show(0);
            status.setText("Ready. Press Orchestrate.");
            progress.setProgress(0);
        });
    }

    private void orchestrate() {
        stopPlayer();
        Song s = song;
        int model = chipModel;
        Style chosen = style;
        boolean build = conductor && chosen != Style.CLASSIC;
        scopes.clear();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        stale = true;
        background("Playing it through 8 SID chips…", () -> {
            Orchestrator.Result arrangement = Orchestrator.arrange(s, chosen, build);
            if (arrangement.placed == 0) throw new IOException("All parts are switched off");
            boolean done = Renderer.render(arrangement, model, wav(), scope(), fraction -> {
                ui.post(() -> progress.setProgress((int) (fraction * 1000)));
                return !cancelled;
            });
            ui.post(() -> {
                stale = !done;
                if (done) scopes.load(scope(), arrangement);
                status.setText(!done ? "Cancelled." : "Done. " + arrangement.placed + " notes on 24 voices"
                        + (arrangement.dropped > 0 ? ", " + arrangement.dropped + " left out in the busiest passages" : "")
                        + ". Press Play.");
            });
        });
    }

    private void togglePlay() {
        if (player != null && player.isPlaying()) {
            player.pause();
            play.setText("Play");
            return;
        }
        try {
            if (player == null) {
                player = new MediaPlayer();
                player.setDataSource(wav().getPath());
                player.prepare();
                player.setOnCompletionListener(p -> play.setText("Play"));
                seek.setMax(player.getDuration());
            }
            player.start();
            play.setText("Pause");
            scopes.invalidate();
            tick();
        } catch (IOException | IllegalStateException e) {
            stopPlayer();
            status.setText("Could not play: " + e.getMessage());
        }
    }

    private void tick() {
        if (player == null || !player.isPlaying()) return;
        seek.setProgress(player.getCurrentPosition());
        ui.postDelayed(this::tick, 250);
    }

    private void stopPlayer() {
        if (player != null) {
            player.release();
            player = null;
        }
        if (play != null) play.setText("Play");
        if (seek != null) seek.setProgress(0);
    }

    private void save(int request, String mime, String extension) {
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType(mime);
        i.putExtra(Intent.EXTRA_TITLE, title + " (8 SID)" + extension);
        startActivityForResult(i, request);
    }

    private void changed() {
        if (song == null || stale) return;
        stale = true;
        stopPlayer();
        status.setText("Settings changed. Press Orchestrate again.");
        refresh();
    }

    // ---------------------------------------------------------------- plumbing
    private interface Job {
        void run() throws Exception;
    }

    private void background(String message, Job job) {
        if (busy) {
            status.setText("Still working. Wait, or press Cancel.");
            return;
        }
        busy = true;
        cancelled = false;
        status.setText(message);
        refresh();
        worker.execute(() -> {
            String error = null;
            try {
                job.run();
            } catch (OutOfMemoryError e) {
                error = "This song is too big for the phone's memory.";
            } catch (Exception e) {
                error = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            }
            String failed = error;
            ui.post(() -> {
                busy = false;
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                if (failed != null) status.setText(failed);
                refresh();
            });
        });
    }

    private void refresh() {
        if (parts.getChildCount() == 0) listParts();
        boolean ready = !busy && song != null && !stale;
        create.setEnabled(!busy && song != null);
        create.setVisibility(busy ? View.GONE : View.VISIBLE);
        cancel.setVisibility(busy ? View.VISIBLE : View.GONE);
        monitor.setLoading(busy);
        find.setEnabled(!busy);
        open.setEnabled(!busy);
        cancel.setEnabled(busy);
        play.setEnabled(ready);
        saveMp3.setEnabled(ready);
        saveWav.setEnabled(ready);
        seek.setEnabled(ready);
        enable(chips, !busy);                   // settings must not change under a running render
        styles.setEnabled(!busy);
        stage.setEnabled(!busy);
        conduct.setEnabled(!busy && style != Style.CLASSIC);
        Ui.lamp(conduct, conductor && style != Style.CLASSIC);
        enable(parts, !busy);
    }

    private static void enable(View view, boolean on) {
        view.setEnabled(on);
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) enable(group.getChildAt(i), on);
        }
    }

    private File scope() {
        return new File(getCacheDir(), "scope.bin");
    }

    private File wav() {
        return new File(getCacheDir(), "orchestra.wav");
    }

    private String displayName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) return c.getString(0);
        } catch (RuntimeException ignored) {
            // some providers cannot be queried; fall back to the address
        }
        String last = uri.getLastPathSegment();
        return last == null ? "song" : last;
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[16384];
        for (int n; (n = in.read(buffer)) > 0; ) {
            out.write(buffer, 0, n);
            if (out.size() > Midi.MAX_BYTES) throw new IOException("That file is too large to be a MIDI song");
        }
        return out.toByteArray();
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[65536];
        for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
    }

    @Override
    protected void onDestroy() {
        cancelled = true;
        worker.shutdown();
        stopPlayer();
        super.onDestroy();
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private LinearLayout row(int height, View... views) {
        LinearLayout l = new LinearLayout(this);
        for (int i = 0; i < views.length; i++) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(height), 1);
            if (i > 0) p.leftMargin = dp(6);
            l.addView(views[i], p);
        }
        return l;
    }

    private View spaced(View v) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(6);
        v.setLayoutParams(p);
        return v;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
