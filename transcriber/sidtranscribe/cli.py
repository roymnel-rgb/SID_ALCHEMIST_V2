"""sid-transcribe: turn a recording into multitrack MIDI for SID Alchemist, on this computer."""
from __future__ import annotations

import argparse
import sys
from pathlib import Path

import os

from . import __version__

os.environ.setdefault("PYTORCH_CUDA_ALLOC_CONF", "expandable_segments:True")


def _doctor() -> int:
    from . import hardware
    from .backends.muscriptor_backend import CPU_GB, GPU_GB, SIZES
    hw = hardware.detect()
    for line in hardware.describe(hw):
        print(line)
    for size in SIZES:
        where = hardware.device_for(hw, GPU_GB[size])
        note = "" if where == "cuda" or hw.ram_gb >= CPU_GB[size] else " (not enough memory)"
        print(f"MuScriptor {size}: would run on the {'graphics card' if where == 'cuda' else 'processor'}{note}")
    problems = 0
    for name, module in (("MuScriptor", "muscriptor"), ("Demucs", "demucs"), ("librosa", "librosa"),
                         ("mido", "mido")):
        try:
            __import__(module)
            print(f"{name}: installed")
        except ImportError:
            print(f"{name}: MISSING")
            problems += 1
    try:
        from huggingface_hub import HfApi
        for size in SIZES:
            try:
                HfApi().auth_check(f"MuScriptor/muscriptor-{size}")
                print(f"Access to muscriptor-{size}: yes")
            except Exception as exc:            # gated, not logged in, or offline
                kind = type(exc).__name__
                if "Offline" in kind or "Connection" in kind or "Timeout" in kind:
                    print(f"Access to muscriptor-{size}: could not check ({kind}: no internet connection?)")
                else:
                    print(f"Access to muscriptor-{size}: no ({kind}). Accept the licence on "
                          f"huggingface.co/MuScriptor/muscriptor-{size} and run 'hf auth login'.")
    except ImportError:
        problems += 1
    return 1 if problems else 0


def main(argv: list[str] | None = None) -> int:
    p = argparse.ArgumentParser(prog="sid-transcribe", description=__doc__)
    p.add_argument("audio", nargs="?", help="MP3, WAV or FLAC file (or 'doctor' to check this computer)")
    p.add_argument("-o", "--output", help="MIDI file to write (default: next to the audio)")
    p.add_argument("--model", default="medium", choices=["small", "medium", "large"],
                   help="MuScriptor size (default medium; large is about 4 times slower and was not measurably "
                        "better on the benchmark)")
    p.add_argument("--mode", default="fusion", choices=["mix", "stems", "fusion"],
                   help="mix: whole recording; stems: Demucs stems; fusion: both combined (default)")
    p.add_argument("--no-conditioning", action="store_true",
                   help="skip the second pass that is told which instruments the first pass heard")
    p.add_argument("--threshold", type=float, default=0.5,
                   help="keep notes found by at least this share of the passes able to hear them (0-1; "
                        "default 0.5, the benchmark's best; 0 keeps everything)")
    p.add_argument("--cleanup", action="store_true", help="drop very short unconfirmed notes and overtone duplicates")
    p.add_argument("--quantize", action="store_true", help="snap notes to the beat grid")
    p.add_argument("--grid", type=int, default=4, help="steps per beat when quantizing (4 = sixteenths)")
    p.add_argument("--device", default="auto", help="auto, cpu or cuda")
    p.add_argument("--beam", type=int, default=1, help="beam search width (1 = greedy)")
    p.add_argument("--start", type=float, help="first second of the recording to use")
    p.add_argument("--end", type=float, help="last second of the recording to use")
    p.add_argument("--weights", help="local MuScriptor safetensors file instead of the download")
    p.add_argument("--one-vocal-track", action="store_true", help="do not split lead and backing vocals")
    p.add_argument("--track-lines", action="store_true",
                   help="also follow the vocal and bass stems note by note with CREPE (needs torchcrepe)")
    p.add_argument("--save-passes", action="store_true",
                   help="also write every pass's raw notes (.passes.json), for comparing methods")
    p.add_argument("--version", action="version", version=f"%(prog)s {__version__}")
    a = p.parse_args(argv)
    if a.audio in (None, "doctor"):
        return _doctor()

    from . import engine
    src = Path(a.audio)
    out = Path(a.output) if a.output else src.with_suffix(".mid")
    opts = engine.Options(model=a.model, mode=a.mode, conditioning=not a.no_conditioning,
                          threshold=a.threshold, cleanup=a.cleanup, quantize=a.quantize, grid=a.grid,
                          device=a.device, beam=a.beam, start=a.start, end=a.end, weights=a.weights,
                          split_vocals=not a.one_vocal_track, pitch_tracking=a.track_lines)

    def progress(f):
        print(f"\rProgress: {100 * f:5.1f} %", end="", file=sys.stderr, flush=True)

    def log(msg):
        print(f"\r{msg}", file=sys.stderr, flush=True)

    try:
        result = engine.transcribe(src, opts, log=log, progress=progress)
    except Exception as exc:                     # shown to the user, not a traceback
        print(f"\nTranscription failed: {exc}", file=sys.stderr)
        return 1
    engine.save(result, out, title=src.stem, split_vocals=opts.split_vocals, passes=a.save_passes)
    tracks = {}
    for n in result.notes:
        tracks[n.instrument] = tracks.get(n.instrument, 0) + 1
    print(f"\nWrote {out}: {len(result.notes)} notes, " +
          ", ".join(f"{k} {v}" for k, v in sorted(tracks.items(), key=lambda kv: -kv[1])), file=sys.stderr)
    print(f"Time: {result.seconds.get('total', 0):.0f} s", file=sys.stderr)
    return 0


if __name__ == "__main__":
    sys.exit(main())
