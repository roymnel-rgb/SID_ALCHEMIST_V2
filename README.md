# SID Alchemist V2

An Android app that turns a MIDI file into a Commodore 64 "orchestra" on eight emulated SID chips
(24 voices), and saves it as MP3 or WAV.

1. Type a song and tap **Find MIDI online**, then tap a MIDI download. Or **Open a file**.
2. Switch parts on or off and change their sounds.
3. **Orchestrate**, **Play**, **Save**.

Everything except the web search happens on the phone.

## Install
Each push builds the APK: open the repository's **Actions** tab, choose the latest run and download
`SID_ALCHEMIST_V2-apk`. Unzip it, tap the APK and allow installation from your browser.

## How the orchestra is made
* One part per MIDI track and channel, with a sound and a stereo seat chosen from its instrument.
* The likely melody, bass and drums are placed first. Only when more than 24 notes sound at once
  are the least important left out.
* Spare voices double the lines, slightly detuned.
* Pitch bends are ignored.

## Development
`tests/run.sh` builds the native code for a computer and runs the whole pipeline.

## Licences
GPL-2.0-or-later (see `LICENSE`), because it includes
[libresidfp](https://github.com/libsidplayfp/libresidfp). The MP3 encoder is
[LAME](https://lame.sourceforge.io) (LGPL, `app/src/main/cpp/lame/COPYING`).
MIDI files you download keep their own rights; this app grants none.

## New in 2.1
- Arranger styles: Classic (close to 2.0), Symphony, 1980s game loader, Demoscene party, Music box.
- Conductor: a quiet opening that builds with how busy and loud the music is.
- Mixed 6581/8580 orchestra, per-chip filter sweeps, pulse-width movement and attack effects.
- SID Stage: drag instruments left, right, near or far.
- Eight live oscilloscopes, one per chip.

The screen font is VT323 (SIL Open Font License, see `app/src/main/assets/vt323-OFL.txt`).

## Linux (Zorin OS, Ubuntu)
The desktop app in `linux/` uses the same music core as the Android app.

    linux/build.sh
    sudo apt install ./linux/sid-alchemist-v2_2.2.0_amd64.deb

"Find MIDI online" opens your web browser; MIDI or zip files that appear in Downloads are loaded automatically.
