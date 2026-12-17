package com.sidalchemist.v2.core;

import java.util.Arrays;

/**
 * The "player routine" for one SID chip: at every tick it works out what the chip's
 * registers should hold. 200 ticks a second, like a 4x-multispeed C64 player.
 */
final class Player {
    static final int TICK_HZ = 200;
    static final double CLOCK = 985248.0;          // PAL
    private static final int HARD_RESTART = 2;     // ticks of gate-off, avoids the ADSR delay bug

    // Drum wavetables: {ticks, waveform, frequency Hz}
    private static final int[][][] DRUMS = {
            {{2, Patch.NOISE, 3200}, {2, Patch.PULSE, 160}, {3, Patch.TRI, 110}, {4, Patch.TRI, 75}, {4, Patch.TRI, 52}},
            {{2, Patch.PULSE, 230}, {5, Patch.NOISE, 3600}, {3, Patch.PULSE, 180}, {9, Patch.NOISE, 2900}},
            {{4, Patch.NOISE, 3900}},
            {{3, Patch.PULSE, 190}, {6, Patch.TRI, 140}, {8, Patch.TRI, 105}, {7, Patch.TRI, 85}},
            {{60, Patch.NOISE, 3900}},
    };
    private static final int[][] DRUM_ADSR = {{0x08, 0x00}, {0x08, 0x00}, {0x04, 0x00}, {0x09, 0x00}, {0x0B, 0x0A}};

    private final Orchestrator.Slot[][] notes = new Orchestrator.Slot[3][];
    private final int[] next = new int[3];
    private final Orchestrator.Slot[] current = new Orchestrator.Slot[3];
    private final int[] shadow = new int[25];

    /** Register writes of the current tick, as (register, value) pairs. */
    final int[] writes = new int[64];
    int count;

    Player(Orchestrator.Result arrangement, int chip) {
        for (int v = 0; v < 3; v++) notes[v] = arrangement.voices.get(chip * 3 + v).values().toArray(new Orchestrator.Slot[0]);
        Arrays.fill(shadow, -1);
    }

    private static int frequency(double hz) {
        return (int) Math.max(0, Math.min(0xFFFF, Math.round(hz * 16777216 / CLOCK)));
    }

    private void set(int reg, int value) {
        value &= 0xFF;
        if (shadow[reg] == value) return;
        shadow[reg] = value;
        writes[count++] = reg;
        writes[count++] = value;
    }

    void tick(int tick) {
        count = 0;
        double now = tick / (double) TICK_HZ;
        for (int v = 0; v < 3; v++) voice(v, now);
        set(24, 0x0F);                              // full volume, no filter
    }

    private void voice(int v, double now) {
        int base = v * 7;
        while (next[v] < notes[v].length && notes[v][next[v]].start <= now) current[v] = notes[v][next[v]++];
        Orchestrator.Slot s = current[v];
        if (s == null) return;
        boolean restartSoon = next[v] < notes[v].length
                && notes[v][next[v]].start - now <= HARD_RESTART / (double) TICK_HZ;
        if (s.drum >= 0) {
            drum(base, s, now, restartSoon);
            return;
        }
        Patch p = s.patch;
        boolean gate = now < s.end && !restartSoon;
        // Attack and decay go in before the gate so the new note uses them.
        double loud = s.velocity / 127.0;
        int sustain = (int) Math.max(1, Math.min(15, Math.round(p.sustain * (0.35 + 0.65 * loud))));
        if (restartSoon) {
            set(base + 5, 0);
            set(base + 6, 0);
        } else {
            set(base + 5, p.attack << 4 | p.decay);
            set(base + 6, (p.sustain == 0 ? 0 : sustain) << 4 | p.release);
        }
        double age = now - s.start;
        double cents = s.detune;
        if (p.vibratoCents > 0 && age > 0.2) cents += p.vibratoCents * Math.sin(2 * Math.PI * 5.5 * age);
        int f = frequency(440 * Math.pow(2, (s.pitch - 69 + cents / 100) / 12));
        set(base, f);
        set(base + 1, f >> 8);
        int pw = p.pulseWidth;
        if (p.pwmDepth > 0) pw += (int) (p.pwmDepth * Math.sin(2 * Math.PI * p.pwmHz * age));
        pw = Math.max(64, Math.min(4031, pw));
        set(base + 2, pw);
        set(base + 3, pw >> 8);
        set(base + 4, p.wave | (gate ? 1 : 0));
    }

    private void drum(int base, Orchestrator.Slot s, double now, boolean restartSoon) {
        int age = (int) ((now - s.start) * TICK_HZ), at = 0;
        int[] step = null;
        for (int[] candidate : DRUMS[s.drum]) {
            at += candidate[0];
            if (age < at) {
                step = candidate;
                break;
            }
        }
        if (step == null || restartSoon) {
            set(base + 4, shadow[base + 4] < 0 ? 0 : shadow[base + 4] & 0xFE);
            return;
        }
        set(base + 5, DRUM_ADSR[s.drum][0]);
        set(base + 6, DRUM_ADSR[s.drum][1]);
        int f = frequency(step[2]);
        set(base, f);
        set(base + 1, f >> 8);
        set(base + 2, 0);
        set(base + 3, 8);
        set(base + 4, step[1] | 1);
    }
}
