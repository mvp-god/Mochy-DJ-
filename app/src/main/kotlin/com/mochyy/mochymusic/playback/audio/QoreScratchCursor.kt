package com.mochyy.mochymusic.playback.audio

import kotlin.math.PI
import kotlin.math.sin

/**
 * Pure reciprocating turntable scratch cursor for slip-mode reading from an existing
 * stereo history ringbuffer. Never alters writeHead (underlying song clock stays in slip sync).
 */
internal object QoreScratchCursor {
    /**
     * Computes the fractional sample read position inside [minRead, maxRead] for a
     * reciprocating baby/chirp/transform scratch motion anchored at [anchorHead].
     */
    fun readPosition(
        anchorHead: Double,
        phase01: Float,
        windowFrames: Double,
        pattern: Int,
        minRead: Double,
        maxRead: Double,
    ): Double {
        val p = phase01.coerceIn(0f, 1f).toDouble()
        val span = windowFrames.coerceAtLeast(16.0)
        // Reciprocating motion: forward pull then backward return (baby/chirp cycles)
        val cycles = when (pattern and 3) {
            0 -> 2.0 // classic double baby scratch
            1 -> 3.0 // fast chirp scratch
            2 -> 4.0 // transform stutter scratch
            else -> 2.5
        }
        val wave = 0.5 - 0.5 * kotlin.math.cos(2.0 * PI * cycles * p)
        // Slight backward bias so we always read recorded history safely behind anchorHead
        val offset = -span * (0.15 + 0.85 * wave)
        return (anchorHead + offset).coerceIn(minRead, maxRead)
    }

    /**
     * Smooth crossfader envelope (0..1) with soft raised-sine edges so chirp/transform cuts
     * never produce hard digital clicks.
     */
    fun faderGain(phase01: Float, pattern: Int): Float {
        val p = phase01.coerceIn(0f, 1f)
        // Smooth entry & exit envelope over first/last 6% of the scratch move
        val edge = when {
            p < 0.06f -> sin((p / 0.06f) * (PI / 2.0)).toFloat()
            p > 0.94f -> sin(((1f - p) / 0.06f) * (PI / 2.0)).toFloat()
            else -> 1f
        }
        val gate = when (pattern and 3) {
            // Pattern 1 (chirp) & 2 (transform): smooth rhythmic fader chops
            1 -> {
                val c = (p * 6f) % 1f
                if (c < 0.72f) 1f else 0.18f + 0.82f * (1f - ((c - 0.72f) / 0.28f)).coerceIn(0f, 1f)
            }
            2 -> {
                val c = (p * 8f) % 1f
                if (c < 0.55f) 1f else 0.12f
            }
            else -> 1f
        }
        return (edge * gate).coerceIn(0f, 1f)
    }
}
