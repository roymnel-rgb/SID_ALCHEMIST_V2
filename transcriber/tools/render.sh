#!/bin/sh
# Hear a transcription through SID Alchemist V2:  tools/render.sh song.mid song-sid.mp3 [SYMPHONY|CLASSIC|...]
# Also writes song-gm.mp3 with ordinary General MIDI instruments when fluidsynth and a soundfont exist.
set -e
HERE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$HERE/../.." && pwd)
: "${JAVA_HOME:=$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")}"
OUT=${SID_RENDER_CACHE:-$HOME/.cache/sid-alchemist/render}
mkdir -p "$OUT/obj"
C=$ROOT/app/src/main/cpp
R=$C/libresidfp
if [ ! -f "$OUT/libsidv2.so" ]; then
    for f in $C/lame/*.c; do gcc -O2 -w -fPIC -DHAVE_CONFIG_H -I$C/lame -c "$f" -o "$OUT/obj/$(basename "$f" .c).o"; done
    g++ -std=c++17 -DHAVE_CXX17 -O3 -w -fPIC -shared -pthread -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/linux" \
        -I$R/config -I$R/src -I$C/lame $C/jni.cpp $R/src/*.cpp $R/src/resample/SincResampler.cpp \
        $R/src/residfp/residfp.cpp "$OUT"/obj/*.o -lm -o "$OUT/libsidv2.so"
fi
javac -d "$OUT" "$ROOT"/app/src/main/java/com/sidalchemist/v2/core/*.java "$HERE/RenderMidi.java"
java -Djava.library.path="$OUT" -cp "$OUT" RenderMidi "$1" "$2" ${3:-SYMPHONY}
SF=${SOUNDFONT:-/usr/share/sounds/sf2/FluidR3_GM.sf2}
if command -v fluidsynth >/dev/null && [ -f "$SF" ]; then
    GM="${2%.mp3}"; GM="${GM%-sid}-gm.mp3"
    timeout 300 fluidsynth -q -ni -o synth.polyphony=512 -g 0.6 -F "$OUT/gm.wav" -r 44100 "$SF" "$1" >/dev/null 2>&1 && \
        ffmpeg -v error -y -i "$OUT/gm.wav" -b:a 192k "$GM" && rm -f "$OUT/gm.wav" && echo "General MIDI version: $GM"
fi
