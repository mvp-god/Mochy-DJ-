package com.mochyy.mochymusic.playback.dj

internal object LyraCachePolicy {
    const val MiB = 1024L * 1024L
    val capacities = listOf(32, 100, 200, 500, 1024, 0)
    val modes = listOf("auto", "collect", "offline")
    fun capacity(saved: Int) = saved.takeIf { it in capacities } ?: 200
    fun mode(saved: String?) = saved?.takeIf { it in modes } ?: "auto"
    // Auto grows only on actual use, never by pre-generating voices.
    fun budget(saved: Int, used: Long, free: Long): Long {
        val configured = capacity(saved)
        val target = if (configured != 0) configured * MiB
            else listOf(200, 500, 1024).firstOrNull { used < it * MiB * 9 / 10 }?.times(MiB) ?: 1024 * MiB
        return minOf(target, used.coerceAtLeast(0L) + (free - 512 * MiB).coerceAtLeast(0L))
    }
    fun reuse(mode: String, online: Boolean) = mode != "collect" || !online
    fun cloud(mode: String, online: Boolean) = mode != "offline" && online
}
