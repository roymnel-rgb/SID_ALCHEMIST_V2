package com.sidalchemist.v2.core;

import java.util.ArrayList;
import java.util.List;

/** A parsed MIDI file: one part per (track, channel, program). Times are in seconds. */
public final class Song {
    public static final class Note {
        public final double start, end;
        public final int pitch, velocity;

        public Note(double start, double end, int pitch, int velocity) {
            this.start = start;
            this.end = end;
            this.pitch = pitch;
            this.velocity = velocity;
        }
    }

    public static final class Part {
        public String name = "";
        public int program;
        public boolean drums;
        public final List<Note> notes = new ArrayList<>();
        // User choices.
        public boolean muted;
        public Patch patch;
    }

    public final List<Part> parts = new ArrayList<>();
    public double duration;
}
