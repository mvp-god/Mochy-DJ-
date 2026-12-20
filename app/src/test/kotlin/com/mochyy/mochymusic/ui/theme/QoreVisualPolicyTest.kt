package com.mochyy.mochymusic.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QoreVisualPolicyTest {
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
}
