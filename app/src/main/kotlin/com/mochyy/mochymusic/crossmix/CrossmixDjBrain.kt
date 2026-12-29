package com.mochyy.mochymusic.crossmix

import kotlin.math.abs

/**
 * Single session controller and policy for Qore Live DJ (Performance profile).
 * Owns immutable per-pair plans, deterministic recipe/family rotation, session
 * energy flow, and explicit audible-FX consumption without creating another
 * audio service or player.
 */
enum class DjSessionPhase {
    OFF,
    READY,
    SELECT,
    PREPARE,
    ARMED,
    BUILD,
    RELEASE,
    DROP,
    TAIL,
    SETTLE,
    CANCEL,
    RECOVER,
}

enum class MergeFxFamily(val label: String, val requiresBeatGrid: Boolean) {
    ECHO_RELEASE("Echo Release", false),
    RISER_IMPACT("Riser & Impact", false),
    DRUM_ROLL("Drum Roll & Release", true),
    FILTER_BASS_SWAP("Filter & Bass Swap", true),
    ATMOSPHERIC_WASH("Atmospheric Wash", false),
    LOOP_ROLL("Loop Roll & Impact", true),
    DOUBLE_DROP("Tease & Double Drop", true),
    CLASSIC_FX("Classic DJ FX", false);

    companion object {
        fun of(style: CrossmixStyle): MergeFxFamily = when (style) {
            CrossmixStyle.SignatureEchoDrop, CrossmixStyle.EchoOut, CrossmixStyle.DubThrow, CrossmixStyle.VocalHandoff -> ECHO_RELEASE
            CrossmixStyle.ReverseCymbal, CrossmixStyle.RiserBuild, CrossmixStyle.ThunderDrop, CrossmixStyle.Downlifter -> RISER_IMPACT
            CrossmixStyle.DrumRollRelease -> DRUM_ROLL
            CrossmixStyle.ClubSweep, CrossmixStyle.BassSwap, CrossmixStyle.FilterSweep, CrossmixStyle.HarmonicGlide, CrossmixStyle.HighPassLift -> FILTER_BASS_SWAP
            CrossmixStyle.AtmosphericDrop, CrossmixStyle.ReverbWash, CrossmixStyle.FarAway, CrossmixStyle.Dampen,
            CrossmixStyle.PhaserGlide, CrossmixStyle.SpatialOrbit, CrossmixStyle.BreakdownBridge -> ATMOSPHERIC_WASH
            CrossmixStyle.BeatLoopImpact, CrossmixStyle.LoopRoll, CrossmixStyle.StutterGate, CrossmixStyle.GateFade -> LOOP_ROLL
            CrossmixStyle.DropCut -> DOUBLE_DROP
            else -> CLASSIC_FX
        }
    }
}

/** Immutable snapshot of a planned Qore Live DJ transition for one exact track pair. */
data class DjTransitionPlan(
    val pairId: String,
    val transportEpoch: Long,
    val seed: Int,
    val style: CrossmixStyle,
    val family: MergeFxFamily,
    val beatMatched: Boolean,
    val measuredOutBpm: Float?,
    val measuredInBpm: Float?,
    val targetPeakTempo: Float,
    val fallbackReason: String? = null,
)

/** Compact diagnostic state exposed to DJ Live Monitor and on-demand Bug Reporter. */
data class DjLiveMonitorState(
    val phase: DjSessionPhase = DjSessionPhase.OFF,
    val activeStyle: CrossmixStyle? = null,
    val activeFamily: MergeFxFamily? = null,
    val lastHeardFamily: MergeFxFamily? = null,
    val outBpm: Float? = null,
    val inBpm: Float? = null,
    val beatMatched: Boolean = false,
    val wetRendered: Boolean = false,
    val tempoPeak: Float = 1f,
    val fallbackReason: String? = null,
    val sessionTransitions: Int = 0,
)

internal class CrossmixDjBrain {
    @Volatile private var phase: DjSessionPhase = DjSessionPhase.OFF
    @Volatile private var currentPlan: DjTransitionPlan? = null
    @Volatile private var lastHeardFamily: MergeFxFamily? = null
    @Volatile private var lastFallbackReason: String? = null
    @Volatile private var wetEvidenced: Boolean = false
    @Volatile private var sessionTransitions: Int = 0
    private val heardFamilies = ArrayDeque<MergeFxFamily>()
    private val energyHistory = ArrayDeque<Float>()

    @Synchronized fun activate() {
        if (phase == DjSessionPhase.OFF) phase = DjSessionPhase.READY
    }

    @Synchronized fun deactivate() {
        phase = DjSessionPhase.OFF
        currentPlan = null
        wetEvidenced = false
        lastFallbackReason = null
    }

    @Synchronized fun resetSession() {
        heardFamilies.clear()
        energyHistory.clear()
        lastHeardFamily = null
        currentPlan = null
        wetEvidenced = false
        lastFallbackReason = null
        sessionTransitions = 0
        if (phase != DjSessionPhase.OFF) phase = DjSessionPhase.READY
    }

    @Synchronized fun transitionTo(next: DjSessionPhase, fallbackReason: String? = null) {
        phase = next
        if (fallbackReason != null) lastFallbackReason = fallbackReason
        if (next == DjSessionPhase.CANCEL || next == DjSessionPhase.RECOVER) {
            currentPlan = null
            wetEvidenced = false
        }
    }

    @Synchronized fun armPlan(plan: DjTransitionPlan) {
        currentPlan = plan
        wetEvidenced = false
        lastFallbackReason = plan.fallbackReason
        phase = DjSessionPhase.ARMED
    }

    /** Only genuine audible wet/FX PCM evidence marks a recipe as heard and rotates the family. */
    @Synchronized fun markAudibleFxRendered(pairId: String, epoch: Long, outEnergy: Float? = null): Boolean {
        val active = currentPlan ?: return false
        if (active.pairId != pairId || active.transportEpoch != epoch || wetEvidenced) return false
        wetEvidenced = true
        lastHeardFamily = active.family
        heardFamilies.remove(active.family)
        heardFamilies.addLast(active.family)
        while (heardFamilies.size > 12) heardFamilies.removeFirst()
        if (outEnergy != null && outEnergy.isFinite()) {
            energyHistory.addLast(outEnergy.coerceIn(0f, 1f))
            while (energyHistory.size > 8) energyHistory.removeFirst()
        }
        sessionTransitions++
        return true
    }

    @Synchronized fun familyHistory(): List<MergeFxFamily> = heardFamilies.toList()

    @Synchronized fun sessionEnergy(): Float =
        if (energyHistory.isEmpty()) 0.55f else energyHistory.average().toFloat()

    @Synchronized fun monitorState(): DjLiveMonitorState {
        val plan = currentPlan
        return DjLiveMonitorState(
            phase = phase,
            activeStyle = plan?.style,
            activeFamily = plan?.family,
            lastHeardFamily = lastHeardFamily,
            outBpm = plan?.measuredOutBpm,
            inBpm = plan?.measuredInBpm,
            beatMatched = plan?.beatMatched == true,
            wetRendered = wetEvidenced,
            tempoPeak = plan?.targetPeakTempo ?: 1f,
            fallbackReason = lastFallbackReason,
            sessionTransitions = sessionTransitions,
        )
    }

    companion object {
        /**
         * Chooses the best expressive recipe style with bag-without-replacement family/style
         * rotation, local DJ Taste bias, and deterministic tie-breaking.
         */
        fun chooseExpressive(
            scores: Map<CrossmixStyle, Float>,
            heardStyles: List<CrossmixStyle>,
            heardFamilies: List<MergeFxFamily>,
            tasteBias: (MergeFxFamily) -> Float = { 0f },
            seed: Int,
        ): CrossmixStyle? {
            if (scores.isEmpty()) return null
            val expressive = scores.filterKeys { it.isDjProEligible }.ifEmpty { scores }
            val recentFamilies = heardFamilies.takeLast(4).toSet()
            val recentStyles = heardStyles.takeLast(3).toSet()
            val adjusted = expressive.mapValues { (style, score) ->
                val family = MergeFxFamily.of(style)
                val bias = tasteBias(family).coerceIn(-1.5f, 1.5f)
                val freshFamilyBonus = if (family !in recentFamilies && expressive.size > 1) 1.2f else 0f
                val freshCatalogBonus = if (heardStyles.size >= 6 && style !in heardStyles) 3.0f else 0f
                val lastFamilyPenalty = if (heardFamilies.lastOrNull() == family && expressive.size > 1) -2.4f else 0f
                val recentStylePenalty = when {
                    heardStyles.lastOrNull() == style && expressive.size > 1 -> -3.5f
                    style in recentStyles && expressive.size > 2 -> -1.4f
                    else -> 0f
                }
                score + bias + freshFamilyBonus + freshCatalogBonus + lastFamilyPenalty + recentStylePenalty
            }
            val best = adjusted.values.maxOrNull() ?: return null
            val pool = adjusted.filterValues { it >= best - 2.5f }.keys
            val lastFamily = heardFamilies.lastOrNull()
            val varied = pool.filter { MergeFxFamily.of(it) != lastFamily }.ifEmpty { pool }
            return varied.maxWithOrNull(
                compareBy<CrossmixStyle> { -heardStyles.indexOf(it) }
                    .thenBy { adjusted.getValue(it) + deterministicJitter(seed, it) },
            )
        }

        /**
         * Computes a musical brief peak tempo ramp (1.0..1.6x) only when beatgrid is reliable,
         * passage is instrumental/low-vocal, energy supports lift, and speed scaling is allowed.
         */
        fun briefTempoPeak(
            beatReliable: Boolean,
            speedAllowed: Boolean,
            vocalLoad: Float,
            energy: Float,
            style: CrossmixStyle,
        ): Float {
            if (!beatReliable || !speedAllowed || vocalLoad > 0.30f) return 1f
            return when (style) {
                CrossmixStyle.DrumRollRelease, CrossmixStyle.BeatLoopImpact, CrossmixStyle.LoopRoll ->
                    if (energy >= 0.55f) 1.55f else 1.25f
                CrossmixStyle.ReverseCymbal, CrossmixStyle.ClubSweep, CrossmixStyle.RiserBuild, CrossmixStyle.ThunderDrop ->
                    if (energy >= 0.65f) 1.50f else 1.15f
                else -> 1f
            }
        }

        /** Safe non-beat expressive style rotating without immediate repeats when BPM is unknown or incompatible (>18% apart). */
        fun nonBeatExpressiveStyle(
            alwaysMix: Boolean,
            heardStyles: List<CrossmixStyle>,
            energyDelta: Float,
        ): CrossmixStyle {
            val candidates = if (alwaysMix) {
                listOf(
                    CrossmixStyle.ReverbWash,
                    CrossmixStyle.FilterSweep,
                    CrossmixStyle.Downlifter,
                    CrossmixStyle.AtmosphericDrop,
                    CrossmixStyle.SpatialOrbit,
                )
            } else {
                listOf(
                    CrossmixStyle.EchoOut,
                    CrossmixStyle.ReverbWash,
                    CrossmixStyle.RiserBuild,
                    CrossmixStyle.Backspin,
                    CrossmixStyle.TapeStop,
                    CrossmixStyle.DubThrow,
                    CrossmixStyle.RewindWash,
                )
            }
            val preferred = when {
                energyDelta >= 0.18f && !alwaysMix -> CrossmixStyle.RiserBuild
                abs(energyDelta) < 0.12f -> if (alwaysMix) CrossmixStyle.ReverbWash else CrossmixStyle.EchoOut
                else -> candidates.first()
            }
            val recent = heardStyles.takeLast(4).toSet()
            return if (preferred in recent) {
                candidates.firstOrNull { it !in recent }
                    ?: candidates.firstOrNull { it != heardStyles.lastOrNull() }
                    ?: preferred
            } else preferred
        }

        /** A single independent creative phrase during a song. Never request a
         * quantized roll without a measured local grid, or repeat the last/planned family. */
        fun idleCreativeStyle(energy: Float, gridReliable: Boolean, last: MergeFxFamily?,
                              planned: MergeFxFamily?, seed: Int, relaxed: Boolean = false): CrossmixStyle? {
            val minEnergy = if (relaxed) QoreLiveWindowPolicy.RelaxedEnergyMin else QoreLiveWindowPolicy.StrictEnergyMin
            if (!energy.isFinite() || energy < minEnergy) return null
            val candidates = listOf(CrossmixStyle.FilterSweep, CrossmixStyle.EchoOut,
                CrossmixStyle.Backspin, CrossmixStyle.LoopRoll).filter {
                (it != CrossmixStyle.LoopRoll || gridReliable) &&
                    MergeFxFamily.of(it) != last && MergeFxFamily.of(it) != planned &&
                    (energy >= .63f || it == CrossmixStyle.FilterSweep || it == CrossmixStyle.EchoOut)
            }
            return candidates.getOrNull(Math.floorMod(seed, candidates.size.coerceAtLeast(1)))
        }

        private fun deterministicJitter(seed: Int, style: CrossmixStyle): Float {
            val mixed = (seed xor (style.ordinal * 1_103_515_245)) * 16_807
            return (mixed ushr 24) / 1024f
        }
    }
}
