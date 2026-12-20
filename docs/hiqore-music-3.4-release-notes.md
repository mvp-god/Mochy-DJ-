# HiQore Music 3.4 — Hi-Fi & Core Refinement Edition

Candidate based on `d10cdf4577c253442df3b3a0c452134013c01fa0` (3.3.1). Separate branch: `hiqore-music-3.4-hifi-core`; versionCode 30400. Keep the application ID, original signing key, ARM64 release gates and original upstream attribution. HiQore Music builds on Mochy Music by [realidkroo](https://github.com/realidkroo/mochy-music), itself based on earlier open-source projects. No release publication or stable branch update is part of this candidate.

## Technical scope and acceptance

The following consolidation defines the candidate's acceptance criteria, not a statement that all features have shipped. Each implementation and limitation will be tracked in the project state. Verify on the same device using the 3.3.1 acceptance process before declaring a performance or audio improvement.

| Area | Scope and acceptance evidence |
| --- | --- |
| Hi-Fi Connect | Reuse existing authorized source/module interfaces; protect endpoint display from accidental credentials and tokens. Direct full-track TIDAL access is deferred until authorized SDK/API playback rights and a suitable Android integration are established. No embedding qTide, private endpoints, proxy bypass or DRM modification. |
| Qore Audio Studio | Keep source format, actual output and device route distinct; profile-aware indicators. Unverified bit-perfect status must never be presented as certified. |
| Four profiles | Studio Pure, Immersive DJ (default and existing behavior), Adaptive Hi-Fi, Energy Saver; personal settings survive switches. Verify processing, Lyra, transitions, volume and device routing. |
| Smart Buffer | Budget the existing optional preload, not current audio; prioritize foreground data, respect link, memory, thermal and battery status, avoid redundant work. |
| Local Studio 2.0 | Preserve offline local playback, album ordering, Media3 continuity and FLAC support; test metadata and indexing. Do not claim CUE support or sample-accurate gapless behavior without explicit implementation and testing. |
| Lyra reliability | Clock announcements should not lower music before audible speech exists; defer if window is unsafe, recover gain after completion or failure, avoid duplicate announcements. |
| Audio Awareness | Distinguish actual speech progress, preparation and fallback. Verify short clips, TTS, route changes, skips, pauses, focus loss and failed fetches. |
| Cinematic Transition | Existing Lyra visual state plus optional session navigation; successful session only, respect manual/classic mode, no surprise navigation in background or unrelated playback. |
| Liquid Glass 2.0 | Extend shared material rather than copying a skin; native optical treatment where supported, fallback on unsupported APIs or reduced visual budget. |
| Canvas/Cover | Reuse native source modes and cover scaling; verify persisted choices, playback fallback, legibility and hidden video lifecycle. |
| Motion Intelligence | Honor accessibility animation settings, thermal/power and low-memory limits; compare frame pacing and transitions. |
| Cleanup | Target obsolete diagnostics paths and duplicate handling only; no mass removal, no deletion of stable features or licensing. |
| Qore Bug Reporter | Local preview and explicit export only; exclude account details, media identifiers, paths, URLs and raw logs. Verify no automatic transmission. |
| Performance and regression | Compile and execute existing ARM64 CI gates plus new test suites. Compare actual CPU, process memory, thermal, network, underruns and battery observations on device; avoid inferred savings. |
| Identity and credits | Preserve app ID, all upstream credit and license notices, recommendations, lyrics, radio and local libraries. |

## Technical references

- TIDAL official developer API/SDK overview: https://developer.tidal.com/documentation/api-sdk/api-sdk-overview
- Android Media3 player events and state: https://developer.android.com/media/media3/exoplayer/listening-to-player-events
- Android Media3 playlist preload: https://developer.android.com/blog/posts/elevating-media-playback-introducing-preloading-with-media3-part-1
- Android USB and mixer attributes: https://developer.android.com/media/platform/improve-audio-playback
- Android native shaders and render effects: https://developer.android.com/reference/android/graphics/RuntimeShader and https://developer.android.com/reference/android/graphics/RenderEffect
- Android thermal limits: https://developer.android.com/topic/performance/power/thermal

Physical acceptance remains pending: use the previous [3.3.1 checklist](hiqore-music-3.3.1-device-acceptance.md), supplement with the profile matrix and error scenarios above. Device tests must record exact build and real outcomes. CI gating must remain independent of physical acceptance.
