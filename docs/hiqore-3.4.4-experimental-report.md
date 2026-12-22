# HiQore Music 3.4.4-exp.1 — Experimental Integration Report

## Overview
- **Branch**: `hiqore-music-3.4.4-experimental`
- **Base**: `5febdc45799bbd8f011ef06de9a8fc0615c29d37` (`hiqore-music-3.4.3.2-independent-visual`)
- **Application**: `HiQore Music Debug` (`com.mvpgod.mochydj.debug`), `versionName = 3.4.4-exp.1`, `versionCode = 30406`, ARM64 Debug APK.
- **Side-by-side Isolation**: Dynamic `${applicationId}` providers (`FileProvider`, `localartwork`, `DensityScaler`), separate DataStore/Room/caches, debug-only display name and DEBUG-badged adaptive launcher icon in `app/src/debug/`.

## Audit Fixes Applied Beyond Integration Kit v2
1. Added missing `QoreSignaturePaletteTokens` + `rememberQoreSignatureTokens()` in `QoreSignatureTokens.kt`.
2. Added missing `ScreenTransitionMs`, `ButtonFeedbackMs`, `qoreSpecTween`, and `qorePressFeedback` in `QoreMotionSpec.kt`.
3. Fixed missing `QoreMotionSpec` import in `QoreSignatureWelcome.kt`.
4. Fixed `onNext` vs `onContinue` and `qoreGlassSurface`/`qoreNestedGlassWell` named `fallback`/`area` parameters in `QoreOnboardingFlow.kt` and `QoreLyraIntroCard.kt` (plus `internal` visibility on `QoreLyraIntroCard`).
5. Fixed `sheets.showAboutSheet(onOpenDevSpace = openDevSpace)` in `MochySettingsScreen.kt`.
6. Replaced non-existent `R.string.ps_menu_audio_devices` with `R.string.audio_devices` in `PlayerActionMenu.kt`.
7. Added 39 missing EN/ES onboarding & Lyra strings to `values/hiqore_visual_344.xml` and `values-es/hiqore_visual_344.xml` (105 keys total, 1:1 parity).
8. Wired live DataStore `QoreSmartCanvasPreferences.readSnapshot(appContext)` and real `PowerManager` powerSaver/thermalStatus into `YouTubeVideoSession.mediaSourceFor`.

## Known Limitations & Pending Validations
- YouTube (`googlevideo.com`, `youtube.com`, `youtu.be`, `ytimg.com`) and DRM streams intentionally bypass disk caching in `QoreSmartCanvasCache` to respect provider terms.
- Local sandbox has no Android SDK / Gradle network access; Kotlin compilation, 1176 JUnit tests, and ARM64 Debug APK verification execute on GitHub Actions.
- Physical ARM64 device testing (side-by-side install with 3.4.3.2, Smart Canvas loop behavior, visual error recovery, thermal/battery impact) remains pending after CI completes.
