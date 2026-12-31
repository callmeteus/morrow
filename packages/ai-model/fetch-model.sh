#!/bin/sh
# Downloads the on-device speech models (TinyASR and Silero VAD, about 39 MB
# unpacked) into packages/ai-model/models. Both Gradle builds read them there.
# Runs on Linux and in Git Bash:  sh packages/ai-model/fetch-model.sh
set -eu

BASE="https://raw.githubusercontent.com/dkaraush/tinyasr/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models"
OUT="$(cd "$(dirname "$0")" && pwd)/models"
mkdir -p "$OUT"

# matches SHA256 FILE
matches() {
    echo "$1  $2" | sha256sum -c - >/dev/null 2>&1
}

# fetch REMOTE_NAME LOCAL_NAME SHA256_OF_THE_UNPACKED_FILE
# A failed download leaves a .part file, which the next run overwrites.
fetch() {
    if matches "$3" "$OUT/$2"; then
        echo "$2 is up to date"
        return
    fi
    curl -fsSL --retry 3 "$BASE/$1.gz" | gzip -dc > "$OUT/$2.part"
    if ! matches "$3" "$OUT/$2.part"; then
        echo "$2: download failed or checksum mismatch" >&2
        exit 1
    fi
    mv "$OUT/$2.part" "$OUT/$2"
    echo "$2 downloaded"
}

fetch en-es-it-pt.tzf tinyasr_model.bin 93d31b5893148bc52012611ad0075fd84d1b51eee5b32bac8fca39fa1c8afdf3
fetch silero_vad.onnx silero_vad.bin f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31
