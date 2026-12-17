package com.sidalchemist.v2.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Shares the song's notes out over 8 SID chips (24 voices).
 *
 * Each chip takes a seat on the stage next to the instruments it plays. The whole song
 * is known in advance, so the most important notes are placed first and only the least
 * important are lost when more than 24 would sound at once. Free voices then thicken
 * the sound; the Conductor decides how much, so the music can build.
 */
public final class Orchestrator {
    public static final int CHIPS = 8, VOICES = CHIPS * 3;
    /** Seconds per step of the intensity curve. */
    static final double STEP = 2.0;

    public static final class Slot {
        final double start, end;
        final int pitch, velocity, drum;        // drum < 0: a pitched note
        final Patch patch;
        final double detune;                    // cents
        int[] arpeggio;                         // chord played by one voice, or null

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
        /** Where each chip sits, and the instrument it mainly plays. */
        public final double[] pan = new double[CHIPS];
        public final String[] label = new String[CHIPS];
        final double[] depth = new double[CHIPS];
        final boolean[] gritty = new boolean[CHIPS];
        double[] intensity;                     // 0..1 for every STEP seconds
        Style style;
        public int placed, dropped, doubled;
        public double duration;

        double intensityAt(double time) {
            return intensity[Math.max(0, Math.min(intensity.length - 1, (int) (time / STEP)))];
        }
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
        Slot slot;
        double priority;
        boolean melody, bass;
    }

    private static boolean isBass(Song.Part p) {
        return p.patch == Patch.BASS || p.patch == Patch.DEEP_BASS;
    }

    /** The part that most likely carries the tune: melodic, mid-high, mostly one note at a time. */
    static Song.Part melody(Song song) {
        Song.Part best = null;
        double bestScore = -1;
        for (Song.Part p : song.parts) {
            if (p.drums || p.muted || isBass(p)) continue;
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
        return arrange(song, Style.CLASSIC, false);
    }

    public static Result arrange(Song song, Style style, boolean conductor) {
        Result r = new Result();
        r.style = style;
        r.duration = song.duration;
        for (int v = 0; v < VOICES; v++) r.voices.add(new TreeMap<>());
        r.intensity = intensity(song, conductor);

        Song.Part melody = melody(song);
        List<Song.Part> pitched = new ArrayList<>();
        Song.Part drums = null;
        for (Song.Part p : song.parts) {
            if (p.muted) continue;
            if (!p.drums) pitched.add(p);
            else if (style != Style.MUSIC_BOX && drums == null) drums = p;
        }
        int drumChip = drums == null ? -1 : CHIPS - 1;
        Song.Part[] owner = seatChips(r, pitched, drumChip);
        if (drums != null) {
            r.pan[drumChip] = drums.x;
            r.depth[drumChip] = drums.depth;
            r.gritty[drumChip] = true;
            r.label[drumChip] = "Drums";
            placeDrums(r, song, drumChip * 3);
        }

        List<Candidate> all = new ArrayList<>();
        for (Song.Part p : pitched) all.addAll(candidates(p, p == melody, style));
        all.sort((a, b) -> a.priority != b.priority ? Double.compare(b.priority, a.priority)
                : Double.compare(a.slot.start, b.slot.start));
        List<Candidate> accepted = new ArrayList<>();
        for (Candidate c : all) {
            if (placeAnywhere(r, c.slot, c.part, c.part.x, owner, drumChip)) {
                r.placed++;
                accepted.add(c);
            } else {
                r.dropped++;
            }
        }
        thicken(r, accepted, owner, drumChip, conductor);
        return r;
    }

    /** Gives every chip an instrument to sit with; busy parts get more chips. */
    private static Song.Part[] seatChips(Result r, List<Song.Part> pitched, int drumChip) {
        int chips = drumChip < 0 ? CHIPS : CHIPS - 1;
        Song.Part[] owner = new Song.Part[CHIPS];
        if (pitched.isEmpty()) return owner;
        List<Song.Part> seated = new ArrayList<>();
        while (seated.size() < Math.min(chips, pitched.size())) {
            Song.Part best = null;
            double bestScore = -1;
            for (Song.Part p : pitched) {
                if (seated.contains(p)) continue;
                double far = 1;
                for (Song.Part q : seated) far = Math.min(far, distance(p.x, p.depth, q.x, q.depth));
                double score = (far + 0.05) * Math.sqrt(p.notes.size());
                if (score > bestScore) {
                    bestScore = score;
                    best = p;
                }
            }
            seated.add(best);
        }
        int[] count = new int[seated.size()];
        for (int c = 0; c < chips; c++) {
            int pick = c;
            if (c >= seated.size()) {
                pick = 0;
                for (int i = 1; i < seated.size(); i++) {
                    if (seated.get(i).notes.size() / (count[i] + 1.0)
                            > seated.get(pick).notes.size() / (count[pick] + 1.0)) pick = i;
                }
            }
            Song.Part p = seated.get(pick);
            owner[c] = p;
            // A part's further chips sit a little to either side of it.
            double offset = count[pick] == 0 ? 0 : (count[pick] % 2 == 1 ? 0.1 : -0.1) * ((count[pick] + 1) / 2);
            count[pick]++;
            r.pan[c] = Math.max(-1, Math.min(1, p.x + offset));
            r.depth[c] = p.depth;
            r.gritty[c] = p.patch.gritty;
            r.label[c] = p.name;
        }
        return owner;
    }

    private static double distance(double x1, double d1, double x2, double d2) {
        return Math.hypot(x1 - x2, d1 - d2);
    }

    private static List<Candidate> candidates(Song.Part p, boolean melody, Style style) {
        boolean bass = isBass(p);
        Patch patch = p.patch;
        int octave = 0;
        if (style == Style.MUSIC_BOX) {
            patch = bass ? Patch.DEEP_BASS : melody ? Patch.BELL : Patch.PLUCK;
            octave = bass ? 0 : 12;
        } else if (style == Style.GAME_LOADER) {
            patch = melody ? Patch.LEAD : bass ? Patch.BASS : p.patch;
        } else if (style == Style.DEMOSCENE && melody) {
            patch = Patch.LEAD;
        }
        boolean arpeggios = !melody && !bass && (style == Style.GAME_LOADER || style == Style.DEMOSCENE);

        List<Song.Note> notes = new ArrayList<>(p.notes);
        notes.sort((a, b) -> Double.compare(a.start, b.start));
        List<Candidate> out = new ArrayList<>();
        for (int i = 0; i < notes.size(); ) {
            int j = i + 1;
            while (arpeggios && j < notes.size() && notes.get(j).start - notes.get(i).start < 0.02) j++;
            if (j - i >= 3) {
                double end = 0;
                int velocity = 0;
                int[] chord = new int[Math.min(4, j - i)];
                for (int k = i; k < j; k++) {
                    end = Math.max(end, notes.get(k).end);
                    velocity = Math.max(velocity, notes.get(k).velocity);
                    if (k - i < chord.length) chord[k - i] = fold(notes.get(k).pitch + octave);
                }
                java.util.Arrays.sort(chord);
                Slot s = new Slot(notes.get(i).start, end, chord[0], velocity, patch, 0, -1);
                s.arpeggio = chord;
                out.add(candidate(p, s, melody, bass));
            } else {
                for (int k = i; k < j; k++) {
                    Song.Note n = notes.get(k);
                    Slot s = new Slot(n.start, n.end, fold(n.pitch + octave), n.velocity, patch, 0, -1);
                    out.add(candidate(p, s, melody, bass));
                }
            }
            i = j;
        }
        return out;
    }

    private static Candidate candidate(Song.Part p, Slot s, boolean melody, boolean bass) {
        Candidate c = new Candidate();
        c.part = p;
        c.slot = s;
        c.melody = melody;
        c.bass = bass;
        c.priority = s.velocity / 127.0 + Math.min(s.end - s.start, 2) / 4 + (melody ? 10 : 0) + (bass ? 5 : 0);
        return c;
    }

    /** Parts outside the chip's range move by octaves rather than wrapping. */
    private static int fold(int pitch) {
        while (pitch > 95) pitch -= 12;
        while (pitch < 24) pitch += 12;
        return pitch;
    }

    private static void placeDrums(Result r, Song song, int firstVoice) {
        List<Song.Note> hits = new ArrayList<>();
        for (Song.Part p : song.parts) if (p.drums && !p.muted) hits.addAll(p.notes);
        hits.sort((a, b) -> Double.compare(a.start, b.start));
        for (Song.Note n : hits) {
            int kind = drumKind(n.pitch);
            int voice = firstVoice + (kind == KICK ? 0 : kind == SNARE || kind == TOM ? 1 : 2);
            Slot s = new Slot(n.start, n.start + DRUM_LENGTH[kind], n.pitch, n.velocity, Patch.DRUMS, 0, kind);
            if (free(r.voices.get(voice), s)) {
                r.voices.get(voice).put(s.start, s);
                r.placed++;
            } else {
                r.dropped++;
            }
        }
    }

    /** Extra voices: detuned unison, octaves in the big passages, and echoes. */
    private static void thicken(Result r, List<Candidate> accepted, Song.Part[] owner, int drumChip,
                                boolean conductor) {
        Style style = r.style;
        if (style == Style.GAME_LOADER) return;             // that sound is lean
        if (style == Style.DEMOSCENE) {
            for (Candidate c : accepted) {
                if (!c.melody) continue;
                Slot s = c.slot;
                Slot echo = new Slot(s.start + 0.28, s.end + 0.28, s.pitch, Math.round(s.velocity * 0.4f),
                        s.patch, 0, -1);
                if (placeAnywhere(r, echo, null, -c.part.x, owner, drumChip)) r.doubled++;
            }
        }
        double detune = style == Style.DEMOSCENE ? 15 : style == Style.MUSIC_BOX ? 4 : 9;
        for (Candidate c : accepted) {
            Slot s = c.slot;
            if (s.end - s.start < 0.15) continue;
            if (conductor && !c.melody && r.intensityAt(s.start) < 0.45) continue;
            double seat = Math.max(-1, Math.min(1, -c.part.x + (c.part.x == 0 ? 0.5 : 0)));
            Slot d = new Slot(s.start, s.end, s.pitch, Math.round(s.velocity * 0.55f), s.patch,
                    r.doubled % 2 == 0 ? detune : -detune, -1);
            d.arpeggio = s.arpeggio;
            if (placeAnywhere(r, d, null, seat, owner, drumChip)) r.doubled++;
        }
        // The finale: an octave above the tune and below the bass.
        boolean octaves = style == Style.SYMPHONY || (conductor && style != Style.MUSIC_BOX);
        if (!octaves) return;
        for (Candidate c : accepted) {
            Slot s = c.slot;
            if (!(c.melody || c.bass) || s.arpeggio != null || s.end - s.start < 0.15) continue;
            if (r.intensityAt(s.start) < (conductor ? 0.75 : 0.0)) continue;
            int pitch = s.pitch + (c.melody ? 12 : -12);
            if (pitch > 95 || pitch < 24) continue;
            Slot o = new Slot(s.start, s.end, pitch, Math.round(s.velocity * 0.45f),
                    c.melody ? Patch.STRINGS : s.patch, 5, -1);
            if (placeAnywhere(r, o, null, -c.part.x, owner, drumChip)) r.doubled++;
        }
    }

    /** A note sits on its own part's chips if it can, otherwise on the nearest free chip. */
    private static boolean placeAnywhere(Result r, Slot s, Song.Part part, double seat, Song.Part[] owner,
                                         int drumChip) {
        int best = -1;
        double bestCost = Double.MAX_VALUE;
        for (int v = 0; v < VOICES; v++) {
            int chip = v / 3;
            if (chip == drumChip) continue;
            if (!free(r.voices.get(v), s)) continue;
            double cost = part != null && owner[chip] == part ? 0 : 1 + Math.abs(r.pan[chip] - seat);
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
        Map.Entry<Double, Slot> before = voice.floorEntry(s.start);
        if (before != null && before.getValue().end > s.start + 0.005) return false;
        Double after = voice.ceilingKey(s.start);
        return after == null || after >= s.end - 0.005;
    }

    /**
     * The Conductor's plan: quiet opening, growth with how busy and loud the music is,
     * and everything out for the biggest passage in the later part of the song.
     * Without the Conductor the level is constant.
     */
    static double[] intensity(Song song, boolean conductor) {
        int n = Math.max(1, (int) Math.ceil(song.duration / STEP));
        double[] plan = new double[n];
        if (!conductor) {
            java.util.Arrays.fill(plan, 0.6);
            return plan;
        }
        double[] energy = new double[n];
        for (Song.Part p : song.parts) {
            if (p.muted) continue;
            for (Song.Note note : p.notes) {
                int at = Math.min(n - 1, (int) (note.start / STEP));
                energy[at] += note.velocity / 127.0;
            }
        }
        double[] smooth = new double[n];
        double top = 0.001;
        for (int i = 0; i < n; i++) {
            smooth[i] = (energy[Math.max(0, i - 1)] + energy[i] + energy[Math.min(n - 1, i + 1)]) / 3;
            top = Math.max(top, smooth[i]);
        }
        int peak = n / 2;
        for (int i = n / 2; i < n; i++) if (smooth[i] > smooth[peak]) peak = i;
        for (int i = 0; i < n; i++) {
            double position = i / (double) n;
            double e = smooth[i] / top;
            plan[i] = position < 0.12 ? 0.25 : Math.min(1, 0.2 + 0.45 * e + 0.3 * position);
            if (i >= n / 2 && smooth[i] >= 0.85 * smooth[peak]) plan[i] = 1;
        }
        return plan;
    }
}
