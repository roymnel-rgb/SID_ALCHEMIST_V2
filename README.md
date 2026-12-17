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
