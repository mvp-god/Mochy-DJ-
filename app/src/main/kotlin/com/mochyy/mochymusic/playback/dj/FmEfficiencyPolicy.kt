package com.mochyy.mochymusic.playback.dj

/** Only defer work which has no active speech or pending volume restoration.
 * Active playback keeps the existing FM cadence. Both delays stay within HourSchedule's delta bound.
 */
internal object FmEfficiencyPolicy {
    const val ActiveTickMs = 250L
    const val IdleTickMs = 1000L
    const val ContextCheckMs = 1000L

    fun tickIntervalMs(enabled: Boolean, playIntent: Boolean, speechActive: Boolean, volumePending: Boolean): Long =
        if (speechActive || volumePending || (enabled && playIntent)) ActiveTickMs else IdleTickMs

    fun contextCheckDue(now: Long, lastCheck: Long, sameTracks: Boolean): Boolean =
        !sameTracks || now < lastCheck || now - lastCheck >= ContextCheckMs
}
