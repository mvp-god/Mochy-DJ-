package com.mochyy.mochymusic.utils

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.Window
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal data class QoreDiagnosticSnapshot(
    val sampleMs: Long,
    val mainProcessCpuPercent: Double?,
    val mainProcessPssKiB: Long?,
    val availableRamBytes: Long?,
    val lowMemory: Boolean?,
    val thermalStatus: Int?,
    val powerSaver: Boolean?,
    val batteryPercent: Int?,
    val batteryCelsius: Double?,
    val batteryCurrentMa: Double?,
    val initialBatteryCelsius: Double? = null,
    val hardwareAverageCurrentMa: Double? = null,
    val screenInteractive: Boolean? = null,
    val windowFrames: QoreFrameTimingSnapshot? = null,
)

/** Unit conversions intentionally keep unavailable data distinct from genuine zero. */
internal object QoreDiagnosticMath {
    fun cpuPercent(beforeMs: Long, afterMs: Long, elapsedMs: Long): Double? =
        if (beforeMs >= 0 && afterMs >= beforeMs && elapsedMs > 0)
            (afterMs - beforeMs).toDouble() * 100.0 / elapsedMs else null

    fun batteryPercent(level: Int, scale: Int): Int? =
        if (scale > 0 && level in 0..scale) ((level.toLong() * 100L) / scale).toInt() else null

    fun batteryCelsius(tenths: Int): Double? =
        tenths.takeUnless { it == Int.MIN_VALUE }?.div(10.0)

    fun batteryCurrentMa(microamps: Int): Double? =
        microamps.takeUnless { it == Int.MIN_VALUE }?.div(1_000.0)

    fun thermalStatus(status: Int): Int? = status.takeIf { it in 0..6 }

    fun boundedSampleMs(requested: Long): Long = requested.coerceIn(1_000L, 60_000L)
}

/** These are delivered UI Window frames, never video FPS or decoder drops. */
internal data class QoreFrameTimingSnapshot(
    val measuredFrames: Long, val framesWithDeadline: Long, val lateFrames: Long,
    val longestFrameMs: Double?, val missedCallbacks: Long,
)

internal class QoreFrameTimingCounter {
    private var frames = 0L
    private var deadlines = 0L
    private var late = 0L
    private var longest = 0L
    private var missed = 0L

    @Synchronized fun record(totalNanos: Long, deadlineNanos: Long, droppedCallbacks: Int, firstDraw: Boolean) {
        missed += droppedCallbacks.coerceAtLeast(0)
        if (firstDraw || totalNanos < 0L) return
        frames++
        longest = maxOf(longest, totalNanos)
        if (deadlineNanos > 0L) {
            deadlines++
            if (totalNanos >= deadlineNanos) late++
        }
    }

    @Synchronized fun snapshot() = QoreFrameTimingSnapshot(
        frames, deadlines, late, longest.takeIf { frames > 0L }?.div(1_000_000.0), missed,
    )
}

private class QoreWindowFrameSample(
    val window: Window,
    val listener: Window.OnFrameMetricsAvailableListener,
    val counter: QoreFrameTimingCounter,
)

/** A single user-requested measurement. No background polling, network, or persistent telemetry. */
internal object QoreDeviceDiagnostics {
    private fun activityOf(context: Context): Activity? {
        var current = context
        while (current is ContextWrapper) {
            if (current is Activity) return current
            val base = current.baseContext
            if (base === current) break
            current = base
        }
        return null
    }

    private fun startWindowSample(context: Context): QoreWindowFrameSample? {
        if (Build.VERSION.SDK_INT < 24) return null
        val window = activityOf(context)?.window ?: return null
        val counter = QoreFrameTimingCounter()
        val listener = Window.OnFrameMetricsAvailableListener { _, metrics, dropped ->
            counter.record(
                metrics.getMetric(FrameMetrics.TOTAL_DURATION),
                if (Build.VERSION.SDK_INT >= 31) metrics.getMetric(FrameMetrics.DEADLINE) else -1L,
                dropped, metrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1L,
            )
        }
        return runCatching {
            window.addOnFrameMetricsAvailableListener(listener, Handler(Looper.getMainLooper()))
            QoreWindowFrameSample(window, listener, counter)
        }.getOrNull()
    }

    suspend fun capture(context: Context, requestedMs: Long = 1_000L): QoreDiagnosticSnapshot = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val initialTemperature = runCatching {
            app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                ?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
                ?.let(QoreDiagnosticMath::batteryCelsius)
        }.getOrNull()
        var windowSample: QoreWindowFrameSample? = null
        var frameTiming: QoreFrameTimingSnapshot? = null
        // Only the explicit diagnostic sample listens for frame timings. Always detach, even
        // if the settings screen closes mid-measurement; aggregate fixed counters only.
        val clockStart = SystemClock.elapsedRealtime()
        val cpuStart = Process.getElapsedCpuTime()
        val cpuEnd: Long
        val sampleMs: Long
        try {
            withContext(Dispatchers.Main.immediate) { windowSample = startWindowSample(context) }
            delay(QoreDiagnosticMath.boundedSampleMs(requestedMs))
            cpuEnd = Process.getElapsedCpuTime()
            sampleMs = SystemClock.elapsedRealtime() - clockStart
        } finally {
            withContext(NonCancellable + Dispatchers.Main.immediate) {
                windowSample?.let {
                    runCatching { it.window.removeOnFrameMetricsAvailableListener(it.listener) }
                    frameTiming = it.counter.snapshot()
                }
            }
        }

        val power = app.getSystemService(PowerManager::class.java)
        val thermal = if (Build.VERSION.SDK_INT >= 29) runCatching {
            power?.currentThermalStatus?.let(QoreDiagnosticMath::thermalStatus)
        }.getOrNull() else null
        val saver = runCatching { power?.isPowerSaveMode }.getOrNull()

        val memory = runCatching {
            app.getSystemService(ActivityManager::class.java)?.let { manager ->
                ActivityManager.MemoryInfo().also { manager.getMemoryInfo(it) }
            }
        }.getOrNull()
        val pss = runCatching { Debug.getPss().takeIf { it > 0L } }.getOrNull()
        val battery = runCatching {
            app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val percent = battery?.let {
            QoreDiagnosticMath.batteryPercent(
                it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1),
                it.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            )
        }
        val temperature = battery?.let {
            QoreDiagnosticMath.batteryCelsius(it.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE))
        }
        val current = runCatching {
            app.getSystemService(BatteryManager::class.java)?.getIntProperty(
                BatteryManager.BATTERY_PROPERTY_CURRENT_NOW
            )?.let(QoreDiagnosticMath::batteryCurrentMa)
        }.getOrNull()

        QoreDiagnosticSnapshot(
            sampleMs = sampleMs,
            mainProcessCpuPercent = QoreDiagnosticMath.cpuPercent(cpuStart, cpuEnd, sampleMs),
            mainProcessPssKiB = pss,
            availableRamBytes = memory?.availMem?.takeIf { it >= 0L },
            lowMemory = memory?.lowMemory,
            thermalStatus = thermal,
            powerSaver = saver,
            batteryPercent = percent,
            batteryCelsius = temperature,
            batteryCurrentMa = current,
            initialBatteryCelsius = initialTemperature,
            hardwareAverageCurrentMa = runCatching {
                app.getSystemService(BatteryManager::class.java)?.getIntProperty(
                    BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE
                )?.let(QoreDiagnosticMath::batteryCurrentMa)
            }.getOrNull(),
            screenInteractive = runCatching { power?.isInteractive }.getOrNull(),
            windowFrames = frameTiming,
        )
    }
}
