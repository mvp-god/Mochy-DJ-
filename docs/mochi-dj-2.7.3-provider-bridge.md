# 2.7.3 — Provider Bridge candidate

Base: signed 2.7.2, d81f93f0342810e90c735c57e9ce59187b018799, release run 49873729447 (753 tests).
User reported the read-only Mornye inventory is not useful. Remove its UI and packaged asset, retaining upstream attribution.

## Implementation
- Existing configured and authenticated catalog integrations now use concurrent bounded search, at most two sources, with a per-source timeout. Accept exact title-only results and individual credited artists; reject unrequested alternate versions. Keep native results visible and identify source separately; preserve explicit-content filter restrictions.
- A selected external result from a connected Navidrome personal library can play directly rather than merely switching search tabs. Resolve its actual server track ID using the authenticated getSong API when not cached. Verify the returned ID and retain host URL, account, routing and decoder checks. Other catalog integrations remain metadata-only in the federated rows.
- Preserve existing Mornye typo-matching adaptation, upstream licenses, existing FM gain recovery, native radio, crossmix and SQLite memory. Do not execute .sflx packages or add download endpoints.
- Nine new unit tests, including mocked two-provider federation and failure isolation. These are not live server tests. Minimum 762 tests.
- This does NOT make the 14 Mornye extensions executable, add new provider endpoints or demonstrate actual FLAC playback from a new source. Live server, device and Drake query validation remain necessary. No expansion to MusicBrainz network discovery or provider latency learning in this candidate.

## References
https://www.navidrome.org/docs/developers/subsonic-api/
https://opensubsonic.github.io/docs/endpoints/search3/
https://musicbrainz.org/doc/MusicBrainz_API

## Agent coordination
Six existing Codex profiles and AGENTS.md retained. Applied repository research/development/debugging/QA/release requirements without launching live Codex tasks; the connected tools expose GitHub repository operations but no Codex execution. No independent subagent result claimed.
