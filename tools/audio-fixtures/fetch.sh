#!/usr/bin/env bash
# Downloads the saved word-audio replies the offline tests in :core use, into a gitignored folder:
# they're JapanesePod101's recordings, not ours to publish (docs/DEVELOPING.md › Conventions).
#   jpod101-iku.mp3       a real clip (行く / いく)
#   jpod101-standin.mp3   the "audio not available" stand-in (a word JapanesePod101 doesn't have)
# Run from the repo root: tools/audio-fixtures/fetch.sh
set -euo pipefail
out=core/src/test/resources/audio/local
mkdir -p "$out"
base="https://assets.languagepod101.com/dictionary/japanese/audiomp3.php"
curl -sSfL -o "$out/jpod101-iku.mp3" "$base?kanji=%E8%A1%8C%E3%81%8F&kana=%E3%81%84%E3%81%8F"
# 霜鍔卿 / しもつばきょう: a made-up title, not in JapanesePod101.
curl -sSfL -o "$out/jpod101-standin.mp3" "$base?kanji=%E9%9C%9C%E9%8D%94%E5%8D%BF&kana=%E3%81%97%E3%82%82%E3%81%A4%E3%81%B0%E3%81%8D%E3%82%87%E3%81%86"
sha256sum "$out"/*.mp3
