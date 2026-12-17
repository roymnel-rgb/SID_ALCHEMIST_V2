import com.sidalchemist.v2.core.*;
import java.io.*;
import java.util.*;

/** Runs the whole pipeline on a computer: MIDI bytes -> 8 SID chips -> WAV -> MP3. */
public class CoreTest {
    static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
        System.out.println("ok  " + what);
    }

    static void var(ByteArrayOutputStream o, long v) {
        int shift = 21;
        while (shift > 0 && (v >> shift) == 0) shift -= 7;
        for (; shift > 0; shift -= 7) o.write((int) ((v >> shift) & 0x7F) | 0x80);
        o.write((int) (v & 0x7F));
    }

    static void chunk(ByteArrayOutputStream o, String id, byte[] body) throws IOException {
        o.write(id.getBytes());
        new DataOutputStream(o).writeInt(body.length);
        o.write(body);
    }

    /** events: {tick, status, a, b} in time order */
    static byte[] track(List<int[]> events) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        int last = 0;
        for (int[] e : events) {
            var(o, e[0] - last);
            last = e[0];
            o.write(e[1]);
            o.write(e[2]);
            if ((e[1] & 0xF0) != 0xC0) o.write(e[3]);
        }
        var(o, 0);
        o.write(0xFF); o.write(0x2F); o.write(0);
        return o.toByteArray();
    }

    static byte[] demo() throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        chunk(o, "MThd", new byte[]{0, 1, 0, 5, 1, (byte) 0xE0});
        int[][] chords = {{60, 64, 67}, {57, 60, 64}, {65, 69, 72}, {67, 71, 74}};
        int[] programs = {73, 48, 33, 61};
        for (int part = 0; part < 4; part++) {
            List<int[]> ev = new ArrayList<>();
            ev.add(new int[]{0, 0xC0 | part, programs[part], 0});
            for (int bar = 0; bar < 4; bar++) {
                int t = bar * 1920;
                int[] c = chords[bar];
                if (part == 0) for (int i = 0; i < 4; i++) {
                    ev.add(new int[]{t + i * 480, 0x90, c[i % 3] + 12, 100});
                    ev.add(new int[]{t + i * 480 + 460, 0x80, c[i % 3] + 12, 0});
                } else {
                    int[] notes = part == 2 ? new int[]{c[0] - 24} : c;
                    for (int n : notes) ev.add(new int[]{t, 0x90 | part, n, 80});
                    for (int n : notes) ev.add(new int[]{t + 1900, 0x80 | part, n, 0});
                }
            }
            chunk(o, "MTrk", track(ev));
        }
        List<int[]> drums = new ArrayList<>();
        for (int i = 0; i < 32; i++) {
            int key = i % 4 == 0 ? 36 : i % 4 == 2 ? 38 : 42;
            drums.add(new int[]{i * 240, 0x99, key, 100});
            drums.add(new int[]{i * 240 + 100, 0x89, key, 0});
        }
        chunk(o, "MTrk", track(drums));
        return o.toByteArray();
    }

    static double[] rms(File wav) throws IOException {
        byte[] b = java.nio.file.Files.readAllBytes(wav.toPath());
        double l = 0, r = 0;
        int frames = (b.length - 44) / 4;
        for (int i = 0; i < frames; i++) {
            short a = (short) ((b[44 + 4 * i] & 255) | b[45 + 4 * i] << 8);
            short c = (short) ((b[46 + 4 * i] & 255) | b[47 + 4 * i] << 8);
            l += (double) a * a;
            r += (double) c * c;
        }
        return new double[]{Math.sqrt(l / frames), Math.sqrt(r / frames), frames / 44100.0};
    }

    /** Strength of one frequency in the left channel between 0.1 and 0.9 s (Goertzel). */
    static double tone(byte[] wav, double hz) {
        double k = 2 * Math.cos(2 * Math.PI * hz / 44100), a = 0, b = 0;
        for (int i = 4410; i < 39690; i++) {
            double x = (short) ((wav[44 + 4 * i] & 255) | wav[45 + 4 * i] << 8) + k * a - b;
            b = a;
            a = x;
        }
        return Math.sqrt(Math.max(0, a * a + b * b - k * a * b));
    }

    public static void main(String[] args) throws Exception {
        File dir = new File(args[0]);
        Song song = Midi.parse(args.length > 1 ? java.nio.file.Files.readAllBytes(new File(args[1]).toPath()) : demo());
        check(song.parts.size() == 5, "five parts read");
        check(Math.abs(song.duration - 8) < 0.1, "tempo and length");
        Orchestrator.Result r = Orchestrator.arrange(song);
        check(r.dropped == 0 && r.placed > 60 && r.doubled > 10, "all notes placed and thickened: "
                + r.placed + " placed, " + r.doubled + " doubled");
        for (int model : new int[]{8580, 6581}) {
            File wav = new File(dir, "demo" + model + ".wav");
            long t0 = System.nanoTime();
            check(Renderer.render(r, model, wav, null), "rendered " + model);
            double[] level = rms(wav);
            System.out.printf("    %.1f s of audio in %.1f s, rms %.0f / %.0f%n", level[2], (System.nanoTime() - t0) / 1e9, level[0], level[1]);
            check(level[0] > 800 && level[1] > 800 && Math.abs(level[2] - 10.5) < 0.2, "audible stereo");
        }
        File mp3 = new File(dir, "demo.mp3");
        try (OutputStream o = new FileOutputStream(mp3)) {
            Mp3.fromWav(new File(dir, "demo8580.wav"), o);
        }
        check(mp3.length() > 300_000, "MP3 written: " + mp3.length() + " bytes");
        // Every style, with and without the Conductor, with mixed chips and oscilloscope data.
        for (Style style : Style.values()) {
            for (boolean conductor : new boolean[]{false, true}) {
                Orchestrator.Result a = Orchestrator.arrange(song, style, conductor);
                File wav = new File(dir, style.name() + (conductor ? "-c" : "") + ".wav");
                File scope = new File(dir, "scope.bin");
                Renderer.render(a, Renderer.MIXED, wav, scope, null);
                double[] level = rms(wav);
                double frames = (wav.length() - 44) / 4.0;
                check(level[0] > 500 && level[1] > 500
                                && Math.abs(scope.length() - frames / 4 * Orchestrator.CHIPS) < 64,
                        String.format("%s conductor=%b: %d placed, %d extra, %d dropped, rms %.0f/%.0f",
                                style, conductor, a.placed, a.doubled, a.dropped, level[0], level[1]));
            }
        }
        // Moving every instrument to one side of the stage must move the sound there.
        Song moved = Midi.parse(demo());
        for (Song.Part p : moved.parts) p.x = -1;
        File side = new File(dir, "left.wav");
        Renderer.render(Orchestrator.arrange(moved, Style.SYMPHONY, false), 8580, side, null);
        double[] sides = rms(side);
        check(sides[0] > 2 * sides[1], String.format("stage moves the sound: %.0f / %.0f", sides[0], sides[1]));
        check(!Renderer.render(r, 8580, new File(dir, "cancel.wav"), f -> false), "cancel stops the render");

        // 40 simultaneous notes: melody survives, the excess is dropped.
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        chunk(o, "MThd", new byte[]{0, 0, 0, 1, 1, (byte) 0xE0});
        List<int[]> ev = new ArrayList<>();
        for (int n = 0; n < 40; n++) ev.add(new int[]{0, 0x90, 40 + n, 90});
        for (int n = 0; n < 40; n++) ev.add(new int[]{960, 0x80, 40 + n, 0});
        chunk(o, "MTrk", track(ev));
        Orchestrator.Result full = Orchestrator.arrange(Midi.parse(o.toByteArray()));
        check(full.placed == 24 && full.dropped == 16 && full.doubled == 0, "24 voice limit");

        // A single A4 must come out at 440 Hz.
        ByteArrayOutputStream one = new ByteArrayOutputStream();
        chunk(one, "MThd", new byte[]{0, 0, 0, 1, 1, (byte) 0xE0});
        chunk(one, "MTrk", track(new ArrayList<>(Arrays.asList(new int[]{0, 0xC0, 73, 0},
                new int[]{0, 0x90, 69, 100}, new int[]{1920, 0x80, 69, 0}))));
        File a4 = new File(dir, "a4.wav");
        Renderer.render(Orchestrator.arrange(Midi.parse(one.toByteArray())), 8580, a4, null);
        byte[] pcm = java.nio.file.Files.readAllBytes(a4.toPath());
        double at440 = tone(pcm, 440);
        check(at440 > 5 * tone(pcm, 415.3) && at440 > 5 * tone(pcm, 466.2), "A4 is in tune");

        // Damaged and hostile input must fail with IOException, never crash.
        Random random = new Random(1);
        byte[] good = demo();
        for (int i = 0; i < 20000; i++) {
            byte[] bad = Arrays.copyOf(good, i % 3 == 0 ? random.nextInt(good.length) : good.length);
            for (int k = 0; k < 8 && bad.length > 0; k++) bad[random.nextInt(bad.length)] = (byte) random.nextInt();
            try {
                Orchestrator.arrange(Midi.parse(bad));
            } catch (IOException expected) {
                // fine
            }
        }
        check(true, "20000 damaged files handled");
    }
}
