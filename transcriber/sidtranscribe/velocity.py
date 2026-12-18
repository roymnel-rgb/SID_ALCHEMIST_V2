"""Note velocities measured from the audio.

The transcription models give no dynamics, so each note's loudness is read from a constant-Q
spectrogram at its pitch just after it starts, in the stem it came from when stems exist.
This follows the recording's dynamics only roughly; the benchmark has no reference for it.
"""
from __future__ import annotations

import numpy as np

from .notes import Note

LOWEST = 24          # C1
BINS = 96            # eight octaves


def _cqt_db(audio: np.ndarray, sr: int, hop: int) -> np.ndarray:
    import librosa
    c = np.abs(librosa.cqt(audio, sr=sr, hop_length=hop, fmin=librosa.midi_to_hz(LOWEST), n_bins=BINS,
                           bins_per_octave=12))
    return librosa.amplitude_to_db(c, ref=np.max(c) if c.size else 1.0, top_db=80.0)


def _onset_db(audio: np.ndarray, sr: int, hop: int) -> np.ndarray:
    import librosa
    env = librosa.onset.onset_strength(y=audio, sr=sr, hop_length=hop)
    return 20 * np.log10(env / (env.max() + 1e-9) + 1e-4)


def assign(notes: list[Note], sources: dict[str, np.ndarray], sr: int, route=None, hop: int = 512) -> None:
    """Set note.velocity in place. `sources` maps a name to mono audio; `route(note)` picks one."""
    if not notes:
        return
    cache: dict[tuple[str, bool], np.ndarray] = {}
    raw = []
    for n in notes:
        name = route(n) if route else next(iter(sources))
        key = (name, n.is_drum)
        if key not in cache:
            cache[key] = _onset_db(sources[name], sr, hop) if n.is_drum else _cqt_db(sources[name], sr, hop)
        table = cache[key]
        a = int(n.start * sr / hop)
        b = max(a + 1, int((n.start + 0.08) * sr / hop))
        if n.is_drum:
            raw.append(float(table[a:b].max()) if a < len(table) else -60.0)
        else:
            row = n.pitch - LOWEST
            if 0 <= row < BINS and a < table.shape[1]:
                raw.append(float(table[row, a:b].max()))
            else:
                raw.append(-60.0)
    raw = np.array(raw)
    for kind in (True, False):
        idx = [i for i, n in enumerate(notes) if n.is_drum == kind]
        if not idx:
            continue
        vals = raw[idx]
        top = np.percentile(vals, 95)
        scaled = np.clip((vals - (top - 30.0)) / 30.0, 0.0, 1.0)      # a 30 dB range
        for i, s in zip(idx, scaled):
            notes[i].velocity = int(round(40 + 87 * s ** 0.8))
