package com.mochyy.mochymusic.playback.audio

/** Timing only. All actual access stays in the normal authorized source stack. */
internal object HiFiPreloadPolicy {
    const val NormalArmLeadMs = 9_000.0
    const val ExternalArmLeadMs = 25_000.0
    const val PlaylistPreloadUs = 3_000_000L

    fun allowExtraWork(extraBudget: Boolean, offline: Boolean, dataSaver: Boolean, metered: Boolean): Boolean =
        extraBudget && !offline && !dataSaver && !metered

    fun armLeadMs(externalFirst: Boolean, extraAllowed: Boolean, custom: Boolean): Double =
        if (externalFirst && extraAllowed && !custom) ExternalArmLeadMs else NormalArmLeadMs

    fun playlistPreloadUs(externalFirst: Boolean, extraAllowed: Boolean, playIntent: Boolean,
                          transitionActive: Boolean, repeatOne: Boolean): Long =
        if (externalFirst && extraAllowed && playIntent && !transitionActive && !repeatOne) PlaylistPreloadUs else 0L
}
