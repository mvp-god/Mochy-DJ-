# HANDOFF 3.5.9 — Session & Visual Stability

Base: `hiqore-music-3.5.8-dj-qore-live-fx` @ e5041e57f86dbf0d9e3e089309d1be7f9cae1ff9 (versionCode 30428)
Candidate: `hiqore-music-3.5.9-session-visual-stability` (versionCode 30429 verified free in remote branches)

## Status table
| Item | Status |
|---|---|
| A1 | implemented (checkpoint 5) |
| A2 | implemented (checkpoint 5) |
| A3 | implemented (checkpoint 5) |
| A4 | implemented (checkpoint 5) |
| B1 | implemented (checkpoint 6) |
| B2 | implemented, runtime validation pending |
| B3 | implemented, runtime validation pending |
| Release | final candidate prepared; full regression/signing gates required |

## Checkpoints 0..5 — Objective A complete
- **A1 (`MusicService.kt`, `CrossmixDirector.kt`, `CrossmixAnalysisRepository.kt`, `NativeAnalysisPolicy.kt`)**:
  - Isolated all 9 phases of the shared control cycle (`isolatedControlPhase`, `controlPhaseFailures`) so an exception in one phase never skips later DJ/CrossMix/volume phases.
  - Added `remainingCooldownMs` and `canStartRhythmNow` so `confirmNextRhythm` never cancels an in-flight Track A decode for a Track B that is blocked by cooldown/budget, never loops every 3 s on a 12 s cooldown, and runs a fast head pass first on unanalyzed current tracks.
- **A2 (`QoreSessionTempo.kt`, `QoreDjMixerSettings.kt`, `PreferenceKeys.kt`, `QoreDjLiveControl.kt`, `QoreLiveWindowPolicy.kt`, `CrossmixDjBrain.kt`, `CrossmixDirector.kt`, `QoreDjMonitor.kt`)**:
  - Independent DJ tempo selector: OFF (default) = exact `1.00x` on both decks (`Base=Max=1.00f`, `absolute/custom/matched` all unity); ON = hard ceiling `1.06x` (`BoostCeiling = 1.06f`, never `1.60x`), pitch `1.0`, live update and exit restoration.
  - Restored 11 custom WAV drops + FX presence: fixed `tickLiveLayers` where FX previously returned unconditionally and starved mid-song accent drops, and fixed `renderScript` where `protectCreativeSpeech` previously suppressed transition drops on `vocalSafe` plans (`drop RMS/peak = 0`). Alternates custom drops and FX (~1 intervention per 1–2 eligible tracks, max 2 creative interventions per track incl. transition, effect-duration-sized windows 3–8 s, never forced on calm or vocal-dominant windows). Added per-layer `eligible/armed/audible` counts (`QoreDjLayerCounts`).
- **A3 (`HourSchedule.kt`, `DjAnnouncementGate.kt`, `FmIntelligence.kt`, `RadioDj.kt`, `FmLyraReliability.kt`)**:
  - Recover hour-boundary slots crossed during brief (<20 s) intent gaps (`LateSlotGraceMs`) without accumulating stale slots or announcing wrong minutes.
  - Recover unheard greeting and song retry budgets on DJ QORE exit (`restoreAfterDj`) while never repeating already-audible greetings/announcements.
- **A4 (`app/src/main/assets/fm_personality/lyra_4800.tsv`, `tools/lyra_bank_rewrite_3_5_9.py`, `LyraFishDispatchPolicy.kt`, `DjVoice.kt`, `FishVoiceCache.kt`, `RadioDj.kt`, `QoreBugReport.kt`, `QoreBugReportCapture.kt`)**:
  - Rewrote all 3,800 `song` (2400), `temporal` (800), and `greeting` (600) rows preserving all 4,800 IDs, categories, bands, profiles, emotion tags, semantic families, idea anchors, and evidence rules; song/temporal static text ~3 s (<=4.6 s with typical metadata), welcome 5–7 s, alternating title-first / artist-first / spontaneous leads; clock speaks only hour + minutes.
  - Estimated final spoken duration with metadata; natural minimal presentation for long titles (>56 chars combined) without cutting audio or speeding TTS.
  - Fish S3 Pro Auto mode now reuses exact-identity persistent cache (`model + voice + final text/emotion`) whenever editorially eligible; foreground joins in-flight confirmed stage jobs within the preparation budget and blocks duplicate HTTP dispatches for the same event.
  - Added privacy-safe `DispatchLedger` tracking UTF-8 bytes actually dispatched, ready, audible, discarded, cancelled before/after send, and duplicate-blocked counts (no private text, titles, URLs, keys, or fabricated provider cost).
- **Tests executed locally (REAL results)**:
  - `python3 scripts/validate_lyra_bank_358.py` -> PASS (4,800 unique IDs, normalized phrases, idea pairs, daypart distribution).
  - JVM JUnit4 (`K2JVMCompiler` 1.9.22 + `JUnitCore`): `QoreSessionTempoTest`, `QoreLiveWindowPolicyTest`, `HourScheduleRecoveryTest`, `DjExitLyraRecoveryTest`, `LyraEditorialBankTest`, `LyraEditorialDurationTest` -> **PASS (45 tests, 0 failures)**.
  - Full Android/Gradle suite (`:app:testArm64FossDebugUnitTest`): NOT RUN locally (no Gradle network access in VM; runs in GitHub Actions at release).
## Checkpoint 6 — Objective B1 complete
- **B1 (`VideoRecoveryPolicy.kt`, `VisualPlaybackDiagnostics.kt`, `YouTubeVideoLookup.kt`, `YouTubeVideoSession.kt`, `YouTubeVideoSurface.kt`)**:
  - Preserved independent 1.0x silent full-video clock (`0` audio-driven seeks), visual checkpoint saved before error transitions, and last frame retained on attached `SurfaceTexture` across recoverable hiccups.
  - Added `VideoRecoveryPolicy.classifyError` distinguishing recoverable network errors, CDN URL renewal (`403`/`410` -> invalidates `YouTubeVideoUrlCache.invalidateVideo`), decoder downshift (`stepDown`), and terminal errors (`401`/`404`/`451`/unsupported container/DRM -> immediate clean fallback to Canvas/cover without reload loops).
  - Guarded against reloading identical dead CDN URLs (`isSameDeadSource`), avoided restarting healthy independent loads (`shouldReuseHealthyIndependent`), discarded late callbacks from previous songs/epochs (`isCallbackCurrent`), and verified frame/position progress 1.8 s after recovery (`progressedAfterRecovery`).
- **Tests executed locally (REAL results)**:
  - JVM JUnit4: `VideoRecoveryPolicyTest` -> **PASS (28 tests, 0 failures)**.
- **Next concrete change**: Objective B2 Smart Canvas 8-second auto mode (`SmartCanvasPolicy.kt`, `SignaturePlayerPolicy.kt`, `CanvasArtworkPlayer.kt`, `MorphingCover.kt`).

## Codex continuation — editorial checkpoint
Remote checkpoint 9702c051dd4c84415b9b6bac55930221e1686502 verified before work. Refined song/temporal and greeting phrasing in the active TSV without changing any of the 4800 editorial metadata records; context/fact/weather unchanged from official base. Added scripts/validate_lyra_bank_359.py.
- Local PASS: python3 scripts/validate_lyra_bank_359.py --base ../audit359/base_lyra.tsv (both 3.5.8 banks also validated).
- With two-word artist/title and 28 combined metadata characters: song/temporal median 8 words, p95 10; estimated median 3.47 s, <=4 s 94.2% song / 91.9% temporal. Greeting median 5.40 s, p95 6.47 s; these are text estimates, not recorded audio.
- JVM/Android full suite NOT RUN, no Fish API calls. Release NOT launched. A/B1 audit and B2/B3 pending integration.

## Codex continuation — A/B1 and Fish dispatch audit
Editorial checkpoint published: 01213d19f64f7f7ed567db680a665dc193b6b6a3.
- CrossmixDirector/MusicService: live tempo enforcement on both decks and retiring deck; replan/settle, real PCM drop window vocal guard and cancellation. HourSchedule: preserve eligible pending clock slots and bounded retry across interruption. Four-hour independent reference simulation (Python, not Android): 48/48 unique five-minute slots, 12 simulated retries. Existing synthetic 44.1/48 kHz PCM tests retained, not executed here.
- VideoRecoveryPolicy/YouTubeVideoSession/YouTubeVideoSurface: evidence of frame/position progress, bounded pertinent retries, stale callback rejection, no duplicate recovery on resume. Audio independent.
- DjVoice/FishVoiceCache/LyraFishDispatchPolicy/LyraProgressiveStream/RadioDj: atomic per-event final identity/part reservation, stage/foreground dedup, bounded retry, cancellation before/after real transport send, requestBodyEnd UTF-8 spoken-byte accounting (not provider billing), stage epoch, no auto editorial speed-up. Part audibility based on playback/PCM evidence, not acoustic measurement. No Fish API calls.
- New JVM cases in HourScheduleRecoveryTest, VideoRecoveryPolicyTest and LyraFishDispatchPolicyTest. Local static inspection only; full Kotlin/Gradle and all new JVM tests NOT RUN. No physical verification. No release launched.

## Codex continuation — B2/B3
A/B1/Fish checkpoint published: fac7a7dcceb77f021a327685a5a1c397e98a044e.
- B2: SmartCanvasPolicy, SmartCanvasStore, CanvasArtworkPlayer and MorphingCover reuse the existing Media3 session and 300 MB cache. Only installed Canvas-provider progressive MP4/WebM with known fully cached content length <=64 MiB qualifies. Evidence from rendered 32px samples (luminance, contrast, movement, abrupt differences) selects an 8s window starting in 30–70%; shorter sources use available duration. No OCR/title-credit recognizer or protected-video extraction; when evidence/cache is insufficient the existing original Canvas/cover remains. Silent cache-only looping, 720p default and thermally gated optional 1080p; full-video B1 remains independent.
- B3: PlayerActionMenu / SmartCanvasSheet (existing sheet style) provides preview, start slider, fixed range, save/reset; exact track/source URL hash and duration persist locally and incompatible sources invalidate selection. Original Canvas and full-video controls retained. Added English/Spanish strings and six SmartCanvasPolicyTest cases.
- Local PASS: default/Spanish XML names match, XML parsed, editorial gate. New Kotlin tests NOT RUN. Media decoder, restart persistence, changing song, intermittent network, real visual selection and physical listening NOT VERIFIED.
- Local Gradle wrapper SHA matches remote checkpoint for script/JAR/properties; invocation of compileArm64FossDebugKotlin, testArm64FossDebugUnitTest, and :modules:open-audio:test stopped at distribution download (Gradle 9.3.1, java.net.SocketException: Network is unreachable). No Gradle tasks ran. Workspace is a partial source checkout. No signed APK yet.

## Final candidate — official workflow
B2/B3 checkpoint published: fa4d5f9b7b3ed7094223bb1d709ce6f9c231d6b8.
- Version-only Gradle change: 3.5.9 / 30429. New branch-specific official Release workflow inherits all 3.5.8 gates, including signature SHA-256 af74e355afac7b9aa5c143e722c970a7962743b8a97438cdc1515d8067113dd5, ARM64-only, no ONNX, native Queen Mary benchmark, protected Liquid Glass/Lyra, existing tests and APK inspection.
- Minimum expected suite: 1,629 = 1,587 previous baseline + 27 net Antigravity @Test cases + 15 Codex cases (4 A/B1, 5 Fish, 6 Canvas); app >=1615, provider >=14; per-suite new floors and zero errors/failures/skips. Count derived from comparison and source, not executed results. Original WAVs & manifest checked against exact signed base. Spanish Smart Canvas strings included in coverage gate.
- GitHub Actions will run full compile/tests before signing/building; no APK or certification claimed before successful gates. Physical Android listening, thermal, preview/manual selection, recovery under actual network interruptions and real 4h playback remain pending.


## CI repair after run 52427541826 (2026-12-28 Lima)
- Kotlin compiled; app unit suite ran 1,615 tests with 3 failures: realUserPauseCancelsPendingClock, pausedClockDoesNotCatchUp, songRowsAlternateTitleFirstArtistFirstAndSpontaneous. Signing did not run.
- HourSchedule now distinguishes positively identified transient handoffs from actual pauses; default no catch-up, explicit user pause clears pending/missed slots, bounded retries retained only for an eligible transient gap. RadioDj supplies recoverTransientGap only with known mix/handoff, ongoing play intent and no explicit user pause. Original pause tests unchanged, targeted recovery fixtures explicitly mark transient gaps; added pause-after-gap regression.
- Refined 259 song lines already artist-first in meaning to a short artist-first syntax, preserving every editorial metadata field, no duplicate normalized phrases, and original word/duration gates. Song counts: 712 title-first, 267 artist-first, 1421 spontaneous; median/p95 8/10 words, 94.17% estimated <=4 s; temporal 91.875% <=4 s unchanged. No TTS requests.
- Independent JS reference simulation: six scenarios incl. 48 unique five-minute slots with 12 retries, PASS; source TSV structural checks PASS. Actual Kotlin/JVM and Android/Gradle retest pending CI; no physical claims. No tests removed or CI gates lowered.
