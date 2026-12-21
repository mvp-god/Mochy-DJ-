package com.mochyy.mochymusic.ui.theme

import android.content.Context
import android.os.Build
import android.view.Window
import android.view.WindowManager
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlin.math.abs

internal val QoreDisplayModeKey = stringPreferencesKey("hiqore_adaptive_display_mode")

internal enum class QoreDisplayMode { AUTO, MAX, BALANCED, ECONOMY, SYSTEM }

internal object QoreDisplayPolicy {
    const val InteractionHoldMs = 1_200L

    fun mode(saved: String, legacyHigh: Boolean): QoreDisplayMode = when (saved) {
        "auto" -> QoreDisplayMode.AUTO
        "max" -> QoreDisplayMode.MAX
        "balanced" -> QoreDisplayMode.BALANCED
        "economy" -> QoreDisplayMode.ECONOMY
        "system" -> QoreDisplayMode.SYSTEM
        else -> if (legacyHigh) QoreDisplayMode.AUTO else QoreDisplayMode.BALANCED
    }

    fun validRates(rates: FloatArray): List<Float> =
        rates.filter { it.isFinite() && it > 0f }.distinct().sorted()

    fun nearest(rates: List<Float>, wanted: Float): Float =
        rates.minByOrNull { abs(it - wanted) } ?: 0f

    fun request(
        mode: QoreDisplayMode, foreground: Boolean, interacting: Boolean, playerVisible: Boolean,
        thermal: Int, saver: Boolean, visualEconomy: Boolean, arr: Boolean, rates: FloatArray,
    ): Float {
        if (!foreground) return 0f
        val valid = validRates(rates)
        if (valid.isEmpty()) return 0f
        val balanced = nearest(valid, 60f)
        val economical = valid.filter { it in 30f..60f }.minOrNull() ?: balanced
        val active = interacting || playerVisible
        if (saver || visualEconomy || thermal >= 2) return if (active) balanced else economical
        if (thermal == 1) return balanced
        return when (mode) {
            QoreDisplayMode.AUTO -> when {
                interacting -> valid.last()
                playerVisible -> balanced
                arr -> economical
                else -> balanced
            }
            QoreDisplayMode.MAX -> valid.last()
            QoreDisplayMode.BALANCED -> balanced
            QoreDisplayMode.ECONOMY -> if (active) balanced else economical
            QoreDisplayMode.SYSTEM -> 0f
        }
    }

    fun remainingInteraction(now: Long, last: Long): Long =
        if (last < 0L || now < last) 0L else (InteractionHoldMs - (now - last)).coerceAtLeast(0L)
}

internal data class QoreDisplaySnapshot(val mode: QoreDisplayMode?, val requestedHz: Float?, val effectiveHz: Float?, val arr: Boolean?)

/** Foreground window hints, not a global setting, hardware refresh guarantee or independent frame loop. */
internal object QoreDisplayRuntime {
    @Volatile private var last = QoreDisplaySnapshot(null, null, null, null)

    @Suppress("DEPRECATION")
    fun apply(window: Window, mode: QoreDisplayMode, foreground: Boolean,
              interacting: Boolean, playerVisible: Boolean, thermal: Int, saver: Boolean, visualEconomy: Boolean) {
        runCatching {
            val display = window.decorView.display ?: window.windowManager.defaultDisplay
            val current = display.mode
            val sameSize = display.supportedModes.filter {
                it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight
            }
            val arr = if (Build.VERSION.SDK_INT >= 36) display.hasArrSupport() else false
            val rates = if (arr) sameSize.map { it.refreshRate }.toFloatArray() + display.supportedRefreshRates
                else sameSize.map { it.refreshRate }.toFloatArray()
            val rate = QoreDisplayPolicy.request(mode, foreground, interacting, playerVisible,
                thermal, saver, visualEconomy, arr, rates)
            val desiredMode = if (Build.VERSION.SDK_INT < 34 && rate > 0f)
                sameSize.minByOrNull { abs(it.refreshRate - rate) }?.modeId ?: 0 else 0
            val desiredRate = if (desiredMode == 0) rate else 0f
            val attrs = window.attributes
            if (attrs.preferredDisplayModeId != desiredMode || attrs.preferredRefreshRate != desiredRate) {
                attrs.preferredDisplayModeId = desiredMode
                attrs.preferredRefreshRate = desiredRate
                window.attributes = attrs
            }
            last = QoreDisplaySnapshot(mode, rate, display.refreshRate, arr)
        }
    }

    fun clear(window: Window) {
        val attrs = window.attributes
        if (attrs.preferredDisplayModeId != 0 || attrs.preferredRefreshRate != 0f) {
            attrs.preferredDisplayModeId = 0
            attrs.preferredRefreshRate = 0f
            window.attributes = attrs
        }
        last = last.copy(requestedHz = 0f)
    }

    @Suppress("DEPRECATION")
    fun snapshot(context: Context): QoreDisplaySnapshot {
        val display = runCatching { context.getSystemService(WindowManager::class.java)?.defaultDisplay }.getOrNull()
        return last.copy(
            effectiveHz = display?.refreshRate?.takeIf { it.isFinite() && it > 0f },
            arr = if (Build.VERSION.SDK_INT >= 36) runCatching { display?.hasArrSupport() }.getOrNull() else false,
        )
    }
}
