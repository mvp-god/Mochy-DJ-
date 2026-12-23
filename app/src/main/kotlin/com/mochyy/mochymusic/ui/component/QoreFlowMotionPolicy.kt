package com.mochyy.mochymusic.ui.component

/** The decorative waveform/sweep cadence, independent from position accuracy or display rate. */
internal object QoreFlowMotionPolicy {
    // Round up to a whole millisecond to stay below 30/60 updates per second.
    const val BalancedIntervalMs = 34L
    const val ImmersiveIntervalMs = 17L

    /** Zero means no scheduled decorative work. The actual fill still follows playback. */
    fun intervalMs(visible: Boolean, motion: Boolean, economy: Boolean, immersive: Boolean): Long =
        when {
            !visible || !motion || economy -> 0L
            immersive -> ImmersiveIntervalMs
            else -> BalancedIntervalMs
        }
}
