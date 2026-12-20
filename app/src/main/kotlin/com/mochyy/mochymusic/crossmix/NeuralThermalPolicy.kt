package com.mochyy.mochymusic.crossmix

/** Conservative budgets: one inference thread; no optional work under memory/thermal pressure. */
internal object NeuralThermalPolicy {
    data class Budget(val threads: Int, val windowSeconds: Int, val tail: Boolean) {
        val allowed get() = threads > 0
        fun covers(request: Budget): Boolean = allowed && threads >= request.threads &&
            windowSeconds >= request.windowSeconds && (!request.tail || tail)
    }
    private const val MiB = 1024L * 1024L
    // The system low-memory threshold is only the floor; reserve headroom for the player/UI.
    fun memoryAllows(available: Long, threshold: Long, lowMemory: Boolean, lowRamDevice: Boolean): Boolean =
        !lowMemory && !lowRamDevice && available >= maxOf(1024L * MiB, threshold.coerceAtLeast(0L) + 768L * MiB)

    // Only an explicit Performance profile may re-decode an existing native-analysis cache hit.
    fun cachedEnrichmentAllowed(profile: Int): Boolean = profile == 2

    // Profiles: saver, balanced, performance, automatic.
    fun evaluate(thermal: Int, saver: Boolean, profile: Int, memorySafe: Boolean = true,
                 speechBusy: Boolean = false, settingsOpen: Boolean = false): Budget = when {
        saver || thermal !in 0..1 || !memorySafe || speechBusy || settingsOpen -> Budget(0, 0, false)
        thermal == 1 || profile == 0 -> Budget(1, 8, false)
        profile == 2 -> Budget(1, 12, true)
        else -> Budget(1, 10, false)
    }
}

/** A sustained cool period prevents stop/start inference churn when Android changes status. */
internal class NeuralRecoveryGate(private val cooldownMs: Long = 20_000L) {
    private var blockedUntilMs = 0L

    fun allows(nowMs: Long, thermal: Int, saver: Boolean, memorySafe: Boolean): Boolean {
        if (thermal !in 0..1 || saver || !memorySafe) {
            blockedUntilMs = nowMs + cooldownMs
            return false
        }
        return nowMs >= blockedUntilMs
    }
}
