# Audio to MIDI for SID Alchemist: research, design and results

Status: prototype on branch `audio-transcription`, benchmarked; waiting for a listening test on the
user's laptop before integration into the app.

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

## 5. Results (RWC-P, 18 clips every method finished; 30 s each)

Scores are F1 in percent, averaged over clips. "Fusion" is the default: mix, mix conditioned on the
instruments heard, and the four Demucs stems, keeping notes that most passes able to hear them agree on
(threshold 0.5).

| Method | Notes (onset) | Notes + instrument (multi) | Frame | Drums | Vocals | Bass | Seconds per 30 s on 4 CPU cores |
|---|---|---|---|---|---|---|---|
| Basic Pitch | 24.4 | 2.6 | 42.4 | – | – | – | 1 |
| YourMT3+ | 42.0 | 23.9 | 56.5 | 55.2 | 0 | 24.9 | 48 |
| MuScriptor small, fusion | 50.1 | 29.2 | 64.7 | 60.6 | 49.6 | 63.2 | 137 |
| MuScriptor medium, mix only | 51.8 | 29.2 | 64.4 | 54.5 | 38.7 | 59.1 | 105 |
| **MuScriptor medium, fusion** | **54.1** | **33.0** | 66.3 | **63.8** | **59.2** | 71.8 | 387 |
| MuScriptor large, mix only | 53.0 | 32.1 | 66.0 | 58.7 | 47.0 | 67.1 | 485 |
| MuScriptor large, fusion | 53.6 | 33.0 | 66.3 | 60.7 | 52.4 | **74.4** | 1733 |
| CREPE on vocal + bass stems | 15.3 | 6.9 | 26.4 | – | 32.8 | 43.0 | 182 |

Vocals, bass and drums are onset F1 within that family. Full tables, including every variant and the
other families, are in `docs/BENCHMARK_RWC-P.md`.

**Paired differences** (mean over clips, 95 % bootstrap interval):

| Comparison | Onset | Multi | Vocals |
|---|---|---|---|
| MuScriptor medium mix − YourMT3+ | +9.0 [+3.9, +14.9] | +5.5 [−0.3, +11.2] | +36.0 [+21.7, +50.4] |
| MuScriptor large mix − YourMT3+ | +10.9 [+5.7, +17.2] | +8.1 [+3.4, +13.4] | +44.5 [+28.8, +59.5] |
| Medium: fusion − mix | +2.3 [+0.6, +4.1] | +3.7 [+1.0, +7.1] | +25.0 [+11.7, +39.3] |
| Medium: stems − mix | +3.2 [+0.3, +6.2] | +2.1 [−1.6, +6.4] | +17.3 [−0.2, +35.1] |
| Medium: conditioning − mix | +0.4 [−0.9, +1.7] | +1.0 [−0.5, +3.1] | +1.6 [−1.3, +4.8] |
| Large − medium, mix only | +1.2 [−1.2, +3.6] | +2.9 [−1.5, +7.4] | +12.0 [−5.1, +30.3] |
| Large − medium, fusion | −0.5 [−2.7, +1.6] | −0.0 [−2.9, +2.8] | −2.5 [−7.9, +2.5] |

**What this means**

* MuScriptor is clearly better than YourMT3+ here, as its paper claims, most of all on vocals:
  YourMT3+ never labels anything as a voice (singing comes out as saxophone or synth lead).
* Source separation helps. Transcribing the Demucs stems and combining the passes adds 2 to 4 points
  of note accuracy, and 25 points on vocals, over the mix alone.
* The large model helps a single pass, but once passes are combined it is no better than medium, and it
  is about 4.5 times slower. Medium fits the MX550's graphics memory; large does not. **Default: medium.**
* Instrument conditioning gives small, non-significant gains; it is kept because the fusion uses it.
* Requiring every pass to agree (threshold 1.0) loses 10 points: single passes are often right alone.
* Not helpful, so off by default: joining touching notes (cut YourMT3+'s onset F1 from 42.8 to 34.1:
  it merged real repeated notes), dropping short notes and overtone duplicates (no effect on single
  passes; overtone removal cost vocals a few points), CREPE note tracking (worse than MuScriptor on
  the same stems).
* Timing: matched notes start a median 13–18 ms from the reference. After the measured lag is removed,
  notes are still about 10 ms late on average.
* Against the MuScriptor paper's RWC-P figures (full songs, their protocol), this harness gives both
  YourMT3+ and MuScriptor about 6 points more, with the same gap between them; the difference is
  probably the corrected vocal octaves and the 30-second clips.

### Songscription comparison ("Let There Be Praise")

Songscription's 30-second result (supplied as a sheet-music image; no MIDI available) covers the
passage that starts about 51 s into the recording. Measured from the recording itself (CREPE and pYIN on
the Demucs vocal and bass stems, MuScriptor, chroma): that passage is in E♭ at about 80 beats per
minute, over a moving bass line (B♭, E♭, B♭, C, D, E♭...). Songscription's sheet is a semitone lower
(D major), at ♩ = 70, with a held D under every beat. The tune is recognisably the same; the key, tempo
and bass are not. Songscription is therefore not used as ground truth; tune agreement is reported
only as a rough indication, and the user's listening is the real test.

## 6. Known limitations

* No model handles two overlapping notes of the same pitch on the same instrument (tokenisation).
* Velocities are estimates; MuScriptor and YourMT3+ predict none, and RWC-P has no performance
  velocities to check them against.
* The benchmark is 20 Japanese pop songs (one large-model clip unfinished at the time of writing);
  gospel, orchestral and live recordings may behave differently. MulTTiPop would be a better pop test,
  but its audio comes only from YouTube.
* On a processor, fusion with the medium model takes about 13 times the length of the music
  (4 cores); the large model about 58 times. Graphics-card speeds on the MX550 are not yet measured.
* Small model only: chunks sometimes loop (one produced 700 copies of a hi-hat); the guard removes them.
* The large model needs about 7 GB of memory on the processor and is slow there.
* Commercial pop remains hard for every open model: MulTTiPop's authors report a best onset F1 of 38 %.
