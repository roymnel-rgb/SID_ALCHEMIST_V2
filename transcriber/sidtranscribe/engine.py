"""Audio file -> notes per instrument -> multitrack MIDI.

Modes (the benchmark in bench/ decides which is the default):
* mix:    MuScriptor on the full recording; optionally a second pass conditioned on the
          instruments the first pass found (MuScriptor's instrument conditioning).
* stems:  Demucs splits vocals, bass, drums and the rest; each stem is transcribed with only
          its plausible instruments allowed.
* fusion: both; notes found by several passes gain confidence, and each family takes its timing
          from the pass expected to hear it best (vocals from the vocal stem, and so on).
"""
from __future__ import annotations

import json
import time
from collections import Counter
from dataclasses import asdict, dataclass, field
from pathlib import Path

import numpy as np

from . import audio as audio_io
from . import hardware, midi_out, postprocess, velocity
from .notes import DRUMS, FAMILY, Note, sort_notes

BASS = ["electric_bass", "acoustic_bass", "contrabass", "synth_lead"]
# Which pass may produce which families, and which pass is trusted first for each family.
STEM_INSTRUMENTS = {"vocals": ["voice"], "bass": BASS, "drums": [DRUMS]}
PREFER = {"vocals": ["pitch:vocals", "stem:vocals", "mix:conditioned", "mix"],
          "bass": ["pitch:bass", "stem:bass", "mix:conditioned", "mix"],
          "drums": ["stem:drums", "mix:conditioned", "mix"]}


@dataclass
class Options:
    model: str = "medium"             # large was not measurably better on RWC-P and is ~4x slower
    mode: str = "fusion"
    conditioning: bool = True
    threshold: float = 0.5            # best multi-instrument F1 on RWC-P (see docs/TRANSCRIPTION.md)
    cleanup: bool = False             # no measurable gain on RWC-P
    harmonics: bool = True
    quantize: bool = False
    grid: int = 4
    device: str = "auto"
    beam: int = 1
    start: float | None = None
    end: float | None = None
    weights: str | None = None
    split_vocals: bool = True
    pitch_tracking: bool = False      # CREPE note tracking of the vocal and bass stems as extra passes


@dataclass
class Result:
    notes: list[Note]
    beats: list[float] = field(default_factory=list)
    bpm: float = 120.0
    onset_delay: float = 0.0
    passes: dict[str, list[Note]] = field(default_factory=dict)
    seconds: dict[str, float] = field(default_factory=dict)
    devices: dict[str, str] = field(default_factory=dict)
    grid: object = None                       # MuScriptor BeatGrid, when beat tracking worked
    raw_passes: dict[str, list[Note]] = field(default_factory=dict)   # before drop_runaways


def present_instruments(notes: list[Note], share: float = 0.02, least: int = 6) -> list[str]:
    """Instrument groups with a real presence in a first pass (not a stray note or two)."""
    counts = Counter(n.instrument for n in notes if n.instrument != "other")
    total = max(1, sum(counts.values()))
    return sorted(g for g, c in counts.items() if c >= least and c / total >= share)


def _beats(model, x16: np.ndarray):
    """Beat grid by beat_this (through MuScriptor), else librosa. Returns (beats, bpm, grid)."""
    import torch
    try:
        grid = model.model.detect_beat_grid_for((torch.from_numpy(x16)[None], audio_io.MODEL_SR), "best-effort")
    except Exception:
        grid = None
    if grid is not None and grid.beats is not None and len(grid.beats) >= 4:
        return [float(b) for b in grid.beats], float(grid.bpm), grid
    import librosa
    tempo, frames = librosa.beat.beat_track(y=x16, sr=audio_io.MODEL_SR, hop_length=320)
    beats = librosa.frames_to_time(frames, sr=audio_io.MODEL_SR, hop_length=320).tolist()
    return beats, float(np.atleast_1d(tempo)[0]), None


def quantize(notes: list[Note], beats: list[float], grid: int = 4, strength: float = 1.0) -> list[Note]:
    if len(beats) < 2:
        return notes
    b = np.array(beats)
    step = np.diff(b)
    ticks = [b[0] - k * step[0] / grid for k in range(4 * grid, 0, -1)]
    for i in range(len(step)):
        ticks.extend(b[i] + j * step[i] / grid for j in range(grid))
    ticks.extend(b[-1] + k * step[-1] / grid for k in range(4 * grid * 2))
    t = np.array(ticks)
    out = []
    for n in notes:
        on = t[np.abs(t - n.start).argmin()]
        off = t[np.abs(t - n.end).argmin()]
        if not n.is_drum and off <= on:
            off = t[min(len(t) - 1, np.searchsorted(t, on) + 1)]
        m = n.shifted(0)
        m.start = n.start + strength * (on - n.start)
        m.end = n.end + strength * (off - n.end) if not n.is_drum else m.start + 0.05
        out.append(m)
    return out


def transcribe(path: str | Path, options: Options | None = None, log=print, progress=None,
               model=None) -> Result:
    from .backends.muscriptor_backend import CPU_GB, GPU_GB, MuScriptor

    o = options or Options()
    hw = hardware.detect()
    device = hardware.device_for(hw, GPU_GB.get(o.model, 4.0), o.device)
    if device == "cpu" and hw.ram_gb and hw.ram_gb < CPU_GB.get(o.model, 7.0):
        log(f"Warning: the {o.model} model wants about {CPU_GB[o.model]:.0f} GB of memory; this computer has "
            f"{hw.ram_gb:.0f} GB.")
    t0 = time.perf_counter()
    stereo = audio_io.load(path, start=o.start, end=o.end)
    x16 = audio_io.mono(stereo)
    result = Result(notes=[])
    if model is None:
        log(f"Loading MuScriptor {o.model} on the {'graphics card' if device.startswith('cuda') else 'processor'}")
        model = MuScriptor(o.model, device, weights=o.weights)
    result.devices["transcription"] = model.device

    steps = {"mix": 2 if o.conditioning else 1, "stems": 5 if o.conditioning else 4,
             "fusion": 6 if o.conditioning else 5}[o.mode]
    done = [0]

    def stage(fraction):
        if progress:
            progress((done[0] + fraction) / steps)

    def run(label, audio16, instruments=None):
        t = time.perf_counter()
        log(f"Transcribing: {label}" + (f" ({', '.join(instruments)})" if instruments else ""))
        raw = model.transcribe(audio16, instruments=instruments, beam=o.beam, progress=stage, label=label)
        notes = postprocess.drop_runaways(raw)
        if len(notes) < len(raw):
            log(f"  removed {len(raw) - len(notes)} notes where the model got stuck repeating itself")
        result.seconds[label] = round(time.perf_counter() - t, 1)
        result.passes[label] = notes
        result.raw_passes[label] = raw
        done[0] += 1
        return notes

    covers: dict[str, set[str]] = {}
    found: list[str] | None = None
    if o.mode in ("mix", "fusion") or o.conditioning:
        first = run("mix", x16)
        covers["mix"] = set(FAMILY.values())
        found = present_instruments(first)
        log(f"Instruments heard: {', '.join(found) or 'none'}")
        if o.conditioning and found and o.mode in ("mix", "fusion"):
            run("mix:conditioned", x16, found)
            covers["mix:conditioned"] = {FAMILY.get(g, "other") for g in found}

    stems = {}
    if o.mode in ("stems", "fusion"):
        from . import separate
        sep_device = hardware.device_for(hw, 3.0, o.device)
        t = time.perf_counter()
        log(f"Separating vocals, bass, drums and the rest on the "
            f"{'graphics card' if sep_device.startswith('cuda') else 'processor'}")
        stems = separate.separate(stereo, device=sep_device)
        result.seconds["separation"] = round(time.perf_counter() - t, 1)
        result.devices["separation"] = sep_device
        for name in ("vocals", "bass", "drums", "other"):
            s16 = audio_io.mono(stems[name])
            if float(np.sqrt(np.mean(s16 ** 2))) < 1e-3:
                log(f"The {name} stem is silent; skipping it")
                done[0] += 1
                continue
            if name == "other":
                allowed = [g for g in (found or []) if FAMILY.get(g) not in ("vocals", "bass", "drums")] or None
            else:
                allowed = STEM_INSTRUMENTS[name]
            notes = run(f"stem:{name}", s16, allowed)
            covers[f"stem:{name}"] = {FAMILY.get(g, "other") for g in allowed} if allowed else \
                set(FAMILY.values()) - {"vocals", "bass", "drums"}
            if o.pitch_tracking and name in ("vocals", "bass"):
                from .backends import pitchtrack
                t = time.perf_counter()
                label = f"pitch:{name}"
                log(f"Tracking the {name} line note by note")
                tracked = pitchtrack.track(s16, "voice" if name == "vocals" else "electric_bass",
                                           device=model.device, label=label)
                result.passes[label] = result.raw_passes[label] = tracked
                result.seconds[label] = round(time.perf_counter() - t, 1)
                covers[label] = {name}

    if o.mode == "mix":
        chosen = {k: v for k, v in result.passes.items() if k.startswith("mix")}
    elif o.mode == "stems":
        chosen = {k: v for k, v in result.passes.items() if k.startswith(("stem", "pitch"))}
    else:
        chosen = dict(result.passes)
    if len(chosen) == 1:
        notes = [n.shifted(0) for n in next(iter(chosen.values()))]
    else:
        notes = postprocess.combine(chosen, covers=covers, prefer=PREFER)

    beats, bpm, grid = _beats(model, x16)
    result.beats, result.bpm = beats, bpm
    if grid is not None:
        grid = grid.with_onset_delay([n.start for n in notes])
        result.grid = grid
        result.onset_delay = float(grid.onset_delay or 0.0)
        if result.onset_delay:
            notes = [n.shifted(-result.onset_delay) for n in notes]
            for n in notes:
                n.start = max(0.0, n.start)

    if o.threshold > 0:
        notes = postprocess.keep_confident(notes, o.threshold)
    if o.cleanup:
        notes = postprocess.cleanup(notes, harmonics=o.harmonics)
    if o.quantize:
        notes = quantize(notes, beats, o.grid)

    sources = {"mix": stereo.mean(0)}
    sources.update({k: v.mean(0) for k, v in stems.items()})

    def route(n):
        fam = "drums" if n.is_drum else FAMILY.get(n.instrument, "other")
        stem = {"vocals": "vocals", "bass": "bass", "drums": "drums"}.get(fam, "other")
        return stem if stem in sources else "mix"

    velocity.assign(notes, sources, audio_io.SR, route)
    result.notes = sort_notes(notes)
    result.seconds["total"] = round(time.perf_counter() - t0, 1)
    if progress:
        progress(1.0)
    return result


def save(result: Result, midi_path: str | Path, title: str = "", split_vocals: bool = True,
         passes: bool = False) -> Path:
    path = midi_out.write(result.notes, midi_path, beats=result.beats, bpm=result.bpm, title=title,
                          split_vocals=split_vocals)
    if passes:
        mix = result.raw_passes.get("mix", [])
        delay = float(result.grid.with_onset_delay([n.start for n in mix]).onset_delay or 0.0) \
            if result.grid is not None and mix else result.onset_delay
        Path(path).with_suffix(".passes.json").write_text(json.dumps({
            "passes": {k: [[round(n.start, 4), round(n.end, 4), n.pitch, n.instrument] for n in v]
                       for k, v in result.raw_passes.items()},
            "info": {"onset_delay_mix": delay, "beats": result.beats, "bpm": result.bpm,
                     "seconds": result.seconds, "devices": result.devices}}))
    side = Path(path).with_suffix(".notes.json")
    side.write_text(json.dumps({
        "notes": [{**{k: v for k, v in asdict(n).items() if k != "sources"}, "sources": sorted(n.sources)}
                  for n in result.notes],
        "beats": result.beats, "bpm": result.bpm, "onset_delay": result.onset_delay,
        "seconds": result.seconds, "devices": result.devices}, indent=1))
    return path
