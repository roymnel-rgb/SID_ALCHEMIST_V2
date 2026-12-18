# Audio to MIDI for SID Alchemist: research, design and results

Status: prototype on branch `audio-transcription`, being benchmarked. Not integrated into the app.

## 1. What was evaluated

| System | Kind | Licence | Size | Notes |
|---|---|---|---|---|
| **MuScriptor** small / medium / large (Kyutai × Mirelo, July 2026, [arXiv 2607.08168](https://arxiv.org/abs/2607.08168)) | Decoder-only transformer, 5 s chunks, 36 instrument groups incl. voice and drums, optional instrument conditioning | Code MIT; weights CC BY-NC 4.0, gated | 103 M / 307 M / 1.37 B parameters; 0.4 / 1.2 / 5.5 GB | Trained on 1.45 M synthetic MIDIs plus 170 000 real recordings with aligned notes, then reinforcement learning. The authors report multi-instrument F1 48.2 against 21.9 for YourMT3+ on their test set, and gains on most held-out sets (RWC-P multi F1 25.6 vs 19.1), but not all (Bach10 and RWC-C onset F1 lower). |
| **YourMT3+** YPTF.MoE+Multi (noPS) ([arXiv 2407.04822](https://arxiv.org/abs/2407.04822)) | Perceiver-TF encoder, multi-channel T5 decoder, mixture of experts | Apache-2.0 (Hugging Face Space) | 562 MB checkpoint | The previous open state of the art for multi-instrument transcription; trained mostly on synthetic multitrack data. |
| **Demucs HT** (Meta) | Source separation into vocals, bass, drums, other | MIT | 84 MB | Used to test whether separation helps; the weights are read as safetensors (no unpickling). |
| **Basic Pitch** (Spotify) | Instrument-agnostic polyphonic note tracker | Apache-2.0 | small | Baseline only, as requested. |
| SheetSage2 (m-a-p) | Melody and chord lead sheets on MERT-v2 features | CC BY-NC 4.0 | 57 M + 2.5 GB MERT | Not a multitrack transcriber; not benchmarked here (used by V1 0.4). |
| Songscription | Commercial web service, instrument-specific models | Proprietary, cloud | – | Reference only: the user's own 30-second result. Not ground truth. |

Not used: MT3 (superseded by YourMT3+ and MuScriptor; JAX stack), MulTTiPop (2026 pop benchmark,
audio only via YouTube downloads), cloud inference of any kind.

## 2. Hardware fit (HP Pavilion 15, Intel i7, 16 GB RAM, GeForce MX550 2 GB)

| Model | Graphics card (float16) | Processor (float32) |
|---|---|---|
| MuScriptor small | fits | ~1 GB RAM |
| MuScriptor medium | fits (~0.6 GB weights) | ~2 GB RAM |
| MuScriptor large | **does not fit** (2.8 GB weights alone) | ~7 GB RAM, slow but workable |
| Demucs HT | tight; falls back to the processor | ~1× real time |

`sid-transcribe doctor` reports the actual numbers on the machine and the engine chooses per model.

## 3. Design of the engine (`transcriber/`)

1. Load MP3/WAV/FLAC (soundfile, else ffmpeg).
2. **Passes** (each optional, each judged by the benchmark):
   * `mix`: MuScriptor on the whole recording.
   * `mix:conditioned`: again, conditioned on the instrument groups the first pass found
     (MuScriptor's instrument conditioning; the paper reports better scores with conditioning).
   * `stem:*`: Demucs stems, each with only plausible instruments allowed
     (vocals → voice, bass → basses, drums → drums, other → the rest found in the mix).
3. **Runaway guard:** a chunk where one note repeats more than 40 times (drums: 60) in 5 seconds is a
   decoding loop; that instrument's notes in that chunk are dropped. Seen with the small model on
   dense rock, where one chunk produced 700 copies of a hi-hat.
4. **Combining (multi-pass):** notes from different passes are one note when family and pitch agree and
   onsets are within 50 ms. Confidence = share of the passes able to hear that family that found it.
   `--threshold` keeps only better-supported notes.
5. **Clean-up (optional):** join fragments under 30 ms apart, drop unconfirmed notes under 40 ms,
   drop overtone duplicates (octave, twelfth, two octaves) that are less supported than their partner.
6. **Timing:** beats from beat_this; MuScriptor's constant lag is measured against them and removed.
7. **Velocities** from a constant-Q spectrogram of the note's stem at its pitch (no reference data
   exists to score this).
8. **MIDI:** one named track per instrument, General MIDI programs, drums on channel 10, tempo map;
   sung notes split into Lead vocal (top line) and Backing vocals.

## 4. Benchmark (`transcriber/bench/`)

* **Data:** RWC-P, 20 songs (every fifth), 30 s from 60 s into each. Studio pop with vocals, band,
  synths and strings; CC BY-NC 4.0 audio from Zenodo, hand-checked aligned MIDI from
  `rwc-music/rwc-annotations` (commit pinned). The MIDI melody tracks are written an octave or two
  away from the singing; that offset is removed so the reference holds sung pitches.
* **Metrics** (mir_eval, as in MT3 / YourMT3+ / MuScriptor): onset F1 (50 ms), offset F1, frame F1
  (62.5 ms), drums onset F1 by drum class, multi-instrument F1 (instrument group must match),
  instrument-aware onset F1, onset error of matched notes, durations within 20 %, and onset F1 per
  instrument family (vocals, bass, keys, guitar, strings, brass/winds, synth, drums).
* **Runs** on GitHub's 4-core runners (public data only; the user's recordings never go there).

## 5. Results

To be filled in from the benchmark run.

## 6. Known limitations

* No model handles two overlapping notes of the same pitch on the same instrument (tokenisation).
* Velocities are estimates; MuScriptor and YourMT3+ predict none.
* The large model needs about 7 GB of memory on the processor and is slow there.
* Commercial pop remains hard for every open model: MulTTiPop's authors report a best onset F1 of 38 %.
