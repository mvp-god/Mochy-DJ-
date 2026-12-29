# HANDOFF 3.5.9 — Session & Visual Stability

Base: `hiqore-music-3.5.8-dj-qore-live-fx` @ e5041e57f86dbf0d9e3e089309d1be7f9cae1ff9 (versionCode 30428)
Candidate: `hiqore-music-3.5.9-session-visual-stability` (versionCode 30429 verified free in remote branches)

## Checkpoint 0
- Done: branch created from the exact base; no code changes.
- Tests: NOT RUN (local VM cannot reach Gradle; CI is authoritative).
- Next concrete change: A2 tempo selector (OFF = 1.00x exact, ON = 1.06x max) in `QoreSessionTempo` + callers in `CrossmixDirector` and `MusicService`.

## Status table
| Item | Status |
|---|---|
| A1 | partial: control-cycle phases isolated (checkpoint 2); deck ownership / replan audit pending |
| A2 | partial: DJ tempo selector done (checkpoint 1); FX/drop presence not started |
| A3 | partial: HourSchedule late-slot recovery (checkpoint 3); greeting/handoff recovery pending |
| A4 | not started |
| B1 | not started |
| B2 | not started |
| B3 | not started |
| Release | NOT launched (only after A and B complete) |

## Checkpoint 1 — A2 tempo selector
- Files: `playback/QoreSessionTempo.kt` (boost flag; OFF Base=Max=1.00 exact for absolute/custom/matched; ON ceiling 1.06), `crossmix/QoreDjMixerSettings.kt` (`tempoBoost`, default OFF), `constants/PreferenceKeys.kt` (`DjQoreTempoBoostKey`), `playback/MusicService.kt` (persist/restore + re-apply tempo live), `ui/component/QoreDjLiveControl.kt` (switch "Tempo DJ"), tests updated (QoreSessionTempoTest, QoreDjProSessionPolicyTest, QoreLiveFxRecoveryTest, QoreSessionSonicTest).
- Tests: NOT RUN (no Gradle locally; CI only at release).
- Next: A1 phase isolation in MusicService / CrossmixDirector.

## Checkpoint 2 — A1 phase isolation + A2 window policy
- `MusicService` control loop: each phase (lyra_upcoming, radio_dj, rhythm_observe, live_layers, dj_deck, dj_tempo, work_budget, fm_volume, reconcile_dj) runs in `isolatedControlPhase`; a failing phase no longer skips later ones (root cause: single shared try/catch). Failures counted in `controlPhaseFailures`.
- `CrossmixDirector.tickLiveLayers`: wait reasons now explicit (`boundary_reserved`, `track_start`, `no_analysis`, `vocal_window`, `calm_track`); new `crossmix/QoreLiveWindowPolicy.kt` (strict thresholds, relaxed after a track with no intervention; calm / vocal-dominant never forced). Tests: `QoreLiveWindowPolicyTest`.
- Tests: NOT RUN (CI only at release).
- Next: A2 per-layer telemetry, A1 owner cleanup/replan audit, then A3.

## Checkpoint 3 — A3 clock slot recovery
- `playback/dj/HourSchedule.kt`: a boundary crossed while listening intent was briefly absent is recovered within `LateSlotGraceMs` (20 s) only if still the current slot (never stale/wrong hour, never accumulates). Test: `HourScheduleRecoveryTest`.
- Tests: NOT RUN. Next: greeting recovery after leaving DJ QORE (`RadioDj` NEW_SESSION/restoreNormalVoice), then A4 TSV.

## Checkpoint 4 — A3 DJ exit recovery
- `DjAnnouncementGate.restoreAfterDj`, `FmIntelligence.restoreAfterDj`, called from `RadioDj.setDjLive(false)`: unheard announcement/greeting recovers a fresh retry budget; audible ones are never repeated. Test: `DjExitLyraRecoveryTest`. NOT RUN.
- Next: A4 TSV rewrite (inspect `fm_personality/lyra_4800.tsv`), then A1 audit remainder, B1–B3.
