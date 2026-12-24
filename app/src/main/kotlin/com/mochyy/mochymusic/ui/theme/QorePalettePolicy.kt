package com.mochyy.mochymusic.ui.theme

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.pow
import kotlin.math.roundToInt

/** Bounded, deterministic selection of real artwork swatches; no manufactured seed hue. */
internal object QorePalettePolicy {
    private const val MaxSwatches = 16 // Palette extraction uses the same bound.
    private const val HueRadius = 30f
    data class Swatch(val argb: Int, val population: Int)
    private data class Hsl(val hue: Float, val saturation: Float, val lightness: Float, val chroma: Float)
    private data class Chromatic(val swatch: Swatch, val hue: Float)
    private data class Cluster(val representative: Swatch, val coverage: Long)

    fun dominant(swatches: Iterable<Swatch>, fallback: Int): Int {
        val byPopulation = compareByDescending<Swatch> { it.population }.thenBy { it.argb.toUInt() }
        val ordered = swatches.filter { it.population > 0 }.sortedWith(byPopulation)
        val baseline = ordered.firstOrNull() ?: return fallback
        val total = ordered.sumOf { it.population.toLong() }
        val colors = ordered.take(MaxSwatches).mapNotNull { swatch ->
            val hsl = hsl(swatch.argb)
            // Almost gray, near-black and near-white pixels remain legitimate neutral
            // backgrounds; a high HSL saturation alone is not enough to count as color.
            if (hsl.chroma >= .12f && hsl.saturation >= .15f &&
                hsl.lightness in .08f..0.92f) Chromatic(swatch, hsl.hue) else null
        }
        val chromaticCoverage = colors.sumOf { it.swatch.population.toLong() }
        val best = colors.map { anchor ->
            val members = colors.filter { hueDistance(anchor.hue, it.hue) <= HueRadius }
            Cluster(members.map { it.swatch }.minWith(byPopulation), members.sumOf { it.swatch.population.toLong() })
        }.minWithOrNull(compareByDescending<Cluster> { it.coverage }
            .thenByDescending { it.representative.population }.thenBy { it.representative.argb.toUInt() })
            ?: return baseline.argb
        // A coherent region can beat a gray/black background. Competing color regions
        // also count when the cover is broadly colorful, but tiny logos cannot do so.
        val share = best.coverage.toDouble() / total
        val totalColorShare = chromaticCoverage.toDouble() / total
        return if (share >= .18 || (totalColorShare >= .25 && share >= .10))
            best.representative.argb else baseline.argb
    }

    private fun hueDistance(a: Float, b: Float): Float {
        val difference = abs(a - b)
        return minOf(difference, 360f - difference)
    }

    fun saturation(value: Float): Float =
        if (!value.isFinite() || value <= .04f) 0f else value.coerceIn(.04f, .85f)

    data class Tones(val accent: Int, val container: Int, val surface: Int)

    /** Keep a dark, strongly tinted surface, while maintaining contrast for white content. */
    fun tones(seed: Int): Tones {
        val hsl = hsl(seed)
        val s = if (hsl.chroma <= .02f) 0f else saturation(hsl.saturation)
        val accent = rgb(hsl.hue, s, .72f)
        if (s == 0f) return Tones(accent, rgb(0f, 0f, .26f), rgb(0f, 0f, .11f))
        val container = readableDarkTone(hsl.hue, s * .85f, .32f)
        val surface = readableDarkTone(hsl.hue, s * .70f, .18f)
        return Tones(accent, container, surface)
    }

    private fun readableDarkTone(hue: Float, saturation: Float, lightness: Float): Int {
        var l = lightness
        repeat(32) {
            val color = rgb(hue, saturation, l)
            if (whiteContrast(color) >= 4.6) return color
            l = (l - .01f).coerceAtLeast(0f)
        }
        return rgb(hue, saturation, l)
    }

    fun whiteContrast(color: Int): Double = 1.05 / (luminance(color) + .05)
    fun blackContrast(color: Int): Double = (luminance(color) + .05) / .05

    private fun luminance(color: Int): Double {
        fun channel(shift: Int): Double {
            val v = ((color ushr shift) and 255) / 255.0
            return if (v <= .04045) v / 12.92 else ((v + .055) / 1.055).pow(2.4)
        }
        return .2126 * channel(16) + .7152 * channel(8) + .0722 * channel(0)
    }

    private fun hsl(color: Int): Hsl {
        val r = ((color ushr 16) and 255) / 255f
        val g = ((color ushr 8) and 255) / 255f
        val b = (color and 255) / 255f
        val high = maxOf(r, g, b)
        val low = minOf(r, g, b)
        val chroma = high - low
        val lightness = (high + low) / 2f
        if (chroma <= 0f) return Hsl(0f, 0f, lightness, 0f)
        val hue = when (high) {
            r -> (g - b) / chroma
            g -> (b - r) / chroma + 2f
            else -> (r - g) / chroma + 4f
        }
        return Hsl((hue * 60f + 360f) % 360f, chroma / (1f - abs(2f * lightness - 1f)), lightness, chroma)
    }

    private fun rgb(hue: Float, saturation: Float, lightness: Float): Int {
        val c = (1f - abs(2f * lightness - 1f)) * saturation
        val sector = hue / 60f
        val x = c * (1f - abs(sector % 2f - 1f))
        val m = lightness - c / 2f
        val (r, g, b) = when {
            sector < 1f -> Triple(c, x, 0f)
            sector < 2f -> Triple(x, c, 0f)
            sector < 3f -> Triple(0f, c, x)
            sector < 4f -> Triple(0f, x, c)
            sector < 5f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        fun channel(v: Float) = ((v + m) * 255f).roundToInt().coerceIn(0, 255)
        return 0xFF000000.toInt() or (channel(r) shl 16) or (channel(g) shl 8) or channel(b)
    }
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

/** Bounded opacity and complexity for one global Aqua water texture. */
internal object QoreAquaPolicy {
    const val TextureWidth = 384
    const val TextureHeight = 684
    data class Crop(val width: Int, val height: Int, val left: Int, val top: Int)

    /** No time/phase input: an unchanged layout always yields the same centered geometry. */
    fun centeredCrop(width: Float, height: Float, sourceWidth: Int = TextureWidth, sourceHeight: Int = TextureHeight): Crop {
        val w = if (width.isFinite()) width.coerceAtLeast(1f) else 1f
        val h = if (height.isFinite()) height.coerceAtLeast(1f) else 1f
        val sw = sourceWidth.coerceAtLeast(1)
        val sh = sourceHeight.coerceAtLeast(1)
        val scale = maxOf(w / sw, h / sh)
        val dw = ceil(sw * scale).toInt().coerceAtLeast(1)
        val dh = ceil(sh * scale).toInt().coerceAtLeast(1)
        return Crop(dw, dh, ((w - dw) / 2f).roundToInt(), ((h - dh) / 2f).roundToInt())
    }

    fun textureAlpha(strength: Float, amoled: Boolean, constrained: Boolean = false): Float {
        val safe = if (strength.isFinite()) strength.coerceIn(0f, 1f) else 0f
        val maximum = if (amoled) .04f else .30f
        return maximum * safe * if (constrained) .65f else 1f
    }
}
