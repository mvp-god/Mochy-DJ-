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

    const val PostRecoveryProgressWindowMs = 1_800L

    enum class ErrorDisposition {
        RECOVERABLE_NETWORK,
        RENEW_SOURCE,
        STEP_DOWN_OR_TERMINAL,
        TERMINAL,
    }

    /** Distinguishes transient network hiccups, expired CDN URLs, decoder downshifts, and terminal failures. */
    fun classifyError(errorCode: Int, httpStatusCode: Int? = null, canStepDown: Boolean = false): ErrorDisposition {
        // Decoder init/query/exceeds/unsupported (Media3 4001..4005)
        if (errorCode in 4001..4005) {
            return if (canStepDown) ErrorDisposition.STEP_DOWN_OR_TERMINAL else ErrorDisposition.TERMINAL
        }
        // Container/manifest parsing unsupported or malformed (3001..3004) or DRM (6000..6008)
        if (errorCode in 3001..3004 || errorCode in 6000..6008) return ErrorDisposition.TERMINAL
        // Invalid content type (2003) or file not found (2005)
        if (errorCode == 2003 || errorCode == 2005) return ErrorDisposition.TERMINAL
        if (httpStatusCode != null || errorCode == 2004) {
            return when (httpStatusCode) {
                403, 410, null -> ErrorDisposition.RENEW_SOURCE
                400, 401, 404, 451 -> ErrorDisposition.TERMINAL
                408, 429, in 500..599 -> ErrorDisposition.RECOVERABLE_NETWORK
                else -> if (httpStatusCode in 400..499) ErrorDisposition.TERMINAL else ErrorDisposition.RECOVERABLE_NETWORK
            }
        }
        // Unknown, permission, cleartext and out-of-range errors are not recoverable
        // by refreshing a URL over and over. Retry only known transient I/O errors.
        return if (errorCode in 2000..2002) ErrorDisposition.RECOVERABLE_NETWORK else ErrorDisposition.TERMINAL
    }

    /** Healthy same-key independent video reattachment must not rebuild MediaSource or reset playback. */
    fun shouldReuseHealthyIndependent(
        sameVisualKey: Boolean,
        hasPlayer: Boolean,
        reusableState: Boolean,
        hasPlayerError: Boolean,
        sameSource: Boolean,
        retry: Boolean,
    ): Boolean = sameVisualKey && hasPlayer && reusableState && !hasPlayerError && sameSource && !retry

    /** A recovered first frame alone must not erase the consecutive failure budget. */
    fun failuresAfterFirstFrame(failures: Int, verifyingRecovery: Boolean): Int =
        if (verifyingRecovery) failures else 0

    /** Verifies frames or playback clock actually advance after a recovery reload. */
    fun progressedAfterRecovery(
        positionBeforeMs: Long,
        positionAfterMs: Long,
        framesRenderedDelta: Int,
        durationMs: Long,
    ): Boolean {
        if (framesRenderedDelta > 0) return true
        if (positionAfterMs > positionBeforeMs + 40L) return true
        if (durationMs > 0L && positionBeforeMs in (durationMs - 1_500L).coerceAtLeast(0L) until durationMs &&
            positionAfterMs in 0L..PostRecoveryProgressWindowMs &&
            durationMs - positionBeforeMs + positionAfterMs > 40L &&
            positionAfterMs < positionBeforeMs) return true
        return false
    }

    /** Rejects late callbacks from another song, superseded driver lease, or stale load epoch. */
    fun isCallbackCurrent(
        activeToken: Any?,
        callbackToken: Any?,
        activeSongId: String?,
        callbackSongId: String?,
        activeEpoch: Int,
        callbackEpoch: Int,
        released: Boolean,
    ): Boolean = !released && activeToken != null && activeToken === callbackToken &&
        activeSongId != null && activeSongId == callbackSongId && activeEpoch == callbackEpoch

    /** Detects when a stream refresh returned the exact same broken CDN URLs. */
    fun isSameDeadSource(previousUrls: Set<String>, candidateUrls: Set<String>): Boolean =
        previousUrls.isNotEmpty() && previousUrls == candidateUrls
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
