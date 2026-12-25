package com.mochyy.mochymusic.playback.dj

import com.mochyy.mochymusic.crossmix.CrossmixProfile

/**
 * Objective B1: Temporary session-only Clock Only policy while Qore Live DJ
 * (Performance profile) is active.
 *
 * - Lyra enabled + Performance -> ONLY Fish hour announcements (after audible FX).
 * - Lyra disabled + Performance -> Complete Lyra silence.
 * - Never overwrites user preferences; exiting Performance immediately restores
 *   the listener's normal Lyra experience.
 */
internal object FmClockOnlyPolicy {
    fun isClockOnlyActive(profile: CrossmixProfile, lyraEnabled: Boolean): Boolean =
        profile == CrossmixProfile.Performance && lyraEnabled

    fun allowsIntervention(
        kind: FmIntervention,
        profile: CrossmixProfile,
        lyraEnabled: Boolean,
    ): Boolean {
        if (!lyraEnabled) return false
        return if (profile == CrossmixProfile.Performance) {
            kind == FmIntervention.HOUR
        } else {
            true
        }
    }

    fun allowsAutomaticReply(profile: CrossmixProfile): Boolean =
        profile != CrossmixProfile.Performance

    fun allowsResumeAnnouncement(profile: CrossmixProfile): Boolean =
        profile != CrossmixProfile.Performance

    fun filterReady(
        ready: Set<FmIntervention>,
        profile: CrossmixProfile,
        lyraEnabled: Boolean,
    ): MutableSet<FmIntervention> =
        ready.filter { allowsIntervention(it, profile, lyraEnabled) }.toMutableSet()
}
