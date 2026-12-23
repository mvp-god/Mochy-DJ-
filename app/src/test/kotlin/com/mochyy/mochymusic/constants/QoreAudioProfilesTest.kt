package com.mochyy.mochymusic.constants

import androidx.datastore.preferences.core.preferencesOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QoreAudioProfilesTest {
    @Test fun `legacy and corrupt profile preferences keep the original experience`() {
        for (name in listOf(null, "", "UNKNOWN", "IMMERSIVE_DJ")) {
            val profile = QoreAudioProfile.fromPreference(name)
            assertEquals(QoreAudioProfile.IMMERSIVE_DJ, profile)
            assertFalse(profile.bypassStudioEffects)
            assertTrue(profile.allowLyra)
            assertFalse(profile.minimizeOptionalWork)
            CrossmixMode.entries.forEach { assertEquals(it, profile.transition(it)) }
        }
    }

    @Test fun `pure and saver suspend transitions and effects without altering saved mode`() {
        for (profile in listOf(QoreAudioProfile.STUDIO_PURE, QoreAudioProfile.ENERGY_SAVER)) {
            assertTrue(profile.bypassStudioEffects)
            CrossmixMode.entries.forEach {
                val prefs = preferencesOf(QoreAudioProfileKey to profile.name, CrossmixModeKey to it.name)
                assertEquals(CrossmixMode.OFF, effectiveTransitionModeOf(prefs))
                assertEquals(it, transitionModeOf(prefs))
            }
        }
        assertFalse(QoreAudioProfile.STUDIO_PURE.allowLyra)
        assertTrue(QoreAudioProfile.ENERGY_SAVER.allowLyra)
        assertTrue(QoreAudioProfile.ENERGY_SAVER.minimizeOptionalWork)
    }

    @Test fun `adaptive keeps ordinary mix preferences and avoids analysis-heavy transitions`() {
        val profile = QoreAudioProfile.ADAPTIVE_HIFI
        assertFalse(profile.bypassStudioEffects)
        assertTrue(profile.allowLyra)
        assertFalse(profile.allowNativeCrossmix)
        assertEquals(CrossmixMode.AUTO_CROSSFADE, profile.transition(CrossmixMode.CROSSMIX))
        assertEquals(CrossmixMode.MANUAL_CROSSFADE, profile.transition(CrossmixMode.MANUAL_CROSSFADE))
        assertEquals(CrossmixMode.OFF, profile.transition(CrossmixMode.OFF))
    }
}
