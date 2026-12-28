#!/usr/bin/env bash
set -euo pipefail

project_dir="$(cd "$(dirname "$0")/.." && pwd)"
fixtures="$project_dir/app/src/androidTest/assets/audio"
encoder="${FFMPEG_BIN:-ffmpeg}"
mkdir -p "$fixtures"

# Synthetic, quiet notes. The longer WAV leaves time for background and resume tests.
"$encoder" -hide_banner -loglevel error -y -f lavfi -i 'sine=frequency=440:duration=24:sample_rate=22050' \
    -af volume=0.18 -metadata 'title=Semplice QA WAV' -c:a pcm_s16le "$fixtures/qa.wav"
"$encoder" -hide_banner -loglevel error -y -f lavfi -i 'sine=frequency=523:duration=7:sample_rate=22050' \
    -af volume=0.18 -metadata 'title=Semplice QA MP3' -c:a libmp3lame -b:a 48k "$fixtures/qa.mp3"
"$encoder" -hide_banner -loglevel error -y -f lavfi -i 'sine=frequency=659:duration=7:sample_rate=22050' \
    -af volume=0.18 -metadata 'title=Semplice QA FLAC' -c:a flac "$fixtures/qa.flac"
"$encoder" -hide_banner -loglevel error -y -f lavfi -i 'sine=frequency=784:duration=7:sample_rate=22050' \
    -af volume=0.18 -metadata 'title=Semplice QA M4A' -c:a aac -b:a 48k "$fixtures/qa.m4a"

# Two-second low-amplitude signals for the on-device Ogg container round trip.
for pair in ogg:libvorbis opus:libopus; do
    "$encoder" -hide_banner -loglevel error -y -f lavfi -i 'sine=frequency=360:duration=2:sample_rate=48000' \
        -af volume=0.117 -c:a "${pair##*:}" "$fixtures/qa.${pair%%:*}"
done
