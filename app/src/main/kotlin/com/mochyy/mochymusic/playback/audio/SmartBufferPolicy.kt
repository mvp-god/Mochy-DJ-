package com.mochyy.mochymusic.playback.audio

/**
 * A budget for neighbouring tracks. Current audio always retains
 * priority and its original buffering, sample rate, format and quality settings.
 */
internal object SmartBufferPolicy {
    const val MinForegroundBufferMs = 3_000L
    private const val MaxEstimateBytes = 1_048_576L
    private const val LowRamEstimateBytes = 524_288L
    private const val EstimateFallbackBps = 2_000_000L
    private const val DurationStepUs = 500_000L

    data class Environment(
        val extraBudget: Boolean,
        val offline: Boolean,
        val dataSaver: Boolean,
        val metered: Boolean,
        val energySaver: Boolean,
        val connected: Boolean,
        val lowMemory: Boolean,
        val lowRamDevice: Boolean,
        /** Android's estimated link capacity, not a throughput measurement. */
        val downstreamKbps: Int?,
        val confirmedDeckBudget: Boolean = extraBudget,
    )

    fun allowOptionalWork(env: Environment): Boolean =
        HiFiPreloadPolicy.allowExtraWork(env.extraBudget, env.offline, env.dataSaver, env.metered) &&
            !env.energySaver && env.connected && !env.lowMemory

    fun foregroundBuffered(bufferedAheadMs: Long, fullyBuffered: Boolean): Boolean =
        fullyBuffered || bufferedAheadMs >= MinForegroundBufferMs

    /** One confirmed DJ deck may share the playback cache when the current deck has a buffer. */
    fun allowConfirmedDeck(env: Environment, foregroundBuffered: Boolean, sourceLocal: Boolean): Boolean =
        env.confirmedDeckBudget && foregroundBuffered && !env.energySaver && !env.lowMemory &&
            (sourceLocal || (env.connected && !env.offline && !env.dataSaver && !env.metered))

    /** A direct cache warmup may compete for bandwidth; be stricter than Media3's built-in preload. */
    fun allowNativeWarmup(env: Environment, foregroundBuffered: Boolean, bitrateBps: Long?): Boolean {
        if (!allowOptionalWork(env) || !foregroundBuffered) return false
        val linkBps = env.downstreamKbps?.takeIf { it > 0 }?.toLong()?.times(1_000L) ?: return false
        val bitrate = bitrateBps?.takeIf { it > 0 } ?: EstimateFallbackBps
        return linkBps >= 2_000_000L && linkBps / 3 >= bitrate
    }

    /** Known stronger links and normal-memory hardware may warm more than one neighbouring item. */
    fun allowExtraNeighbours(env: Environment): Boolean =
        allowOptionalWork(env) && !env.lowRamDevice && (env.downstreamKbps ?: 0) >= 5_000

    /**
     * A conservative duration estimate using the selected current audio track as a proxy for the
     * next track (its actual encoded bitrate is not known yet). This is not a cache-size guarantee.
     * Quantised steps avoid changing the player's preload configuration for every small fluctuation.
     */
    fun playlistDurationUs(
        env: Environment,
        foregroundBuffered: Boolean,
        bitrateBps: Long?,
    ): Long {
        if (!allowOptionalWork(env) || !foregroundBuffered) return 0L

        val bitrate = bitrateBps?.takeIf { it > 0 } ?: EstimateFallbackBps
        val linkBps = env.downstreamKbps?.takeIf { it > 0 }?.toLong()?.times(1_000L)
        val networkLimitUs = when {
            linkBps == null -> 1_000_000L
            linkBps / 2 < bitrate -> 0L
            linkBps / 3 < bitrate -> 1_000_000L
            else -> HiFiPreloadPolicy.PlaylistPreloadUs
        }
        val bytes = if (env.lowRamDevice) LowRamEstimateBytes else MaxEstimateBytes
        val estimatedDurationUs = bytes * 8L * 1_000_000L / bitrate
        val targetUs = minOf(networkLimitUs, estimatedDurationUs, HiFiPreloadPolicy.PlaylistPreloadUs)
        return targetUs / DurationStepUs * DurationStepUs
    }
}
