# SID Alchemist transcriber (prototype)

Turns a recording (MP3, WAV, FLAC) into a multitrack MIDI file that SID Alchemist V2 opens like any
other MIDI file. Everything runs on your own computer; nothing is sent anywhere. Status: being
benchmarked, not yet part of the app.

## Install (Zorin OS / Ubuntu)

```sh
sudo apt install python3-venv ffmpeg
transcriber/install.sh
```

The models are downloaded on first use into `~/.cache/huggingface`. MuScriptor's weights are gated:
accept the licence on its Hugging Face page (small, medium, large) and run `hf auth login` once.
`sid-transcribe doctor` reports the processor, memory, graphics card and model access.

## Use

```sh
sid-transcribe song.mp3                       # writes song.mid (and song.notes.json)
sid-transcribe song.mp3 --model large         # 4x slower; not measurably better on the benchmark
sid-transcribe song.mp3 --threshold 0         # keep every note any pass found (default 0.5)
sid-transcribe song.mp3 --quantize            # snap to sixteenths, for notation programs
sid-transcribe song.mp3 --start 50 --end 80   # just part of the song
```

## How it works

1. **Source separation (optional):** Demucs HT (MIT) splits vocals, bass, drums and the rest.
2. **Transcription:** MuScriptor (Kyutai × Mirelo; code MIT, weights CC BY-NC 4.0) on the whole mix,
   then again told which instruments it heard (instrument conditioning), and on each stem with only
   plausible instruments allowed.
3. **Combining passes:** a note found by several passes gets a higher confidence; each family's timing
   comes from the pass expected to hear it best. `--threshold` drops weakly supported notes.
4. **Clean-up (optional):** joins fragments, removes very short unconfirmed notes and overtone duplicates.
5. **Timing:** beats from beat_this (through MuScriptor); the model's constant lag is measured against
   them and removed. The MIDI file carries a tempo map; `--quantize` snaps notes to it.
6. **Dynamics:** velocities are read from the audio at each note's pitch (the models give none).
7. **MIDI:** one named track per instrument; sung notes split into Lead vocal and Backing vocals.

Which of these steps actually help is decided by the benchmark, not assumed: see
`bench/` and `docs/TRANSCRIPTION.md`.

## Benchmark

`bench/` scores methods against RWC-P (100 studio pop recordings with hand-checked aligned MIDI,
CC BY-NC 4.0, not in any model's training data): note onset, offset and frame F1, drums, instrument
attribution (multi-instrument F1), onset error and duration agreement. The GitHub workflow
`Transcription` runs it on demand; `python -m pytest transcriber/tests` runs the unit tests.

## Licences

This code: GPL-2.0-or-later, like the rest of SID Alchemist. MuScriptor weights: CC BY-NC 4.0
(non-commercial use only). Demucs: MIT. No model weights or audio are stored in this repository.
