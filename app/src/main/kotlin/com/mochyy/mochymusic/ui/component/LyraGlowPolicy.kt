package com.mochyy.mochymusic.ui.component

/** A luminous speech envelope, never a generated waveform or rotating clock. */
internal object LyraGlowPolicy {
    fun mayObserve(foreground: Boolean, visible: Boolean, economy: Boolean,
                   motion: Boolean, systemScale: Float, severe: Boolean = false): Boolean =
        foreground && visible && !economy && !severe && motion && systemScale.isFinite() && systemScale > 0f

    /** Keep unavailable PCM distinct from a genuinely measured silent sample. */
    fun level(measured: Float?): Float? = measured?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)

    /** Input is the existing post-limiter voice level, already perceptually scaled. */
    fun glowAlpha(measured: Float?): Float {
        val value = level(measured) ?: return 0f
        return if (value <= .015f) 0f else kotlin.math.sqrt((value - .015f) / .985f).coerceIn(0f, 1f)
    }

    /** Decoder position is only a fallback status indicator, not a volume value. */
    fun fallbackProgress(measured: Float?, progress: Float?): Float? =
        if (level(measured) != null) null
        else progress?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
}
