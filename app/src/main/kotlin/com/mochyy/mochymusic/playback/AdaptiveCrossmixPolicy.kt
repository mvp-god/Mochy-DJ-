package com.mochyy.mochymusic.playback

/** A fallback is only useful when a prepared deck can overlap audible media. */
internal object AdaptiveCrossmixPolicy {
    const val MaxMs = 5_000L
    const val MinMs = 1_000L
    private const val RetryRunwayMs = 2_000L
    private const val StallTimeoutMs = 3_000L

    /** Once promoted, stop only the mix; the normal player owns actual media recovery. */
    fun shouldExitStalledOverlap(automatic: Boolean, hasError: Boolean, bufferingMs: Long): Boolean =
        automatic && (hasError || bufferingMs >= StallTimeoutMs)

    /** Never retry a custom cue or after the same automatic load has already retried. */
    fun shouldRetryLoad(custom: Boolean, retryUsed: Boolean, transientNetworkError: Boolean,
                        stillPlaying: Boolean, wallRunwayMs: Long): Boolean =
        !custom && !retryUsed && transientNetworkError && stillPlaying && wallRunwayMs >= RetryRunwayMs

    // Recheck at hand-over, not just when the paused incoming player was prepared.
    // For a plain crossfade there is no PCM script to configure.
    enum class LaunchBlocker(val reason: String) {
        PLAYER_ERROR("Error de reproducción de la siguiente pista"),
        NOT_READY("La siguiente pista ya no está lista"),
        AUDIO_UNSUPPORTED("Formato de audio incompatible"),
        AUDIO_NOT_READY("El audio de la siguiente pista no está listo"),
    }

    fun launchBlocker(
        ready: Boolean,
        hasError: Boolean,
        audioReady: Boolean = true,
        audioSupported: Boolean = true,
    ): LaunchBlocker? = when {
        hasError -> LaunchBlocker.PLAYER_ERROR
        !ready -> LaunchBlocker.NOT_READY
        !audioSupported -> LaunchBlocker.AUDIO_UNSUPPORTED
        !audioReady -> LaunchBlocker.AUDIO_NOT_READY
        else -> null
    }

    fun remainingWallMs(durationMs: Long, positionMs: Long, speed: Float): Long {
        if (durationMs <= 0L || positionMs < 0L || positionMs >= durationMs ||
            !speed.isFinite() || speed <= 0f) return 0L
        return ((durationMs - positionMs) / speed.toDouble()).toLong()
    }
    fun duration(durationMs: Long, positionMs: Long, speed: Float): Long? =
        remainingWallMs(durationMs, positionMs, speed).coerceAtMost(MaxMs).takeIf { it >= MinMs }
}
