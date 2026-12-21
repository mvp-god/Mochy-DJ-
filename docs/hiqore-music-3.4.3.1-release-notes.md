# HiQore Music 3.4.3.1 — Video Recovery & Neural Stability

Corrective candidate based on signed 3.4.3. Android versionCode 30404, same application ID and existing signing material; subsequent version codes must be greater than 30404. No release publication.

- Video: recover after seeking, minimization, stale surface/links and explicit video selection; preserve user video/canvas preference and foreground energy caps.
- Neural CrossMix: better outcome and worker-stage diagnostics; retain isolation, native fallback, pinned models and thermal budgets.
- No onboarding/settings redesign or Lyra, recommendations, Glass or audio changes in this hotfix.

## Physical acceptance
On the device, run identical settings and music sequences under the same conditions; log application version and on-demand Qore reports, refresh rates, thermal state, CPU/current/temp and underruns before/after. Test seeks at 60/90/99%, backward seeks, close/reopen after 1/15/60s, selected video A→B→A, explicit same-video retry, short and long videos, weak connection and Canvas fallback. Check lyrics, Lyra and CrossMix continuity, and verify hidden-video work stops. Stop testing if the device heats uncomfortably. Neural model JNI and hardware decoder behavior require real ARM64 testing even if CI passes.

Derived from Mochy Music by realidkroo (https://github.com/realidkroo/mochy-music); existing GPL-3.0 and upstream credits preserved.
