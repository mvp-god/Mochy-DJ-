package com.mochyy.mochymusic.constants

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey

val QoreAudioProfileKey = stringPreferencesKey("qoreAudioProfile")

/** Effective playback policy; personal tuning is kept intact when switching profiles. */
enum class QoreAudioProfile(
    val bypassStudioEffects: Boolean,
    val allowTransitions: Boolean,
    val allowNativeCrossmix: Boolean,
    val allowLyra: Boolean,
    val minimizeOptionalWork: Boolean,
) {
    STUDIO_PURE(true, false, false, false, false),
    IMMERSIVE_DJ(false, true, true, true, false),
    ADAPTIVE_HIFI(false, true, false, true, false),
    ENERGY_SAVER(true, false, false, true, true);

    fun transition(saved: CrossmixMode): CrossmixMode = when {
        !allowTransitions -> CrossmixMode.OFF
        !allowNativeCrossmix && saved == CrossmixMode.CROSSMIX -> CrossmixMode.AUTO_CROSSFADE
        else -> saved
    }

    companion object {
        fun fromPreference(value: String?): QoreAudioProfile =
            entries.firstOrNull { it.name == value } ?: IMMERSIVE_DJ
    }
}

fun qoreAudioProfileOf(prefs: Preferences): QoreAudioProfile =
    QoreAudioProfile.fromPreference(prefs[QoreAudioProfileKey])

/** Keep transitionModeOf as the saved UI choice for settings/migrations, separate from runtime policy. */
fun effectiveTransitionModeOf(prefs: Preferences): CrossmixMode =
    qoreAudioProfileOf(prefs).transition(transitionModeOf(prefs))
