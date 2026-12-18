"""Note tracking for one separated, mostly single-note stem (lead vocal, bass).

CREPE (MIT; weights ship inside the torchcrepe package) gives a pitch every 10 ms with a
voicing confidence; notes are cut where the pitch moves and holds for 40 ms, at gaps, and at
onsets in the stem's sound (so repeated syllables on one pitch stay separate notes).
"""
from __future__ import annotations

import numpy as np

from ..audio import MODEL_SR
from ..notes import Note

HOP = 160                      # 10 ms at 16 kHz
RANGES = {"voice": (65.0, 1100.0), "electric_bass": (32.71, 400.0)}       # CREPE starts at C1


def _f0(audio16k: np.ndarray, fmin: float, fmax: float, device: str, model: str):
    import torch
    import torchcrepe
    x = torch.from_numpy(np.ascontiguousarray(audio16k, dtype=np.float32))[None]
    pitch, periodicity = torchcrepe.predict(x, MODEL_SR, HOP, fmin, fmax, model=model, batch_size=512,
                                            device=device, decoder=torchcrepe.decode.viterbi,
                                            return_periodicity=True)
    periodicity = torchcrepe.filter.median(periodicity, 3)
    pitch = torchcrepe.filter.median(pitch, 3)
    return pitch[0].cpu().numpy(), periodicity[0].cpu().numpy()


def simplify(notes: list[Note], ornament: float = 0.12) -> list[Note]:
    """Fold ornaments (a note under `ornament` seconds, touching a neighbour within a semitone) into
    the longer neighbour, so vibrato and scoops do not become strings of tiny notes."""
    notes = sorted(notes, key=lambda n: n.start)
    changed = True
    while changed:
        changed = False
        for i, n in enumerate(notes):
            if n.duration >= ornament:
                continue
            near = [m for m in (notes[i - 1] if i else None, notes[i + 1] if i + 1 < len(notes) else None)
                    if m is not None and abs(m.pitch - n.pitch) <= 1 and
                    min(abs(m.end - n.start), abs(n.end - m.start)) < 0.03]
            if near:
                host = max(near, key=lambda m: m.duration)
                host.start, host.end = min(host.start, n.start), max(host.end, n.end)
                notes.pop(i)
                changed = True
                break
    return notes


def track(audio16k: np.ndarray, instrument: str = "voice", device: str = "cpu", model: str = "full",
          confidence: float = 0.45, shortest: float = 0.07, label: str = "", ornaments: bool = False) -> list[Note]:
    import librosa
    fmin, fmax = RANGES.get(instrument, RANGES["voice"])
    f0, conf = _f0(audio16k, fmin, fmax, device, model)
    n = len(f0)
    rms = librosa.feature.rms(y=audio16k, frame_length=1024, hop_length=HOP, center=True)[0][:n]
    db = 20 * np.log10(rms + 1e-9)
    loud = db > np.percentile(db, 95) - 35
    voiced = (conf >= confidence) & loud & (f0 > 0)
    midi = np.where(voiced, 69 + 12 * np.log2(np.maximum(f0, 1e-3) / 440.0), np.nan)
    from scipy.ndimage import median_filter
    smooth = median_filter(np.nan_to_num(midi, nan=0.0), size=7, mode="nearest")
    midi = np.where(voiced, smooth, np.nan)
    env = librosa.onset.onset_strength(y=audio16k, sr=MODEL_SR, hop_length=HOP)
    onsets = set(librosa.onset.onset_detect(onset_envelope=env, sr=MODEL_SR, hop_length=HOP, units="frames",
                                            backtrack=True, delta=0.15).tolist())
    source = label or f"pitch:{instrument}"
    notes: list[Note] = []
    seg: list[int] = []

    def close():
        if len(seg) * HOP / MODEL_SR >= shortest:
            core = midi[seg[len(seg) // 5: len(seg) - len(seg) // 5] or seg]
            pitch = int(round(float(np.nanmedian(core))))
            notes.append(Note(seg[0] * HOP / MODEL_SR, (seg[-1] + 1) * HOP / MODEL_SR, pitch, instrument,
                              sources={source}))
        seg.clear()

    t = 0
    while t < n:
        if not voiced[t]:
            close()
            t += 1
            continue
        if seg:
            ref = np.nanmedian(midi[seg[-10:]])
            ahead = midi[t:t + 6]
            moved = len(ahead) == 6 and np.all(np.abs(ahead - ref) > 0.8)
            struck = t in onsets and len(seg) * HOP / MODEL_SR >= shortest
            if moved or struck:
                close()
        seg.append(t)
        t += 1
    close()
    return notes if ornaments else simplify(notes)
