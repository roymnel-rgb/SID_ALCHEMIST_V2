"""Run one transcription method over benchmark clips and save its raw output.

    python -m bench.run muscriptor-large CLIP.flac ... --out results/
    python -m bench.run yourmt3 CLIP.flac ... --out results/      (needs YMT3_DIR, see the workflow)
    python -m bench.run basic-pitch CLIP.flac ... --out results/

For MuScriptor every pass is kept (mix, mix conditioned on the instruments heard, and each Demucs
stem), so bench/report.py can score combinations, thresholds and clean-up offline.
Printed lines starting with RESULT are what the GitHub workflow collects.
"""
from __future__ import annotations

import argparse
import base64
import gzip
import json
import os
import sys
import time
from pathlib import Path

from sidtranscribe.notes import Note


def _dump(notes: list[Note]) -> list[list]:
    return [[round(n.start, 4), round(n.end, 4), n.pitch, n.instrument] for n in notes]


def run_muscriptor(size: str, clips: list[Path], out: Path) -> None:
    from sidtranscribe import engine, hardware
    from sidtranscribe.backends.muscriptor_backend import GPU_GB, MuScriptor
    hw = hardware.detect()
    device = hardware.device_for(hw, GPU_GB[size])
    t = time.perf_counter()
    model = MuScriptor(size, device)
    load_s = time.perf_counter() - t
    for clip in clips:
        opts = engine.Options(model=size, mode="fusion", conditioning=True, cleanup=False, threshold=0.0)
        r = engine.transcribe(clip, opts, log=lambda m: print(m, file=sys.stderr), model=model)
        mix_delay = None
        if r.grid is not None:
            mix_delay = float(r.grid.with_onset_delay([n.start for n in r.passes["mix"]]).onset_delay or 0.0)
        save(out, f"muscriptor-{size}", clip, {k: _dump(v) for k, v in r.raw_passes.items()},
             {"seconds": r.seconds, "load_seconds": round(load_s, 1), "device": device, "beats": r.beats,
              "bpm": r.bpm, "onset_delay_mix": mix_delay})


def run_yourmt3(clips: list[Path], out: Path) -> None:
    """YourMT3+ YPTF.MoE+Multi (noPS), the model the MuScriptor paper compares against."""
    from sidtranscribe.midi_out import read          # before leaving this directory
    root = Path(os.environ["YMT3_DIR"]).resolve()
    sys.path[:0] = [str(root / "amt/src"), str(root)]
    os.chdir(root)
    import torch
    from model_helper import load_model_checkpoint, transcribe
    precision = "16" if torch.cuda.is_available() else "32"
    args = ["mc13_256_g4_all_v7_mt3f_sqr_rms_moe_wf4_n8k2_silu_rope_rp_b36_nops@last.ckpt", "-p", "2024",
            "-tk", "mc13_full_plus_256", "-dec", "multi-t5", "-nl", "26", "-enc", "perceiver-tf", "-sqr", "1",
            "-ff", "moe", "-wf", "4", "-nmoe", "8", "-kmoe", "2", "-act", "silu", "-epe", "rope", "-rp", "1",
            "-ac", "spec", "-hop", "300", "-atc", "1", "-pr", precision]
    device = "cuda" if torch.cuda.is_available() else "cpu"
    model = load_model_checkpoint(args=args, device="cpu").to(device)
    for clip in clips:
        t = time.perf_counter()
        midi = transcribe(model, {"filepath": str(clip), "track_name": clip.stem})
        notes = read(midi)
        save(out, "yourmt3", clip, {"mix": _dump(notes)}, {"seconds": {"mix": round(time.perf_counter() - t, 1)},
                                                           "device": device})


def run_crepe_stems(clips: list[Path], out: Path) -> None:
    """Demucs stems, then CREPE note tracking on the vocal and bass stems (no MuScriptor needed)."""
    from sidtranscribe import audio, separate
    from sidtranscribe.backends import pitchtrack
    for clip in clips:
        t = time.perf_counter()
        stereo = audio.load(clip)
        stems = separate.separate(stereo)
        t_sep = time.perf_counter() - t
        passes, seconds = {}, {"separation": round(t_sep, 1)}
        for stem, inst in (("vocals", "voice"), ("bass", "electric_bass")):
            t = time.perf_counter()
            x16 = audio.mono(stems[stem])
            passes[f"pitch:{stem}"] = _dump(pitchtrack.track(x16, inst, ornaments=True))
            seconds[f"pitch:{stem}"] = round(time.perf_counter() - t, 1)
        save(out, "crepe-stems", clip, passes, {"seconds": seconds})


def run_basic_pitch(clips: list[Path], out: Path) -> None:
    """Spotify Basic Pitch: instrument-agnostic, included only as a baseline."""
    from basic_pitch.inference import predict
    for clip in clips:
        t = time.perf_counter()
        _, _, events = predict(str(clip))
        notes = [Note(float(s), float(e), int(p), "acoustic_piano") for s, e, p, *_ in events]
        save(out, "basic-pitch", clip, {"mix": _dump(notes)}, {"seconds": {"mix": round(time.perf_counter() - t, 1)}})


def save(out: Path, method: str, clip: Path, passes: dict, info: dict) -> None:
    out.mkdir(parents=True, exist_ok=True)
    record = {"method": method, "clip": clip.stem, "passes": passes, "info": info}
    path = out / f"{method}__{clip.stem}.json"
    path.write_text(json.dumps(record))
    blob = base64.b64encode(gzip.compress(path.read_bytes())).decode()
    print(f"RESULT {path.name} {blob}", flush=True)


def main() -> None:
    p = argparse.ArgumentParser()
    p.add_argument("method")
    p.add_argument("clips", nargs="+", type=Path)
    p.add_argument("--out", type=Path, default=Path("results"))
    a = p.parse_args()
    clips = [c.resolve() for c in a.clips]
    out = a.out.resolve()
    if a.method.startswith("muscriptor-"):
        run_muscriptor(a.method.split("-", 1)[1], clips, out)
    elif a.method == "yourmt3":
        run_yourmt3(clips, out)
    elif a.method == "basic-pitch":
        run_basic_pitch(clips, out)
    elif a.method == "crepe-stems":
        run_crepe_stems(clips, out)
    else:
        sys.exit(f"unknown method {a.method}")


if __name__ == "__main__":
    main()
