package com.mochyy.mochymusic.crossmix

/**
 * Eight high-level composite DJ QORE recipes mapped onto real CrossmixStyle DSP chains.
 * Used for variety rotation, monitor reporting, and variation selection (e.g. Scratch Break).
 */
enum class QoreDjRecipe(val label: String) {
    CLUB_LIFT("Club Lift"),
    ECHO_RELEASE("Echo Release"),
    VINYL_SWITCH("Vinyl Switch"),
    SCRATCH_BREAK("Scratch Break"),
    LATIN_HEAT("Latin Heat"),
    ATMOSPHERIC_FLOW("Atmospheric Flow"),
    ENERGY_SWITCH("Energy Switch"),
    HARMONIC_BLEND("Harmonic Blend");

    companion object {
        fun forStyle(style: CrossmixStyle, variation: Int = 0): QoreDjRecipe = when (style) {
            CrossmixStyle.ClubSweep, CrossmixStyle.RiserBuild, CrossmixStyle.HighPassLift -> CLUB_LIFT
            CrossmixStyle.SignatureEchoDrop, CrossmixStyle.EchoOut, CrossmixStyle.DubThrow -> ECHO_RELEASE
            CrossmixStyle.Backspin -> if (variation >= 2) SCRATCH_BREAK else VINYL_SWITCH
            CrossmixStyle.RewindWash, CrossmixStyle.TapeStop, CrossmixStyle.PowerDown -> VINYL_SWITCH
            CrossmixStyle.BeatLoopImpact, CrossmixStyle.StutterGate, CrossmixStyle.GateFade -> SCRATCH_BREAK
            CrossmixStyle.DrumRollRelease, CrossmixStyle.LoopRoll, CrossmixStyle.DropCut -> LATIN_HEAT
            CrossmixStyle.AtmosphericDrop, CrossmixStyle.ReverbWash, CrossmixStyle.SpatialOrbit,
            CrossmixStyle.BreakdownBridge, CrossmixStyle.PhaserGlide -> ATMOSPHERIC_FLOW
            CrossmixStyle.ReverseCymbal, CrossmixStyle.ThunderDrop, CrossmixStyle.Downlifter -> ENERGY_SWITCH
            CrossmixStyle.BassSwap, CrossmixStyle.FilterSweep, CrossmixStyle.HarmonicGlide,
            CrossmixStyle.VocalHandoff -> HARMONIC_BLEND
            else -> HARMONIC_BLEND
        }
    }
}
