package com.mochyy.mochymusic.ui.theme

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.pow

class QorePalettePolicyTest {
    private val red = 0xFFFF0000.toInt()
    private val green = 0xFF337C48.toInt()
    private val gray = 0xFF909090.toInt()
    private val black = 0xFF000000.toInt()
    private val white = 0xFFFFFFFF.toInt()
    private val fallback = 0xFF8E8E8E.toInt()

    private fun swatch(color: Int, count: Int) = QorePalettePolicy.Swatch(color, count)
    private fun dominant(vararg swatches: QorePalettePolicy.Swatch) =
        QorePalettePolicy.dominant(swatches.asIterable(), fallback)

    @Test fun populationBeatsSaturation() {
        assertEquals(green, dominant(swatch(red, 14), swatch(green, 86)))
    }

    @Test fun grayBackgroundIsNotDiscardedForColorfulLogo() {
        assertEquals(gray, dominant(swatch(red, 10), swatch(gray, 90)))
    }

    @Test fun blackAndWhiteAreActualArtworkColors() {
        assertEquals(black, dominant(swatch(green, 1), swatch(black, 99)))
        assertEquals(white, dominant(swatch(white, 99), swatch(green, 1)))
    }

    @Test fun tiesAreDeterministicRegardlessOfPaletteOrder() {
        assertEquals(green, dominant(swatch(red, 50), swatch(green, 50)))
        assertEquals(green, dominant(swatch(green, 50), swatch(red, 50)))
    }

    @Test fun absentOrInvalidCoverageFallsBack() {
        assertEquals(fallback, dominant())
        assertEquals(fallback, dominant(swatch(green, 0), swatch(red, -1)))
    }

    @Test fun neutralSeedDoesNotInventChromaticHue() {
        assertEquals(0f, QorePalettePolicy.saturation(0f), 0f)
        assertEquals(0f, QorePalettePolicy.saturation(.019f), 0f)
    }

    @Test fun subduedCoverStaysSubdued() {
        assertEquals(.08f, QorePalettePolicy.saturation(.08f), .0001f)
        assertEquals(.56f, QorePalettePolicy.saturation(.56f), .0001f)
    }

    @Test fun saturationRemainsFiniteAndBounded() {
        assertEquals(0f, QorePalettePolicy.saturation(Float.NaN), 0f)
        assertEquals(0f, QorePalettePolicy.saturation(Float.POSITIVE_INFINITY), 0f)
        assertEquals(.85f, QorePalettePolicy.saturation(1f), .0001f)
    }

    @Test fun graphiteLevelsAreOpaqueAndVisiblySeparateFromBlack() {
        val tones = listOf(QoreAmoledTones.Lowest, QoreAmoledTones.Low,
            QoreAmoledTones.Container, QoreAmoledTones.High, QoreAmoledTones.Highest)
        assertTrue(tones.zipWithNext().all { (a, b) -> a < b })
        assertTrue(tones.all { it ushr 24 == 255L && it > 0xFF000000 })
        assertTrue(luminance(QoreAmoledTones.Highest) > luminance(QoreAmoledTones.Low))
    }

    @Test fun graphiteKeepsWhiteTextAndBordersReadable() {
        val contrast = 1.05 / (luminance(QoreAmoledTones.Highest) + .05)
        assertTrue(contrast >= 4.5)
        assertTrue(luminance(QoreAmoledTones.Border) > luminance(QoreAmoledTones.Highest))
        assertTrue(luminance(QoreAmoledTones.SecondaryBorder) > luminance(QoreAmoledTones.Container))
    }

    @Test fun aquaIsBoundedAndFaintOnAmoled() {
        assertEquals(384 * 684, QoreAquaPolicy.TextureWidth * QoreAquaPolicy.TextureHeight)
        assertEquals(.30f, QoreAquaPolicy.textureAlpha(10f, false), .0001f)
        assertEquals(.04f, QoreAquaPolicy.textureAlpha(1f, true), .0001f)
        assertTrue(QoreAquaPolicy.textureAlpha(1f, true) < QoreAquaPolicy.textureAlpha(1f, false))
    }

    @Test fun aquaIntensityIsLinearAndInvalidValuesFailClosed() {
        assertEquals(.15f, QoreAquaPolicy.textureAlpha(.5f, false), .0001f)
        assertEquals(.02f, QoreAquaPolicy.textureAlpha(.5f, true), .0001f)
        assertEquals(0f, QoreAquaPolicy.textureAlpha(0f, false), 0f)
        assertEquals(0f, QoreAquaPolicy.textureAlpha(-1f, false), 0f)
        assertEquals(0f, QoreAquaPolicy.textureAlpha(Float.NaN, true), 0f)
    }

    @Test fun waterTextureCanRemainStaticDimmedUnderPressure() {
        assertEquals(.195f, QoreAquaPolicy.textureAlpha(1f, false, true), .0001f)
        assertEquals(.026f, QoreAquaPolicy.textureAlpha(1f, true, true), .0001f)
        assertEquals(0f, QoreAquaPolicy.textureAlpha(0f, false, true), 0f)
    }

    @Test fun oneTextureHasBoundedMemoryAndOverscanCoversDrift() {
        assertTrue(QoreAquaPolicy.TextureWidth * QoreAquaPolicy.TextureHeight * 4 < 1_100_000)
        assertTrue((QoreAquaPolicy.TextureOverscan - 1f) / 2f > QoreAquaPolicy.DriftFraction)
    }

    private fun luminance(argb: Long): Double {
        fun gamma(shift: Int): Double {
            val value = ((argb shr shift) and 255).toDouble() / 255
            return if (value <= .04045) value / 12.92 else ((value + .055) / 1.055).pow(2.4)
        }
        return .2126 * gamma(16) + .7152 * gamma(8) + .0722 * gamma(0)
    }
}
