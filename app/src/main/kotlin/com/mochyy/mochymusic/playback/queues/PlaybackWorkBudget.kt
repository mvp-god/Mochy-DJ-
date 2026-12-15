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

    private fun prefs(context: Context) = context.getSharedPreferences("mochi_energy", Context.MODE_PRIVATE)
    fun extraSaver(context: Context): Boolean = prefs(context).getBoolean("extraSaver", false)
    fun setExtraSaver(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("extraSaver",enabled).apply()
    }
    data class Status(val thermal: Int?, val systemSaver: Boolean, val extraSaver: Boolean, val budget: Budget)
    fun status(context: Context): Status {
        val pm = context.getSystemService(PowerManager::class.java)
        val saver = pm?.isPowerSaveMode == true
        val thermal = if (Build.VERSION.SDK_INT >= 29) pm?.currentThermalStatus else null
        val extra = extraSaver(context)
        return Status(thermal,saver,extra,policy(thermal ?: 0,saver || extra))
    }
    fun current(context: Context): Budget = status(context).budget

    fun scanAllowed(playIntent: Boolean, ready: Boolean, budget: Budget): Boolean =
        playIntent && ready && budget.studioSearches > 0
}
