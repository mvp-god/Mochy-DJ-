# HiQore Music 3.3.1 — Performance & Liquid Experience Completion

Base: `cc5ffdfac3e6d72c186f9d12a4f8a93b10878576` (3.3, Personal Experience), retained on `hiqore-music-3.3-performance`. Candidate versionName 3.3.1, versionCode 30301, branch `hiqore-music-3.3.1-performance`. User requested a corrective compilation. Same application ID, ARM64 ABI and project signing configuration; no publication. AI-assisted scoped changes with five implementation/QA profiles and coordinator integration.

## Implementation audit
- Adaptive Performance: one capture lease, atomic in-flight coalescing, persisted evidence reuse, avoid re-decoding native cache hits except explicit Performance enrichment. Sequential one-thread ONNX, prevent spinning, cancel work when budget shrinks; 20-second cooldown after pressure. Existing native crossmix analysis and models remain.
- CrossMix Recovery: optional lyrics errors fail soft; transient network preparation error can retry once with at least 2s remaining; recheck readiness/PCM; clean up planning exceptions; release promoted overlap after error or sustained buffer and leave ordinary stream recovery in charge. Custom transition policy retained.
- Lyrics Studio: persisted independent unsung/sung colors, RGB HEX validation, touch hue/saturation wheel and accessible sliders, existing presets; 12–22 sp (new default 15, existing preferences preserved); shadow intensity 0–100% and live preview. Signature overlay backdrop spans the player horizontally; lyric provider and synchronized timeline unchanged.
- Liquid Glass 2.0: saved independent enabled, opacity, edge highlight and live blur controls; reset, app-wide native setting and module priority; existing native shared cards, navigation chrome and miniplayer. Economy/thermal protection restricts native blur and backdrop capture. Original material, not simulated optical refraction.
- Motion: saved finite animation speed, reduced motion and economy limits. Lyra collecting/decoding/speaking/muted states; actual PCM freshness and decoded speech-clip position when available; previous voice lifecycle cannot cancel a newer voice. Hidden panels stop visual wave collection. Existing Fish/Android TTS, 3000 phrases, voice mastering, native radio, providers, local library, FLAC and Hi-Res unchanged.
- Fast Launch: optional dynamic artwork extraction no longer gates first intro readiness. Stabilize initial palette, shorter system-splash handoff, cleanly remove canceled/disabled animation, measure first decor draw only (not process launch or fully drawn content).
- Energy/Diagnostics: on-demand CPU interval and main-process PSS, available RAM, thermal/power, device battery/current/temperature and effective optional-work policy, first draw metric; explicit unsupported readings. Does not measure worker CPU or attribute total battery consumption to HiQore. No background diagnostics telemetry.
- Identity: replace unambiguous own-app legacy brand references in translated labels while preserving original credit, upstream links, legacy directory names, preference keys and module/app identity compatibility. New controls in English and Spanish. No claim of full human translation or all-language device verification.

## Gates
38 additional unit-test cases; expected regression floor 1039 with existing named suite minimums strengthened. Local Gradle/Android SDK checkout was unavailable (wrapper invocation exit 127). CI must compile Kotlin, execute unit tests and preserve all existing phrase bank, localization, catalog, ONNX model inference, ABI/application ID and signature gates. Signed candidate artifact only; do not mark an acceptance item passed until evidence exists. See `docs/hiqore-music-3.3.1-device-acceptance.md` for physical device testing, including the full 11-item matrix. No measurements of battery savings, actual thermal improvements, or device rendering have been made at integration time.

## References
- https://developer.android.com/develop/ui/views/launch/splash-screen
- https://developer.android.com/develop/ui/compose/graphics/draw/modifiers
- https://developer.android.com/develop/ui/compose/touch-input/pointer-input/understand-gestures
- https://developer.android.com/media/media3/exoplayer/listening-to-player-events
- https://developer.android.com/reference/android/speech/RecognitionListener
- https://developer.android.com/topic/performance/power/thermal
- https://onnxruntime.ai/docs/performance/tune-performance/threading.html
- https://onnxruntime.ai/docs/api/java/ai/onnxruntime/OrtSession.SessionOptions.html

Based on Mochy Music by realidkroo: https://github.com/realidkroo/mochy-music.
