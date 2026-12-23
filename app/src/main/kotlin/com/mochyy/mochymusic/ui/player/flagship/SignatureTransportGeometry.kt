package com.mochyy.mochymusic.ui.player.flagship

internal object SignatureTransportGeometry {
    const val MaxWidth = 320f
    data class Sizes(val outer: Float, val play: Float)

    // Preserve 48dp hit targets wherever five targets can physically fit.
    // At narrower widths, share the available space rather than overlap.
    fun sizes(width: Float): Sizes {
        val available = width.coerceAtLeast(0f)
        val outer = (available / 5f).coerceAtMost(48f)
        val play = (available - outer * 4f).coerceIn(outer, 68f)
        val grownOuter = ((available - play) / 4f).coerceIn(outer, 52f)
        return Sizes(grownOuter, play)
    }

    // Place the measured hit targets, not nominal icon centers.
    fun positions(width: Int, widths: List<Int>, maxGap: Int): List<Int> {
        if (widths.isEmpty()) return emptyList()
        val spare = (width - widths.sum()).coerceAtLeast(0)
        val gap = if (widths.size > 1) (spare / (widths.size - 1)).coerceAtMost(maxGap) else 0
        var x = (spare - gap * (widths.size - 1)) / 2
        return widths.map { size -> x.also { x += size + gap } }
    }

    fun lift(spacer: Float, visibleGap: Float): Float =
        minOf(spacer, visibleGap - 12f, 18f).coerceAtLeast(0f)
}
