package com.sidalchemist.v2.core;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;

/**
 * Runs the 8 chips and mixes them to a 16-bit stereo WAV with a concert-hall reverb.
 * Audio is streamed through a temporary file, so memory use does not grow with the song.
 */
public final class Renderer {
    public static final int RATE = 44100;
    public static final int WAV_HEADER = 44;

    public interface Progress {
        /** @return false to cancel. */
        boolean at(double fraction);
    }

    public static boolean render(Orchestrator.Result arrangement, int model, File wav, Progress progress)
            throws IOException {
        File temp = new File(wav.getPath() + ".raw");
        long[] chips = new long[Orchestrator.CHIPS];
        Player[] players = new Player[Orchestrator.CHIPS];
        try {
            for (int c = 0; c < chips.length; c++) {
                chips[c] = Sid.create(model, Player.CLOCK, RATE);
                if (chips[c] == 0) throw new IOException("The SID emulation could not start");
                players[c] = new Player(arrangement, c);
            }
            int ticks = (int) ((arrangement.duration + 2.5) * Player.TICK_HZ);
            float peak = mix(chips, players, ticks, temp, progress);
            if (peak < 0) return false;
            writeWav(temp, wav, peak > 0 ? 0.89f / peak : 1f);
            return true;
        } finally {
            for (long chip : chips) if (chip != 0) Sid.destroy(chip);
            temp.delete();
        }
    }

    /** Returns the peak level, or -1 if cancelled. */
    private static float mix(long[] chips, Player[] players, int ticks, File out, Progress progress)
            throws IOException {
        final int block = 100;                                    // half a second
        final double cyclesPerTick = Player.CLOCK / Player.TICK_HZ;
        int capacity = RATE;                                      // comfortably above one block
        short[][] audio = new short[chips.length][capacity];
        int[] filled = new int[chips.length];
        float[] left = new float[chips.length], right = new float[chips.length];
        for (int c = 0; c < chips.length; c++) {
            double angle = (Orchestrator.PAN[c] + 1) * Math.PI / 4;
            left[c] = (float) Math.cos(angle);
            right[c] = (float) Math.sin(angle);
        }
        Reverb reverbLeft = new Reverb(0), reverbRight = new Reverb(23);
        // A simple DC blocker: the 6581 sits well off zero.
        float[] last = new float[4];
        float peak = 0;
        byte[] bytes = new byte[capacity * 8];
        try (OutputStream stream = new BufferedOutputStream(new FileOutputStream(out))) {
            for (int start = 0; start < ticks; start += block) {
                int end = Math.min(ticks, start + block);
                int frames = Integer.MAX_VALUE;
                for (int c = 0; c < chips.length; c++) {
                    for (int t = start; t < end; t++) {
                        Player p = players[c];
                        p.tick(t);
                        int cycles = (int) (Math.round((t + 1) * cyclesPerTick) - Math.round(t * cyclesPerTick));
                        int used = 0;
                        for (int i = 0; i < p.count; i += 2) {
                            filled[c] += clock(chips[c], 6, audio[c], filled[c]);
                            used += 6;
                            Sid.write(chips[c], p.writes[i], p.writes[i + 1]);
                        }
                        filled[c] += clock(chips[c], cycles - used, audio[c], filled[c]);
                    }
                    frames = Math.min(frames, filled[c]);
                }
                for (int i = 0; i < frames; i++) {
                    float l = 0, r = 0;
                    for (int c = 0; c < chips.length; c++) {
                        float x = audio[c][i] / 32768f;
                        l += x * left[c];
                        r += x * right[c];
                    }
                    float hl = l - last[0] + 0.9985f * last[1];
                    float hr = r - last[2] + 0.9985f * last[3];
                    last[0] = l;
                    last[1] = hl;
                    last[2] = r;
                    last[3] = hr;
                    l = hl + 0.22f * reverbLeft.process(hl);
                    r = hr + 0.22f * reverbRight.process(hr);
                    peak = Math.max(peak, Math.max(Math.abs(l), Math.abs(r)));
                    putFloat(bytes, i * 8, l);
                    putFloat(bytes, i * 8 + 4, r);
                }
                stream.write(bytes, 0, frames * 8);
                // The chips can drift apart by a sample; carry the remainder over.
                for (int c = 0; c < chips.length; c++) {
                    filled[c] -= frames;
                    System.arraycopy(audio[c], frames, audio[c], 0, filled[c]);
                }
                if (progress != null && !progress.at(end / (double) ticks)) return -1;
            }
        }
        return peak;
    }

    private static int clock(long chip, int cycles, short[] out, int offset) throws IOException {
        int n = Sid.clock(chip, cycles, out, offset);
        if (n < 0) throw new IOException("Audio buffer overflow");
        return n;
    }

    private static void putFloat(byte[] b, int at, float v) {
        int bits = Float.floatToRawIntBits(v);
        b[at] = (byte) (bits >>> 24);
        b[at + 1] = (byte) (bits >>> 16);
        b[at + 2] = (byte) (bits >>> 8);
        b[at + 3] = (byte) bits;
    }

    private static void writeWav(File raw, File wav, float gain) throws IOException {
        long frames = raw.length() / 8;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(raw)));
             OutputStream out = new BufferedOutputStream(new FileOutputStream(wav))) {
            int data = (int) (frames * 4);
            out.write(new byte[]{'R', 'I', 'F', 'F'});
            le(out, 36 + data, 4);
            out.write(new byte[]{'W', 'A', 'V', 'E', 'f', 'm', 't', ' '});
            le(out, 16, 4);
            le(out, 1, 2);
            le(out, 2, 2);
            le(out, RATE, 4);
            le(out, RATE * 4, 4);
            le(out, 4, 2);
            le(out, 16, 2);
            out.write(new byte[]{'d', 'a', 't', 'a'});
            le(out, data, 4);
            for (long i = 0; i < frames * 2; i++) {
                int s = Math.round(in.readFloat() * gain * 32767);
                le(out, Math.max(-32768, Math.min(32767, s)), 2);
            }
        }
    }

    private static void le(OutputStream out, int v, int bytes) throws IOException {
        for (int i = 0; i < bytes; i++) out.write(v >>> (8 * i));
    }

    /** Freeverb-style: parallel damped combs into two all-passes. */
    private static final class Reverb {
        private final float[][] comb = new float[4][];
        private final float[][] allpass = new float[2][];
        private final int[] c = new int[4], a = new int[2];
        private final float[] damp = new float[4];

        Reverb(int spread) {
            int[] combs = {1557, 1617, 1491, 1422}, passes = {556, 441};
            for (int i = 0; i < 4; i++) comb[i] = new float[combs[i] + spread];
            for (int i = 0; i < 2; i++) allpass[i] = new float[passes[i] + spread];
        }

        float process(float x) {
            float sum = 0;
            for (int i = 0; i < 4; i++) {
                float y = comb[i][c[i]];
                damp[i] = y * 0.75f + damp[i] * 0.25f;
                comb[i][c[i]] = x + damp[i] * 0.82f;
                if (++c[i] == comb[i].length) c[i] = 0;
                sum += y;
            }
            sum *= 0.25f;
            for (int i = 0; i < 2; i++) {
                float buffered = allpass[i][a[i]];
                float y = buffered - sum;
                allpass[i][a[i]] = sum + buffered * 0.5f;
                if (++a[i] == allpass[i].length) a[i] = 0;
                sum = y;
            }
            return sum;
        }
    }

    private Renderer() {}
}
