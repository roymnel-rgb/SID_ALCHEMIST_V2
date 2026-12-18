"""Standard multitrack MIDI: one named track per instrument, drums on channel 10.

With a beat grid the file carries a tempo map, so bars line up with the music in notation
programs; without one it uses a single tempo. Note times in seconds are kept exactly either way.
"""
from __future__ import annotations

from collections import defaultdict
from pathlib import Path

import numpy as np

from .notes import DRUMS, GROUPS, Note
from .postprocess import lead_line

TPQ = 960


class _Clock:
    """Seconds <-> ticks through the beat grid. Tick 0 is second 0, so nothing moves in time;
    each tracked beat falls on a whole quarter note, and the stretch before the first beat is
    written as a (usually shorter) first beat."""

    def __init__(self, beats: list[float] | None, bpm: float):
        beats = sorted(b for b in (beats or []) if b > 0)
        if len(beats) >= 4:
            if beats[0] < 0.1 * (beats[1] - beats[0]):
                beats = beats[1:]
            self.times = np.array([0.0] + beats)
        else:
            step = 60.0 / bpm
            self.times = np.arange(0.0, step * 4, step)
        self.step = float(self.times[-1] - self.times[-2])

    def ticks(self, t: float) -> int:
        times = self.times
        if t <= times[-1]:
            k = np.searchsorted(times, t, side="right") - 1
            k = max(0, k)
            span = times[k + 1] - times[k] if k + 1 < len(times) else self.step
            beat = k + (t - times[k]) / span
        else:
            beat = len(times) - 1 + (t - times[-1]) / self.step
        return max(0, int(round(beat * TPQ)))

    def tempos(self) -> list[tuple[int, int]]:
        out, last = [], None
        for k in range(len(self.times) - 1):
            us = int(round((self.times[k + 1] - self.times[k]) * 1e6))
            if us != last:
                out.append((k * TPQ, us))
                last = us
        return out


def write(notes: list[Note], path: str | Path, beats: list[float] | None = None, bpm: float = 120.0,
          title: str = "", split_vocals: bool = True) -> Path:
    import mido

    path = Path(path)
    tracks: dict[str, list[Note]] = defaultdict(list)
    for n in notes:
        tracks[n.instrument if n.instrument in GROUPS else "other"].append(n)
    named: list[tuple[str, int, list[Note]]] = []
    for group in GROUPS:
        if group not in tracks:
            continue
        program, name = GROUPS[group]
        if group == "voice" and split_vocals:
            lead, backing = lead_line(tracks[group])
            named.append(("Lead vocal", 85, lead))
            if backing:
                named.append(("Backing vocals", 53, backing))
        else:
            named.append((name, program, tracks[group]))

    clock = _Clock(beats, bpm)
    midi = mido.MidiFile(ticks_per_beat=TPQ, type=1)
    conductor = mido.MidiTrack()
    if title:
        conductor.append(mido.MetaMessage("track_name", name=title[:60], time=0))
    tick = 0
    for at, us in clock.tempos():
        conductor.append(mido.MetaMessage("set_tempo", tempo=us, time=at - tick))
        tick = at
    conductor.append(mido.MetaMessage("time_signature", numerator=4, denominator=4, time=0))
    midi.tracks.append(conductor)

    channels = [c for c in range(16) if c != 9]
    for i, (name, program, ns) in enumerate(named):
        drums = ns and ns[0].is_drum
        channel = 9 if drums else channels[i % len(channels)]
        track = mido.MidiTrack()
        track.append(mido.MetaMessage("track_name", name=name, time=0))
        if not drums:
            track.append(mido.Message("program_change", channel=channel, program=program, time=0))
        events = []
        for n in ns:
            on, off = clock.ticks(n.start), clock.ticks(n.end)
            off = max(off, on + (TPQ // 32 if drums else 1))
            vel = int(min(127, max(1, n.velocity)))
            events.append((on, 1, n.pitch, vel))
            events.append((off, 0, n.pitch, 0))
        events.sort(key=lambda e: (e[0], e[1]))           # offs before ons at the same tick
        last = 0
        for t, is_on, pitch, vel in events:
            track.append(mido.Message("note_on" if is_on else "note_off", channel=channel, note=pitch,
                                      velocity=vel if is_on else 0, time=t - last))
            last = t
        midi.tracks.append(track)
    midi.save(str(path))
    return path


def read(path: str | Path) -> list[Note]:
    """Notes of any MIDI file, with instrument groups from General MIDI programs."""
    import pretty_midi

    from .notes import group_for_program
    pm = pretty_midi.PrettyMIDI(str(path))
    out = []
    for inst in pm.instruments:
        group = group_for_program(inst.program, inst.is_drum)
        for n in inst.notes:
            out.append(Note(float(n.start), float(n.end), int(n.pitch), group, int(n.velocity)))
    return sorted(out, key=lambda n: (n.start, n.pitch))


__all__ = ["write", "read", "DRUMS"]
