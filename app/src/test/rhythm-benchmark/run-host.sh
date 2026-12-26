#!/usr/bin/env bash
set -euo pipefail
repo="$(cd "$(dirname "$0")/../../../.." && pwd)"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
q="$repo/app/src/main/cpp/third_party/qm-dsp"
jni="$repo/app/src/main/cpp/rhythm/qore_rhythm_jni.cpp"
k="$repo/app/src/main/kotlin/com/mochyy/mochymusic/crossmix"
: "${JAVA_HOME:?JAVA_HOME must point to a JDK with JNI headers}"
KOTLINC="${KOTLINC:-kotlinc}"
for f in "$q/ext/kissfft/kiss_fft.c" "$q/ext/kissfft/tools/kiss_fftr.c"; do
  gcc -Dkiss_fft_scalar=double -O2 -fPIC -I"$q/ext/kissfft" -c "$f" -o "$work/$(basename "$f").o"
done
g++ -Dkiss_fft_scalar=double -std=c++17 -O2 -shared -fPIC -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/linux" -I"$q" -I"$q/ext/kissfft" "$jni" "$q/dsp/tempotracking/TempoTrackV2.cpp" "$q/dsp/onsets/DetectionFunction.cpp" "$q/dsp/phasevocoder/PhaseVocoder.cpp" "$q/dsp/transforms/FFT.cpp" "$q/maths/MathUtilities.cpp" "$work"/*.o -o "$work/libqorerhythm.so"
# Compile the exact 3.5.2 analyzer separately; package relocation only.
for f in CrossmixAnalysis.kt CrossmixBars.kt; do
  git -C "$repo" show ddb6d1f:app/src/main/kotlin/com/mochyy/mochymusic/crossmix/"$f" | sed 's/^package com.mochyy.mochymusic.crossmix$/package baseline/' > "$work/Baseline$f"
done
"$KOTLINC" "$work/BaselineCrossmixAnalysis.kt" "$work/BaselineCrossmixBars.kt" "$k/CrossmixAnalysis.kt" "$k/CrossmixBars.kt" "$k/QoreRhythmEngine.kt" "$(dirname "$0")/Bench.kt" -include-runtime -d "$work/bench.jar"
java -Djava.library.path="$work" -jar "$work/bench.jar" > "$work/results.csv"
cat "$work/results.csv"
python3 - "$work/results.csv" <<'PY'
import csv, statistics, sys
rows=list(csv.DictReader(open(sys.argv[1])))
assert len(rows)==32
rhythm=[r for r in rows if int(r['reference'])>0]
mean=lambda col: statistics.mean(float(r[col]) for r in rhythm)
within=lambda prefix: sum(abs(float(r[prefix+'_bpm'])-float(r['reference'])) < .04*float(r['reference']) for r in rhythm)
assert mean('new_f1')>mean('old_f1')+.05
assert mean('new_phase')<mean('old_phase')
assert within('new')>within('old')
assert all(float(r['new_f1'])>=float(r['old_f1'])-.02 for r in rhythm)
assert float(rows[-1]['new_bpm'])==0
PY
