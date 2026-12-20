# HiQore Music 3.2 — Fluid Experience
Development candidate from validated 3.1.1. Version 3.2 / 30200. Same package, signing identity and saved preferences.

- Signature Player: five transport controls (queue, previous, play, next, playback mode); clean bottom edge with lyrics swipe/tap; optional media backdrop, automatic video/Canvas/art selection, independent full screen artwork fallback, source failures and reduced-motion/power policy. Existing audio and module playback remain intact.
- Lyra: native seven-bar visual states in main panel, dialog and floating control. Uses microphone/voice level if exposed by existing services, otherwise state indication without claiming measured audio. Existing commands, queue and voice engine remain.
- Qore: reusable glass surfaces and specular outlines, ambient and live-color transitions, native reduced-motion and economy profiles, updated navigation and common settings surfaces. Retains established blur and Look module policies.
- HiQore Local: native dashboard with existing offline shelf, finite daily/recent/most-played mixes, folders selected through the Android picker, alphabetical song browsing, search, scan/import, existing album/artist/playlist/favorites destinations and available technical metadata. No new audio player or scanner.
- Module Center: local inventory, filter and categories, original module formats, existing import paths and authorization. No access to the restricted upstream module store.
- Recap and profile: HiQore name drawn on receipt/card and in exports; localized labels. About includes contextual app information and preserves original authorship and licenses. App update discovery is temporarily disabled; no upstream releases are consulted for app-update discovery.
- Candidate CI: minimum 998 regression tests, signed ARM64 output, no published release. Baseline validated: 968 passing tests.

## Remaining validation
Native UI and gesture verification on physical Android phones (including thermal/performance, accessibility, and small-screen/landscape), new local folders and file metadata, color/animation transitions, video availability across providers, and non-English/Spanish locales. The original credits remain visible. Existing specialized local category screens and third-party Looks remain compatible; not every historical screen has been redesigned. There is no new real-time refraction engine. Based on Mochy Music by realidkroo: https://github.com/realidkroo/mochy-music .
