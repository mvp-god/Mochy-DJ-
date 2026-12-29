package com.mochyy.mochymusic.crossmix

/**
 * 3.5.9 A2: decides whether the current window of a track is good for one live DJ QORE intervention
 * (opening drop, accent drop or continuous FX). Pure and deterministic so it can be tested.
 *
 * Strict thresholds are used normally. After [missedStreak] eligible tracks went by without any
 * intervention the thresholds relax a little so effects and drops do not fade away over long sessions,
 * but calm tracks and vocal-dominant windows are still never forced.
 */
object QoreLiveWindowPolicy {
    data class Verdict(val ok: Boolean, val reason: String?)

    const val StrictVocalMax = .24f
    const val RelaxedVocalMax = .34f
    const val RelaxedVocalMean = .31f
    const val StrictEnergyMin = .45f
    const val RelaxedEnergyMin = .38f
    /** Hard cap: never more than this many creative interventions on one track, transition included. */
    const val MaxCreativePerTrack = 2

    fun evaluate(vocal: FloatArray, fromSec: Int, toSec: Int, energy: Float, missedStreak: Int): Verdict {
        if (fromSec < 0 || toSec < fromSec || toSec !in vocal.indices) return Verdict(false, "no_vocal_evidence")
        if (!energy.isFinite()) return Verdict(false, "no_energy_evidence")
        val relaxed = missedStreak >= 1
        var max = 0f
        var sum = 0f
        for (i in fromSec..toSec) {
            val v = vocal[i]
            if (!v.isFinite()) return Verdict(false, "no_vocal_evidence")
            if (v > max) max = v
            sum += v
        }
        val mean = sum / (toSec - fromSec + 1)
        val vocalOk = if (relaxed) max <= RelaxedVocalMax && mean <= RelaxedVocalMean else max <= StrictVocalMax
        if (!vocalOk) return Verdict(false, "vocal_window")
        val minEnergy = if (relaxed) RelaxedEnergyMin else StrictEnergyMin
        if (energy < minEnergy) return Verdict(false, "calm_track")
        return Verdict(true, null)
    }

    /** Window length (seconds) needed by an effect of the given real duration, including 1 s pre-roll, bounded 3..7 s. */
    fun windowSeconds(effectDurationMs: Long): Int = ((effectDurationMs + 999L) / 1000L).toInt().coerceIn(3, 8)

    /** Alternates live mid-song interventions between custom drops and continuous FX when both are enabled. */
    fun alternatePrefersDrop(
        dropAllowed: Boolean,
        fxAllowed: Boolean,
        dropCooldownElapsed: Boolean,
        nextIsDropTurn: Boolean,
    ): Boolean {
        if (!dropAllowed || !dropCooldownElapsed) return false
        if (!fxAllowed) return true
        return nextIsDropTurn
    }

    /** True when another creative intervention may still run on the current track (transition reserves the 2nd slot). */
    fun canAddCreativeIntervention(usedOnTrack: Int, isTransition: Boolean): Boolean =
        if (isTransition) usedOnTrack < MaxCreativePerTrack else usedOnTrack < MaxCreativePerTrack - 1
}
