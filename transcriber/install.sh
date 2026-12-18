#!/bin/sh
# Install sid-transcribe for this user on Zorin OS / Ubuntu. Re-running it updates the install.
# Uses the NVIDIA card when its driver is working, otherwise the processor.
set -e
cd "$(dirname "$0")"
HOME_DIR="${XDG_DATA_HOME:-$HOME/.local/share}/sid-alchemist/transcriber"
BIN="$HOME/.local/bin"

for tool in python3 ffmpeg; do
    command -v "$tool" >/dev/null || { echo "Please install $tool first: sudo apt install python3-venv ffmpeg"; exit 1; }
done
python3 -m venv "$HOME_DIR/venv" || { echo "Please install python3-venv: sudo apt install python3-venv"; exit 1; }
PIP="$HOME_DIR/venv/bin/pip"
"$PIP" install -q --upgrade pip
if command -v nvidia-smi >/dev/null && nvidia-smi >/dev/null 2>&1; then
    echo "NVIDIA driver found: installing PyTorch with graphics-card support (about 3 GB)."
    "$PIP" install -q torch torchaudio
else
    echo "No working NVIDIA driver: installing the smaller processor-only PyTorch."
    "$PIP" install -q torch torchaudio --index-url https://download.pytorch.org/whl/cpu
fi
"$PIP" install -q .
mkdir -p "$BIN"
ln -sf "$HOME_DIR/venv/bin/sid-transcribe" "$BIN/sid-transcribe"
echo
"$HOME_DIR/venv/bin/sid-transcribe" doctor || true
echo
echo "Installed. Try:  sid-transcribe ~/Music/song.mp3"
echo "(If 'sid-transcribe' is not found, log out and in again so ~/.local/bin is on your PATH.)"
