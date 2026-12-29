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
| A1 | not started |
| A2 | partial: DJ tempo selector done (checkpoint 1); FX/drop presence not started |
| A3 | not started |
| A4 | not started |
| B1 | not started |
| B2 | not started |
| B3 | not started |
| Release | NOT launched (only after A and B complete) |

## Checkpoint 1 — A2 tempo selector
- Files: `playback/QoreSessionTempo.kt` (boost flag; OFF Base=Max=1.00 exact for absolute/custom/matched; ON ceiling 1.06), `crossmix/QoreDjMixerSettings.kt` (`tempoBoost`, default OFF), `constants/PreferenceKeys.kt` (`DjQoreTempoBoostKey`), `playback/MusicService.kt` (persist/restore + re-apply tempo live), `ui/component/QoreDjLiveControl.kt` (switch "Tempo DJ"), tests updated (QoreSessionTempoTest, QoreDjProSessionPolicyTest, QoreLiveFxRecoveryTest, QoreSessionSonicTest).
- Tests: NOT RUN (no Gradle locally; CI only at release).
- Next: A1 phase isolation in MusicService / CrossmixDirector.
