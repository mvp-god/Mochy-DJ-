# Mochi DJ project state — 2.6.7 candidate
Base: signed 2.6.6, f6ab363edcf89ac2f46a86fcf766d134f49137ee; release run 49801601471.
Goal: progressively enrich listened recordings from MusicBrainz and use verified genres for anchored native radio; preserve playback, FM, Studio Edition, feedback, original credits and existing CI.
See docs/mochi-dj-2.6.7-genre-intelligence.md for limits and evidence.
Six Codex profiles copied from mochi-dj-agent-system. Custom subagent execution not verified in this session. CI and device tests pending until actual results exist. Do not claim execution from profile files alone.


## 2.7.0 Hi-Fi Audio Intelligence candidate
Base 2.6.7: run 49811215861, 723/723 unit tests, signed ARM64; user reported improved radio consistency with a few remaining mismatches. Freeze recommendation engine changes.
- Extend normal external-first Crossmix preparation from 9 to 25 seconds when power/network budget permits; custom transitions and tempo ramps keep original timing. The existing authorized source stack and incoming deck handle resolution/decoding. Longer arming can defer FM announcements; verify device behavior.
- Media3 playlist preloading requests three seconds on ordinary external-first playback; no duplicate new preloader in Crossmix. Do not claim hard wall-clock or zero-gap guarantees.
- Opt-in locally stored phone/Bluetooth EQ profiles, shared USB/wired curve, 16 retained profiles, existing EQ presets plus four modest new starting curves; no proprietary JBL algorithm.
- StreamInspector captures the reading track ID before posting asynchronous sink diagnostics. Retain native USB, resampling, FLAC, and signal inspection infrastructure.
- Eight new timing/budget tests; required minimum 731. Signed release workflow retains existing checks. Live Bluetooth, FLAC provider latency, profile persistence, FM and DAC verification remain pending.
- Six Codex profiles inherited. This chat has GitHub access but no live Codex task execution tool; do not claim subagent execution.
- No new provider URLs, access credentials, download mechanisms, DRM modifications, or alternative routing. Providers use existing user-authorized modules.
- Deferred: separate provider latency-learning and resolution cache, full adaptive multiband DSP, new output-rate selector, and new AAudio/Oboe backend. Existing functionality remains.


## 2.7.2 candidate
2.7.1 signed run 49849527950, 739 tests, user reports missing tracks and FM gain retained. See docs/mochi-dj-2.7.2-mornye-fm.md for current scope, provenance, test targets, limitations and device validation. 14 extension inventory entries, NOT executable extensions. Minimum 753 tests. No Codex execution verified.

## 2.7.3 candidate
Base signed 2.7.2; user rejects nonfunctional inventory. Removed inventory UI and asset, improved configured catalog federation and direct authenticated Navidrome selection. Nine new policy tests; gate 762. See docs/mochi-dj-2.7.3-provider-bridge.md. No new Mornye runtime or download extensions; no live Codex execution. CI, device and real server tests pending.

## 2.7.4 candidate
Base 2.7.3: signed run 49901122504; 762 tests. User approved centered synced Flagship lyrics, info and volume, four-state transport cycle and selected upstream performance fixes. See docs/mochi-dj-2.7.4-upstream-performance.md for credits, scope, deferred upstream changes and device tests. Twelve additional policy tests; gate 774. No live Codex execution. CI and device validation pending.

## 2.7.5 candidate
Base validated 2.7.4, run 49909052966; 774 tests. Cinematic overlay palettes/sizes, bounded lyrics timing checks and background video selection/fallback. 15 new tests; gate 789. Direct lrc.red API adapter and automatic acoustic alignment not implemented; priority works only for installed compatible provider. See docs/mochi-dj-2.7.5-cinematic.md. CI and real device validation pending.

## 2.7.9 contextual candidate
Base 2.7.8 commit 76aba3f (807 tests in run 49980325352). Changes: explicit artist intent, bounded Lyra-only artist/genre queue, no unrelated autoplay continuation, cache-only verified genre matching, adaptive clock style excluding previous successful style, lightweight vector Lyra emblem and activity animation. The emblem is a new approximation, not the original Gemini bitmap. Genre requests can return empty when verified tags are absent; artist requests remain artist-only (related artist extension not implemented). No changes to native radio, signing or version. Seven added tests; CI and device validation pending. Six agent profiles read sequentially; no actual Codex subagent invocation available. Crossmix, full persistent context after restart, cinematic frame/lyrics and device audio validation remain outstanding. References: https://developer.android.com/develop/ui/compose/resources ; https://developer.android.com/develop/ui/compose/animation/value-based ; https://developer.android.com/media/media3/exoplayer/playlists .

2.7.9 follow-up: artist requests may append up to ten verified related home candidates only when recording cache votes have a unique recognized dominant genre; exclusive requests remain exact artist-only. Fix adaptive intro boundary cancellation and silent incoming Crossmix preparation, preserve strict intro and transport/device guards. Lock background aspect after first valid ratio, reduce sampling after crop lock, prevent old-track lyric state and accept matching official-video titles with missing provider flags. Five extra tests plus seven from prior commit; minimum 819. No real device validation, no restored queue context after process restart, no original logo bitmap or measured DAC/thermal results. The finite contextual queue intentionally stops instead of mixing unknown genres. Existing cache behavior is retained. CI pending.

## 2.9 candidate — Lyra Visual Experience and persistent context
Base 38ae7c1, signed run 50036516911, 819 tests. Original selected design #2 from generated Lyra art, WebP 80 px alpha for compact resource, no new runtime image dependency. Full-width home gradient, shared native request dialog, in-app Android speech recognition with permission and platform fallback, lifecycle disposal, state-driven pulses, flagship quick control (tap request, exact 5s hold toggle existing FM master preference, accessibility action). QueueData.LyraData stores anchored context in existing persisted queue, preserves manual entries, bounded verified refinements on current queue; unknown mood leaves playback unchanged. No native recommendation engine replacement. No karaoke now or in future roadmap. Six regression tests; 825 minimum, device checks and remaining performance targets unverified.

2.9 performance follow-up: process-lifetime indexed Fish cache with O(1) byte/count stats, direct validity checks, limit updates and explicit rescan; migration once per process. Shared one-second optional thermal/battery policy, metadata polling throttled before provider/history queries, severe thermal guards on speculative audio warmup and video sampling, local on-demand diagnostics (PSS, existing stream rate/underruns, FM and cache). Player button 48dp; cancel native recognition when backgrounded. Four new tests (829 total minimum). No measured battery/CPU/startup gain, no new audio backend; no generated Baseline/Startup Profile, no complete independent benchmark or security audit yet. Context refinement uses verified cached tags of current queue and intentionally leaves playback unchanged if unavailable. No live device tests.

## 2.9.1 Lyra Evolution Edition candidate

The signed 2.9 baseline is a8185b4, run 50114424909, 829 tests passed with none skipped. The original branch remains unchanged. This candidate uses the same ARM64 certificate check, version 20901 and a minimum of 849 tests. GitHub Actions results and phone validation are pending at commit time.

- Lyra pauses local playback for the microphone and guards resumption against media and route changes. An explicit fresh request can reserve the start in adaptive or pause mode, with a two-second preparation limit. Normal search, resume and queue edits keep their own flow. No new player, Gemini integration, permissions or audio backend.
- Two pages share one translucent home card. Examples are editable before submission. Portrait Flagship keeps song information and Lyra, with queue access on long press. Verify large fonts, screen reader actions, backgrounding and portrait navigation on device.
- Add uses the manual queue. Keep and remove operate on verified upcoming matches only. Surprise uses bounded local listening history with opt-out. Editorial data comes from existing metadata and cached recording genres, with no new provider calls.
- Verify offline recognition, failed requests, Fish/TTS interruption, focus loss, Crossmix, Bluetooth, USB and BitPerfect on real hardware. No claim of measured fidelity, thermal or battery improvements.

References reviewed for this change include https://developer.android.com/reference/android/speech/SpeechRecognizer , https://developer.android.com/develop/ui/compose/layouts/pager , https://developer.android.com/media/media3/exoplayer/listening-to-player-events , https://support.google.com/gemini/answer/15237118?hl=es_PE , https://support.apple.com/es-mx/105053 and https://musicbrainz.org/doc/Genre . The Spanish assistants document examples, not usage rankings.

## 2.9.2 Lyra Sessions

Base 6fd2761, verified 2.9.1 ARM64 run 50198723506, 849 tests. The user requested the missing session flow in a separate build. Keep existing certificate, package, playback, recommendations, queue edits and provider permissions. New floor 863 including 14 LyraSessionTest cases. The local checkout has no Gradle wrapper. Verify CI results on the exact head and separately validate on Android.

A single service-owned session is displayed over Home or the player. Stages follow actual selection, metadata, synthesis, file availability and voice progress. Hide leaves audio alone. Skip releases only an owned pause. Opening is limited to fresh Lyra requests in adaptive/pause mode with FM and smart intro enabled. Direct songs get a brief introduction. Other sessions use one matched structured fact when available, gated by categories and recent facts. Reuse SongAboutLoader including partial Wikipedia, Genius, Musixmatch and module facts, album data, matching MusicBrainz recording tags, and existing MusicBrainz/Wikidata artist knowledge. Fresh provider queries use the existing optional FM context loader. No article text, Gemini or new network provider. No invented anecdotes. The script is revealed progressively, with no artificial delay. Eight seconds is the preparation deadline. A six to eight second speech duration is a soft target, with 10 percent maximum rate correction and no truncation.

Verify on device with Fish slow/offline, Android TTS, cached voice, skipped/hidden intro, direct song, queue edit, same track, lost focus, USB, Bluetooth, Cast, BitPerfect, Crossmix, rotation, playback controls and power limits. No claim of measured device latency. References checked for effects, playback states, cooperative timeouts and service etiquette
- https://developer.android.com/develop/ui/compose/side-effects
- https://developer.android.com/media/media3/exoplayer/listening-to-player-events
- https://kotlinlang.org/api/kotlinx.coroutines/kotlinx-coroutines-core/kotlinx.coroutines/with-timeout-or-null.html
- https://musicbrainz.org/doc/MusicBrainz_API


## 2.9.3 Lyra Session Playback candidate
Base: 2.9.2 commit 8d8fa962c60fb76c1ce5746ccd1506081e958a9b, successful release run 50224406201; user reported the session features were not visible on device. The UI no longer closes selection on queue submission: the queue carries its selection ID to the service, which closes abandoned selections and retains the same window through context, voice, ready and speaking. Stage ring animates within power and motion preferences. Fresh Lyra sessions use a pre-play pause independent of ordinary intro mode, with existing route/focus/active-transition guards; an armed but not executing mix is discarded for the old queue. Surprise alone receives one verified contextual fact, with a time-of-day welcome for fresh non-song sessions when phrases are enabled. Local cache and existing metadata providers only, short metadata budget, Fish cache first and local TTS on provider errors. Ten-second preparation deadline, never an intentional wait. Search, resume, queue edits and periodic FM settings retain their usual paths. Four additional unit tests, minimum 867. Signed release CI and actual Android playback verification pending.
