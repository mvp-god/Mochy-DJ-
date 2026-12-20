package com.mochyy.mochymusic.ui.player

import androidx.datastore.preferences.core.intPreferencesKey
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

internal object CinematicLyricsStyle {
    val SizeKey = intPreferencesKey("mochi_overlay_size")
    val InitialKey = intPreferencesKey("mochi_overlay_initial")
    val SungKey = intPreferencesKey("mochi_overlay_sung")
    val ShadowKey = intPreferencesKey("hiqore_overlay_shadow_percent")
    const val DefaultSize = 15
    const val DefaultShadow = 62
    val sizes = 12..22
    val initialColors = listOf(0xFFFFFFFF.toInt(),0xFFFFF2CC.toInt(),0xFFC5EAFF.toInt())
    val sungColors = listOf(0xFFFF525C.toInt(),0xFFFFB565.toInt(),0xFF70D9FF.toInt(),0xFFC19AFF.toInt(),0xFFFFFFFF.toInt())

    fun size(value: Int) = value.takeIf { it in sizes } ?: DefaultSize
    fun opaque(value: Int): Int = value or 0xFF000000.toInt()
    fun color(value: Int): Color = Color(opaque(value))
    fun hex(value: Int): String = String.format(Locale.ROOT, "#%06X", value and 0xFFFFFF)

    /** Accept a complete RGB value only; preserve saved colors as opaque ARGB. */
    fun parseHex(text: String): Int? {
        val digits = text.trim().removePrefix("#")
        if (digits.length != 6 || !digits.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
        return digits.toIntOrNull(16)?.let(::opaque)
    }

    fun shadowPercent(value: Int): Int = value.coerceIn(0, 100)
    fun shadowFraction(value: Int): Float = shadowPercent(value) / 100f
    fun textShadow(strength: Float): Shadow? {
        val amount = strength.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        if (amount == 0f) return null
        return Shadow(Color.Black.copy(alpha = amount), Offset(0f, 2f), 2f + 8f * amount)
    }

    /** Only vertical feathering; the dark band reaches both side edges of its container. */
    fun backdropBrush(value: Int): Brush {
        val middle = Color.Black.copy(alpha = .80f * shadowFraction(value))
        return Brush.verticalGradient(0f to Color.Transparent, .25f to middle, .75f to middle, 1f to Color.Transparent)
    }

    data class Hsv(val hue: Float, val saturation: Float, val value: Float)

    fun hsv(rgb: Int): Hsv {
        val r = ((rgb ushr 16) and 255) / 255f
        val g = ((rgb ushr 8) and 255) / 255f
        val b = (rgb and 255) / 255f
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val delta = max - min
        val hue = when {
            delta == 0f -> 0f
            max == r -> 60f * ((g - b) / delta % 6f)
            max == g -> 60f * ((b - r) / delta + 2f)
            else -> 60f * ((r - g) / delta + 4f)
        }
        return Hsv((hue + 360f) % 360f, if (max == 0f) 0f else delta / max, max)
    }

    fun rgb(hsv: Hsv): Int {
        val hue = hsv.hue.takeIf { it.isFinite() } ?: 0f
        val h = ((hue % 360f) + 360f) % 360f
        val s = hsv.saturation.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        val v = hsv.value.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        val c = v * s
        val x = c * (1f - abs(h / 60f % 2f - 1f))
        val m = v - c
        val (r, g, b) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        fun byte(channel: Float): Int = ((channel + m) * 255f).roundToInt().coerceIn(0, 255)
        return opaque((byte(r) shl 16) or (byte(g) shl 8) or byte(b))
    }
}
