# DJ QORE 3.5.3 host comparison

Run in a Linux host with JDK JNI headers, gcc/g++, Kotlin 2.1.20 (or equivalent),
Python 3, and Git history containing `ddb6d1fec05298e502d8f83f34266758279463e8`:

```sh
JAVA_HOME=/path/to/jdk KOTLINC=/path/to/kotlinc app/src/test/rhythm-benchmark/run-host.sh
```

This compiles the exact 3.5.2 rhythm analyzer in a separate package, and builds the
actual 3.5.3 JNI adapter/public pipeline against the pinned QM sources. No imported
music, external sound files or protected recordings are used. Both paths receive
the identical deterministic 20-second original synthetic samples. The 32 cases
comprise 29 stable metronomic/drum-like mixtures (60–200 BPM; varying phase, accented
kicks, quiet offbeat or syncopated hats, optional pad), one modulated tonal mixture,
one 4% tempo-change fixture and one silence fixture. The synthetic tonal signal is
not a voice or musical genre validation. Full track, device, real vocal, annotated
licensed music, simultaneous A/B physical phase, RAM/thermal and listening tests
remain separate acceptance criteria.

The CSV records global BPM, reported confidence, beat F1 at ±70 ms, median
nearest reference beat error (ms), and total host analysis wall time (ms). Silence
correctly returns no grid; absent-beat error is -1 and excluded from phase summary.
The variable fixture's nominal BPM column is the initial label; per-beat reference
timestamps reflect the change.

Observed benchmark: 31 rhythmic cases. Mean BPM absolute error 29.46→0.289, within
±1 BPM 19→30, within ±4% 20→31, mean F1 0.8733→0.9991, mean per-case median phase
58.23→13.35 ms. Median phase 13→13 ms. No per-case F1 regression; no silence false
positive. Exact-baseline host run timings were p50 54→84 and p95 76→116 ms.
Host wall times are not Android CPU, memory, thermal or playback latency measurements.
The native candidate is bounded to 30 seconds and selected on common local onset
evidence only; a corrected short head never implies an observed tail.
