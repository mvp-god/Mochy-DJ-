# HiQore Music 3.1.1 — correction candidate
- Direct Settings navigation from Home profile and bottom bar; listening profile, recap and history are grouped under Listening statistics. Update, developer options, About and credits remain accessible.
- Local module manager replaces the external store promotional paths; the upstream signed access restrictions are not bypassed. Existing module contracts and formats are retained.
- HiQore brand in visible default and Spanish labels, recap and onboarding, default launcher icon and migrated legacy aliases. Legacy identifiers remain for installed data/module compatibility. Legal attribution retained.
- Lyra visual state motion restored on Home, voice dialog and shared floating control, using actual RMS when available and a non-audio state indicator otherwise. Reduced motion and lifecycle handling preserved.
- Signature native portrait video/Canvas behind independent album art; lyrics and queue remain native. Existing resolver and lifecycle; no second decoder or new playback engine. Adjustable contrast veil uses Qore Ambient shade.
- Version 3.1.1 (30101), same application ID and signing identity. Signed candidate only; no release publication.
- Remaining validation: full Android CI, physical playback and Lyra UI (especially rapid track changes, permission, offline and reduced motion), installation from an old selected icon alias, landscape/tablet, all remaining translations, long-running performance and thermal testing. No new audio, crossmix, recommendation or Fish Audio logic.
## References
- https://developer.android.com/reference/android/content/pm/PackageManager.html
- https://developer.android.com/develop/ui/compose/animation/quick-guide
- https://developer.android.com/media/media3/ui/surface
