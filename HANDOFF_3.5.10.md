# HANDOFF 3.5.10 — Lyra, CrossMix & Visual Recovery (A1–A5, B1–B3, C1 Complete)

- **Repository**: `mvp-god/Mochy-DJ-`
- **Original Base**: `hiqore-music-3.5.9-session-visual-stability` @ `cfbf21878e1b0676e37b482674725adcb383a9a2` (versionCode `30429`)
- **Branch**: `hiqore-music-3.5.10-lyra-crossmix-recovery`
- **Target Version**: `versionName = "3.5.10"`, `versionCode = 30430` (ARM64 Release, original certificate SHA-256 `af74e355afac7b9aa5c143e722c970a7962743b8a97438cdc1515d8067113dd5`)
- **Release status**: Prepared (`.github/workflows/hiqore-music-3.5.10-lyra-crossmix-recovery-release.yml` + `app/build.gradle.kts` updated) — **NOT DISPATCHED** (pushed with `[skip ci]`, awaiting explicit user authorization).

## Milestone Commits (all pushed with `[skip ci]`)

- **Objective B (preserved intact)**:
  - `6fe7942` — B1: Actual `1.06×` DJ base tempo when enabled (`OFF = 1.00×` exact, pitch `1.0`).
  - `38088ef` — B2: `CrossmixPlanningLedger` bounded retry/fallback convergence, DJ same-album fix, FX `boundary_reserved` fix, fallback & pair diagnostics.
  - `5eae188` — B3: Multi-track ledger, multi-BPM continuity, 1.06× tempo & synthetic PCM tests (`CrossmixPlanningLedgerTest`, `QoreCrossmixContinuityTest`).
  - `0be5b39` — Initial Objective B handoff checkpoint.
- **Objective A (Lyra)**:
  - `f7c541f` — **A1**: Installed all 4 authoritative Lyra TSV assets verbatim (exact SHA-256 verified), added two-axis `LyraMoodPolicy` + `LyraContextPolicySidecar` (1:1 4,800 rows, `min_song_gap` 7/5, 40/20 spoken-anchor memory, mood revalidation), wired cached-only `editorialMood` in `MusicService`/`RadioDj`, updated 3.5.9 duration assertions to 3.5.10 orientative 5–8 s targets, added `LyraMoodPolicyTest` (720-decision simulation with restart).
  - `aff31c0` — **A2**: Extracted pure `LyraProgressiveStreamPolicy` with real ID3v2 + complete MPEG Layer-III frame duration verification (`MinStartDecodableMs = 300L`, short complete clips eligible, never skips byte 0), wired `ProgressiveFishStream.awaitStartThreshold` to probe real frames, added bounded `preAttenuationMs` in `RadioDj.beforeStart` (after READY/validation, before `player.play()`) with immediate `shouldRestoreGainOnAbort` recovery, added `LyraProgressiveStartPolicyTest`.
  - `b942871` — **A3**: Added `LyraInteractiveBank` & `LyraInteractiveRotation` (`lyra_interactive.tsv`, 174 rows, 17 events × 6 profiles, slot & mood guards, persistent ID rotation, audible-only consumption), wired into `RadioDj` preserving `LyraEditorial.editorial` (optional verified fact ONLY for `SURPRISE`), added `LyraInteractiveBankTest`.
  - `60d6010` — **A4**: Expanded `LyraCommands` genres (incl. `techno`, `house`, `deep house`, etc.), mood/activity/era recognition, Peruvian Spanish aliases, `classifyV2Intent` (29 intents / 143 examples), `chooseBestHypothesis` (up to 5 ASR hypotheses in `LyraHomePanel`), synchronized grouped `LyraCommandGuide` + shared pure `parseQueueEdit`, added `LyraCommandsV2Test`.
  - `49d0a33` — **A5**: Added `LyraQueueMix.planBoundedInterleave` (max 1 addition per gap, max 6 immediate, zero consecutive artist blocks) & `LyraMixBacklog` (bounded 20-item FIFO), wired into `MusicService.addLyraMixed` protecting armed CrossMix next deck and revalidating schedule, added `LyraQueueBacklogTest`.
- **Objective C (Visual Selector)**:
  - `8e2da90` — **C1**: Parameterized `SmartCanvasPolicy` (`DurationOption`: 8/15/30 s, full-segment `[0.30*D, 0.70*D]` when fits, centered bounded fallback, honest real duration for short clips, `VisualDiagnostic` privacy-safe text), added `SmartCanvasDurationSecondsKey` & 4-field `SmartCanvasStore` persistence with legacy 8 s migration, wired `CanvasArtworkPlayer`, exposed No video / Smart Canvas 8/15/30 s / Original Canvas / Full video / 1080p in `SmartCanvasSheet`, exposed Smart Canvas entry across all visual modes in `PlayerActionMenu`, added ES/EN strings in `smart_canvas_strings.xml`, expanded `SmartCanvasPolicyTest`.

## Authoritative Lyra Asset SHA-256 Verification (EXACT MATCH)

- `app/src/main/assets/fm_personality/lyra_4800.tsv` — `2873c66d0bc021eb2e5c840b70288b6839be188e26350cab90f9d7d63c487e15`
- `app/src/main/assets/fm_personality/lyra_context_policy.tsv` — `06d0af6a9d4071f37eef4146963162ef3e768ef98d3979b333e1e259f0f98252`
- `app/src/main/assets/fm_personality/lyra_interactive.tsv` — `7b7f0298a6daf87cdd1f861cd16b696e36c4acf181afa4a1133ef842c9686f96`
- `app/src/main/assets/fm_personality/lyra_commands_v2.tsv` — `a6b99e0ee6c6bac2e489a31fcaa3b4d6bd661a61de52027544d6d1f794207196`

## Test Results (REAL)

- **PASS — `python3 scripts/validate_lyra_bank_358.py`**: 4,800 unique IDs, normalized phrases, idea pairs, daypart distribution verified.
- **PASS (82/82 total across local JVM JUnit 4 suites)**:
  - Objective B: `CrossmixPlanningLedgerTest` (6), `QoreCrossmixContinuityTest` (6), `QoreSessionTempoTest` (11), `QoreLiveWindowPolicyTest` (10), `SmartBufferPolicyTest` (6) = **39/39 PASS**
  - A1: `LyraEditorialBankTest` + `LyraEditorialDurationTest` + `LyraMoodPolicyTest` (incl. 720-decision restart simulation) = **23/23 PASS**
  - A2: `LyraProgressiveStartPolicyTest` = **4/4 PASS**
  - A3: `LyraInteractiveBankTest` (17 events × 6 profiles + persistence) = **3/3 PASS**
  - A4: `LyraCommandsV2Test` (143 examples / 29 intents + negative separation + 5-hypothesis ASR) = **4/4 PASS**
  - A5: `LyraQueueBacklogTest` (10+4, 2+20, empty tail + refill, shuffle + CrossMix protection) = **4/4 PASS**
  - C1: `SmartCanvasPolicyTest` (8/15/30 s on 240 s, 40 s centered, 8 s real, legacy migration, privacy diag) = **9/9 PASS**
- **NOT RUN**: Full Android/Gradle compile & unit test suite (`./gradlew :app:compileArm64FossDebugKotlin :app:testArm64FossDebugUnitTest :modules:open-audio:test`) — local VM cannot reach the Gradle host; authoritative verification runs in GitHub Actions upon release authorization.
- **NOT RUN**: Physical Android device acceptance (Fish S3 Pro live audio, USB/Bluetooth/Cast routes, multi-hour electro/reggaeton/techno CrossMix, ASR microphone, thermal/battery, visual Smart Canvas playback).

## Pending / Next Step

- Await explicit user authorization to trigger `.github/workflows/hiqore-music-3.5.10-lyra-crossmix-recovery-release.yml` (push without `[skip ci]` or `workflow_dispatch`) for full Gradle compile, regression suite, 4-asset SHA-256 gate, and signed ARM64 Release APK (`HiQore-Music-3.5.10-ARM64.apk`).
