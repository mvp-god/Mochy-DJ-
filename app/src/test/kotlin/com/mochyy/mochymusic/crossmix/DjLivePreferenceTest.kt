package com.mochyy.mochymusic.crossmix

import androidx.datastore.preferences.core.mutablePreferencesOf
import com.mochyy.mochymusic.constants.*
import org.junit.Assert.*
import org.junit.Test

class DjLivePreferenceTest {
    @Test fun relaunchRestoresEveryModeAndBothProfiles() {
        for (mode in CrossmixMode.entries) for (profile in listOf(CrossmixProfile.Original, CrossmixProfile.Subtle)) {
            val saved = mutablePreferencesOf(CrossmixModeKey to mode.name, CrossmixProfileKey to profile.name)
            changeLivePreferences(saved)
            assertEquals(CrossmixMode.CROSSMIX, effectiveTransitionModeOf(saved))
            assertEquals(CrossmixProfile.Performance.name, saved[CrossmixProfileKey])
            val restarted = saved.toMutablePreferences()
            changeLivePreferences(restarted)
            assertEquals(mode, effectiveTransitionModeOf(restarted))
            assertEquals(profile.name, restarted[CrossmixProfileKey])
            assertNull(restarted[CrossmixDjPreviousModeKey])
        }
    }

    @Test fun protectedRoutesKeepTheirEffectiveMode() {
        for (route in QoreAudioProfile.entries.filterNot { it.allowNativeCrossmix }) {
            val saved = mutablePreferencesOf(QoreAudioProfileKey to route.name)
            changeLivePreferences(saved)
            assertNotEquals(CrossmixMode.CROSSMIX, effectiveTransitionModeOf(saved))
            assertEquals(route, qoreAudioProfileOf(saved))
        }
    }

    @Test fun manualChangeSurvivesLeavingPerformanceInSettings() {
        val saved = mutablePreferencesOf(CrossmixModeKey to CrossmixMode.OFF.name)
        changeLivePreferences(saved, CrossmixProfile.Performance)
        saved[CrossmixModeKey] = CrossmixMode.AUTO_CROSSFADE.name
        changeLivePreferences(saved, CrossmixProfile.Subtle)
        assertEquals(CrossmixMode.AUTO_CROSSFADE, transitionModeOf(saved))
        assertEquals(CrossmixProfile.Subtle.name, saved[CrossmixProfileKey])
    }

    @Test fun legacySwitchAndPreviousProfileSurviveUpgrade() {
        val saved = mutablePreferencesOf(CrossfadeEnabledKey to true,
            CrossmixProfileKey to CrossmixProfile.Performance.name,
            CrossmixDjPreviousProfileKey to CrossmixProfile.Subtle.name)
        changeLivePreferences(saved)
        assertEquals(CrossmixMode.CROSSMIX, effectiveTransitionModeOf(saved))
        changeLivePreferences(saved)
        assertEquals(CrossmixMode.MANUAL_CROSSFADE, effectiveTransitionModeOf(saved))
        assertEquals(CrossmixProfile.Subtle.name, saved[CrossmixProfileKey])
    }
}
