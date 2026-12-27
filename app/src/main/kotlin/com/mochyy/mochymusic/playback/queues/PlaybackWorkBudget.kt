package com.mochyy.mochymusic.playback.queues

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.app.ActivityManager
import com.mochyy.mochymusic.crossmix.NativeAnalysisPolicy
import android.os.BatteryManager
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
        fun restartCooldown() { coolSince = null }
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
    @Volatile private var priorityVoiceAudible = false
    @Volatile private var lyraSettingsOpen = false
    fun setSpeechBusy(value: Boolean, audible: Boolean = value) { speechBusy = value; priorityVoiceAudible = audible }
    fun isPriorityVoiceAudible(): Boolean = priorityVoiceAudible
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

    /**
     * P04-A03: Separate central playback work (confirmed A/B rhythm head for DJ QORE/CrossMix
     * and short Fish voice pre-staging) from speculative prefetch/ranking.
     * Under LIGHT pressure (e.g. rawThermal == 0 with advisory 39.5°C battery), allow bounded
     * single-slot priority work when not in battery saver and memory is healthy.
     * MODERATE/SEVERE (>= 2), battery saver, or low memory always block it.
     */
    fun priorityPlaybackWorkAllowed(pressure: Pressure, memorySafe: Boolean = true): Boolean =
        memorySafe && !pressure.saver && pressure.effectiveThermal <= 1 && (pressure.rawThermal ?: 0) <= 1

    fun priorityPlaybackWorkAllowed(context: Context): Boolean =
        priorityPlaybackWorkAllowed(snapshot(context).pressure, memoryAllowsNativeWork(context))

    fun priorityVoiceStageAllowed(context: Context): Boolean = priorityPlaybackWorkAllowed(context)

    /** A user-opened editor is not speculative, but still yields to severe pressure/low memory. */
    fun nativeAnalysisAllowed(context: Context, explicit: Boolean, priority: Boolean = false): Boolean {
        val snap = snapshot(context)
        val memSafe = memoryAllowsNativeWork(context)
        val budget = snap.budget
        val nonEditorAllowed = if (priority) {
            priorityPlaybackWorkAllowed(snap.pressure, memSafe)
        } else {
            budget.audioPrefetch
        }
        return NativeAnalysisPolicy.allowed(
            nonEditorAllowed, budget.studioSearches > 0, explicit,
            !priority && speechBusy, !priority && lyraSettingsOpen, memSafe,
        )
    }

    /** Advisory measurements are deliberately capped at LIGHT. A warm battery is not a
     * calibrated SoC/skin temperature, nor a device-independent Android thermal status. */
    data class Pressure(
        val rawThermal: Int?, val effectiveThermal: Int, val saver: Boolean,
        val headroom: Float?, val batteryCelsius: Float?, val batteryRiseCelsius: Float?,
        val advisoryLight: Boolean,
    )

    const val AdvisorySampleMs = 15_000L
    private const val MaxTrendGapMs = 60_000L

    fun validHeadroom(value: Float?): Float? = value?.takeIf { it.isFinite() && it >= 0f }
    fun validBatteryCelsius(tenths: Int?): Float? =
        tenths?.takeIf { it in -200..700 }?.div(10f)

    fun batteryRise(now: Long, last: Long?, current: Float?, previous: Float?): Float? =
        if (last != null && now >= last && now - last in AdvisorySampleMs..MaxTrendGapMs &&
            current != null && previous != null) current - previous else null

    fun advisoryLight(headroom: Float?, temperature: Float?, rise: Float?): Boolean =
        validHeadroom(headroom)?.let { it >= .8f } == true ||
            temperature?.let { it.isFinite() && (it >= 39.5f ||
                (it >= 38.5f && rise != null && rise.isFinite() && rise >= .5f)) } == true

    fun advisoryRefreshDue(now: Long, last: Long?): Boolean =
        last == null || now < last || now - last >= AdvisorySampleMs

    private data class Snapshot(val pressure: Pressure, val budget: Budget)
    private var cachedAt = -1000L
    private var cached: Snapshot? = null
    private var advisoryAt: Long? = null
    private var headroom: Float? = null
    private var batteryCelsius: Float? = null
    private var batteryRiseCelsius: Float? = null
    fun refreshDue(now: Long, last: Long): Boolean = now < last || now - last >= 1000L

    /** Shared foreground and playback workers: same snapshot and hysteresis, no sensor thread.
     * Headroom can return NaN on unsupported devices; never retry it within the sample window. */
    @Synchronized private fun snapshot(context: Context): Snapshot {
        val now = android.os.SystemClock.elapsedRealtime()
        cached?.takeUnless { refreshDue(now, cachedAt) }?.let { return it }
        if (now < cachedAt || now - cachedAt > AdvisorySampleMs * 2) thermalRecovery.restartCooldown()
        val app = context.applicationContext
        val pm = app.getSystemService(PowerManager::class.java)
        val saver = runCatching { pm?.isPowerSaveMode }.getOrNull() == true
        val rawThermal = if (Build.VERSION.SDK_INT >= 29) runCatching {
            pm?.currentThermalStatus?.takeIf { it in 0..6 }
        }.getOrNull() else null
        if (advisoryRefreshDue(now, advisoryAt)) {
            headroom = if (Build.VERSION.SDK_INT >= 30) runCatching {
                validHeadroom(pm?.getThermalHeadroom(0))
            }.getOrNull() else null
            val nextTemp = runCatching {
                validBatteryCelsius(app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                    ?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE))
            }.getOrNull()
            batteryRiseCelsius = batteryRise(now, advisoryAt, nextTemp, batteryCelsius)
            batteryCelsius = nextTemp
            advisoryAt = now
        }
        val light = advisoryLight(headroom, batteryCelsius, batteryRiseCelsius)
        val thermal = thermalRecovery.update(maxOf(rawThermal ?: 0, if (light) 1 else 0), now)
        val pressure = Pressure(rawThermal, thermal, saver, headroom, batteryCelsius, batteryRiseCelsius, light)
        return Snapshot(pressure, policy(thermal, saver)).also { cached = it; cachedAt = now }
    }

    fun pressure(context: Context): Pressure = snapshot(context).pressure
    fun current(context: Context): Budget = snapshot(context).budget

    fun scanAllowed(playIntent: Boolean, ready: Boolean, budget: Budget): Boolean =
        playIntent && ready && budget.studioSearches > 0
}
