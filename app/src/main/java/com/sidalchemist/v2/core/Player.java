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
    private final Orchestrator.Result plan;
    private final boolean colour;               // the new effects; off for Classic

    /** Register writes of the current tick, as (register, value) pairs. */
    final int[] writes = new int[64];
    int count;

    Player(Orchestrator.Result arrangement, int chip) {
        plan = arrangement;
        colour = arrangement.style != Style.CLASSIC;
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
        filter(now);
    }

    /** One low-pass filter per chip: it follows the newest note that wants it. */
    private void filter(double now) {
        int routed = 0;
        Orchestrator.Slot lead = null;
        for (int v = 0; v < 3; v++) {
            Orchestrator.Slot s = current[v];
            if (!colour || s == null || s.drum >= 0 || s.patch.cutoff == 0) continue;
            routed |= 1 << v;
            if (lead == null || s.start > lead.start) lead = s;
        }
        if (lead != null) {
            double age = now - lead.start;
            double cutoff = lead.patch.cutoff + lead.patch.sweep * Math.exp(-4 * age)
                    + 500 * (lead.velocity / 127.0 - 0.6)
                    + 500 * (plan.intensityAt(now) - 0.6);
            if (plan.style == Style.DEMOSCENE) cutoff += 450 * Math.sin(2 * Math.PI * 0.2 * now);
            int c = (int) Math.max(250, Math.min(2047, cutoff));
            set(21, c & 7);
            set(22, c >> 3);
        }
        set(23, routed == 0 ? 0 : 0x60 | routed);   // a little resonance
        set(24, routed == 0 ? 0x0F : 0x1F);         // full volume, low-pass when used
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
        if (p.vibratoCents > 0 && age > 0.2) {
            double swell = colour ? Math.min(1.4, (age - 0.2) * 2) : 1;     // vibrato grows
            cents += swell * p.vibratoCents * Math.sin(2 * Math.PI * 5.5 * age);
        }
        int pitch = s.pitch;
        if (s.arpeggio != null) pitch = s.arpeggio[(int) (age * 50) % s.arpeggio.length];
        int wave = p.wave;
        if (colour && p.attackWave != 0 && age < 2.0 / TICK_HZ && s.arpeggio == null) {
            wave = p.attackWave;                                            // the "click" of the attack
            pitch += p.attackSemis;
        }
        int f = frequency(440 * Math.pow(2, (pitch - 69 + cents / 100) / 12));
        set(base, f);
        set(base + 1, f >> 8);
        int pw = p.pulseWidth;
        if (p.pwmDepth > 0) pw += (int) (p.pwmDepth * Math.sin(2 * Math.PI * p.pwmHz * age));
        if (colour) {
            pw += (int) (350 * Math.sin(2 * Math.PI * 0.7 * age) + 500 * (loud - 0.6));
        }
        pw = Math.max(64, Math.min(4031, pw));
        set(base + 2, pw);
        set(base + 3, pw >> 8);
        set(base + 4, wave | (gate ? 1 : 0));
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
