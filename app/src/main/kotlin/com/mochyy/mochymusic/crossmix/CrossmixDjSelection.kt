package com.mochyy.mochymusic.crossmix

import kotlin.math.abs
import kotlin.math.min

/**
 * DJ Selection policy for Qore Live DJ (inspired by Quantm MixOrder GPL-3.0 scoring
 * concepts, implemented natively in Kotlin without SoundCloud or external dependencies).
 *
 * Defaults to [Mode.RESPECT_QUEUE]; opt-in [Mode.DJ_CHOOSES] ranks a bounded lookahead
 * window (3..5 candidates) using already-available [TrackAnalysis] without downloading
 * all candidates, modifying saved playlists, or overriding user-pinned "Play Next" items.
 */
internal object CrossmixDjSelection {
    const val MaxLookahead = 5

    enum class Mode {
        RESPECT_QUEUE,
        DJ_CHOOSES;

        companion object {
            fun from(saved: String?): Mode = entries.firstOrNull { it.name == saved } ?: RESPECT_QUEUE
        }
    }

    data class Candidate(
        val queueIndex: Int,
        val mediaId: String,
        val artistKey: String,
        val pinnedByUser: Boolean,
        val analysis: TrackAnalysis?,
    )

    data class Choice(
        val selectedIndex: Int,
        val score: Float,
        val reason: String,
    )

    fun chooseNext(
        mode: Mode,
        current: TrackAnalysis?,
        currentArtist: String,
        candidates: List<Candidate>,
        recentArtists: Set<String> = emptySet(),
        sessionEnergy: Float = 0.55f,
    ): Choice? {
        if (candidates.isEmpty()) return null
        val first = candidates.first()
        if (mode == Mode.RESPECT_QUEUE || first.pinnedByUser || candidates.size == 1) {
            return Choice(first.queueIndex, 0f, if (first.pinnedByUser) "pinned_by_user" else "queue_order")
        }
        val window = candidates.take(MaxLookahead)
        val scored = window.mapIndexed { order, candidate ->
            val s = scoreCandidate(current, currentArtist, candidate, order, recentArtists, sessionEnergy)
            candidate to s
        }
        val best = scored.maxWithOrNull(compareBy<Pair<Candidate, Float>> { it.second }.thenByDescending { -it.first.queueIndex })
            ?: return Choice(first.queueIndex, 0f, "queue_order")
        val reason = if (best.first.queueIndex == first.queueIndex) "queue_top_fit" else "dj_harmonic_flow"
        return Choice(best.first.queueIndex, best.second, reason)
    }

    internal fun scoreCandidate(
        current: TrackAnalysis?,
        currentArtist: String,
        candidate: Candidate,
        orderInQueue: Int,
        recentArtists: Set<String>,
        sessionEnergy: Float,
    ): Float {
        // Gentle queue-order preference so unknown candidates are never starved indefinitely.
        var score = -orderInQueue * 0.12f
        val inc = candidate.analysis
        val curBpm = current?.bpm
        val incBpm = inc?.bpm
        if (current != null && inc != null && curBpm != null && incBpm != null &&
            current.isBeatReliable && inc.isBeatReliable &&
            curBpm > 0f && incBpm > 0f
        ) {
            val ratio = bestTempoRatio(curBpm, incBpm)
            val pctDiff = abs(ratio - 1f)
            score += when {
                pctDiff <= 0.04f -> 2.4f
                pctDiff <= 0.08f -> 1.6f
                pctDiff <= 0.14f -> 0.7f
                else -> -0.5f
            }
        } else {
            // Neutral score for unanalyzed tracks so they remain eligible.
            score += 0.35f
        }
        if (current != null && inc != null && current.keyConfidence > 0.3f && inc.keyConfidence > 0.3f) {
            val dist = Harmony.camelotDistance(current.key, inc.key)
            score += when (dist) {
                0 -> 1.8f
                1 -> 1.5f
                2 -> 0.6f
                null -> 0f
                else -> -0.6f
            }
        }
        val energy = inc?.vibe?.energy ?: sessionEnergy
        val energyDiff = abs(energy - sessionEnergy)
        score += (1.0f - min(1.0f, energyDiff * 2f)) * 0.9f

        if (candidate.artistKey.isNotBlank() && candidate.artistKey.equals(currentArtist, ignoreCase = true)) {
            score -= 0.9f
        } else if (candidate.artistKey.isNotBlank() && candidate.artistKey in recentArtists) {
            score -= 0.4f
        } else {
            score += 0.3f
        }
        return score
    }

    /** Compares native, half-time, and double-time BPM ratios. */
    fun bestTempoRatio(bpmA: Float, bpmB: Float): Float {
        if (bpmA <= 0f || bpmB <= 0f) return 1f
        val direct = bpmB / bpmA
        val half = (bpmB * 0.5f) / bpmA
        val dbl = (bpmB * 2.0f) / bpmA
        return listOf(direct, half, dbl).minByOrNull { abs(it - 1f) } ?: direct
    }
}
