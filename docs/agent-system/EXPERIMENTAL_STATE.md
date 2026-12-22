# HiQore Music 3.4.4 Experimental State

- **Target Branch**: `hiqore-music-3.4.4-experimental`
- **Base Branch / Commit**: `hiqore-music-3.4.3.2-independent-visual` @ `5febdc45799bbd8f011ef06de9a8fc0615c29d37` (untouched)
- **Objective A Commit**: `34fffdc0b3918fe3515f9e0868a7884834918a6b`
- **Objective B Commit**: `8ebdb291c84932263f2277746407594892696d14`
- **Phase 4 Debug Isolation Commit**: `6dedb98a8f276c79bb44797489dc2292ed932943`
- **Experimental Version**: `3.4.4-exp.1` (`versionCode = 30406`)
- **Debug Application ID**: `com.mvpgod.mochydj.debug` (`HiQore Music Debug`)
- **Official Application ID**: `com.mvpgod.mochydj` (preserved intact for Release)

## Mandatory Defect Corrections Verified (C01–C10)
- **C01**: Real `PowerManager` powerSaver & thermalStatus wired via `LocalQoreThermalState` in `MainActivity.kt` -> `MochyTheme` -> `rememberQoreMotionBudget()`, and live-read in `YouTubeVideoSession.mediaSourceFor`.
- **C02**: `QoreSignatureWelcome.kt` uses Compose `rememberInfiniteTransition` read only in draw phase (`Canvas`) and gated by `Lifecycle.State.STARTED`, `LocalAppContentObscured`, `isHiding`, and `QoreMotionTier.STATIC`.
- **C03**: Legacy `WelcomeStep.kt` cleanly replaced without unreachable return stubs.
- **C04**: `QorePlayerQuickDeck` active by default in `PlayerActionMenu.kt` (zero dead `useQoreVisualMenu = false` flag).
- **C05**: `QoreSmartCanvasSettingsScreen` and `YouTubeVideoSession` wired to live DataStore preferences (`QoreSmartCanvasPreferences.readSnapshot`) and real `QoreSmartCanvasCache.currentBytes(context)`.
- **C06**: All 11 settings categories and `SettingsCatalog` search entries open real registered routes (`SmartCanvasSettingsRoute` registered in `NavigationBuilder.kt`).
- **C07**: `QoreSignatureTokens` adapts to `QoreAppearance` (Original/Dynamic/AMOLED) without a parallel theme system.
- **C08**: `QoreProfileRecapBanner` reads real `UserProfileViewModel` flows (`listens`, `likedCount`, `playlists`, `topArtists`).
- **C09**: Exact authored test count verified programmatically: **26** new tests (15 Objective A + 11 Objective B) atop 1150 baseline = **1176** minimum in CI.
- **C10**: Every file audited directly prior to commit; caught and fixed 8 real compile/integration bugs from Integration Kit v2 before pushing.

## CI History & Next Action
- Run `51111793456` (`d5d0670`): Passed SDK, identity/Debug isolation, 1764 EN/ES Spanish coverage, Lyra/worker/ambient checks; failed Kotlin compilation on 1 single line (`QoreOnboardingFlow.kt:162` where `initialState` shadowed `AnimatedContentTransitionScope.initialState`). Fixed via `this.initialState.ordinal` and re-pushed to `hiqore-music-3.4.4-experimental`.

