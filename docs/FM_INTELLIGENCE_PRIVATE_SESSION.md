# FM Intelligence 1.3 / Private listening – engineering checkpoint

Base: a09e31d (1.2). Experimental FM greetings and local music education are opt-in; the existing song and clock announcement pipeline is reused. No recommender, audio processing, or clean DJ changes are intended.

## Private listening: not implemented or exposed yet
A single history toggle is not a private session. Before shipping, implement and test an isolated playback context with an explicit enter/exit boundary; no login credentials may be deleted or changed as a side effect. Fail closed for providers that cannot operate anonymously. Anonymous streaming is not network anonymity.

Known paths from base audit:
- MusicService.onPlaybackStatsReady writes local Event, total play time and ServiceSyncEngine.
- YouTubePlayReporter sends playback, ATR and watch time, including asynchronous final sends. Cancel/drain pending jobs at the boundary and ensure old events cannot be attributed to the next session.
- ScrobbleTimer sends now-playing and scrobbles; Discord presence and other modules need independent audit.
- MusicService.saveQueueToDisk saves normal queue, automix, position, manual queue and playlist ID. Snapshot normal state and never serialize private state.
- MusicService.createCacheDataSource uses shared player cache and download cache. A private path must bypass persistent writes or use a separate temporary cache; do not erase public downloads.
- MusicService stream resolution stores FormatEntity, calls recoverSong and keeps URL/header caches. Separate metadata, prefetch, analysis, logs, search history, artwork and module storage too.
- CatalogBackend authentication/cookies and module calls require explicit anonymous context rather than temporarily mutating global cookies.
- Prevent history and preferences from flowing into private recommendation context and private activity into normal recommendations, Recap, auto-download and sync. Disable cloud FM requests while private unless explicitly designed for consent and disclosed.
- Use non-persisted session identity, cancel outstanding work and clean temporary data on exit, crash and restart; do not promise that external providers retain no logs.

Acceptance matrix: normal -> private -> normal while playing, pausing, skipping, crossfading, prefetching and closing process; delayed callbacks across boundaries; authenticated/anonymous provider tests; no new private Event, scrobble, cloud history, queue snapshot, search history or cache artifacts; public history, downloads, preferences and account remain unchanged; no Recap contamination. Do not add a UI switch until the matrix passes.

## Pending FM work
Live weather with configured city and freshness checks; verified news with timestamp and source; independently scheduled services; genre metadata, original jingles and reliable intro detection; preserve existing ducking and native queue categories. No fake headlines, weather, or artist facts.
