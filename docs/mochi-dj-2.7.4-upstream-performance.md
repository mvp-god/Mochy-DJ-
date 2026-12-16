# Mochi DJ 2.7.4 — Upstream Performance Edition candidate

Base: signed 2.7.3, run 49901122504, commit 186d7703fcf1ca373224fa6f7f541896d025d579; 762 tests, zero failures or skipped, APK v2 verified. User approves both player redesign and selected official upstream optimizations.

## Official upstream contributions
Preserve original Mojchy/Mochy, ViviMusic and Metrolist attribution and GPL notices.
- Ichiro786: https://github.com/realidkroo/Mochy-Music/pull/615 — exact compatible patch, search chip padding.
- adam-adrian: https://github.com/realidkroo/Mochy-Music/pull/611 — exact compatible patches, download state snapshots, home scrolling and swipe allocation.
- adam-adrian: https://github.com/realidkroo/Mochy-Music/pull/610 — exact compatible patches, frosted glass, blur and activity compositing.
- adam-adrian: https://github.com/realidkroo/Mochy-Music/pull/647 — eight compatible file patches; BottomSheetPlayer lyric-drag provider adapted separately. MorphingCover changes not ported due to fork differences.
- adam-adrian: https://github.com/realidkroo/Mochy-Music/pull/650 — adapt navigation glass obscured threshold, keep existing high-quality progressive blur parameters rather than force incompatible shader patch.

The upstream 10.3.1 is marked testing only. No whole-tree rebase. #628 LibExpose permission/IPC changes, #645 Link protocol changes and #602 Russian translation deferred. No claim of measured battery savings or equal upstream trace results.

## Player
- Flagship portrait volume-bar layout becomes default for unset preferences; existing explicit layout selections are preserved. Classic deck remains available using the existing editor. Default transport layout is queue/repeat if unset.
- Reuse LyricsGlowLine and PlaybackClock with a compact centered rendering over artwork, existing timings/readings/translation and gentle contrast gradient. No overlay before first line or during recognized gap, no stale track entity, no renderer while collapsed, other pages, editing, or height under 600dp. Full lyrics page remains reachable. Real-device layout and long lyric rendering require validation.
- Cycle normal -> repeat list -> repeat track -> shuffle -> normal, using actual transport state. Existing separate repeat/shuffle menus remain.
- Existing volume bar and output/lyrics/queue controls, plus compact clickable song information row. Read only existing bounded Wikipedia metadata cache when available; fall back to artist/album. Tap opens existing details loader. No new automatic metadata requests, no new volume boosts.
- Twelve new policy tests (5 mode, 7 overlay), minimum 774 total. Release uses existing project certificate and ABI gates.
- No new provider runtime, recommendation/DSP/locutor audio engine changes. Existing 6 agent profiles retained; no live Codex subagent execution verified.
