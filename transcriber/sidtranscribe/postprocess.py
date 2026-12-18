"""Combining transcription passes and cleaning up the result.

Every step here is optional and is judged by the benchmark (bench/), not assumed to help.
"""
from __future__ import annotations

from collections import Counter, defaultdict

from .notes import DRUMS, FAMILY, Note, drum_class, sort_notes


def _key(n: Note) -> tuple[str, int]:
    if n.is_drum:
        return ("drums", drum_class(n.pitch))
    return (FAMILY.get(n.instrument, "other"), n.pitch)


def combine(passes: dict[str, list[Note]], covers: dict[str, set[str]] | None = None,
            prefer: dict[str, list[str]] | None = None, tolerance: float = 0.05) -> list[Note]:
    """Union of several transcriptions of the same audio.

    Notes from different passes are the same note when their family and pitch agree (drums: drum
    class) and they start within `tolerance` seconds. Each note's confidence is the share of the
    passes able to produce that family (`covers`: pass -> families) that found it. Timing and
    instrument come from the first pass in `prefer[family]` that found it, else the earliest pass.
    """
    names = list(passes)
    covers = covers or {}
    prefer = prefer or {}
    found = defaultdict(list)
    for name in names:
        for n in passes[name]:
            found[_key(n)].append((n.start, name, n))
    out: list[Note] = []
    for key, items in found.items():
        family = key[0]
        able = [p for p in names if family in covers.get(p, {family})] or names
        items.sort(key=lambda x: x[0])
        clusters: list[list[tuple[float, str, Note]]] = []
        for item in items:
            for cluster in reversed(clusters[-4:]):
                if abs(item[0] - cluster[0][0]) <= tolerance and item[1] not in {c[1] for c in cluster}:
                    cluster.append(item)
                    break
            else:
                clusters.append([item])
        order = prefer.get(family, []) + names
        for cluster in clusters:
            by_pass = {c[1]: c[2] for c in cluster}
            rep_pass = next(p for p in order if p in by_pass)
            rep = by_pass[rep_pass]
            votes = Counter(c[2].instrument for c in cluster)
            top, top_votes = votes.most_common(1)[0]
            instrument = rep.instrument if votes[rep.instrument] == top_votes else top
            note = Note(rep.start, rep.end, rep.pitch, instrument, rep.velocity,
                        confidence=round(len(by_pass) / len(able), 3), sources=set(by_pass))
            out.append(note)
    return sort_notes(out)


def drop_runaways(notes: list[Note], chunk: float = 5.0, repeats: int = 40, drum_repeats: int = 60) -> list[Note]:
    """Remove the output of a chunk where the model got stuck repeating itself.

    MuScriptor decodes 5-second chunks; now and then greedy decoding loops and fills a chunk with
    hundreds of copies of one note (seen with the small model on dense rock). A pitch struck more
    than `repeats` times in one chunk (drum sounds: `drum_repeats`) marks that instrument's notes
    in that chunk as unusable.
    """
    counts = Counter((int(n.start // chunk), n.instrument, n.pitch) for n in notes)
    bad = {(c, inst) for (c, inst, _), k in counts.items()
           if k > (drum_repeats if inst == DRUMS else repeats)}
    if not bad:
        return notes
    return [n for n in notes if (int(n.start // chunk), n.instrument) not in bad]


def keep_confident(notes: list[Note], threshold: float) -> list[Note]:
    return [n for n in notes if n.confidence >= threshold - 1e-9]


def merge_fragments(notes: list[Note], gap: float = 0.03) -> list[Note]:
    """Join a note to the next one of the same instrument and pitch when they almost touch."""
    groups = defaultdict(list)
    for n in notes:
        groups[(n.instrument, n.pitch)].append(n)
    out = []
    for (instrument, _), ns in groups.items():
        ns.sort(key=lambda n: n.start)
        if instrument == DRUMS:
            out.extend(ns)
            continue
        current = ns[0]
        for n in ns[1:]:
            if n.start - current.end <= gap:
                current.end = max(current.end, n.end)
                current.confidence = max(current.confidence, n.confidence)
            else:
                out.append(current)
                current = n
        out.append(current)
    return sort_notes(out)


def drop_short(notes: list[Note], shortest: float = 0.04) -> list[Note]:
    """Remove very short pitched notes unless every pass agreed on them."""
    return [n for n in notes if n.is_drum or n.duration >= shortest or n.confidence >= 1.0]


def drop_harmonic_duplicates(notes: list[Note], tolerance: float = 0.035) -> list[Note]:
    """Remove a note an octave, twelfth or two octaves above a better-supported note that starts
    and ends with it: the usual way transcribers mistake an overtone for a note."""
    pitched = sorted((n for n in notes if not n.is_drum), key=lambda n: n.start)
    dropped = set()
    for i, low in enumerate(pitched):
        for high in pitched[i + 1:]:
            if high.start - low.start > tolerance:
                break
            for a, b in ((low, high), (high, low)):
                if id(b) in dropped or b.pitch - a.pitch not in (12, 19, 24):
                    continue
                overlap = min(a.end, b.end) - max(a.start, b.start)
                if overlap >= 0.7 * b.duration and b.confidence < a.confidence:
                    dropped.add(id(b))
    return sort_notes([n for n in notes if id(n) not in dropped])


def cleanup(notes: list[Note], harmonics: bool = True, merge: bool = False) -> list[Note]:
    """Merging touching notes is off by default: on RWC-P it joined real repeated notes and cut
    YourMT3+'s onset F1 from 42.8 to 34.1."""
    if merge:
        notes = merge_fragments(notes)
    notes = drop_short(notes)
    if harmonics:
        notes = drop_harmonic_duplicates(notes)
    return notes


def lead_line(notes: list[Note]) -> tuple[list[Note], list[Note]]:
    """Split sung notes into the top line (lead) and the rest (backing), for a monophonic melody."""
    voice = sorted(notes, key=lambda n: (n.start, -n.pitch))
    lead, backing = [], []
    for n in voice:
        clash = [m for m in lead if m.start < n.end - 0.03 and n.start < m.end - 0.03]
        if not clash:
            lead.append(n)
        elif all(n.pitch > m.pitch for m in clash) and all(abs(n.start - m.start) < 0.03 for m in clash):
            for m in clash:
                lead.remove(m)
                backing.append(m)
            lead.append(n)
        else:
            backing.append(n)
    return sort_notes(lead), sort_notes(backing)
