package com.mochyy.mochymusic.playback.dj

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Envelope of the existing voice-only PCM processor; never records the music or microphone. */
internal object LyraSpeechMeter {
    private val value = MutableStateFlow(0f)
    val level = value.asStateFlow()
    fun publish(sample: Float) { value.value = if (sample.isFinite()) sample.coerceIn(0f,1f) else 0f }
}
