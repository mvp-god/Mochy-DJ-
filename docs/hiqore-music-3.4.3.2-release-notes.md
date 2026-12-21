# HiQore Music 3.4.3.2 — Independent Visual & Liquid Glass Refinement

Candidate, not a published release. Base: signed 3.4.3.1; versionCode 30405; existing app ID, ARM64 and signing preserved.

## Video
- Existing background synchronization switch now directly controls whether audio or a separate visual clock drives the background. With synchronization off, audio seeks no longer drive the background; video plays muted at 1x and repeats by its own duration.
- Retains manual per-song video override (any playable catalog video), no title/artist/duration matching required for explicit selection. Bounded lookup retries before fallback, and existing visual position may be restored when the same selection returns.
- Sync-on wraps exhausted video outro rather than endlessly seeking the last frame. Existing dedicated full-screen video stays audio-clock driven.
- Saved preferences preserved. Canvas/Cover, economy/data-saving and availability policies still apply; no promise that every provider video is playable.

## Liquid Glass and diagnostics
- Selective Antigravity nested well treatment for menus; module priorities and current global ambient engine retained. Disabled blur bypasses progressive blur pipeline while preserving supplied mask/tint. No replacement of appearance keys, native optics, or adaptive display policy.
- On-demand bug report includes numeric visual playback mode loads, audio-driven video seeks, reloads, position restores, errors, and manual lookup failures. No media identifiers or new telemetry.
- Preserves CrossMix and neural model, Lyra, audio paths and recommendation engines.

## Gates and device verification
Ten new unit tests authored across A/B; prior 1140-test floor raised to 1150. Signed CI must complete Kotlin, tests, model assets, translations, ABI, app ID and signature. Local scoped checkout cannot run Gradle. Device acceptance: test synchronized/independent seeking, short and long videos, manual selection across playlists and restarts, minimize/restore, explicit video/Canvas modes, economy and maximum glass, repeat controlled 10-second reports at comparable battery and ambient temperature. CI success alone is not proof of lower battery temperature.

Based on Mochy Music by realidkroo (https://github.com/realidkroo/mochy-music), ViviMusic and Metrolist. Existing GPL-3.0 and attribution remain.
