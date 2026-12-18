package com.mochyy.mochymusic.ui.component

/** Progress tracks real elapsed touch time, not Android's animation scale. */
internal object LyraHoldPolicy {
    const val DURATION_MS = 3_000L
    fun progress(elapsedMs: Long): Float = (elapsedMs.toFloat() / DURATION_MS).coerceIn(0f, 1f)
}
