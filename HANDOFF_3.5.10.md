# HANDOFF 3.5.10 — DJ QORE CrossMix Recovery (Objective B Checkpoint)

- **Repository**: `mvp-god/Mochy-DJ-`
- **Base branch**: `hiqore-music-3.5.9-session-visual-stability` @ `cfbf21878e1b0676e37b482674725adcb383a9a2` (versionCode `30429`)
- **Target branch**: `hiqore-music-3.5.10-lyra-crossmix-recovery`
- **Objective B code HEAD (before this handoff commit)**: `5eae188cde2622c535e696222edce3fadf45f95b`
- **Scope completed**: Objective B only (CrossMix continuity, FX/drops non-starvation, actual `1.06×` DJ base tempo, fallback convergence, privacy-safe pair diagnostics, and regression tests).
- **Untouched by rule**: Lyra (`RadioDj`, `DjVoice`, `lyra_4800.tsv`, voice/bank assets), Canvas/video, recommendations, Liquid Glass protected routes, Gradle/version/release workflows, signing/ARM64 config.

## Checkpoints pushed (`[skip ci]`)

1. **`6fe7942`** — **B1: Actual `1.06×` DJ base tempo**
   - Updated [`QoreSessionTempo.BoostBase`](app/src/main/kotlin/com/mochyy/mochymusic/playback/QoreSessionTempo.kt) from `1.05f` to `1.06f` (`BoostCeiling = 1.06f`, OFF = exact `1.00f`, pitch = `1.0f`, never `1.60×`).
   - Updated only the authorized prior `1.05f` base-tempo assertions in `QoreSessionTempoTest.kt`, `QoreDjProSessionPolicyTest.kt`, `QoreLiveFxRecoveryTest.kt`, and `QoreSessionSonicTest.kt`.
2. **`38088ef`** — **B2: Planning convergence, DJ same-album fix, FX boundary fix, fallback & pair diagnostics**
   - Added [`CrossmixPlanningLedger.kt`](app/src/main/kotlin/com/mochyy/mochymusic/crossmix/CrossmixPlanningLedger.kt) (`DjPairStage`: `IDLE`, `SELECT`, `PREPARE`, `PLANNED`, `ARMED`, `OVERLAP`, `RELEASE`, `FALLBACK`, `UNRESOLVED`, `EXHAUSTED`) with bounded backoff retries (`1.5s`, `4s`, `8s`, max 3 attempts) and privacy-safe `privateText()` (machine tokens only; free-form titles/credentials rejected).
   - Fixed [`CrossmixDirector.kt`](app/src/main/kotlin/com/mochyy/mochymusic/playback/CrossmixDirector.kt):
     - Continuous-album gapless skip is now gated on `!live`: ordinary gapless album playback stays intact when DJ QORE is OFF, while active DJ QORE (`live == true`) no longer silently drops eligible same-album tracks or leaves them stuck in `Preparing`.
     - `schedule()` consults `planningLedger.decide(key, now)` when an earlier DJ attempt returns unresolved without promoting or falling back: retries with bounded backoff, then hands off to `handoffToFallback(..., "planning_exhausted")` and transitions `brain` out of `PREPARE`.
     - All automatic fallback paths (`insufficient_runway`, `format_unsupported`, `deck_creation_failed`, `no_processor`, `incoming_load_error`, `incoming_missed_launch`, `incoming_not_ready`, `speed_refused`, `launch_*`, `incoming_no_play`, `prepare_exception`) route through `handoffToFallback(...)` so `brain` and `planningLedger` always reach a terminal state with an explicit reason.
     - Fixed `tickLiveLayers()` `boundary_reserved` FX starvation: reserves `plannedFirstMoveMs - 6_000L` (or `durationMs - 16_000L` fallback) instead of subtracting up to `30_000L` `armLeadMs` (`fmPlannedBoundary` for Lyra is unchanged), guards `durationMs <= 0L`, and stops cleanly once `armed != null` (`transition_armed`).
     - Reduced needless decode interruptions in `confirmNextRhythm()`: avoids cancelling `currentRhythm.task` while the current track still lacks its fast 20 s rhythm head.
     - Wired `pairDiagnostics = planningLedger.snapshot()` into `monitor(...)` and `planningLedger.markRelease()` in `releaseOutgoingWhenDone(...)`.
   - Updated [`MusicService.kt`](app/src/main/kotlin/com/mochyy/mochymusic/playback/MusicService.kt) (`scheduleAdaptiveFallback`):
     - Reports explicit fallback outcomes (`performed = true/false` + machine reason such as `crossfade_fallback`, `dj_tail_active`, `pair_changed`, `route_or_custom_blocked`, `director_busy`, `playback_paused`, `protected_route`, `insufficient_runway`, `fallback_not_ready`, `fallback_load_error`, `fallback_no_play`) via `crossmixDirector.recordFallbackOutcome(...)`.
     - Uses `host.nextIndex() == index` in `samePair()` for consistency with `CrossmixDirector`, and preserves uninterrupted playback without promoting `BUFFERING` or lowering outgoing volume early.
   - Updated [`QoreDjMonitor.kt`](app/src/main/kotlin/com/mochyy/mochymusic/ui/component/QoreDjMonitor.kt):
     - Added optional `pairDiagnostics: DjPairDiagnostics? = null` to `DjQoreMonitorSnapshot` and emitted `pairDiagnostics.privateText()` in `privateReport()`.
     - Added `"transition_armed"` to `privateReason(...)`.
3. **`5eae188`** — **B3: Multi-track, multi-BPM, tempo, PCM & extended regression tests**
   - Added [`CrossmixPlanningLedgerTest.kt`](app/src/test/kotlin/com/mochyy/mochymusic/crossmix/CrossmixPlanningLedgerTest.kt) (6 tests: 5 consecutive overlaps, unresolved backoff -> exhaustion -> fallback, electro -> reggaeton -> techno queue switch, failure terminal state + next pair resume, privacy sanitization, 35 synthetic handoffs across 85/95/112/126/132/140 BPM).
   - Added [`QoreCrossmixContinuityTest.kt`](app/src/test/kotlin/com/mochyy/mochymusic/crossmix/QoreCrossmixContinuityTest.kt) (6 tests: 126.2/113.3 contrasting BPMs + 85/140 incompatible BPMs + 126/132 same-album techno, missing grids non-quantized fallback, `1.06×` ON / `1.00×` OFF / ceiling ≤ `1.06×`, base-mute independence + synthetic PCM 44.1/48 kHz audibility & zero clipping, audible-vs-planned separation in `CrossmixDjBrain`, 32 synthetic handoffs with family rotation + thermal level 1 + metered/unmetered `SmartBufferPolicy` + `AdaptiveCrossmixPolicy`).

## Files modified / added (Objective B)

- `app/src/main/kotlin/com/mochyy/mochymusic/playback/QoreSessionTempo.kt`
- `app/src/main/kotlin/com/mochyy/mochymusic/crossmix/CrossmixPlanningLedger.kt` (new)
- `app/src/main/kotlin/com/mochyy/mochymusic/playback/CrossmixDirector.kt`
- `app/src/main/kotlin/com/mochyy/mochymusic/playback/MusicService.kt`
- `app/src/main/kotlin/com/mochyy/mochymusic/ui/component/QoreDjMonitor.kt`
- `app/src/test/kotlin/com/mochyy/mochymusic/playback/QoreSessionTempoTest.kt`
- `app/src/test/kotlin/com/mochyy/mochymusic/crossmix/QoreDjProSessionPolicyTest.kt`
- `app/src/test/kotlin/com/mochyy/mochymusic/playback/audio/QoreLiveFxRecoveryTest.kt`
- `app/src/test/kotlin/com/mochyy/mochymusic/playback/audio/QoreSessionSonicTest.kt`
- `app/src/test/kotlin/com/mochyy/mochymusic/crossmix/CrossmixPlanningLedgerTest.kt` (new)
- `app/src/test/kotlin/com/mochyy/mochymusic/crossmix/QoreCrossmixContinuityTest.kt` (new)

## Test results (REAL)

- **PASS (39/39)** — Local JVM JUnit 4 (`K2JVMCompiler` 1.9.22 + `JUnitCore`):
  - `CrossmixPlanningLedgerTest`: 6/6 PASS
  - `QoreCrossmixContinuityTest`: 6/6 PASS
  - `QoreSessionTempoTest`: 11/11 PASS
  - `QoreLiveWindowPolicyTest`: 10/10 PASS
  - `SmartBufferPolicyTest`: 6/6 PASS
- **NOT RUN** — Full Android/Gradle compile & unit test suite (`./gradlew :app:compileArm64FossDebugKotlin :app:testArm64FossDebugUnitTest :modules:open-audio:test`): VM cannot reach Gradle host; requires GitHub Actions CI when release is authorized.
- **NOT RUN** — Android-dependent unit tests (`QoreDjProSessionPolicyTest`, `QoreLiveFxRecoveryTest`, `QoreSessionSonicTest`) and physical Android device acceptance (electro, reggaeton, techno, multi-hour listening, audio quality, temperature, battery).

## Exact next step (for Neon)

1. Checkout `hiqore-music-3.5.10-lyra-crossmix-recovery` at the commit of this `HANDOFF_3.5.10.md`.
2. Execute **Objective A (Lyra only)** per Neon's separate brief and phrase banks without altering Objective B's CrossMix/tempo/planning changes.
3. Do **not** merge into `main`, do **not** touch `hiqore-music-3.5.9-session-visual-stability`, and do **not** dispatch a signed release workflow until both objectives are integrated and explicitly authorized.
