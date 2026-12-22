package com.mochyy.mochymusic.ui.theme

import com.mochyy.mochymusic.ui.screens.setup.hiqore.QoreWelcomeWavePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QoreMotionSpecTest {

    @Test
    fun powerSaverForcesStaticMotionTier() {
        val budget = QoreMotionSpec.budgetFor(motionEnabled = true, powerSaver = true, thermalStatus = 0)
        assertEquals(QoreMotionTier.STATIC, budget.tier)
        assertEquals(0, budget.enterDurationMs)
        assertFalse(budget.allowAmbientPulse)
    }

    @Test
    fun moderateThermalReducesMotionAndSevereStopsIt() {
        val reduced = QoreMotionSpec.budgetFor(motionEnabled = true, powerSaver = false, thermalStatus = 2)
        val severe = QoreMotionSpec.budgetFor(motionEnabled = true, powerSaver = false, thermalStatus = 3)
        assertEquals(QoreMotionTier.REDUCED, reduced.tier)
        assertEquals(QoreMotionTier.STATIC, severe.tier)
    }

    @Test
    fun normalThermalWithHighCapabilityUsesFullTier() {
        val full = QoreMotionSpec.budgetFor(motionEnabled = true, powerSaver = false, thermalStatus = 0, highVisualCapability = true)
        assertEquals(QoreMotionTier.FULL, full.tier)
        assertTrue(full.allowAmbientPulse)
    }

    @Test
    fun welcomeWavesPauseWhenObscuredHidingOrBackgrounded() {
        assertTrue(QoreWelcomeWavePolicy.shouldAnimate(QoreMotionTier.FULL, isObscured = false, isHiding = false, lifecycleAtLeastStarted = true))
        assertFalse(QoreWelcomeWavePolicy.shouldAnimate(QoreMotionTier.FULL, isObscured = true, isHiding = false, lifecycleAtLeastStarted = true))
        assertFalse(QoreWelcomeWavePolicy.shouldAnimate(QoreMotionTier.FULL, isObscured = false, isHiding = true, lifecycleAtLeastStarted = true))
        assertFalse(QoreWelcomeWavePolicy.shouldAnimate(QoreMotionTier.FULL, isObscured = false, isHiding = false, lifecycleAtLeastStarted = false))
        assertFalse(QoreWelcomeWavePolicy.shouldAnimate(QoreMotionTier.STATIC, isObscured = false, isHiding = false, lifecycleAtLeastStarted = true))
    }
}
