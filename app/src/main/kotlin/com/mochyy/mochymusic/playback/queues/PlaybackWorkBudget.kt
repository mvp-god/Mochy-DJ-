package com.mochyy.mochymusic.playback.queues

import android.content.Context
import android.app.ActivityManager
import com.mochyy.mochymusic.crossmix.NativeAnalysisPolicy
import android.os.Build
import android.os.PowerManager

/** Optional metadata/prefetch work only. Never change the audio pipeline. */
internal object PlaybackWorkBudget {
    data class Budget(val scanIntervalMs: Long, val studioSearches: Int, val parallelSearches: Int,
                      val extraPrefetch: Boolean, val metadataReserve: Boolean,
                      val audioPrefetch: Boolean = extraPrefetch)

    // Android thermal values: 0 none, 1 light, 2 moderate, 3 severe or higher.
    fun policy(thermal: Int, saver: Boolean): Budget = when {
        thermal >= 3 -> Budget(30_000, 0, 1, false, false)
        thermal >= 2 || saver -> Budget(15_000, 2, 1, false, false)
        // At LIGHT, preserve recommendation ranking and Lyra's metadata reserve.
        // Only speculative audio warmup and search concurrency are reduced early.
        thermal == 1 -> Budget(12_000, 3, 1, true, true, audioPrefetch = false)
        else -> Budget(8_000, 4, 2, true, true)
    }

    // Hysteresis: heat is honoured at once, but optional work is restored one level at a time
    // after a cooldown, so a status hovering around a boundary does not toggle workers on and off.
    const val ThermalCooldownMs = 30_000L
    // Shared optional-work hysteresis. Cooldown starts at the first observed lower status,
    // not when the previous hot status was first observed.
    internal class ThermalRecovery {
        private var held = 0
        private var coolSince: Long? = null
        fun update(raw: Int, now: Long): Int {
            if (raw >= held) {
                held = raw
                coolSince = null
            } else {
                val start = coolSince
                if (start == null || now < start) coolSince = now
                else if (now - start >= ThermalCooldownMs) {
                    held--
                    coolSince = if (raw < held) now else null
                }
            }
            return held
        }
    }
    private val thermalRecovery = ThermalRecovery()

    fun stableThermal(held: Int, raw: Int, now: Long, heldAt: Long): Int = when {
        raw >= held -> raw
        now < heldAt || now - heldAt >= ThermalCooldownMs -> held - 1
        else -> held
    }

    @Volatile private var speechBusy = false
    @Volatile private var lyraSettingsOpen = false
    fun setSpeechBusy(value: Boolean) { speechBusy = value }
    fun setLyraSettingsOpen(value: Boolean) { lyraSettingsOpen = value }

    private var memoryCheckedAt = -1000L
    private var memorySafe = true
    // Only the analysis worker asks; share a short bounded snapshot, without a sampling thread.
    @Synchronized private fun memoryAllowsNativeWork(context: Context): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        if (refreshDue(now, memoryCheckedAt)) {
            memorySafe = runCatching {
                val manager = context.getSystemService(ActivityManager::class.java) ?: return@runCatching false
                val info = ActivityManager.MemoryInfo().also { manager.getMemoryInfo(it) }
                !info.lowMemory && info.availMem > info.threshold
            }.getOrDefault(false)
            memoryCheckedAt = now
        }
        return memorySafe
    }

    /** A user-opened editor is not speculative, but still yields to severe pressure/low memory. */
    fun nativeAnalysisAllowed(context: Context, explicit: Boolean): Boolean {
        val budget = current(context)
        return NativeAnalysisPolicy.allowed(
            budget.metadataReserve, budget.studioSearches > 0, explicit,
            speechBusy, lyraSettingsOpen, memoryAllowsNativeWork(context),
        )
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
        val thermal = thermalRecovery.update(rawThermal, now)
        return policy(thermal, saver).also { cached = it; cachedAt = now }
    }

    fun scanAllowed(playIntent: Boolean, ready: Boolean, budget: Budget): Boolean =
        playIntent && ready && budget.studioSearches > 0
}
