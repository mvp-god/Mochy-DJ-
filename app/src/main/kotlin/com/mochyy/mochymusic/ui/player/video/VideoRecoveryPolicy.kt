package com.mochyy.mochymusic.ui.player.video

/** Small, deterministic limits shared by the video driver and the video session. */
internal object VideoRecoveryPolicy {
    const val MaxRefreshes = 3
    const val LookupTimeoutMs = 10_000L
    const val RecoveryCooldownMs = 30_000L
    const val MappingStartupMs = 5_000L
    const val HardSyncCooldownMs = 2_500L

    fun mayAdoptTimeline(songMs: Long, oldTarget: Long?, newTarget: Long?, discontinuity: Boolean): Boolean =
        songMs <= MappingStartupMs || discontinuity ||
            (oldTarget != null && newTarget != null && kotlin.math.abs(oldTarget - newTarget) <= 1_200L)

    fun mayHardSync(now: Long, lastSeek: Long, discontinuity: Boolean): Boolean =
        discontinuity || lastSeek == 0L || now - lastSeek >= HardSyncCooldownMs

    fun loopDrift(positionMs: Long, targetMs: Long, durationMs: Long): Long {
        val delta = positionMs - targetMs
        if (durationMs <= 0) return delta
        return when {
            delta > durationMs / 2 -> delta - durationMs
            delta < -durationMs / 2 -> delta + durationMs
            else -> delta
        }
    }

    fun allowCooldownRetry(exhausted: Boolean, consumed: Boolean): Boolean = exhausted && !consumed
    private const val FrameTimeoutMs = 15_000L

    // The separate muted video player must not claim the full Media3 default video budget.
    const val VideoBufferBytes = 24 * 1024 * 1024
    const val VideoMinBufferMs = 8_000
    const val VideoMaxBufferMs = 24_000

    fun backgroundAutoCap(constrained: Boolean): Int = if (constrained) 480 else 720

    // A sustained drop batch counts; isolated drops and a release-induced giant time
    // interval do not trigger a quality switch. Existing decoder fallback is monotonic.
    fun shouldStepDown(drops: Int, elapsedMs: Long): Boolean =
        elapsedMs in 1_000L..10_000L && drops >= 18 && drops * 1_000L >= elapsedMs * 2L

    // Explicit/healthy same-source reattachments resume without a transport rebuild.
    fun needsReload(retry: Boolean, changed: Boolean, reusable: Boolean, newAttempt: Boolean, ready: Boolean): Boolean =
        retry || changed || !reusable || (newAttempt && !ready)


    fun exhausted(failures: Int): Boolean = failures > MaxRefreshes
    fun retryBackoffMs(failures: Int): Long = 1_000L * failures * failures

    // Every refresh gets its own resolver and first-frame window, not the original load's timer.
    fun recoveryWaitMs(failures: Int): Long =
        if (failures == 0) FrameTimeoutMs
        else retryBackoffMs(failures) + LookupTimeoutMs + FrameTimeoutMs

    fun shouldRecover(expectsFrame: Boolean, hasFrame: Boolean, stalled: Boolean): Boolean =
        expectsFrame && (!hasFrame || stalled)
    private const val EndToleranceMs = 250L

    fun clamp(positionMs: Long, durationMs: Long): Long =
        if (durationMs <= 0L) positionMs.coerceAtLeast(0L)
        else positionMs.coerceIn(0L, durationMs - 1L)

    fun synchronizedTarget(songMs: Long, durationMs: Long, positionAt: ((Long) -> Long)?): Long? =
        positionAt?.invoke(songMs)?.let { synchronizedLoopTarget(it, durationMs) }
            ?: if (durationMs > 0L) songMs.coerceAtLeast(0L) % durationMs else null

    // Preserve a negative mapped intro hold, but loop rather than stalling at an exhausted outro.
    fun synchronizedLoopTarget(positionMs: Long, durationMs: Long): Long =
        if (durationMs > 0L && positionMs >= durationMs) positionMs % durationMs else positionMs

    // Independent video repeats by its own duration, including a refreshed link at its old end.
    fun independentStart(positionMs: Long, durationMs: Long): Long =
        if (durationMs > 0L) positionMs.coerceAtLeast(0L) % durationMs else positionMs.coerceAtLeast(0L)

    fun restartEnded(targetMs: Long, durationMs: Long): Boolean =
        durationMs > 0L && targetMs < (durationMs - EndToleranceMs).coerceAtLeast(1L)

    fun nextFailure(current: Int): Int = (current + 1).coerceAtMost(MaxRefreshes + 1)
}

/** A delayed match may be accepted at startup, a user seek/pause, or when close enough
 * to the existing clock. A late match cannot jump the background mid-song. */
internal class StableVideoTimeline {
    private var observed = false
    private var selected: ((Long) -> Long)? = null
    private var previousSong = 0L
    private var previousTime = 0L

    fun target(songMs: Long, durationMs: Long, candidate: ((Long) -> Long)?, playing: Boolean, nowMs: Long): Long? {
        val elapsed = (nowMs - previousTime).coerceAtLeast(0L)
        val jumped = observed && kotlin.math.abs(songMs - previousSong) > elapsed * 3L + 1_200L
        val old = VideoRecoveryPolicy.synchronizedTarget(songMs, durationMs, selected)
        val next = VideoRecoveryPolicy.synchronizedTarget(songMs, durationMs, candidate)
        if (!observed || candidate !== selected && candidate != null &&
            VideoRecoveryPolicy.mayAdoptTimeline(songMs, old, next, jumped || !playing)) {
            selected = candidate
        }
        observed = true
        previousSong = songMs
        previousTime = nowMs
        return VideoRecoveryPolicy.synchronizedTarget(songMs, durationMs, selected)
    }
}

/** A tiny lease registry: full-screen wins over a background for the same or a new
 * video; most-recent visible driver wins a tie. Tokens are compared by identity. */
internal class VideoDriverArbiter<T> {
    data class Driver<T>(val token: Any, val session: T, val priority: Int)
    private val drivers = ArrayList<Driver<T>>()
    fun register(token: Any, session: T, priority: Int) {
        unregister(token)
        drivers.add(Driver(token, session, priority))
    }
    fun unregister(token: Any) { drivers.removeAll { it.token === token } }
    fun selected(): Driver<T>? {
        val highest = drivers.maxOfOrNull { it.priority }
        return drivers.lastOrNull { it.priority == highest }
    }
}
