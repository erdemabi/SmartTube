#!/usr/bin/env bash
# Self-test of the subtitle mod (pure Java parts). Output goes to selftest.txt.
set -u
cd "$(dirname "$0")"
SRC=../../common/src/main/java/com/liskovsoft/smartyoutubetv2/common/exoplayer/other
OUT=$(mktemp -d)
{
  echo "== compile"
  javac --release 8 -encoding UTF-8 -nowarn -d "$OUT" $SRC/MiniJson.java $SRC/TranscriptSubs.java $SRC/GoogleTranslator.java $SRC/SubtitleHold.java \
    TranscriptSelfTest.java EngineTest.java HoldTest.java SubtitleHoldAccess.java 2>&1
  echo "== unit tests"
  java -cp "$OUT" HoldTest 2>&1 | tail -1
  java -cp "$OUT" EngineTest 2>&1
  echo "== sample, live Google Translate"
  java -cp "$OUT" TranscriptSelfTest sample.json3 tr 2>&1
  echo "== real YouTube transcript"
  pip install -q yt-dlp >/dev/null 2>&1
  for v in zQGOcOUBi6s arj7oStGLkU; do
    yt-dlp -q --skip-download --write-auto-subs --sub-langs en --sub-format json3 -o "live_$v" "https://www.youtube.com/watch?v=$v" 2>&1 | tail -3
    f=$(ls live_$v*.json3 2>/dev/null | head -1)
    if [ -n "$f" ]; then
      echo "-- $v ($f)"
      java -cp "$OUT" TranscriptSelfTest "$f" tr 2>&1 | head -80
      break
    fi
  done
} > selftest.txt 2>&1
cat selftest.txt
