"""Note-level transcription metrics, computed with mir_eval as in MT3, YourMT3+ and MuScriptor.

* onset:  pitch right and onset within 50 ms (instrument ignored)
* offset: onset as above and offset within max(50 ms, 20 % of the note)
* frame:  piano-roll overlap at a 62.5 ms resolution
* drums:  drum hits by class (kick, snare, hi-hat...), onset within 50 ms
* multi:  offset criterion and the instrument group right (drums: onset and class)
* multi_onset: onset criterion and the instrument group right
Plus onset error and duration agreement of the onset-matched notes, and per-family scores.

Like the MuScriptor paper, references drop the shorter of two overlapping notes with the same
instrument and pitch, which no tokenised model can produce.
"""
from __future__ import annotations

from collections import defaultdict

import mir_eval
import numpy as np

from sidtranscribe.notes import DRUMS, FAMILY, Note, drum_class

ONSET_TOLERANCE = 0.05
FRAME_HOP = 0.0625


def remove_same_pitch_overlaps(notes: list[Note]) -> list[Note]:
    groups: dict[tuple[str, int], list[Note]] = defaultdict(list)
    for n in notes:
        groups[(n.instrument, n.pitch)].append(n)
    out = []
    for (instrument, _), ns in groups.items():
        ns.sort(key=lambda n: n.start)
        kept: list[Note] = []
        for n in ns:
            if instrument != DRUMS and kept and n.start < kept[-1].end:
                if n.duration > kept[-1].duration:
                    kept[-1] = n
                continue
            kept.append(n)
        out.extend(kept)
    return sorted(out, key=lambda n: (n.start, n.pitch))


def _arrays(notes: list[Note], drums: bool = False):
    if not notes:
        return np.zeros((0, 2)), np.zeros(0)
    if drums:
        intervals = np.array([[n.start, n.start + 0.01] for n in notes])
        hz = np.array([100.0 * 2 ** drum_class(n.pitch) for n in notes])      # classes far apart
    else:
        intervals = np.array([[n.start, max(n.end, n.start + 0.005)] for n in notes])
        hz = 440.0 * 2 ** ((np.array([n.pitch for n in notes], float) - 69) / 12)
    return intervals, hz


def _match(ref: list[Note], est: list[Note], offsets: bool, drums: bool = False) -> list[tuple[int, int]]:
    if not ref or not est:
        return []
    ri, rh = _arrays(ref, drums)
    ei, eh = _arrays(est, drums)
    return mir_eval.transcription.match_notes(
        ri, rh, ei, eh, onset_tolerance=ONSET_TOLERANCE, pitch_tolerance=50.0,
        offset_ratio=0.2 if offsets and not drums else None, offset_min_tolerance=0.05)


def _frames(notes: list[Note], length: int, start: float) -> np.ndarray:
    roll = np.zeros((128, length), bool)
    for n in notes:
        a = max(0, int(np.ceil((n.start - start) / FRAME_HOP - 0.5)))
        b = min(length, int(np.ceil((n.end - start) / FRAME_HOP - 0.5)))
        if b > a:
            roll[n.pitch, a:b] = True
    return roll


def _counts(tp: int, n_ref: int, n_est: int) -> dict:
    return {"tp": tp, "ref": n_ref, "est": n_est}


def evaluate(reference: list[Note], estimate: list[Note], window: tuple[float, float] | None = None) -> dict:
    """Counts for one clip. Only notes starting inside `window` are judged."""
    ref = remove_same_pitch_overlaps(reference)
    est = list(estimate)
    if window:
        a, b = window
        ref = [n for n in ref if a <= n.start < b]
        est = [n for n in est if a <= n.start < b]
    ref_p = [n for n in ref if not n.is_drum]
    est_p = [n for n in est if not n.is_drum]
    ref_d = [n for n in ref if n.is_drum]
    est_d = [n for n in est if n.is_drum]
    out: dict = {}

    onset_pairs = _match(ref_p, est_p, offsets=False)
    out["onset"] = _counts(len(onset_pairs), len(ref_p), len(est_p))
    out["offset"] = _counts(len(_match(ref_p, est_p, offsets=True)), len(ref_p), len(est_p))
    out["drums"] = _counts(len(_match(ref_d, est_d, offsets=False, drums=True)), len(ref_d), len(est_d))

    # Frames over the judged span (or the notes' extent).
    lo = window[0] if window else min([n.start for n in ref + est], default=0.0)
    hi = window[1] if window else max([n.end for n in ref + est], default=0.0)
    length = max(1, int(np.ceil((hi - lo) / FRAME_HOP)))
    fr, fe = _frames(ref_p, length, lo), _frames(est_p, length, lo)
    out["frame"] = _counts(int((fr & fe).sum()), int(fr.sum()), int(fe.sum()))

    # Instrument-aware matching, group by group.
    groups = {n.instrument for n in ref + est}
    multi = [0, 0, 0]
    multi_on = [0, 0, 0]
    family: dict[str, list[int]] = defaultdict(lambda: [0, 0, 0])
    for g in groups:
        r = [n for n in ref if n.instrument == g]
        e = [n for n in est if n.instrument == g]
        drums = g == DRUMS
        tp_off = len(_match(r, e, offsets=True, drums=drums))
        tp_on = len(_match(r, e, offsets=False, drums=drums))
        for acc, tp in ((multi, tp_off), (multi_on, tp_on)):
            acc[0] += tp
            acc[1] += len(r)
            acc[2] += len(e)
    for fam in {FAMILY.get(n.instrument, "other") for n in ref + est}:
        r = [n for n in ref if FAMILY.get(n.instrument, "other") == fam]
        e = [n for n in est if FAMILY.get(n.instrument, "other") == fam]
        drums = fam == "drums"
        family[fam] = [len(_match(r, e, offsets=False, drums=drums)), len(r), len(e)]
    out["multi"] = _counts(*multi)
    out["multi_onset"] = _counts(*multi_on)
    out["family"] = {k: _counts(*v) for k, v in family.items()}

    # Timing of the notes that were found.
    errors, durations = [], []
    for i, j in onset_pairs:
        errors.append(est_p[j].start - ref_p[i].start)
        rd, ed = ref_p[i].duration, est_p[j].duration
        durations.append(abs(ed - rd) <= max(0.05, 0.2 * rd))
    out["onset_errors_ms"] = [round(1000 * e, 2) for e in errors]
    out["duration_ok"] = [bool(d) for d in durations]
    return out


def f1(c: dict) -> tuple[float, float, float]:
    p = c["tp"] / c["est"] if c["est"] else (1.0 if not c["ref"] else 0.0)
    r = c["tp"] / c["ref"] if c["ref"] else (1.0 if not c["est"] else 0.0)
    f = 2 * p * r / (p + r) if p + r else 0.0
    return p, r, f


KEYS = ("onset", "offset", "frame", "drums", "multi", "multi_onset")


def summarize(clips: list[dict]) -> dict:
    """Mean of per-clip F1 (as the papers report) and pooled precision/recall/F1."""
    summary: dict = {"clips": len(clips)}
    for key in KEYS:
        scored = [c[key] for c in clips if c[key]["ref"] or c[key]["est"]]
        if key == "drums":
            scored = [c[key] for c in clips if c[key]["ref"]]          # only clips with drums
        if not scored:
            continue
        pooled = {k: sum(s[k] for s in scored) for k in ("tp", "ref", "est")}
        p, r, f = f1(pooled)
        summary[key] = {"f1_mean": float(np.mean([f1(s)[2] for s in scored])), "precision": p, "recall": r,
                        "f1_pooled": f}
    errors = [abs(e) for c in clips for e in c["onset_errors_ms"]]
    oks = [d for c in clips for d in c["duration_ok"]]
    if errors:
        summary["onset_error_ms"] = {"mean_abs": float(np.mean(errors)), "median_abs": float(np.median(errors)),
                                     "within_20ms": float(np.mean(np.array(errors) <= 20))}
        summary["duration_within_20pct"] = float(np.mean(oks))
    fams: dict[str, dict] = defaultdict(lambda: {"tp": 0, "ref": 0, "est": 0})
    for c in clips:
        for fam, cnt in c["family"].items():
            for k in ("tp", "ref", "est"):
                fams[fam][k] += cnt[k]
    summary["family_onset_f1"] = {fam: round(f1(c)[2], 4) for fam, c in sorted(fams.items()) if c["ref"]}
    return summary
