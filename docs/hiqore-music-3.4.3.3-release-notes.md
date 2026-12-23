# HiQore Music 3.4.3.3 — Native CrossMix & Playback Recovery
**Candidate**, not a published release. Base: signed 3.4.3.2, app ID `com.mvpgod.mochydj`, versionCode 30406, existing ARM64 and signing identity.

## A — Visual continuity
- Background video uses a new attempt-scoped recovery window and keeps its independent visual position, without changing the song's audio clock. Bounded retries and stale frame guards.
- Canvas has bounded alternate URL/container attempts and one fresh authorized provider lookup before artwork fallback; availability and data/motion/power limits remain respected.
- Console-like Terminal Canvas removed from the shared selector: legacy stored TERMINAL maps to Automatic. The choices are Automatic, Video, Canvas and Cover. No change to Liquid Glass.

## B — Native musical and Lyra reliability
- Retires optional ONNX runtime, inference process, explicit model downloads and associated settings from this candidate. Clears only retired private model/IPC/evidence state on upgrade; does not alter the listening catalog, original audio or voice library. Prior branches and credits remain.
- Uses a single existing native CrossMix decoder slot with bounded shared demands, versioned source-aware cache, cancellation and safe fallback; no new analysis dependency. Lyra uses available measured quiet/strong vocal evidence or unknown, not a second decode or unverified vocal classifier.
- Lyra reconciles real listening sessions and resume, rearms a bounded unheard intervention, avoids repeating already heard speech during a brief pause, and protects audio routes/volume. Existing Fish Audio and Android TTS settings remain.
- On-demand Bug Reporter reports structured Lyra state, native analysis and Canvas events, not private media metadata. Legacy worker exit history remains historical, not proof of the current failure.

## Verification
Sequential A checkpoint: `71a138906855c902abacb638fc036c38f24dc984`. Focused host tests passed; full Android compile/unit suite and signed artifact are pending CI at commit time. CI minimum 1180 tests, zero skipped/failure, no ONNX APK library/model, exact existing package/signature/ARM64 and other prior gates. No release publication. Compare controlled device measurements and real playback before claiming thermal, energy or quality gains; cold-cache analysis may use safe fallback more often. See [handoff](agent-system/3.4.3.3-handoff.md).

Based on Mochy Music by realidkroo (https://github.com/realidkroo/mochy-music), ViviMusic and Metrolist. Existing GPL-3.0 and third-party attribution remain.
