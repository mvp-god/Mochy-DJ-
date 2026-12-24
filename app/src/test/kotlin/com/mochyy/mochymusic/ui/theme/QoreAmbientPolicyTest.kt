package com.mochyy.mochymusic.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.*
import org.junit.Test

class QoreAmbientPolicyTest {
    private fun plan(
        appearance: QoreAppearance = QoreAppearance(mode = "dynamic"),
        visible: Boolean = true,
        motion: Boolean = true,
        scale: Float = 1f,
        thermal: Int = 0,
        saver: Boolean = false,
        external: Boolean = false,
    ) = QoreAmbientPolicy.plan(appearance, visible, motion, scale, thermal, saver, external)

    @Test fun defaultsAreIndependentOfLegacyPlayerAndNavigationPreferences() {
        val a = QoreAppearance()
        assertTrue(a.ambientWaves)
        assertTrue(a.ambientThermalEarly)
        assertEquals(1f, a.waveIntensity, 0f)
        assertEquals(.68f, a.intensity, 0f)
        assertEquals(.5f, a.motionSpeed, 0f)
        assertEquals("always", a.glassPillMode)
        assertEquals("off", a.copy(glassPillMode = "off").glassPillMode)
        assertEquals("pressed", a.copy(glassPillMode = "pressed").glassPillMode)
    }

    @Test fun onlyNativeGlobalHostMakesPageBackgroundTransparent() {
        assertTrue(QoreAmbientPolicy.host(QoreAppearance(), false))
        assertFalse(QoreAmbientPolicy.host(QoreAppearance(global = false), false))
        assertFalse(QoreAmbientPolicy.host(QoreAppearance(), true))
        assertEquals(0f, plan(external = true).textureAlpha, 0f)
    }

    @Test fun changedPaletteUsesBoundedProfileRateAndIdleNeverTicks() {
        assertEquals(84L, plan().paletteFrameIntervalMs)
        assertEquals(50L, plan(QoreAppearance(mode = "dynamic", profile = "immersive")).paletteFrameIntervalMs)
        assertEquals(0, plan().transitionSteps(false))
        assertEquals(36, plan().transitionSteps(true))
        assertEquals(60, plan(QoreAppearance(mode = "dynamic", profile = "immersive")).transitionSteps(true))
    }

    @Test fun amoledUsesBlackBaseAndNeverNeedsPaletteTicker() {
        val a = QoreAppearance(mode = "amoled", profile = "immersive")
        assertEquals(Color.Black, a.colors(Color.White).surface)
        assertEquals(Color.Black, a.colors(Color.White).glow)
        assertEquals(0, plan(a).transitionSteps(true))
        assertEquals(0, plan(a, thermal = 1).transitionSteps(true))
        assertEquals(.04f, plan(a).textureAlpha, .0001f)
    }

    @Test fun originalUsesExistingBrandTokens() {
        val colors = QoreAppearance(mode = "original").colors(Color.Magenta)
        assertEquals(Color(0xFF0B2923), colors.surface)
        assertEquals(Color(0xFF337C48), colors.glow)
        assertEquals(Color(0xFFB7F322), colors.accent)
        assertEquals(Color(0xFFE9BE50), colors.gold)
        assertEquals(0, plan(QoreAppearance(mode = "original")).transitionSteps(true))
    }

    @Test fun cinemaRemainsIndependentOfArtwork() {
        val a = QoreAppearance(mode = "cinema")
        assertEquals(a.colors(Color.White), a.colors(Color.Magenta))
        assertEquals(0, plan(a).transitionSteps(true))
    }

    @Test fun coveredOrStoppedScreenNeverTicks() {
        assertEquals(0, plan(visible = false).transitionSteps(true))
        assertEquals(0, plan(QoreAppearance(mode = "dynamic", global = false)).transitionSteps(true))
        assertEquals(0, plan(external = true).transitionSteps(true))
    }

    @Test fun motionControlsDisableOnlyPaletteTransitionNotStaticTexture() {
        assertEquals(0, plan(QoreAppearance(mode = "dynamic", motion = false)).transitionSteps(true))
        assertEquals(0, plan(motion = false).transitionSteps(true))
        assertEquals(0, plan(scale = 0f).transitionSteps(true))
        assertEquals(0, plan(scale = Float.NaN).transitionSteps(true))
        assertEquals(.30f, plan(motion = false).textureAlpha, .0001f)
        assertEquals(.30f, plan(scale = 0f).textureAlpha, .0001f)
    }

    @Test fun economyAndPowerSaverAlwaysStopPaletteAnimationButKeepStaticTexture() {
        assertEquals(0, plan(QoreAppearance(mode = "dynamic", profile = "economy")).transitionSteps(true))
        assertEquals(0, plan(saver = true).transitionSteps(true))
        assertEquals(.195f, plan(saver = true).textureAlpha, .0001f)
    }

    @Test fun moderateHeatCannotBeOverriddenByEarlyProtectionPreference() {
        for (thermal in 2..6) {
            assertEquals(0, plan(thermal = thermal).transitionSteps(true))
            assertEquals(0, plan(QoreAppearance(mode = "dynamic", ambientThermalEarly = false), thermal = thermal).transitionSteps(true))
        }
    }

    @Test fun proactiveLightThermalThrottleDoesNotMutateSavedProfile() {
        val a = QoreAppearance(mode = "dynamic", profile = "immersive")
        assertEquals(167L, plan(a, thermal = 1).paletteFrameIntervalMs)
        assertEquals(50L, plan(a.copy(ambientThermalEarly = false), thermal = 1).paletteFrameIntervalMs)
        assertEquals(50L, plan(a, thermal = 0).paletteFrameIntervalMs)
        assertEquals(.195f, plan(a, thermal = 1).textureAlpha, .0001f)
        assertEquals(.30f, plan(a.copy(ambientThermalEarly = false), thermal = 1).textureAlpha, .0001f)
        assertTrue(a.ambientThermalEarly)
    }

    @Test fun waterToggleAndStrengthRemainIndependentOfPalette() {
        val off = plan(QoreAppearance(mode = "dynamic", ambientWaves = false))
        val zero = plan(QoreAppearance(mode = "dynamic", waveIntensity = 0f))
        val half = plan(QoreAppearance(mode = "dynamic", waveIntensity = .5f))
        assertEquals(0f, off.textureAlpha, 0f)
        assertEquals(0f, zero.textureAlpha, 0f)
        assertEquals(.15f, half.textureAlpha, .0001f)
        assertEquals(off.transitionSteps(true), half.transitionSteps(true))
    }

    @Test fun staticGeometryNeverDependsOnMotionOrPalette() {
        val crop = QoreAquaPolicy.centeredCrop(1920f, 1080f)
        for (mode in listOf("original", "dynamic", "amoled", "cinema")) {
            val a = QoreAppearance(mode = mode)
            assertEquals(0, plan(a).transitionSteps(false))
            assertEquals(0, plan(a, saver = true).transitionSteps(true))
            assertEquals(crop, QoreAquaPolicy.centeredCrop(1920f, 1080f))
        }
    }

    @Test fun paletteCrossfadeIsThreeSecondsAndClamped() {
        assertEquals(3000L, QoreAmbientPolicy.PaletteTransitionMs)
        assertEquals(0f, QoreAmbientPolicy.fraction(-10), 0f)
        assertEquals(.5f, QoreAmbientPolicy.fraction(1500), 0f)
        assertEquals(1f, QoreAmbientPolicy.fraction(3000), 0f)
        assertEquals(1f, QoreAmbientPolicy.fraction(9999), 0f)
    }

    @Test fun malformedPreferencesStayFinite() {
        val invalid = plan(QoreAppearance(mode = "dynamic", waveIntensity = Float.NaN))
        assertEquals(.30f, invalid.textureAlpha, .0001f)
        assertEquals(0, plan(scale = Float.POSITIVE_INFINITY).transitionSteps(true))
        assertEquals(QoreAquaPolicy.Crop(1, 2, 0, 0), QoreAquaPolicy.centeredCrop(Float.NaN, Float.NaN))
    }
}
