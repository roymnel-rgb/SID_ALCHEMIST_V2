# SID Alchemist V2: architecture (audit of December 2026)

Written before the audio-to-MIDI work began, to record what exists and must keep working.

## Pipeline

```
MIDI file ──► Midi.parse ──► Song ──► Orchestrator.arrange ──► Result ──► Renderer.render ──► WAV ──► Mp3.fromWav
                (core)        (parts)    (Style, conductor)     (24 voices)   (8 × libresidfp)              (LAME)
```

| Stage | Class (`app/src/main/java/com/sidalchemist/v2/core/`) | What it does |
|---|---|---|
| MIDI parsing | `Midi.parse(byte[]) → Song` | Standard MIDI files type 0/1: tempo map, track names, program changes, channel 10 drums. One part per track, channel and program. Caps: 4 MB, 15 minutes. |
| Song model | `Song`, `Song.Part`, `Song.Note` | Notes in seconds (start, end, pitch, velocity); per part a name, GM program, drum flag, mute and SID patch. |
| Instruments | `Patch.forProgram(int)` | GM program → SID patch family (piano, bell, organ, pluck, bass, strings, choir, brass, reed, flute, lead, drums). |
| Arranging | `Orchestrator.arrange(Song, Style, conductor)` | Places melody, bass and drums first, then the rest, on 8 chips × 3 voices; doubles lines on spare voices; drops the least important notes when more than 24 sound. Styles: Classic, Symphony, 1980s game loader, Demoscene party, Music box. |
| SID playback | `Player` (200 Hz register writer per chip), `Renderer` | Eight emulated chips (6581, 8580 or mixed), stereo mix, oscilloscope data. |
| Native code | `Sid`, `Mp3` (JNI) → `app/src/main/cpp/` | libresidfp (GPL) and LAME (LGPL). |
| Android UI | `MainActivity`, `SearchActivity`, `StageView`, `ScopeView` | Open or find a MIDI file, parts list, SID Stage, scopes, play, save. |
| Linux UI | `linux/src/com/sidalchemist/v2/linux/` | Swing port of the same screens over the same core; `linux/build.sh` makes the `.deb`. |

## Tests and builds (baseline)

* `tests/run.sh`: builds the native library and runs `tests/CoreTest.java` through the whole pipeline
  (parsing, every style with and without the conductor, both chip models, MP3, stage positions,
  cancelling, the 24-voice limit, tuning, 20 000 damaged files).
  **Baseline on branch `audio-transcription` before any change: all 23 checks pass.**
* `.github/workflows/build.yml`: the same tests, then the APK. `screenshots.yml`: emulator screenshots.

## Where audio transcription plugs in

The transcriber (`transcriber/`, Python) writes an ordinary multitrack MIDI file with named tracks,
General MIDI programs and drums on channel 10, which `Midi.parse` already reads. Nothing in the core
has to change for that; direct MIDI import stays as it is. Android never runs the models: the laptop
transcribes, and the phone imports the MIDI file.
