package com.mochyy.mochymusic.ui.theme

/** Pure population policy: chroma is never allowed to outvote coverage. */
internal object QorePalettePolicy {
    data class Swatch(val argb: Int, val population: Int)

    fun dominant(swatches: Iterable<Swatch>, fallback: Int): Int =
        swatches.asSequence().filter { it.population > 0 }
            .sortedWith(compareByDescending<Swatch> { it.population }.thenBy { it.argb.toUInt() })
            .firstOrNull()?.argb ?: fallback

    fun saturation(value: Float): Float =
        if (!value.isFinite() || value <= .04f) 0f else value.coerceIn(.04f, .85f)
}

/** Opaque graphite for content surfaces, never for the AMOLED page itself. */
internal object QoreAmoledTones {
    const val Lowest = 0xFF090909
    const val Low = 0xFF141414
    const val Container = 0xFF1C1C1C
    const val High = 0xFF272727
    const val Highest = 0xFF323232
    const val Border = 0xFF757575
    const val SecondaryBorder = 0xFF454545
}

/** Bounded opacity and complexity for one draw-only global Aqua backdrop. */
internal object QoreAquaPolicy {
    const val CellsPerFamily = 6
    fun coreAlpha(strength: Float, amoled: Boolean): Float =
        (if (amoled) .040f else .18f) *
            if (strength.isFinite()) strength.coerceIn(0f, 1f) else 0f
}
