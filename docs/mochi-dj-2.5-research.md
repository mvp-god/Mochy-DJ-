# Mochi DJ 2.5 — Universal Integration
Research baseline: 2026-12-15. Base: verified 2.4 commit afcac2f3395bb54300872e9bd29d5b0aec87b225. This document is a plan, not proof of implementation or test results.

## Permanent research-first development rule
Before every feature or bug fix, reproduce or document the reported behavior; search official documentation, public GitHub code/issues/PRs, forums and public technical discussions for comparable cases; distinguish reports from verified causes and inspect candidate fixes, license, compatibility, privacy, energy and provider access restrictions. Record references, rationale and tradeoffs. Inspect existing Mochy abstractions before adding dependencies. Implement narrowly, add regression tests, measure results, run CI, retain signing and R8, and report remaining device-only checks. Do not treat unverified forum suggestions as proven fixes. Do not import code without checking GPL compatibility and attribution.

## Initial research and acceptance criteria
### Popular radio
- Comparable community report: https://www.reddit.com/r/metrolist/comments/1yjs7cu/is_it_just_me_whos_getting_bad_recommendations/ (similar symptom, not proof of common root cause).
- Related upstream reports: https://github.com/MetrolistGroup/Metrolist/issues/3268 and https://github.com/z-huang/InnerTune/issues/1044 .
- Inspect native recommendation ordering, continuation tokens, filtering, deduplication, network timeouts and cache behavior; distinguish Popular ranking from generic similar tracks. Keep native engine. Display valid results progressively and replenish using bounded pagination; never pad with incompatible genres, covers or official music videos. Target 20–30 valid tracks where available, not an unconditional quota. Test 2–3-result pages, empty responses, repeated tokens, slow/offline providers and genre boundaries. Measure time to first results, total valid results, requests and regressions vs 2.4.
- MusicBrainz API: https://musicbrainz.org/doc/MusicBrainz_API ; ListenBrainz artist radio: https://listenbrainz.readthedocs.io/en/latest/users/api/core.html . Evaluate allowed local metadata and rate limits; do not block playback on enrichment.

### FM Brain
- Reference https://developer.android.com/media/optimize/audio-focus and https://developer.android.com/reference/android/speech/tts/UtteranceProgressListener.html . Track actual voice playback completion separately from synthesis; fit interventions to measured available windows, preserve existing detection of vocals and restore gain on completion/cancel/error. Test long speech, track change, crossmix, pause, network errors.
- User observed no artist facts over 3–4 hours. Inspect eligibility, fetch/cache, scheduling and delivery separately; instrument reasons for deferral or rejection. Evaluate optional facts roughly every 20–30 minutes where verified data and safe speech windows exist, without requiring 5–7 plays for every artist. Maintain persistent deduplication, coherent narrative, and natural duration. Test varied and repeated artists, missing sources, offline and long sessions; never fabricate biography. No extra announcements solely to meet a quota.

### Modular integration and regional catalog
- Official upstream settings: https://github.com/realidkroo/Mochy-Music/blob/main/settings.gradle.kts ; contributor rules: https://github.com/realidkroo/Mochy-Music/blob/main/.github/CONTRIBUTING.md .
- Inspect and reuse Spotify Pack, JioSaavn, Mochy Essentials and existing module interfaces; verify runtime compatibility and authorized capabilities, no bypass of access or geographic restrictions. Spotify policy: https://developer.spotify.com/policy . Keep Spotify import of user playlists within permitted use; no universal Spotify catalog scraping or recommendation training. Assess JioSaavn authorization before extending playback. Evaluate Audiomack/Audius and regional metadata via MusicBrainz/ListenBrainz separately.
- Shared canonical identity (recording, release, artist, source IDs, ISRC where available), incremental Latin American catalog, bounded cache and permitted provider fallback. Preserve original Mochy UI identity and attribution; avoid unnecessary network and background work.
- Lyrics improvements: authorized search, recording matching and synchronization; no unrestricted copying of lyrics.
- Audio DSP enrichment remains future roadmap (2.7/2.8), not a new 2.5 dependency.

## Release gate
Protect 2.4 and its existing 688-test baseline; add targeted tests and measure latency, session behavior, resource use. Preserve ARM64 signing, R8 and optimized CI configuration. Do not release before implementation and verification; Android/DAC listening tests remain separate. 

## Professionalization preview follow-up
- Media3 preloading: https://developer.android.com/media/media3/exoplayer/preloading-media/preloadmanager ; adopt bounded metadata runway based on playback work budget, not bulk audio preloading. Native category pages remain user-selected, deduplicate without becoming the optional Autoplay tail. Do not cross provider/seed when exhausted.
- Liquidsoap request preparation and source scheduling: https://www.liquidsoap.info/doc-dev/requests ; prioritize current artist facts before speculative track metadata, publish verified base facts before optional Wikidata milestones. Preserve existing transition, volume and privacy guards. This is an original Kotlin adaptation of scheduling principles, no external code copied.
- Troi: https://troi.readthedocs.io/en/latest/ ; MBID-based matching is a candidate for later authorized metadata integration, not yet implemented. Spotify and JioSaavn source modules are already present; Spotify is an integration/import module, JioSaavn is an audio source. No new provider access or restrictions bypass in this preview. Spotify policy: https://developer.spotify.com/policy .
- Mixxx gain staging: https://manual.mixxx.org/2.5/en/chapters/user_interface ; preserve existing audio path and reserve DSP and USB changes for a separately measured stage. No external DSP libraries or server runtimes added.
- Validation: two additional native mood unit tests; minimum 695 app tests in debug workflow. Device listening, complete regional catalog integration, and signed Release remain pending.
