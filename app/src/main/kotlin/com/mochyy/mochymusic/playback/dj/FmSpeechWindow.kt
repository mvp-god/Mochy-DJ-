package com.mochyy.mochymusic.playback.dj

/** Audio time budget before the earliest known handoff. Unknown durations (live
 * streams) are not treated as a zero-length song. Uses media position and speed.
 */
internal object FmSpeechWindow {
    fun fits(positionMs: Long, durationMs: Long, boundaryMs: Long?, speed: Float,
             speechMs: Long, attackMs: Long, releaseMs: Long): Boolean {
        val end = listOfNotNull(durationMs.takeIf { it > 0 }, boundaryMs?.takeIf { it >= 0 }).minOrNull() ?: return true
        val rate = speed.takeIf { it.isFinite() && it > 0f } ?: 1f
        val available = (end - positionMs.coerceAtLeast(0L)).coerceAtLeast(0L) / rate.toDouble()
        val required = speechMs.coerceAtLeast(0L) + attackMs.coerceAtLeast(0L) + releaseMs.coerceAtLeast(0L) + 1000L
        return available >= required.toDouble()
    }

    fun mayApplyVolume(transportFade: Boolean, plainCrossfade: Boolean, crossmix: Boolean, fm: Float): Boolean =
        !transportFade && !plainCrossfade && (!crossmix || fm == 1f)
}
