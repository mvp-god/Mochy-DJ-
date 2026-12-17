# Mochi DJ — Master roadmap update (2.3.x)
The original Mochy Roadmap.md remains unchanged. Base: signed 2.3.3 (1cfd20e).

## 2.3.4 — Search relevance
- Whole artist credits, title/artist order, limited typo recovery, unrequested live variants; no unrelated Music fillers.
- Publish native summary immediately; cancel obsolete filter work. Validate exact tracks and regional availability with live device tests.
- Do not claim a track is unavailable merely because search omitted it.

## 2.3.5 — Downloadable catalog foundation (planned)
- Optional independent versioned MusicBrainz CC0 metadata-only SQLite package; no audio, no changes to APK payload.
- Generate compact normalized artist/recording/release/ISRC index; measure actual size and coverage, especially Latin American music.
- Signed manifest + SHA-256, staged download with free-space checks, atomic install/rollback, no arbitrary database paths. Download on user request; Wi-Fi option.
- Separate read-only catalog from persistent adaptive store. Indexed queries on IO dispatcher; no bulk RAM load. Start with open data, verify licenses of any additional provider. No permanent third-party catalog mirrors without permission.
- No network dependency in the critical playback path. Catalog evidence identifies recordings, not provider playback availability.

## 2.3.6 — Adaptive library & radio (planned)
- Grow locally using authorized metadata, verified recording equivalences and user listening signals. Store provenance, timestamps, confidence, expiry and provider scope; revalidate stale mappings.
- Context indexes for genre/artist/seed, avoid duplicates, preserve native recommendation order and discovery.
- Default proposed 1 GiB, selectable 2/5 GiB, growth on demand, actual free-space guard; user can clear/export/disable. Not a promise of coverage or speed.
- Use current app history/local DB when appropriate; do not fabricate stream IDs. No external verification blocking playback, no changes to audio chain.
- Device tests: One Dance / Drake (Views), In the End / Linkin Park (Hybrid Theory), incorrect artist names, requested live/remixes, missing source, cold/warm latency, offline lookup, queue continuity, native filters, cancellation.
- Gate: benchmarks, no regression to FM/Crossmix, signed ARM64 validation.

## Preserve master roadmap
2.4 FM Intelligence Pro; 2.5 Universal Integration; 2.6 Adaptive Experience; 2.7 Native Audio Fidelity; 2.7.1 Hi-Fi Local Library; 2.8 Pure Audio Reference; 2.9 Release Candidate; 3.0 Ultimate Edition. Improvements evolve across stages; no replacement of native recommendation engine.

## 2.3.5 implementation checkpoint
- Recover native search recall; prioritize exact matches, accept incomplete artist credits and limited spelling variations.
- Reuse existing Room library/history for query hints. Optional user-imported UTF-8 TSV metadata catalog in Settings > Storage (title and artist columns), separate indexed SQLite database, 5 GiB cap and free-space guard. No audio or provider IDs. Use only data the user has rights to import.
- Upstream PR #626 bounded parallel local import adapted; other official changes deferred pending compatibility tests.
- Remaining: publish and verify a licensed MusicBrainz CC0 catalog snapshot, authenticated manifest/checksum, resumable download and automatic updates; adaptive recommendation graph remains 2.3.6. This build does not ship a prefilled catalog.

## 2.3.6 — consolidated Adaptive Music Intelligence
Internal commits and CI tests are not public subversions. No new signed Release until feature integration and validation. Mornye-inspired metadata-only matching experiment: strict identity based on normalized title, credits, duration, optional ISRC and conflicting edition evidence. No copied download code or unauthorized endpoints. Synthetic fixtures only; no live provider benchmark. Canonical MusicBrainz CC0 metadata (https://musicbrainz.org/doc/Canonical_MusicBrainz_data) may support discovery; do not treat canonical redirects as exact recording equivalence, since these can group live and studio recordings. Full catalog packaging, verified download manifest, native radio integration, local adaptive knowledge and authorized lyrics search remain pending. Preserve 2.4 FM Intelligence Pro and subsequent original roadmap.

## Development and release policy (agreed 2026-12-14)
- The project owner authorizes routine implementation, bug fixes, upstream compatibility reviews, internal builds, regression tests and signed ARM64 release preparation within the agreed roadmap without individual approval for each step.
- Develop in isolated branches; retain previous signed releases and original Mochy attribution, package identity and signing configuration. Keep internal commits and CI iterations within the same public version.
- Prefer evidence-based incremental implementation over speculative changes: preserve native search/recommendations, test recall as well as precision, measure cold/warm latency, reject unsupported recording identity claims and prevent metadata work from blocking playback.
- Review official Mochy updates for compatibility before integration. Do not import unnecessary changes, unreviewed executable extensions, proprietary catalog dumps, download circumvention or credentials. Use documented and authorized provider interfaces and appropriately licensed metadata.
- Do not mark a feature complete or a release stable until relevant checks actually pass. A passing unit suite does not establish device behavior or live catalog coverage; report skipped tests, CI failures and remaining device validation explicitly.
- 2.3.6 consolidates all pending catalog, identity, search/lyrics, native radio and adaptive-learning objectives; do not publish intermediate numbered subversions. Retain the master roadmap starting at 2.4 FM Intelligence Pro.
- This authorization is limited to routine project work; destructive or irreversible operations, secrets changes, new costs, external service agreements and material roadmap changes require separate review. No implication of continuous autonomous execution outside an active task or a configured CI workflow.

### 2.3.6 integration checkpoint
- Recording identity now validates actual studio-replacement candidates; highlighted exact search results deduplicate equivalent records only, retaining native search recall. No new online requests in playback.
- Local lyric hint for one unambiguous match in already stored Embedded lyrics on local files; original free-text native query is still first. Not a global lyric service, and no remote lyric collection.
- Gzip metadata imports accepted; 618 Android regression tests required. Full catalog distribution, richer fields, and recommendation learning remain pending.

- Added separate CC0 catalog package pipeline pinned to official 2026-12-03 canonical metadata archive, upstream SHA-256 check, bounded subset and targeted artist coverage. This is not the complete MusicBrainz database and does not prove exact editions. Separate data tag catalog-20261203 is not an app update. App verifies package size and SHA-256 over project-owned HTTPS manifest and imports atomically; no signing secrets used by catalog workflow. v1 TSV imports remain supported; v2 includes album and canonical recording MBID. An empty native album search may use an unambiguous local album hint. Actual catalog publication and Android tests remain pending until CI succeeds.

- Local learned radio reserve: existing native related_song_map and library/listening signals only, opt-out setting, seed/candidate identity verified against fresh catalog response, at most one bounded batch lookup after the native stack returns no tracks. No replacement of native categories or new remote tracking. Catalog capacity configurable 256/512/1024/2048/5120 MiB (default 1024; next import only), separate from audio cache. 623 Android regression tests required.

### Published catalog and validation checkpoint
- Catalog 20261203 generated/published successfully in run 49467133276: 754985 source entries, 27984749 compressed bytes, SHA-256 d9b2bd131f844195ba3910df0c068f0254e58b528c140bbd5155f02cbb7f497b. Previous 623-test and debug builds passed. New app pin checks date, size, count and digest; this is a fixed reviewed snapshot, not a signed update channel or automated refresh.
- Bounded indexed title/artist hints now reject competing interpretations, with a full-artist title-typo path. Native audio rows remain available even without lexical overlap (e.g. free-text/lyric search). UI download/index progress and cancellation; existing catalog remains until atomic replacement. New regression threshold 631. No extra commercial provider or global lyrics search added without authorized access.

### 2.3.6 signed device validation candidate
- Optional MusicBrainz same-artist reserve is tried only after configured native sources and learned related tracks yield no results. Bounded two native searches, exact title and artist, native ATV evidence and album required. Not a genre recommender or proof of exact edition. No fake IDs or change to native category pagination.
- Release validation uses the project certificate, versionCode 20306 / versionName 2.3.6, 635 regression tests and a real published-pack host SQLite check with coverage, query-plan, index size and integrity metrics. Signed artifact is for on-device validation, not a stable/public GitHub app release. Existing internal test workflow becomes manual to avoid duplicate automatic regression jobs; prior version branches are preserved.
- Remaining: global lyric identification via authorized access; commercial metadata providers require access/licensing validation; adaptive catalog updates and real-device playback/latency/coverage evaluation. Official upstream head 66064f7 adds an animated Rewrap banner; not relevant to this release's search/radio focus, deferred. No bulk import of upstream features.

### 2.3.6 user-device feedback: context and thermal efficiency
- User confirmed fewer official videos and improved search; reported mixed genres in Populares and heat during playback. Native category UI selection is scoped to the actual seed/provider; category result no longer overwrites seed-bound chip endpoints, and queue title reflects the selected category and seed. For Populares only, stable prioritization uses native related IDs and exact artist credits from a single bounded optional request. Unknown candidates remain to preserve recall; no genre labels or guarantees are inferred. Pagination keeps the same evidence and native source. No changes to manual items/history or stream IDs.
- Optional studio lookup scans slow from 2 s to 8 s normal, 15 s saver/moderate and disabled at severe thermal pressure. No scans when paused/buffering; pause cancels in-flight scan/prefetch. Studio batch budget reduced to 4/2 parallel normal, 2/1 saver/moderate, 0 severe (strict mode still rejects video). Extra speculative prefetch and optional radio reserve suppressed under saver/moderate+ thermal pressure; primary native playback and audio chain unaffected. These are mitigation hypotheses; battery/temperature improvement needs on-device measurement. 645 unit tests required. Keep previous signed b8244fd artifact as reference, no new public version number.

### 2.3.6 first-track FM feedback
- User reports missing first song/greeting, later songs announce. Last energy patch did not directly change FM tick scheduling. Plausible existing startup race: index-based entry identity and unconditional discontinuity cancellation during initial queue expansion. Use stable entry epoch/ID, keep explicit seek/real transition cancellation, reset gate on a new session, and ignore stale scheduler completion. Five regression tests added (650 required). Device/voice provider verification pending; cause not proven.
- Owner chose to defer the optional manual energy panel before the signed build completed. Restore PlaybackWorkBudget and PlaybackSettingsScreen exactly to the validated eb5149f versions; retain automatic Android thermal and battery-saver policy without new controls. Keep FM startup fixes and all 650 regression tests. No audio processing changes; thermal improvement still needs device validation.

### 2.4 FM Intelligence Pro signed validation candidate
- Internal 684-test validation and Debug build succeeded for 950efef. Integrated automatic delivery, reviewed 3000 expressions, cross-session fact and phrase memory, bounded volume recovery, speech ownership/deadline, progressive artist facts with linked MusicBrainz/Wikidata, cache-only next-speech staging and sourced award episodes. Signed candidate gated on 688+ tests with zero skips/errors/failures, resource/personality/catalog integrity and exact original certificate; versionCode 20400 / versionName 2.4. No public stable release until Android validation. Populares genre coherence deliberately deferred, arbitrary narrative anecdotes remain unsupported absent trustworthy sources.

## 2.9 — Ultimate Optimization / Lyra Visual Experience
Owner approved proposal #2 art, full-width home card, shared voice panel, compact player control (tap to request, hold five seconds to toggle all FM announcements), state-driven animations and contextual refinements. Karaoke permanently removed from roadmap. Preserve original Mochy UI, recommendations, audio pipeline, signature. Continue measuring CPU/RAM/battery, cache overhead, startup, preloading and audio fidelity; don't assert gains before benchmarks. This candidate includes persistent queue context and visual work; full performance validation and remaining modules require evidence.
