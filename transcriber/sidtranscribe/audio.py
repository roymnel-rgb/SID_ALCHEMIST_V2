"""Reading MP3, WAV and FLAC (and anything ffmpeg can decode) as float32 stereo."""
from __future__ import annotations

import shutil
import subprocess
from math import gcd
from pathlib import Path

import numpy as np

SR = 44100
MODEL_SR = 16000


class AudioError(RuntimeError):
    pass


def resample(x: np.ndarray, sr_in: int, sr_out: int) -> np.ndarray:
    if sr_in == sr_out:
        return x
    from scipy.signal import resample_poly
    g = gcd(sr_in, sr_out)
    return resample_poly(x, sr_out // g, sr_in // g, axis=-1).astype(np.float32)


def _ffmpeg(path: Path, sr: int) -> np.ndarray:
    if not shutil.which("ffmpeg"):
        raise AudioError(f"Cannot read {path.name}: install ffmpeg (sudo apt install ffmpeg)")
    run = subprocess.run(["ffmpeg", "-v", "error", "-nostdin", "-i", str(path), "-f", "f32le", "-ac", "2",
                          "-ar", str(sr), "-"], capture_output=True)
    if run.returncode != 0 or not run.stdout:
        raise AudioError(f"Cannot read {path.name}: {run.stderr.decode(errors='replace').strip()[:300]}")
    return np.frombuffer(run.stdout, np.float32).reshape(-1, 2).T.copy()


def load(path: str | Path, sr: int = SR, start: float | None = None, end: float | None = None) -> np.ndarray:
    """Audio as float32 [2, samples] at `sr`, optionally only the part from `start` to `end` seconds."""
    path = Path(path)
    if not path.is_file():
        raise AudioError(f"No such file: {path}")
    try:
        import soundfile as sf
        data, file_sr = sf.read(str(path), dtype="float32", always_2d=True)
        x = data.T
    except Exception:
        x, file_sr = _ffmpeg(path, sr), sr
    if x.shape[0] == 1:
        x = np.repeat(x, 2, axis=0)
    x = x[:2]
    if start is not None or end is not None:
        a = int(max(0.0, start or 0.0) * file_sr)
        b = x.shape[1] if end is None else int(end * file_sr)
        x = x[:, a:b]
    x = resample(x, file_sr, sr)
    if x.shape[1] < sr // 10:
        raise AudioError(f"{path.name} holds less than a tenth of a second of audio")
    peak = float(np.abs(x).max())
    if peak > 1.0:
        x = x / peak
    return np.ascontiguousarray(x, dtype=np.float32)


def mono(x: np.ndarray, sr: int = SR, to: int = MODEL_SR) -> np.ndarray:
    return np.ascontiguousarray(resample(x.mean(axis=0), sr, to), dtype=np.float32)
