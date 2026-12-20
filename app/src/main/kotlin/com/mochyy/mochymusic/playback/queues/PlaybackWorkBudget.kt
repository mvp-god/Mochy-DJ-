package com.mochyy.mochymusic.playback.queues

import android.content.Context
import android.os.Build
import android.os.PowerManager

/** Optional metadata/prefetch work only. Never change the audio pipeline. */
internal object PlaybackWorkBudget {
    data class Budget(val scanIntervalMs: Long, val studioSearches: Int, val parallelSearches: Int,
                      val extraPrefetch: Boolean, val metadataReserve: Boolean)

    // Android thermal values: 0 none, 1 light, 2 moderate, 3 severe or higher.
    fun policy(thermal: Int, saver: Boolean): Budget = when {
        thermal >= 3 -> Budget(30_000, 0, 1, false, false)
        thermal >= 2 || saver -> Budget(15_000, 2, 1, false, false)
        else -> Budget(8_000, 4, 2, true, true)
    }

    // Hysteresis: heat is honoured at once, but optional work is restored one level at a time
    // after a cooldown, so a status hovering around a boundary does not toggle workers on and off.
    const val ThermalCooldownMs = 30_000L
    private var heldThermal = 0
    private var heldThermalAt = -ThermalCooldownMs

    fun stableThermal(held: Int, raw: Int, now: Long, heldAt: Long): Int = when {
        raw >= held -> raw
        now < heldAt || now - heldAt >= ThermalCooldownMs -> held - 1
        else -> held
    }

    private var cachedAt = -1000L
    private var cached: Budget? = null
    fun refreshDue(now: Long, last: Long): Boolean = now < last || now - last >= 1000L

    /** All optional workers share one bounded snapshot rather than querying Android each tick. */
    @Synchronized fun current(context: Context): Budget {
        val now = android.os.SystemClock.elapsedRealtime()
        cached?.takeUnless { refreshDue(now, cachedAt) }?.let { return it }
        val pm = context.getSystemService(PowerManager::class.java)
        val saver = pm?.isPowerSaveMode == true
        val rawThermal = if (Build.VERSION.SDK_INT >= 29) pm?.currentThermalStatus ?: 0 else 0
        val thermal = stableThermal(heldThermal, rawThermal, now, heldThermalAt).also {
            if (it != heldThermal) { heldThermal = it; heldThermalAt = now }
        }
        return policy(thermal, saver).also { cached = it; cachedAt = now }
    }

    fun scanAllowed(playIntent: Boolean, ready: Boolean, budget: Budget): Boolean =
        playIntent && ready && budget.studioSearches > 0
}
