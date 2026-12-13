package com.mochyy.mochymusic.playback.dj

import kotlin.math.abs
import kotlin.math.ceil

/** Conservative estimate using timed lyrics, never a claim of acoustic voice detection. */
internal object SmartIntroWindow {
    const val MaxStartMs = 45_000L
    const val MarginMs = 2_000L

    fun end(times: List<Long>, offset: Int, embeddedOffset: Long): Long? {
        val ordered = times.distinct().sorted()
        if (ordered.size < 3 || ordered.first() <= 0 || ordered[1] <= ordered[0]) return null
        if (embeddedOffset !in -60_000L..60_000L) return null
        // Sign conventions differ by source: only shorten, never extend a candidate window.
        val estimate = ordered.first() - abs(offset.toLong()) - abs(embeddedOffset)
        return estimate.takeIf { it in 4_000L..MaxStartMs }
    }
    fun fits(end: Long, position: Long, speechMs: Long, musicSpeed: Float, overheadMs: Long = 0): Boolean {
        if (end !in 4_000L..MaxStartMs || position < 0 || speechMs <= 0 || speechMs > 60_000L ||
            overheadMs !in 0..10_000L || !musicSpeed.isFinite() || musicSpeed !in 0.25f..4f) return false
        return position + ceil((speechMs + overheadMs).toDouble() * musicSpeed).toLong() + MarginMs <= end
    }
    fun stop(end: Long, position: Long) = position < 0 || position >= end - MarginMs
}
