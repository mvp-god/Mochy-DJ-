package com.mochyy.mochymusic.utils

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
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

/** A single user-requested measurement. No background polling, network, or persistent telemetry. */
internal object QoreDeviceDiagnostics {
    suspend fun capture(context: Context, requestedMs: Long = 1_000L): QoreDiagnosticSnapshot = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val initialTemperature = runCatching {
            app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                ?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
                ?.let(QoreDiagnosticMath::batteryCelsius)
        }.getOrNull()
        val clockStart = SystemClock.elapsedRealtime()
        val cpuStart = Process.getElapsedCpuTime()
        delay(QoreDiagnosticMath.boundedSampleMs(requestedMs))
        val cpuEnd = Process.getElapsedCpuTime()
        val sampleMs = SystemClock.elapsedRealtime() - clockStart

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
        )
    }
}
