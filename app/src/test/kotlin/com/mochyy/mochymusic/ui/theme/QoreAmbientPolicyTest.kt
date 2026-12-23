package com.mochyy.mochymusic.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.*
import org.junit.Test

class QoreAmbientPolicyTest {
    private fun plan(
        appearance: QoreAppearance = QoreAppearance(),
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
        assertEquals(.96f, a.waveSpeed, 0f)
        assertEquals(.68f, a.intensity, 0f)
        assertEquals(.5f, a.motionSpeed, 0f)
    }

    @Test fun onlyNativeGlobalHostMakesPageBackgroundTransparent() {
        assertTrue(QoreAmbientPolicy.host(QoreAppearance(), false))
        assertFalse(QoreAmbientPolicy.host(QoreAppearance(global = false), false))
        assertFalse(QoreAmbientPolicy.host(QoreAppearance(), true))
    }

    @Test fun updateRateIsBoundedByProfileAndNotByWaveSpeed() {
        assertEquals(84L, plan().frameIntervalMs)
        assertEquals(50L, plan(QoreAppearance(profile = "immersive")).frameIntervalMs)
        assertEquals(84L, plan(QoreAppearance(waveSpeed = 1f)).frameIntervalMs)
        assertEquals(84L, plan(QoreAppearance(waveSpeed = 0f)).frameIntervalMs)
    }

    @Test fun amoledUsesBlackBaseAndLowerUpdateRate() {
        val a = QoreAppearance(mode = "amoled", profile = "immersive")
        assertEquals(Color.Black, a.colors(Color.White).surface)
        assertEquals(Color.Black, a.colors(Color.White).glow)
        assertEquals(125L, plan(a).frameIntervalMs)
        assertEquals(167L, plan(a, thermal = 1).frameIntervalMs)
    }

    @Test fun originalUsesExistingBrandTokens() {
        val colors = QoreAppearance(mode = "original").colors(Color.Magenta)
        assertEquals(Color(0xFF0B2923), colors.surface)
        assertEquals(Color(0xFF337C48), colors.glow)
        assertEquals(Color(0xFFB7F322), colors.accent)
        assertEquals(Color(0xFFE9BE50), colors.gold)
    }

    @Test fun coveredOrStoppedScreenNeverTicks() {
        assertFalse(plan(visible = false).animated)
        assertFalse(plan(QoreAppearance(global = false)).animated)
        assertFalse(plan(external = true).animated)
    }

    @Test fun allMotionDisableControlsWin() {
        assertFalse(plan(QoreAppearance(ambientWaves = false)).animated)
        assertFalse(plan(QoreAppearance(motion = false)).animated)
        assertFalse(plan(QoreAppearance(waveIntensity = 0f)).animated)
        assertFalse(plan(motion = false).animated)
        assertFalse(plan(scale = 0f).animated)
        assertFalse(plan(scale = Float.NaN).animated)
    }

    @Test fun economyAndPowerSaverAlwaysStopWaves() {
        assertFalse(plan(QoreAppearance(profile = "economy")).animated)
        assertFalse(plan(saver = true).animated)
        assertEquals(0f, plan(saver = true).waveStrength, 0f)
    }

    @Test fun moderateHeatCannotBeOverriddenByEarlyProtectionPreference() {
        for (thermal in 2..6) {
            assertFalse(plan(thermal = thermal).animated)
            assertFalse(plan(QoreAppearance(ambientThermalEarly = false), thermal = thermal).animated)
        }
    }

    @Test fun proactiveLightThermalThrottleDoesNotMutateSavedProfile() {
        val a = QoreAppearance(profile = "immersive")
        assertEquals(167L, plan(a, thermal = 1).frameIntervalMs)
        assertEquals(50L, plan(a.copy(ambientThermalEarly = false), thermal = 1).frameIntervalMs)
        assertEquals(50L, plan(a, thermal = 0).frameIntervalMs)
        assertTrue(a.ambientThermalEarly)
    }

    @Test fun phaseRemainsBoundedAndDoesNotJumpAfterLongPause() {
        val start = .4f
        val oneStep = QoreAmbientPolicy.nextPhase(start, 100, 1f, 100)
        val paused = QoreAmbientPolicy.nextPhase(start, 90_000, 1f, 100)
        assertEquals(oneStep, paused, .00001f)
        assertEquals(start, QoreAmbientPolicy.nextPhase(start, 100, 0f, 100), .00001f)
        assertTrue(QoreAmbientPolicy.nextPhase(6.28f, 200, 1f, 200) in 0f..6.283186f)
    }

    @Test fun aquaMovesTwiceAsFastWithoutChangingTheTicker() {
        val fast = QoreAmbientPolicy.nextPhase(0f, 1000, 1f, 1000)
        val half = QoreAmbientPolicy.nextPhase(0f, 1000, .5f, 1000)
        assertEquals(0.62831855f, fast, .00001f)
        assertEquals(fast / 2f, half, .00001f)
        assertEquals(84L, plan(QoreAppearance(waveSpeed = 1f)).frameIntervalMs)
        assertEquals(167L, plan(QoreAppearance(waveSpeed = 1f), thermal = 1).frameIntervalMs)
        assertFalse(plan(QoreAppearance(waveSpeed = 1f), thermal = 2).animated)
    }

    @Test fun paletteCrossfadeIsThreeSecondsAndClamped() {
        assertEquals(3000L, QoreAmbientPolicy.PaletteTransitionMs)
        assertEquals(0f, QoreAmbientPolicy.fraction(-10), 0f)
        assertEquals(.5f, QoreAmbientPolicy.fraction(1500), 0f)
        assertEquals(1f, QoreAmbientPolicy.fraction(3000), 0f)
        assertEquals(1f, QoreAmbientPolicy.fraction(9999), 0f)
    }

    @Test fun malformedPreferencesStayFinite() {
        val invalid = plan(QoreAppearance(waveIntensity = Float.NaN, waveSpeed = Float.POSITIVE_INFINITY))
        assertEquals(QoreDefaultWaveIntensity, invalid.waveStrength, 0f)
        assertEquals(QoreDefaultWaveSpeed, invalid.waveSpeed, 0f)
        assertTrue(invalid.animated)
    }
}
