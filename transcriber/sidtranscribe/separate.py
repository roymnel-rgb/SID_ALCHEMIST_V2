"""Source separation with Demucs (HT-Demucs, MIT licence): drums, bass, other and vocals.

The weights come from the Hugging Face mirror adefossez/HTDemucs as safetensors, so nothing is
unpickled. Runs on the GPU when there is room, otherwise on the CPU.
"""
from __future__ import annotations

import json
from fractions import Fraction

import numpy as np

from .audio import SR

REPO, FILE = "adefossez/HTDemucs", "955717e8.safetensors"


def _decode(value):
    if isinstance(value, dict) and value.get("_type") == "fraction":
        return Fraction(value["numerator"], value["denominator"])
    if isinstance(value, dict):
        return {k: _decode(v) for k, v in value.items()}
    if isinstance(value, list):
        return [_decode(v) for v in value]
    return value


def load_model():
    from demucs.htdemucs import HTDemucs
    from huggingface_hub import hf_hub_download
    from safetensors import safe_open
    from safetensors.torch import load_file

    path = hf_hub_download(REPO, FILE)
    with safe_open(path, "pt") as f:
        meta = f.metadata()
    if meta.get("klass") != "demucs.htdemucs.HTDemucs":
        raise RuntimeError(f"Unexpected Demucs model class {meta.get('klass')}")
    kwargs = _decode(json.loads(meta["kwargs"]))
    model = HTDemucs(**kwargs)
    model.load_state_dict(load_file(path))
    model.eval()
    return model


def separate(audio: np.ndarray, device: str = "cpu", shifts: int = 1, progress=None) -> dict[str, np.ndarray]:
    """Stereo 44.1 kHz audio [2, n] -> {'drums', 'bass', 'other', 'vocals'} at the same rate."""
    import torch
    from demucs.apply import apply_model

    model = load_model()
    wav = torch.from_numpy(np.ascontiguousarray(audio, dtype=np.float32))
    ref = wav.mean(0)
    mean, std = ref.mean(), ref.std() + 1e-8
    x = ((wav - mean) / std)[None]

    def callback(info):
        if progress and info.get("state") == "end":
            progress(min(1.0, info.get("segment_offset", 0) / max(1, audio.shape[1])))

    def run(dev):
        with torch.inference_mode():
            return apply_model(model, x, device=dev, shifts=shifts, split=True, overlap=0.25,
                               segment=float(model.segment), callback=callback)[0]

    try:
        out = run(device)
    except RuntimeError as exc:
        if device == "cpu" or "out of memory" not in str(exc).lower():
            raise
        torch.cuda.empty_cache()
        out = run("cpu")
    out = out.cpu() * std + mean
    return {name: out[i].numpy().astype(np.float32) for i, name in enumerate(model.sources)}


__all__ = ["separate", "load_model", "SR"]
