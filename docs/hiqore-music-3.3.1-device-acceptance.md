# HiQore Music 3.3.1 — Device acceptance checklist

Status: **Not yet validated on physical Android hardware.** A passing CI build and signed APK are prerequisites, not proof that each acceptance item is complete. Preserve original Mochy attribution in every distributed build.

## Repeatable comparison

Install the verified 3.3 baseline and then the 3.3.1 candidate on the **same** device, keeping a backup of user preferences. Record version/build SHA, Android version, device model, refresh rate, audio route, playback quality, visual mode, battery saver setting, and whether the phone is charging. Use the same ordinary tracks, network and playback settings, with no artificial heating or forced thermal state. Stop the test if Android warns about temperature.

For both builds, make several measurements during normal playback and repeat in an ordinary idle condition. In Settings → Playback diagnostics use **Measure performance**. Save each sample manually via **Copy performance snapshot** when offered. Qore Diagnostics reports:

- actual wall-clock CPU measurement interval; process CPU time as a percentage of a single logical core (can exceed 100%);
- PSS of the main process, system available RAM and system low-memory status;
- Android thermal severity (API 29+), battery-saver state, battery charge, battery temperature (not CPU temperature), and signed current when supported;
- the existing effective optional-work policy: prefetch availability, scan interval, parallel search limit, studio search count, metadata reserve;
- the first HiQore activity-frame timing when available, existing audio sample rates and underruns, Lyra state and voice cache size.

Main-process CPU/PSS **exclude the separate neural worker**. Battery current is instantaneous and device-wide, not energy attributable to HiQore. An unavailable API reading stays unavailable; a genuine zero is not replaced with an estimate. A first-frame measurement is not a complete cold-start or fully-drawn time. Compare the actual first-frame timing using the same launch conditions and, for a more complete profile, use Android Studio/Perfetto or Android Macrobenchmark, including the separate neural process. Battery percentage alone is too coarse to establish an efficiency gain. Do not publish numerical improvement claims without repeatable measurements.

## Manual verification

| Criterion | Action and evidence required |
| --- | --- |
| Neural optimization and thermal policy | Play an ordinary session with CrossMix analysis while observing the existing diagnostics and Android profiler. Confirm optional tasks defer under natural Android battery-saver/thermal limits and recover when limits clear. Verify the neural process separately; compare latency and audio continuity. |
| CrossMix Recovery | Try normal transitions and a weak-network source that cannot prepare in time. Confirm the active deck continues, a safe ordinary transition remains possible, no stuck mixing state, no duplicate or desynchronized Lyra intervention. Check repeat/shuffle/seek and local tracks. |
| Lyrics Studio & HEX/color control | Save at least two valid custom colors, reject invalid input, vary text size and shadow, rotate and reopen. Verify preferences survive restart and synchronized line highlighting keeps the same timing. |
| Edge-to-edge lyric shade | Verify gradients extend across the intended display width, preserve legibility in dark/bright album art and do not cover transport controls or clip on small screens. |
| Liquid Glass personalization | Change glass options; verify affected surfaces across Home, player, settings and local/module navigation. Confirm system reduced motion, battery saver and third-party skin overrides remain respected. |
| Lyra voice sync | Observe idle, listening, preparing, speaking and muted states during real Fish Audio and Android TTS. Hide and reopen the panel; confirm no animation while hidden, and a visible state remains aligned with actual speech end/skipping. Verify 3-second toggle, volume recovery and queue additions. |
| Qore Motion | Exercise navigation, search, lists and transitions at supported refresh rates. Respect disabled Android animations and Qore motion settings; compare frame pacing by trace rather than perception alone. |
| Startup/microphone | Repeat launches and verify no visually incorrect intermediate surfaces. Test microphone grant, refusal, cancellation, recognition, backgrounding and playback resumption (including route change) with no unwanted pause or replacement of the current song. |
| Qore Diagnostics | Open the screen, tap Measure, verify an actual one-second sample and copyable output. Leave during sampling and reopen; ensure no persistent sampler or crash. Compare normal and battery-saver work budget and unsupported readings on older versions. |
| Branding and translations | Review English and Spanish settings, launch, diagnostics/report labels, app launcher and About. Existing upstream credits, package, signing and preference keys must remain intact. |
| Functional and performance regression | Check recommendations for specific artists/genres and Surprise, feedback persistence, studio filtering, 3000-expression bank, Fish/TTS, news/weather/clock, crossmix and direct/manual queue commands. Check local/offline FLAC, Hi-Res, Bluetooth, wired/USB routing and FiiO K13 where available; record observed failures separately. |

Each line remains pending until the tester records physical device, exact build, actual outcome, and supporting observations. CI should separately report executed/failed/skipped unit tests, verified APK signature, expected package/version and ABI.

## Official reference material

- Android thermal and power status: https://developer.android.com/reference/android/os/PowerManager and https://developer.android.com/topic/performance/power/thermal
- CPU time: https://developer.android.com/reference/android/os/Process#getElapsedCpuTime()
- Device available RAM and low-memory state: https://developer.android.com/reference/android/app/ActivityManager.MemoryInfo
- PSS: https://developer.android.com/reference/android/os/Debug#getPss()
- Battery readings and supported-property sentinels: https://developer.android.com/reference/android/os/BatteryManager
- Startup measurement distinctions: https://developer.android.com/topic/performance/vitals/launch-time
- Repeatable benchmarks: https://developer.android.com/topic/performance/benchmarking/macrobenchmark-overview
