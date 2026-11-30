#!/usr/bin/env bash
# Собирает spike/MpSpike.java -> mpspike.jar (dex) и генерирует тихий WAV (≈ -40 dBFS, 440 Гц, моно 44,1 кГц).
set -eu
here="$(cd "$(dirname "$0")" && pwd)"; out="${1:-$here/build}"
SDK="${ANDROID_HOME:-$HOME/Android/Sdk}"; JAR="$SDK/platforms/android-34/android.jar"; BT="$SDK/build-tools/34.0.0"
mkdir -p "$out/classes"
javac -source 8 -target 8 -cp "$JAR" -d "$out/classes" "$here/MpSpike.java" 2>&1 | grep -v "warning" || true
rm -f "$out/mpspike.jar"
"$BT/d8" --lib "$JAR" --output "$out/mpspike.jar" "$out"/classes/*.class
python3 - "$out/quiet.wav" <<'PY'
import math, struct, sys, wave
w = wave.open(sys.argv[1], "wb"); w.setnchannels(1); w.setsampwidth(2); w.setframerate(44100)
w.writeframes(b"".join(struct.pack("<h", int(330 * math.sin(2 * math.pi * 440 * i / 44100))) for i in range(44100 * 100)))
w.close()
PY
echo "$out"
