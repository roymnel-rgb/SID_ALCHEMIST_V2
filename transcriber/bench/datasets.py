"""Benchmark clips: real recordings with note-aligned MIDI references.

RWC-P is the RWC Music Database's popular-music collection: 100 studio-produced songs with vocals,
band, synthesizers and strings. Since 2026 the audio is on Zenodo under CC BY-NC 4.0, and MIDI files
re-aligned to it by hand-checked DTW are on GitHub (rwc-music/rwc-annotations). It is in neither
MuScriptor's nor YourMT3+'s training data (MuScriptor paper, Table 2). Neither audio nor references
are stored in this repository; `prepare` downloads them.

The MIDI melody tracks were played on other instruments, often an octave or two up;
metadata_mapping_vocals.csv gives that offset, which is taken off so the reference holds the
sung pitches, and the track is labelled as voice.
"""
from __future__ import annotations

import csv
import json
import subprocess
import zipfile
from pathlib import Path

from sidtranscribe.notes import Note, group_for_program

RWC_P_AUDIO = "https://zenodo.org/records/18656623/files/RWC-P.zip?download=1"
ANNOTATIONS = "https://github.com/rwc-music/rwc-annotations"
ANNOTATIONS_COMMIT = "0a1a6c31dbe73a7f5d44f7caef8cd0999402a4c2"
SONGS = [f"RWC_P{k:03d}" for k in range(5, 101, 5)]          # every fifth song: 20 songs
CLIP_START, CLIP_LENGTH = 60.0, 30.0
MARGIN = 0.3                                                   # notes at the clip edges are not judged


def window() -> tuple[float, float]:
    return MARGIN, CLIP_LENGTH - MARGIN


def _vocal_tracks(annotations: Path) -> dict[str, tuple[str, int]]:
    path = annotations / "01_annotations_preprocessed/MIDI_aligned/metadata_mapping_vocals.csv"
    out = {}
    with open(path, newline="") as f:
        for row in csv.DictReader(f, delimiter=";"):
            out[row["RWCID"]] = (row["MIDITrackName"].strip().upper(), int(row["SemitoneOffset"] or 0))
    return out


def reference(song: str, annotations: Path, start: float = CLIP_START, length: float = CLIP_LENGTH) -> list[Note]:
    import pretty_midi
    pm = pretty_midi.PrettyMIDI(str(annotations / f"01_annotations_preprocessed/MIDI_aligned/RWC-P/{song}.mid"))
    vocal_name, offset = _vocal_tracks(annotations).get(song, ("", 0))
    notes = []
    for inst in pm.instruments:
        sung = not inst.is_drum and vocal_name and inst.name.strip().upper() == vocal_name
        group = "voice" if sung else group_for_program(inst.program, inst.is_drum)
        for n in inst.notes:
            if not start <= n.start < start + length:
                continue
            pitch = n.pitch - offset if sung else n.pitch
            end = min(n.end, start + length)
            notes.append(Note(n.start - start, end - start, int(pitch), group, int(n.velocity)))
    return sorted(notes, key=lambda n: (n.start, n.pitch))


def prepare(root: Path, songs: list[str] = SONGS) -> list[Path]:
    """Download what is missing and write <root>/clips/<song>.flac and .json (reference notes)."""
    root.mkdir(parents=True, exist_ok=True)
    annotations = root / "rwc-annotations"
    if not annotations.exists():
        subprocess.run(["git", "clone", "-q", ANNOTATIONS, str(annotations)], check=True)
        subprocess.run(["git", "-C", str(annotations), "checkout", "-q", ANNOTATIONS_COMMIT], check=True)
    clips = root / "clips"
    clips.mkdir(exist_ok=True)
    todo = [s for s in songs if not (clips / f"{s}.flac").exists()]
    if todo:
        _fetch_clips(root, clips, todo)
    out = []
    for s in songs:
        ref = reference(s, annotations)
        (clips / f"{s}.json").write_text(json.dumps([n.__dict__ | {"sources": []} for n in ref]))
        out.append(clips / f"{s}.flac")
    return out


def _cut(source: Path, target: Path) -> None:
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-ss", str(CLIP_START), "-t", str(CLIP_LENGTH), "-i",
                    str(source), "-ar", "44100", "-ac", "2", str(target)], check=True)


def _fetch_clips(root: Path, clips: Path, songs: list[str]) -> None:
    """Only the needed songs are read out of the 4.1 GB archive, with HTTP range requests when the
    server allows them (remotezip); otherwise the whole archive is downloaded."""
    def pick(names):
        members = {Path(m).stem: m for m in names if m.lower().endswith((".wav", ".flac"))}
        return {s: members.get(s) or next((m for k, m in members.items() if k.endswith(s[-4:])), None) for s in songs}

    try:
        from remotezip import RemoteZip
        with RemoteZip(RWC_P_AUDIO) as z:
            for s, member in pick(z.namelist()).items():
                if member is None:
                    raise FileNotFoundError(f"{s} is not in RWC-P.zip")
                print(f"fetching {member} ({z.getinfo(member).file_size / 1e6:.0f} MB)", flush=True)
                tmp = root / Path(member).name
                with z.open(member) as src, open(tmp, "wb") as dst:
                    while chunk := src.read(1 << 22):
                        dst.write(chunk)
                _cut(tmp, clips / f"{s}.flac")
                tmp.unlink()
        return
    except Exception as exc:                  # no remotezip, or the server refused ranges
        print(f"Reading parts of the archive failed ({exc}); downloading all of it", flush=True)
    archive = root / "RWC-P.zip"
    if not archive.exists():
        subprocess.run(["curl", "-L", "--fail", "--retry", "5", "-o", str(archive), RWC_P_AUDIO], check=True)
    with zipfile.ZipFile(archive) as z:
        for s, member in pick(z.namelist()).items():
            if member is None:
                raise FileNotFoundError(f"{s} is not in RWC-P.zip")
            tmp = root / Path(member).name
            with z.open(member) as src, open(tmp, "wb") as dst:
                dst.write(src.read())
            _cut(tmp, clips / f"{s}.flac")
            tmp.unlink()


def load_reference(clip: Path) -> list[Note]:
    data = json.loads(clip.with_suffix(".json").read_text())
    return [Note(d["start"], d["end"], d["pitch"], d["instrument"], d.get("velocity", 90)) for d in data]


if __name__ == "__main__":
    import sys
    for p in prepare(Path(sys.argv[1] if len(sys.argv) > 1 else "bench-data")):
        print(p)
