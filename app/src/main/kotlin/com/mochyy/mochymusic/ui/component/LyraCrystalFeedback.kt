package com.mochyy.mochymusic.ui.component

import com.mochyy.mochymusic.playback.MusicService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.WeakHashMap

/** Transient UI feedback is shared by both Lyra entry points for the life of their service.
 * It contains no spoken text or private metadata and never initiates playback.
 */
internal data class LyraCrystalFeedback(val sequence: Long, val state: LyraVisualState, val expiresAtMs: Long)

internal class LyraCrystalFeedbackState {
    private var sequence = 0L
    private var lastCompletedSession: Long? = null
    private val mutable = MutableStateFlow<LyraCrystalFeedback?>(null)
    val state = mutable.asStateFlow()

    fun show(state: LyraVisualState, now: Long) {
        require(state == LyraVisualState.Confirmed || state == LyraVisualState.Finished || state == LyraVisualState.Error)
        val duration = if (state == LyraVisualState.Error) 1800L else 1000L
        mutable.value = LyraCrystalFeedback(++sequence, state, now + duration)
    }

    fun complete(session: Long, now: Long) {
        if (lastCompletedSession?.let { session <= it } == true) return
        lastCompletedSession = session
        show(LyraVisualState.Finished, now)
    }

    fun current(now: Long): LyraVisualState? =
        mutable.value?.takeIf { now < it.expiresAtMs }?.state

    fun expire(sequence: Long, now: Long) {
        val value = mutable.value ?: return
        if (value.sequence == sequence && now >= value.expiresAtMs) mutable.value = null
    }
}

/** Weak keys do not retain a released music service. Access is from the UI/main thread. */
internal object LyraCrystalFeedbacks {
    private val services = WeakHashMap<MusicService, LyraCrystalFeedbackState>()
    fun forService(service: MusicService): LyraCrystalFeedbackState =
        services.getOrPut(service) { LyraCrystalFeedbackState() }
}
