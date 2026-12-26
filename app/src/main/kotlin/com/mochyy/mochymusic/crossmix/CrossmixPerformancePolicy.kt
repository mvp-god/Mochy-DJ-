package com.mochyy.mochymusic.crossmix

enum class CrossmixProfile {
    Original, Subtle, Performance;

    // Keep an explicit Performance pin dormant when the listener switches profiles.
    fun offers(style: CrossmixStyle, stunts: Boolean): Boolean =
        !style.isPerformance || (this == Performance && stunts)

    fun pinned(saved: String?, stunts: Boolean): CrossmixStyle? =
        CrossmixStyle.entries.firstOrNull { it.name == saved && offers(it, stunts) }

    fun allowsAutomatic(style: CrossmixStyle, stunts: Boolean): Boolean {
        if (!offers(style, stunts)) return false
        if (this == Performance && stunts && style.isDjProEligible) return true
        if (style.use == StyleUse.Flavour) return false
        if (!stunts && style.use != StyleUse.Everyday) return false
        return this != Subtle || style in gentle
    }

    companion object {
        private val gentle = setOf(
            CrossmixStyle.SilkBlend, CrossmixStyle.BassSwap, CrossmixStyle.FilterSweep,
            CrossmixStyle.HarmonicGlide, CrossmixStyle.EchoOut, CrossmixStyle.VocalHandoff,
            CrossmixStyle.FarAway, CrossmixStyle.Dampen,
        )

        fun from(saved: String?) = entries.firstOrNull { it.name == saved } ?: Original
    }
}

/** One entry per heard style, oldest first. A plan can inspect this list but never consumes a turn. */
class CrossmixPerformanceRotation {
    private val heard = linkedSetOf<CrossmixStyle>()

    @Synchronized fun record(style: CrossmixStyle) {
        heard.remove(style)
        heard.add(style)
    }

    @Synchronized fun snapshot(): List<CrossmixStyle> = heard.toList()
    @Synchronized fun clear() = heard.clear()
}

object CrossmixPerformancePolicy {
    private enum class Accent { Cymbal, Roll, Impact }

    private fun accent(style: CrossmixStyle?) = when (style) {
        CrossmixStyle.SignatureEchoDrop, CrossmixStyle.ReverseCymbal -> Accent.Cymbal
        CrossmixStyle.DrumRollRelease -> Accent.Roll
        CrossmixStyle.BeatLoopImpact -> Accent.Impact
        else -> null
    }

    /** Only compare the best feasible plan of each style. Exclude poor fits before applying
     * diversity so a missing style never forces a clash. Once all suitable IDs have played,
     * reuse the oldest eligible one. Scores break ties between previously unheard styles. */
    fun choose(scores: Map<CrossmixStyle, Float>, history: List<CrossmixStyle>, seed: Int): CrossmixStyle? {
        val best = scores.values.maxOrNull() ?: return null
        val last = history.lastOrNull()
        val eligible = scores.keys.filter { it != last && scores.getValue(it) >= best - 2.5f }
        val family = accent(last)
        val varied = if (family == null) eligible else eligible.filter { accent(it) != family }.ifEmpty { eligible }
        return varied.maxWithOrNull(
            compareBy<CrossmixStyle> { -history.indexOf(it) }
                .thenBy { scores.getValue(it) + jitter(seed, it) }
        )
    }

    // Deterministic tie-breaker for musically similar fits. Never draw from a timer or shared RNG.
    private fun jitter(seed: Int, style: CrossmixStyle): Float {
        val mixed = (seed xor (style.ordinal * 1_103_515_245)) * 16_807
        return (mixed ushr 24) / 1024f
    }
}
