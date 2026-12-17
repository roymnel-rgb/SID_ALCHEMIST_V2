package com.sidalchemist.v2.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Standard MIDI File reader (formats 0 and 1, including RIFF-wrapped .rmi).
 * Files come from arbitrary web sites, so every length is checked.
 * Pitch bends are ignored on purpose: notes stay on the semitone.
 */
public final class Midi {
    public static final int MAX_BYTES = 4 * 1024 * 1024;
    public static final int MAX_SECONDS = 15 * 60;
    private static final int MAX_NOTES = 200_000;

    private static final class Event {
        long tick;
        int order, track, status, a, b;
    }

    private final byte[] d;
    private int pos;
    private final List<Event> events = new ArrayList<>();
    private final List<String> trackNames = new ArrayList<>();

    private Midi(byte[] data) {
        d = data;
    }

    public static boolean looksLikeMidi(byte[] data) {
        return find(data) >= 0;
    }

    private static int find(byte[] data) {
        if (data.length >= 14 && tag(data, 0, "MThd")) return 0;
        if (data.length >= 34 && tag(data, 0, "RIFF") && tag(data, 8, "RMID") && tag(data, 20, "MThd")) return 20;
        return -1;
    }

    private static boolean tag(byte[] data, int at, String s) {
        for (int i = 0; i < s.length(); i++) if (data[at + i] != (byte) s.charAt(i)) return false;
        return true;
    }

    public static Song parse(byte[] data) throws IOException {
        if (data.length > MAX_BYTES) throw new IOException("That file is too large to be a MIDI song");
        int start = find(data);
        if (start < 0) throw new IOException("This is not a MIDI file");
        Midi m = new Midi(data);
        try {
            m.pos = start + 4;
            long headerLength = m.u32();
            int format = m.u16(), tracks = m.u16(), division = m.u16();
            if (format > 1) throw new IOException("MIDI format " + format + " is not supported");
            if (division == 0) throw new IOException("Damaged MIDI header");
            m.pos = start + 8 + m.checked(headerLength);
            for (int t = 0; t < tracks && m.pos + 8 <= data.length; ) {
                boolean isTrack = tag(data, m.pos, "MTrk");
                m.pos += 4;
                long length = m.u32();
                int end = (int) Math.min(data.length, m.pos + length);   // tolerate truncated files
                if (isTrack) m.track(t++, end);
                m.pos = end;
            }
            return m.build(division);
        } catch (ArrayIndexOutOfBoundsException e) {
            throw new IOException("The MIDI file is damaged");
        }
    }

    private int u8() {
        return d[pos++] & 0xFF;
    }

    private int u16() {
        return u8() << 8 | u8();
    }

    private long u32() {
        return (long) u16() << 16 | u16();
    }

    private int checked(long length) throws IOException {
        if (length < 0 || length > d.length) throw new IOException("The MIDI file is damaged");
        return (int) length;
    }

    private long variable() {
        long v = 0;
        for (int i = 0; i < 4; i++) {
            int b = u8();
            v = v << 7 | (b & 0x7F);
            if ((b & 0x80) == 0) break;
        }
        return v;
    }

    private void track(int index, int end) throws IOException {
        long tick = 0;
        int running = 0;
        trackNames.add("");
        while (pos < end) {
            tick += variable();
            if (pos >= end) break;
            int status = d[pos] & 0xFF;
            if (status >= 0x80) pos++;
            else status = running;
            if (status < 0x80) throw new IOException("The MIDI file is damaged");
            if (status == 0xFF) {
                int type = u8();
                int length = checked(variable());
                if (pos + length > end) break;
                if (type == 0x51 && length == 3) {
                    int usPerQuarter = u8() << 16 | u8() << 8 | u8();
                    add(tick, index, 0xFF, usPerQuarter, 0);
                } else {
                    if (type == 0x03 && trackNames.get(index).isEmpty()) {
                        trackNames.set(index, new String(d, pos, Math.min(length, 60), StandardCharsets.ISO_8859_1).trim());
                    }
                    pos += length;
                    if (type == 0x2F) break;
                }
            } else if (status == 0xF0 || status == 0xF7) {
                pos += checked(variable());
                running = 0;
            } else if (status < 0xF0) {
                running = status;
                int kind = status & 0xF0;
                int a = u8() & 0x7F;
                int b = (kind == 0xC0 || kind == 0xD0) ? 0 : u8() & 0x7F;
                if (kind == 0x80 || kind == 0x90 || kind == 0xB0 || kind == 0xC0) add(tick, index, status, a, b);
            } else {
                throw new IOException("The MIDI file is damaged");
            }
        }
    }

    private void add(long tick, int track, int status, int a, int b) throws IOException {
        if (events.size() >= MAX_NOTES * 3) throw new IOException("That MIDI file has too many events");
        Event e = new Event();
        e.tick = tick;
        e.order = events.size();
        e.track = track;
        e.status = status;
        e.a = a;
        e.b = b;
        events.add(e);
    }

    private static final class Open {
        double start;
        int velocity;
        boolean held;          // key released but sustain pedal still down
        Song.Part part;
    }

    private Song build(int division) throws IOException {
        events.sort((x, y) -> x.tick != y.tick ? Long.compare(x.tick, y.tick) : Integer.compare(x.order, y.order));
        boolean smpte = (division & 0x8000) != 0;
        double secondsPerTick = smpte
                ? 1.0 / Math.max(1, -(byte) (division >> 8) * (division & 0xFF))
                : 500_000 / 1e6 / division;

        Song song = new Song();
        Map<String, Song.Part> parts = new LinkedHashMap<>();
        Map<Integer, Open> open = new LinkedHashMap<>();
        int[] program = new int[16], volume = new int[16], expression = new int[16];
        boolean[] pedal = new boolean[16];
        for (int c = 0; c < 16; c++) {
            volume[c] = 100;
            expression[c] = 127;
        }
        long last = 0;
        double now = 0;
        int count = 0;
        for (Event e : events) {
            now += (e.tick - last) * secondsPerTick;
            last = e.tick;
            if (now > MAX_SECONDS) break;
            if (e.status == 0xFF) {
                if (!smpte) secondsPerTick = e.a / 1e6 / division;
                continue;
            }
            int kind = e.status & 0xF0, ch = e.status & 0x0F;
            if (kind == 0xC0) {
                program[ch] = e.a;
            } else if (kind == 0xB0) {
                if (e.a == 7) volume[ch] = e.b;
                else if (e.a == 11) expression[ch] = e.b;
                else if (e.a == 64) {
                    pedal[ch] = e.b >= 64;
                    if (!pedal[ch]) {
                        for (int p = 0; p < 128; p++) {
                            Open o = open.get(ch * 128 + p);
                            if (o != null && o.held) close(song, open, ch * 128 + p, now);
                        }
                    }
                }
            } else {
                int key = ch * 128 + e.a;
                if (kind == 0x90 && e.b > 0) {
                    close(song, open, key, now);                    // retrigger
                    int velocity = Math.round(e.b * (volume[ch] / 127f) * (expression[ch] / 127f));
                    if (velocity < 1) continue;
                    if (++count > MAX_NOTES) throw new IOException("That MIDI file has too many notes");
                    boolean drums = ch == 9;
                    String id = e.track + ":" + ch + ":" + (drums ? 0 : program[ch]);
                    Song.Part part = parts.get(id);
                    if (part == null) {
                        part = new Song.Part();
                        part.drums = drums;
                        part.program = program[ch];
                        String name = e.track < trackNames.size() ? trackNames.get(e.track) : "";
                        String kindName = drums ? "Drums" : Patch.gmName(program[ch]);
                        part.name = name.isEmpty() ? kindName : name + " (" + kindName + ")";
                        parts.put(id, part);
                    }
                    Open o = new Open();
                    o.start = now;
                    o.velocity = velocity;
                    o.part = part;
                    open.put(key, o);
                } else {
                    Open o = open.get(key);
                    if (o == null) continue;
                    if (pedal[ch] && ch != 9) o.held = true;
                    else close(song, open, key, now);
                }
            }
        }
        for (Integer key : new ArrayList<>(open.keySet())) close(song, open, key, now);
        for (Song.Part p : parts.values()) {
            if (p.notes.isEmpty()) continue;
            p.notes.sort((x, y) -> x.start != y.start ? Double.compare(x.start, y.start) : y.pitch - x.pitch);
            p.patch = p.drums ? Patch.DRUMS : Patch.forProgram(p.program);
            p.x = p.patch.seat;
            p.depth = p.patch.depth;
            song.parts.add(p);
        }
        if (song.parts.isEmpty()) throw new IOException("That MIDI file contains no notes");
        return song;
    }

    private static void close(Song song, Map<Integer, Open> open, int key, double now) {
        Open o = open.remove(key);
        if (o == null) return;
        double end = Math.min(Math.max(now, o.start + 0.03), o.start + 20);
        o.part.notes.add(new Song.Note(o.start, end, key % 128, o.velocity));
        song.duration = Math.max(song.duration, end);
    }
}
