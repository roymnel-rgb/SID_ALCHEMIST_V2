package com.sidalchemist.v2.core;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

/**
 * Shares the song's notes out over 8 SID chips (24 voices).
 *
 * The whole song is known in advance, so the most important notes are placed first
 * and only the least important are lost when more than 24 would sound at once.
 * Voices still free afterwards double the existing lines, slightly detuned.
 */
public final class Orchestrator {
    public static final int CHIPS = 8, VOICES = CHIPS * 3;
    /** Stereo position of each chip. */
    public static final double[] PAN = {-0.8, -0.55, -0.3, -0.05, 0.05, 0.3, 0.55, 0.8};
    /** Voices kept for percussion, on the two centre chips. */
    private static final int[] DRUM_VOICES = {9, 12, 10};

    public static final class Slot {
        final double start, end;
        final int pitch, velocity, drum;        // drum < 0: a pitched note
        final Patch patch;
        final double detune;                    // cents

        Slot(double start, double end, int pitch, int velocity, Patch patch, double detune, int drum) {
            this.start = start;
            this.end = end;
            this.pitch = pitch;
            this.velocity = velocity;
            this.patch = patch;
            this.detune = detune;
            this.drum = drum;
        }
    }

    public static final class Result {
        final List<TreeMap<Double, Slot>> voices = new ArrayList<>();
        public int placed, dropped, doubled;
        public double duration;
    }

    static final int KICK = 0, SNARE = 1, HAT = 2, TOM = 3, CYMBAL = 4;
    private static final double[] DRUM_LENGTH = {0.075, 0.095, 0.022, 0.12, 0.3};

    static int drumKind(int key) {
        if (key == 35 || key == 36) return KICK;
        if (key == 37 || key == 38 || key == 39 || key == 40) return SNARE;
        if (key == 41 || key == 43 || key == 45 || key == 47 || key == 48 || key == 50) return TOM;
        if (key == 49 || key == 52 || key == 55 || key == 57) return CYMBAL;
        return HAT;
    }

    private static final class Candidate {
        Song.Part part;
        Song.Note note;
        double priority;
    }

    /** The part that most likely carries the tune: melodic, mid-high, mostly one note at a time. */
    static Song.Part melody(Song song) {
        Song.Part best = null;
        double bestScore = -1;
        for (Song.Part p : song.parts) {
            if (p.drums || p.muted || p.patch == Patch.BASS || p.patch == Patch.DEEP_BASS) continue;
            double pitch = 0, mono = 0, end = 0;
            for (Song.Note n : p.notes) {
                pitch += n.pitch;
                if (n.start >= end - 0.05) mono++;
                end = Math.max(end, n.end);
            }
            pitch /= p.notes.size();
            mono /= p.notes.size();
            String name = p.name.toLowerCase(java.util.Locale.ROOT);
            double score = mono * mono * Math.min(p.notes.size(), 300) / 300.0
                    + Math.max(0, pitch - 48) / 60.0
                    + (name.contains("melody") || name.contains("vocal") || name.contains("voice")
                    || name.contains("lead") ? 2 : 0);
            if (score > bestScore) {
                bestScore = score;
                best = p;
            }
        }
        return best;
    }

    public static Result arrange(Song song) {
        Result r = new Result();
        for (int v = 0; v < VOICES; v++) r.voices.add(new TreeMap<>());
        Song.Part melody = melody(song);
        List<Candidate> pitched = new ArrayList<>();
        List<Candidate> drums = new ArrayList<>();
        boolean hasDrums = false;
        for (Song.Part p : song.parts) {
            if (p.muted) continue;
            boolean bass = p.patch == Patch.BASS || p.patch == Patch.DEEP_BASS;
            for (Song.Note n : p.notes) {
                Candidate c = new Candidate();
                c.part = p;
                c.note = n;
                c.priority = n.velocity / 127.0 + Math.min(n.end - n.start, 2) / 4
                        + (p == melody ? 10 : 0) + (bass ? 5 : 0);
                if (p.drums) {
                    drums.add(c);
                    hasDrums = true;
                } else {
                    pitched.add(c);
                }
            }
        }

        // Percussion: one hit at a time per drum voice; kick and snare matter most.
        drums.sort((a, b) -> Double.compare(a.note.start, b.note.start));
        for (Candidate c : drums) {
            int kind = drumKind(c.note.pitch);
            int voice = DRUM_VOICES[kind == KICK ? 0 : kind == SNARE || kind == TOM ? 1 : 2];
            double end = c.note.start + DRUM_LENGTH[kind];
            if (place(r, voice, new Slot(c.note.start, end, c.note.pitch, c.note.velocity, Patch.DRUMS, 0, kind))) {
                r.placed++;
            } else {
                r.dropped++;
            }
        }

        pitched.sort((a, b) -> a.priority != b.priority ? Double.compare(b.priority, a.priority)
                : Double.compare(a.note.start, b.note.start));
        List<Slot> accepted = new ArrayList<>();
        for (Candidate c : pitched) {
            // High parts are dropped an octave into the chip's range rather than wrapping.
            int pitch = c.note.pitch;
            while (pitch > 95) pitch -= 12;
            while (pitch < 24) pitch += 12;
            Slot s = new Slot(c.note.start, c.note.end, pitch, c.note.velocity, c.part.patch, 0, -1);
            if (placeAnywhere(r, s, c.part.patch.seat, hasDrums)) {
                r.placed++;
                accepted.add(s);
            } else {
                r.dropped++;
            }
        }

        // Thicken: melody and bass first, then everything else, while voices are free.
        for (Slot s : accepted) {
            if (s.end - s.start < 0.15) continue;
            double seat = Math.max(-1, Math.min(1, -s.patch.seat + (s.patch.seat == 0 ? 0.5 : 0)));
            Slot d = new Slot(s.start, s.end, s.pitch, Math.round(s.velocity * 0.55f), s.patch,
                    (r.doubled % 2 == 0 ? 9 : -9), -1);
            if (placeAnywhere(r, d, seat, hasDrums)) r.doubled++;
        }
        r.duration = song.duration;
        return r;
    }

    private static boolean placeAnywhere(Result r, Slot s, double seat, boolean hasDrums) {
        int best = -1;
        double bestCost = Double.MAX_VALUE;
        for (int v = 0; v < VOICES; v++) {
            if (hasDrums && (v == DRUM_VOICES[0] || v == DRUM_VOICES[1] || v == DRUM_VOICES[2])) continue;
            if (!free(r.voices.get(v), s)) continue;
            double cost = Math.abs(PAN[v / 3] - seat);
            if (cost < bestCost) {
                bestCost = cost;
                best = v;
            }
        }
        if (best < 0) return false;
        r.voices.get(best).put(s.start, s);
        return true;
    }

    private static boolean free(TreeMap<Double, Slot> voice, Slot s) {
        java.util.Map.Entry<Double, Slot> before = voice.floorEntry(s.start);
        if (before != null && before.getValue().end > s.start + 0.005) return false;
        Double after = voice.ceilingKey(s.start);
        return after == null || after >= s.end - 0.005;
    }

    private static boolean place(Result r, int voice, Slot s) {
        if (!free(r.voices.get(voice), s)) return false;
        r.voices.get(voice).put(s.start, s);
        return true;
    }
}
