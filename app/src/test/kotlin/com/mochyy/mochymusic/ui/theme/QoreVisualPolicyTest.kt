package com.mochyy.mochymusic.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QoreVisualPolicyTest {
    @Test fun saverAndSevereThermalUseTemporaryEconomyProfile() {
        val requested = QoreAppearance(profile = "immersive", mode = "cinema", intensity = .7f)
        assertEquals(requested.copy(profile = "economy"), QoreVisualBudgetPolicy.effective(requested, true, 0))
        assertEquals(requested.copy(profile = "economy"), QoreVisualBudgetPolicy.effective(requested, false, 3))
        assertEquals("immersive", requested.profile)
    }

    @Test fun moderateThermalLimitsOnlyImmersiveAndRecoveryRestoresPreference() {
        val requested = QoreAppearance(profile = "immersive", motion = false)
        assertEquals(requested.copy(profile = "balanced"), QoreVisualBudgetPolicy.effective(requested, false, 2))
        assertEquals(requested, QoreVisualBudgetPolicy.effective(requested, false, 0))
        val balanced = requested.copy(profile = "balanced")
        assertEquals(balanced, QoreVisualBudgetPolicy.effective(balanced, false, 2))
    }

    @Test fun automaticVisualProfileIsConservativeAndRecoversWithoutPersistence() {
        val requested = QoreAppearance(profile = "auto")
        assertEquals("balanced", QoreVisualBudgetPolicy.effective(requested, false, 0).profile)
        assertEquals("immersive", QoreVisualBudgetPolicy.effective(requested, false, 0, true).profile)
        assertEquals("balanced", QoreVisualBudgetPolicy.effective(requested, false, 1, true).profile)
        assertEquals("economy", QoreVisualBudgetPolicy.effective(requested, false, 3, true).profile)
        assertEquals("economy", QoreVisualBudgetPolicy.effective(requested, true, 0, true).profile)
        assertEquals("auto", requested.profile)
    }

    @Test fun opticalLensOnlyRunsForCapableNativeImmersiveGlass() {
        val immersive = QoreAppearance(profile = "immersive")
        assertEquals(.5f, QoreGlassPolicy.refraction(immersive, true, 33), .001f)
        assertEquals(0f, QoreGlassPolicy.refraction(immersive, false, 33), 0f)
        assertEquals(0f, QoreGlassPolicy.refraction(immersive, true, 32), 0f)
        assertEquals(0f, QoreGlassPolicy.refraction(immersive.copy(glassBlur = false), true, 33), 0f)
        assertEquals(0f, QoreGlassPolicy.refraction(immersive.copy(mode = "amoled"), true, 33), 0f)
        assertEquals(0f, QoreGlassPolicy.refraction(immersive.copy(profile = "economy"), true, 33), 0f)
        assertEquals(0f, QoreGlassPolicy.refraction(immersive.copy(glassEdge = 0f), true, 33), 0f)
        assertEquals(.5f, QoreGlassPolicy.refraction(immersive.copy(glassEdge = Float.NaN), true, 33), .001f)
    }

    @Test fun economyAvoidsLiveGlassAndDecorativeMotion() {
        val appearance = QoreAppearance(profile = "economy")
        val glass = QoreGlassPolicy.tokens(appearance)
        assertFalse(glass.nativeBlur)
        assertFalse(glass.grain)
        assertEquals(1f, glass.fillAlpha, 0f)
        assertFalse(QoreMotionPolicy.allowed(appearance, true, 1f))
    }

    @Test fun amoledIsOpaqueAndSkipsCapture() {
        val glass = QoreGlassPolicy.tokens(QoreAppearance(mode = "amoled", profile = "immersive"))
        assertEquals(1f, glass.fillAlpha, 0f)
        assertEquals(0f, glass.glowMix, 0f)
        assertFalse(glass.nativeBlur)
        assertFalse(glass.grain)
    }

    @Test fun immersiveAddsDetailWithoutChangingBalancedDefaults() {
        val balanced = QoreGlassPolicy.tokens(QoreAppearance())
        val immersive = QoreGlassPolicy.tokens(QoreAppearance(profile = "immersive"))
        assertTrue(balanced.nativeBlur)
        assertFalse(balanced.grain)
        assertTrue(immersive.grain)
        assertTrue(immersive.edgeAlpha > balanced.edgeAlpha)
        assertTrue(immersive.glowMix > balanced.glowMix)
        assertTrue(immersive.fillAlpha >= .88f)
    }

    @Test fun reduceMotionAlwaysWins() {
        val appearance = QoreAppearance(profile = "immersive")
        assertTrue(QoreMotionPolicy.allowed(appearance, true, 1f))
        assertFalse(QoreMotionPolicy.allowed(appearance, false, 1f))
        assertFalse(QoreMotionPolicy.allowed(appearance, true, 0f))
        assertFalse(QoreMotionPolicy.allowed(appearance, true, Float.NaN))
        assertFalse(QoreMotionPolicy.allowed(appearance.copy(motion = false), true, 1f))
    }

    @Test fun moduleAndNonGlobalNavigationKeepExistingMotion() {
        val appearance = QoreAppearance(profile = "economy", motion = false)
        assertTrue(QoreMotionPolicy.allowed(appearance, true, 1f, thirdPartyLook = true))
        assertTrue(QoreMotionPolicy.allowed(appearance.copy(global = false), true, 1f))
        assertFalse(QoreMotionPolicy.allowed(appearance.copy(global = false), true, 1f, respectsGlobal = false))
        assertFalse(QoreMotionPolicy.allowed(appearance, true, 0f, thirdPartyLook = true))
    }
    @Test fun glassControlsChangeSharedTokensWhileDefaultsMatchExistingDesign() {
        val normal = QoreAppearance()
        val light = QoreGlassPolicy.tokens(normal.copy(glassOpacity = 0f, glassEdge = 0f))
        val opaque = QoreGlassPolicy.tokens(normal.copy(glassOpacity = 1f, glassEdge = 1f))
        assertEquals(.94f, QoreGlassPolicy.tokens(normal).fillAlpha, .001f)
        assertTrue(light.fillAlpha >= .88f)
        assertTrue(opaque.fillAlpha > light.fillAlpha)
        assertEquals(0f, light.edgeAlpha, 0f)
        assertEquals(0f, light.accentEdge, 0f)
        assertTrue(opaque.edgeAlpha > light.edgeAlpha)
        assertTrue(QoreGlassPolicy.chromeTint(normal.copy(glassOpacity = 1f)) >
            QoreGlassPolicy.chromeTint(normal.copy(glassOpacity = 0f)))
    }

    @Test fun liveBlurPreferenceAndThermalBudgetKeepGlassReadable() {
        val requested = QoreAppearance(profile = "immersive", glassOpacity = 0f)
        val static = QoreGlassPolicy.tokens(requested.copy(glassBlur = false))
        assertFalse(static.nativeBlur)
        assertFalse(static.grain)
        val protected = QoreVisualBudgetPolicy.effective(requested, false, 3)
        assertEquals(1f, QoreGlassPolicy.tokens(protected).fillAlpha, 0f)
        assertFalse(QoreGlassPolicy.tokens(protected).nativeBlur)
        assertTrue(QoreGlassPolicy.tokens(requested).nativeBlur)
    }

    @Test fun invalidPreferencesUseFiniteDefaults() {
        val default = QoreAppearance()
        val invalid = default.copy(glassOpacity = Float.NaN, glassEdge = Float.POSITIVE_INFINITY, motionSpeed = Float.NaN)
        assertEquals(QoreGlassPolicy.tokens(default), QoreGlassPolicy.tokens(invalid))
        assertEquals(QoreMotionPolicy.colorMillis(default), QoreMotionPolicy.colorMillis(invalid))
    }

    @Test fun nativeGlassSwitchRespectsGlobalAndLookOverrides() {
        val appearance = QoreAppearance()
        assertTrue(QoreGlassPolicy.enabled(appearance, true, false))
        assertFalse(QoreGlassPolicy.enabled(appearance.copy(glassEnabled = false), false, false))
        assertFalse(QoreGlassPolicy.enabled(appearance.copy(global = false), true, false))
        assertTrue(QoreGlassPolicy.enabled(appearance.copy(global = false), false, false))
        assertFalse(QoreGlassPolicy.enabled(appearance, false, true))
    }

    @Test fun glassCaptureStopsOnlyForNativeStaticMaterial() {
        val static = QoreAppearance(glassBlur = false)
        assertFalse(QoreGlassPolicy.backdropCapture(static, true, false))
        assertTrue(QoreGlassPolicy.backdropCapture(static, false, false))
        assertTrue(QoreGlassPolicy.backdropCapture(static, true, true))
        assertTrue(QoreGlassPolicy.backdropCapture(QoreAppearance(), true, false))
    }

    @Test fun motionSpeedBoundsNativeTransitionsWithoutChangingModuleTiming() {
        val appearance = QoreAppearance()
        val slow = appearance.copy(motionSpeed = 0f)
        val fast = appearance.copy(motionSpeed = 1f)
        assertEquals(300, QoreMotionPolicy.durationMillis(appearance, 300))
        assertEquals(420, QoreMotionPolicy.durationMillis(slow, 300))
        assertEquals(180, QoreMotionPolicy.durationMillis(fast, 300))
        assertEquals(0, QoreMotionPolicy.durationMillis(fast.copy(motion = false), 300))
        assertEquals(300, QoreMotionPolicy.durationMillis(fast, 300, native = false))
        assertEquals(0, QoreMotionPolicy.durationMillis(fast.copy(profile = "economy"), 300))
        assertTrue(QoreMotionPolicy.colorMillis(slow) > QoreMotionPolicy.colorMillis(fast))
    }

    @Test fun lightThermalTemporarilyLowersExplicitImmersiveDetail() {
        val requested = QoreAppearance(profile = "immersive", mode = "dynamic")
        assertEquals(requested.copy(profile = "balanced"), QoreVisualBudgetPolicy.effective(requested, false, 1))
        assertEquals(requested, QoreVisualBudgetPolicy.effective(requested, false, 0))
    }
}
