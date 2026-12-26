package com.mochyy.mochymusic.playback.dj

import com.mochyy.mochymusic.crossmix.CrossmixProfile

/**
 * Objective B1: Temporary session-only Clock Only policy while Qore Live DJ
 * (Performance profile) is active.
 *
 * - Lyra enabled + Performance -> ONLY Fish hour announcements, including during transitions.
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

    /** A natural musical handoff is not a route/focus/transport prohibition. */
    fun effectiveBlock(liveClock: Boolean, blocked: String?): String? =
        if (liveClock && blocked == "Esperando transición") null else blocked

    fun preservesNaturalHandoff(activeClock: Boolean, liveClock: Boolean, incomingMediaId: String?, discardReplies: Boolean): Boolean =
        activeClock && liveClock && !incomingMediaId.isNullOrBlank() && !discardReplies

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

/** Main-thread session shared by reply admission, scheduling and the voice output callbacks. */
internal class FmVoiceSession(private val replies: LyraReplyQueue) {
    var live = false
        private set
    val profile get() = if (live) CrossmixProfile.Performance else CrossmixProfile.Original

    fun setLive(active: Boolean, invalidate: () -> Unit) {
        if (live == active) return
        live = active
        replies.clear()
        invalidate()
    }

    fun offer(text: String, now: Long): Boolean =
        FmClockOnlyPolicy.allowsAutomaticReply(profile) && replies.offer(text, now)

    fun permits(plan: List<FmIntervention>, enabled: Boolean, clockEnabled: Boolean, fxBusy: Boolean): Boolean {
        if (plan.isEmpty()) return false
        val allAllowed = plan.all {
            FmClockOnlyPolicy.allowsIntervention(it, profile, enabled) &&
                (it != FmIntervention.HOUR || clockEnabled)
        }
        if (!allAllowed) return false
        // P06-A02: In DJ QORE (Clock Only), scheduled HOUR must NEVER be postponed by liveFxBusy.
        if (live && plan.all { it == FmIntervention.HOUR }) return true
        return !live || !fxBusy
    }
}
