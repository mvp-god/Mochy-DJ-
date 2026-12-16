# 2.7.2 Mornye Fusion & FM Stability — candidate
Base 2.7.1 signed ARM64, run 49849527950, 739 tests. User reports missing One Dance and Hotline Bling and persistent attenuation following FM speech.

## Implemented
- Reference inventory of 14 JavaScript extensions at a pinned Mornye-Extension revision, visible in Module Manager. Excludes the Python-only utility. This is NOT installation or execution of .sflx extensions.
- Original Kotlin implementation of bounded typo matching adapted from Mornye's documented strategy; credit and upstream licenses in third_party/mornye. Existing catalog matching retains alternate-version guard.
- Show independent metadata matches from at most two configured, signed-in search services when native results are weak or failed. Hide external matches when explicit-content filtering is enabled, because their metadata has no explicit flag. Tapping a row opens the existing service search, not a promised stream. Existing privacy, offline and resource guards remain. No new streaming providers or service endpoints.
- Explicit Navidrome personal-library selection retains its source identity; existing enabled/authenticated source resolver and URL/decoder checks must return the exact track ID. Do not route that ID through YouTube.
- FM release checks the current deck even after the settling window; unity release not blocked by crossmix arming; plain crossfade and transport fade retain ownership. Sink reconfiguration/reset reapplies gain. Preserve mute, focus, current user gain and BitPerfect guards.
- 14 new policy unit tests (8 typo, 6 FM), minimum 753 total. CI required. Device validation of the actual reported FM failure, direct Navidrome path, UI and discovery remains pending.
- Runtime .sflx compatibility is not implemented. Most registry extensions are classified as downloads; package execution and DRM/access-control bypass are out of scope. No private addon URLs or credentials.
- No live Codex execution available in this chat; inherited agent profiles retained.
