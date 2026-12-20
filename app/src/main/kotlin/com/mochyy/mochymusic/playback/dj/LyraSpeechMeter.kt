package com.mochyy.mochymusic.playback.dj

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Actual position in a decoded speech playlist, including cached prefix/detail clips. */
internal class LyraSpeechTimeline(private val durations: LongArray) {
    private val offsets = LongArray(durations.size + 1)
    private val known = durations.isNotEmpty() && durations.all { it in 1L..45_000L }
    init {
        if (known) for (i in durations.indices) offsets[i + 1] = offsets[i] + durations[i]
    }

    fun fraction(index: Int, positionMs: Long): Float? {
        if (!known || index !in durations.indices || positionMs < 0L) return null
        return ((offsets[index] + positionMs.coerceAtMost(durations[index])).toDouble() /
            offsets.last()).toFloat()
    }
}

internal data class LyraSpeechFrame(val level: Float? = null, val progress: Float? = null)

/**
 * Main-thread speech lifecycle, independent of the lazily created RadioDj instance. A voice
 * deck owns its token until release; stale updates or cancellation cannot stop a newer deck.
 * Missing PCM means unknown, never a generated waveform. This observes only decoded voice.
 */
internal class LyraSpeechVisualState {
    private val voices = linkedMapOf<Long, LyraSpeechFrame>()
    private var sequence = 0L
    private val activeFlow = MutableStateFlow(false)
    private val frameFlow = MutableStateFlow(LyraSpeechFrame())
    val active = activeFlow.asStateFlow()
    val frame = frameFlow.asStateFlow()

    fun begin(): Long {
        val id = ++sequence
        voices[id] = LyraSpeechFrame()
        refresh()
        return id
    }

    fun update(id: Long, level: Float?, progress: Float?) {
        val old = voices[id] ?: return
        val measured = level?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
        val position = progress?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
        voices[id] = LyraSpeechFrame(measured, position?.let { maxOf(old.progress ?: 0f, it) } ?: old.progress)
        refresh()
    }

    fun end(id: Long) {
        voices.remove(id)
        refresh()
    }

    private fun refresh() {
        frameFlow.value = voices.values.lastOrNull() ?: LyraSpeechFrame()
        activeFlow.value = voices.isNotEmpty()
    }
}

internal object LyraSpeechMeter {
    private val state = LyraSpeechVisualState()
    val active = state.active
    val frame = state.frame
    fun begin(): Long = state.begin()
    fun update(id: Long, level: Float?, progress: Float?) = state.update(id, level, progress)
    fun end(id: Long) = state.end(id)
}
