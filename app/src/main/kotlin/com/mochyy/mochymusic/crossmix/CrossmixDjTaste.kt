package com.mochyy.mochymusic.crossmix

/**
 * Local, privacy-preserving DJ Taste memory for Qore Live DJ.
 * Records ONLY explicit user feedback (like/dislike) on heard Merge FX families.
 * Never infers dislike from skips/seeks, never sends data externally, and can be
 * reset completely at any time.
 */
internal class CrossmixDjTaste(serialized: String? = null) {
    private val scores = mutableMapOf<MergeFxFamily, Int>()

    init {
        serialized?.split(';')?.forEach { entry ->
            val parts = entry.split('=')
            if (parts.size == 2) {
                val family = MergeFxFamily.entries.firstOrNull { it.name == parts[0] }
                val value = parts[1].toIntOrNull()
                if (family != null && value != null) {
                    scores[family] = value.coerceIn(-MaxWeight, MaxWeight)
                }
            }
        }
    }

    @Synchronized fun recordFeedback(family: MergeFxFamily, liked: Boolean) {
        val current = scores[family] ?: 0
        scores[family] = (current + if (liked) 1 else -1).coerceIn(-MaxWeight, MaxWeight)
    }

    /** Bounded bias in [-1.2, +1.2] so taste guides without forcing one repetitive recipe. */
    @Synchronized fun biasFor(family: MergeFxFamily): Float {
        val raw = scores[family] ?: 0
        return (raw.toFloat() / MaxWeight) * 1.2f
    }

    @Synchronized fun totalVotes(): Int = scores.values.sumOf { kotlin.math.abs(it) }

    @Synchronized fun serialize(): String =
        scores.entries.filter { it.value != 0 }.joinToString(";") { "${it.key.name}=${it.value}" }

    @Synchronized fun reset() {
        scores.clear()
    }

    companion object {
        const val MaxWeight = 6
    }
}
