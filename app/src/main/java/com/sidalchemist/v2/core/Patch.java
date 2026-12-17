package com.sidalchemist.v2.core;

/** A SID instrument sound. */
public final class Patch {
    static final int TRI = 0x10, SAW = 0x20, PULSE = 0x40, NOISE = 0x80;

    public final String name;
    final int wave, attack, decay, sustain, release, pulseWidth, pwmDepth;
    final double pwmHz, vibratoCents;
    /** Seat in the stereo field, -1 (left) to 1 (right), as an orchestra would sit. */
    final double seat;

    // Extra colour, used by every style except Classic.
    int cutoff;                 // 0 = not filtered, otherwise low-pass cutoff (0..2047)
    int sweep;                  // extra cutoff at the start of a note
    boolean gritty;             // prefers the 6581 in a mixed orchestra
    int attackWave;             // waveform of the first 10 ms
    int attackSemis;            // and its pitch offset
    double depth = 0.3;         // default distance from the listener, 0 near to 1 far

    private Patch fx(int cutoff, int sweep, boolean gritty, int attackWave, int attackSemis, double depth) {
        this.cutoff = cutoff;
        this.sweep = sweep;
        this.gritty = gritty;
        this.attackWave = attackWave;
        this.attackSemis = attackSemis;
        this.depth = depth;
        return this;
    }

    private Patch(String name, int wave, int a, int d, int s, int r, int pw, int pwm, double pwmHz,
                  double vibrato, double seat) {
        this.name = name;
        this.wave = wave;
        attack = a;
        decay = d;
        sustain = s;
        release = r;
        pulseWidth = pw;
        pwmDepth = pwm;
        this.pwmHz = pwmHz;
        vibratoCents = vibrato;
        this.seat = seat;
    }

    @Override
    public String toString() {
        return name;
    }

    public static final Patch STRINGS = new Patch("Strings", SAW, 8, 9, 11, 9, 2048, 0, 0, 9, -0.7).fx(1500, 0, false, 0, 0, 0.45);
    public static final Patch LOW_STRINGS = new Patch("Low strings", PULSE, 7, 9, 11, 8, 1700, 500, 0.6, 6, 0.6).fx(1200, 0, false, 0, 0, 0.5);
    public static final Patch BRASS = new Patch("Brass", SAW, 4, 8, 12, 6, 2048, 0, 0, 7, 0.45).fx(900, 700, true, 0, 0, 0.6);
    public static final Patch FLUTE = new Patch("Flute", TRI, 4, 8, 13, 6, 2048, 0, 0, 18, -0.2).fx(0, 0, false, NOISE, 24, 0.2);
    public static final Patch REED = new Patch("Reed", PULSE, 3, 8, 11, 5, 600, 200, 1.0, 14, 0.2).fx(0, 0, false, 0, 0, 0.35);
    public static final Patch PIANO = new Patch("Piano", PULSE, 0, 10, 4, 8, 1400, 300, 0.4, 0, -0.35).fx(0, 0, false, PULSE, 12, 0.15);
    public static final Patch PLUCK = new Patch("Guitar / pluck", SAW, 0, 9, 3, 7, 2048, 0, 0, 0, 0.75).fx(1100, 800, true, NOISE, 12, 0.25);
    public static final Patch BELL = new Patch("Bell / mallet", TRI, 0, 10, 0, 10, 2048, 0, 0, 0, -0.5).fx(0, 0, false, PULSE, 19, 0.4);
    public static final Patch ORGAN = new Patch("Organ", PULSE, 1, 4, 14, 4, 2048, 0, 0, 6, 0.0).fx(0, 0, false, 0, 0, 0.55);
    public static final Patch CHOIR = new Patch("Choir / pad", PULSE, 9, 9, 10, 10, 2048, 900, 0.3, 10, 0.0).fx(1300, 0, false, 0, 0, 0.75);
    public static final Patch LEAD = new Patch("Solo lead", PULSE, 1, 9, 12, 6, 1500, 800, 0.8, 22, 0.0).fx(1400, 500, true, PULSE, 12, 0.1);
    public static final Patch BASS = new Patch("Bass", PULSE, 0, 9, 9, 4, 900, 0, 0, 0, 0.1).fx(700, 900, true, PULSE, 12, 0.3);
    public static final Patch DEEP_BASS = new Patch("Deep bass", TRI, 0, 9, 13, 5, 2048, 0, 0, 0, 0.1).fx(0, 0, true, 0, 0, 0.3);
    /** Marker for percussion parts; their sounds are wavetables in {@link Player}. */
    public static final Patch DRUMS = new Patch("Drums", NOISE, 0, 8, 0, 0, 2048, 0, 0, 0, 0.0).fx(0, 0, true, 0, 0, 0.6);

    public static final Patch[] CHOICES = {STRINGS, LOW_STRINGS, BRASS, FLUTE, REED, PIANO, PLUCK, BELL, ORGAN,
            CHOIR, LEAD, BASS, DEEP_BASS};

    /** Nearest sound for a General MIDI program number. */
    public static Patch forProgram(int p) {
        if (p < 8) return PIANO;
        if (p < 16) return BELL;
        if (p < 24) return ORGAN;
        if (p < 32) return PLUCK;
        if (p < 40) return p == 32 || p == 33 ? DEEP_BASS : BASS;
        if (p == 45 || p == 46) return PLUCK;
        if (p == 47) return DEEP_BASS;
        if (p == 42 || p == 43) return LOW_STRINGS;
        if (p < 52) return STRINGS;
        if (p < 56) return CHOIR;
        if (p < 64) return BRASS;
        if (p < 72) return REED;
        if (p < 80) return FLUTE;
        if (p < 88) return LEAD;
        if (p < 96) return CHOIR;
        if (p >= 104 && p < 109) return PLUCK;
        if (p >= 112 && p < 120) return BELL;
        return LEAD;
    }

    private static final String[] FAMILIES = {"Piano", "Chromatic percussion", "Organ", "Guitar", "Bass",
            "Strings", "Ensemble", "Brass", "Reed", "Pipe", "Synth lead", "Synth pad", "Synth effects",
            "Ethnic", "Percussive", "Sound effects"};

    public static String gmName(int program) {
        return FAMILIES[(program & 127) / 8];
    }
}
