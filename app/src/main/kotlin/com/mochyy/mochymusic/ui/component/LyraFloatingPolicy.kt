package com.mochyy.mochymusic.ui.component

import kotlin.math.hypot

/** Finite, density-independent positions within the player's safe drawing area. */
internal object LyraFloatingPolicy {
    const val DefaultX = 1f
    const val DefaultY = .55f
    val sizes = listOf(48, 56, 64)
    fun size(saved: Int) = saved.takeIf { it in sizes } ?: 56
    fun fraction(value: Float, fallback: Float) = if (value.isFinite()) value.coerceIn(0f,1f) else fallback
    fun opacity(value: Float) = if (value.isFinite()) value.coerceIn(.55f,1f) else .90f
    fun shift(position: Float, pixels: Float, available: Float): Float =
        if (!pixels.isFinite() || !available.isFinite() || available <= 0f) fraction(position,.5f)
        else fraction(position + pixels / available,.5f)
    fun isDrag(x: Float,y: Float, slop: Float) = hypot(x.toDouble(),y.toDouble()) > slop.coerceAtLeast(0f).toDouble()
    fun isHold(x: Float,y: Float, slop: Float) = !isDrag(x,y,slop)
}

internal object LyraWavePolicy {
    fun microphone(db: Float): Float? = if (db.isFinite()) ((db + 2f) / 14f).coerceIn(0f,1f) else null
    fun amplitude(state: String, level: Float?): Float {
        val p = level?.takeIf { it.isFinite() }?.coerceIn(0f,1f)
        return when (state) {
            "Silent" -> .075f
            "Idle" -> .17f
            "Thinking" -> .27f
            "Listening", "Speaking" -> .095f + .32f * (p ?: .35f)
            else -> .17f
        }
    }
}
