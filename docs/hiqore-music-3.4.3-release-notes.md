# HiQore Music 3.4.3 — Thermal & Runtime Optimization
Base: [3.4.2](https://github.com/mvp-god/Mochy-DJ-/actions/runs/50840301548). Candidate only; unchanged signature, package, models, audio pipeline and upstream credit.

## A: Runtime Intelligence
- Early thermal work budget separates audio prefetch from native recommendation ranking. Lyra metadata stays available at light heat.
- 10-second on-demand CPU snapshot; start/end battery temperature, device-reported average current, screen state and native analysis counters. No background diagnostics or identifying media data.
- Existing ONNX no-spin and single-thread configuration already present; retained.

## B: Thermal Shield & Adaptive Display
- Five selectable display profiles. Adaptive requests high rates during touch, balanced player rate and reduced idle rate on supported ARR devices; thermal and saver limits override.
- API 34+ refresh hints, same-resolution mode fallback on older Android. Actual refresh rate remains under Android's control.
- Screen-hidden glass and video work is suspended; optional frame color computation only with a consumer, AUTO background video economy cap, no manual selection/quality changes.
- Current Liquid Glass design, player video selector, Lyra and recommendations preserved by scope, not certified on physical hardware.

## Verification
15 added test cases, required total >=1128. No failures, errors or skips accepted. Same signed ARM64 checks, no release publication. Local Kotlin compilation not available (Android SDK/Gradle missing and TLS checkout failed); CI to verify exact commit. Test on device under normal conditions; compare CPU/current/temperature and verify video selection, CrossMix, Lyra, audio and display behavior.

Based on Mochy Music by realidkroo (https://github.com/realidkroo/mochy-music), ViviMusic and Metrolist; original GPL-3.0 credits preserved.
