package com.mochyy.mochymusic.ui.player

import androidx.datastore.preferences.core.stringPreferencesKey

// Kept separate from legacy cover/background style keys so installed Look modules and
// landscape/video players retain their previous data and selection contracts.
internal val SignatureBackdropModeKey = stringPreferencesKey("hiqore_signature_backdrop_mode")

internal enum class SignatureBackdropMode {
    AUTO, VIDEO, CANVAS, COVER;

    val wantsVideo: Boolean get() = this == AUTO || this == VIDEO
    val wantsCanvas: Boolean get() = this == AUTO || this == CANVAS

    companion object {
        // Old installations may contain TERMINAL; the removed mode falls back to AUTO.
        fun stored(value: String): SignatureBackdropMode =
            entries.firstOrNull { it.name == value } ?: AUTO
    }
}

/** Source order is purely visual: never changes the playing audio or opens two decoders. */
internal object SignaturePlayerPolicy {
    fun liveAllowed(dataSaving: Boolean, economy: Boolean, motion: Boolean): Boolean =
        !dataSaving && !economy && motion

    fun videoAllowed(mode: SignatureBackdropMode, automaticLive: Boolean, explicitVideo: Boolean,
                     automaticVideoPreference: Boolean): Boolean =
        explicitVideo || (automaticLive && (mode == SignatureBackdropMode.VIDEO ||
            (mode == SignatureBackdropMode.AUTO && automaticVideoPreference)))

    fun canvasAllowed(mode: SignatureBackdropMode, automaticLive: Boolean, videoAvailable: Boolean): Boolean =
        automaticLive && !videoAvailable && mode.wantsCanvas

    fun shadeStops(shade: Float): List<Float> {
        val amount = if (shade.isFinite()) shade.coerceIn(0f, 1f) else .32f
        return listOf(.20f + amount * .30f, .28f + amount * .30f,
            .60f + amount * .24f, .78f + amount * .18f)
    }
}
