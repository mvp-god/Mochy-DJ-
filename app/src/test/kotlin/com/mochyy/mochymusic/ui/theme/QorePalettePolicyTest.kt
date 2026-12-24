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

    @Test fun oneTextureHasBoundedMemoryAndStaticCenteredCrop() {
        assertTrue(QoreAquaPolicy.TextureWidth * QoreAquaPolicy.TextureHeight * 4 < 1_100_000)
        val portrait = QoreAquaPolicy.centeredCrop(1080f, 1920f)
        val landscape = QoreAquaPolicy.centeredCrop(1920f, 1080f)
        assertTrue(portrait.width >= 1080 && portrait.height >= 1920)
        assertTrue(landscape.width >= 1920 && landscape.height >= 1080)
        assertEquals(portrait, QoreAquaPolicy.centeredCrop(1080f, 1920f))
        assertEquals(landscape, QoreAquaPolicy.centeredCrop(1920f, 1080f))
        assertTrue(kotlin.math.abs(landscape.left * 2 + landscape.width - 1920) <= 1)
        assertTrue(kotlin.math.abs(landscape.top * 2 + landscape.height - 1080) <= 1)
        assertEquals(QoreAquaPolicy.Crop(384, 684, 0, 0), QoreAquaPolicy.centeredCrop(384f, 684f))
    }

    @Test fun meaningfulColorRegionWinsOverNeutralBackground() {
        assertEquals(red, dominant(swatch(gray, 80), swatch(red, 20)))
        assertEquals(green, dominant(swatch(black, 72), swatch(green, 28)))
    }

    @Test fun relatedHueSwatchesCombineAcrossTheHueSeam() {
        val pinkRed = 0xFFFF0033.toInt()
        val orangeRed = 0xFFFF3300.toInt()
        val samples = arrayOf(swatch(gray, 80), swatch(pinkRed, 11), swatch(orangeRed, 9))
        assertEquals(pinkRed, dominant(*samples))
        assertEquals(pinkRed, dominant(*samples.reversedArray()))
    }

    @Test fun competingChromaticRegionsCanRepresentBroadlyColorfulCover() {
        val blue = 0xFF0044FF.toInt()
        assertEquals(red, dominant(swatch(black, 72), swatch(red, 15), swatch(blue, 13)))
        assertEquals(black, dominant(swatch(black, 78), swatch(red, 12), swatch(blue, 10)))
    }

    @Test fun clusteredCoverageWinsRatherThanAnIsolatedBrightSwatch() {
        val blue = 0xFF0055E0.toInt()
        val nearby = 0xFF0066CC.toInt()
        assertEquals(blue, dominant(swatch(gray, 54), swatch(red, 20), swatch(blue, 14), swatch(nearby, 12)))
    }

    @Test fun nearNeutralSwatchesDoNotBecomeBrightArtificialHues() {
        val dark = 0xFF030005.toInt()
        assertEquals(gray, dominant(swatch(gray, 55), swatch(dark, 40), swatch(red, 5)))
        val tones = QorePalettePolicy.tones(dark)
        assertTrue(listOf(tones.accent, tones.container, tones.surface).all(::isGray))
    }

    @Test fun trulyMonochromeTonesRemainMonochrome() {
        for (seed in listOf(gray, black, white, fallback)) {
            val tones = QorePalettePolicy.tones(seed)
            assertTrue(listOf(tones.accent, tones.container, tones.surface).all(::isGray))
        }
    }

    @Test fun colorfulSurfacesAreVisibleAndRetainActualHue() {
        val redTones = QorePalettePolicy.tones(red)
        val blueTones = QorePalettePolicy.tones(0xFF0055FF.toInt())
        assertTrue(channel(redTones.container, 16) > channel(redTones.container, 0) + 50)
        assertTrue(channel(redTones.surface, 16) > channel(redTones.surface, 0) + 30)
        assertTrue(channel(blueTones.container, 0) > channel(blueTones.container, 16) + 40)
        assertTrue(channel(blueTones.surface, 0) > channel(blueTones.surface, 16) + 25)
        assertTrue(channel(redTones.surface, 16) > 65)
    }

    @Test fun darkTonesKeepWhiteTextReadableEvenForBrightYellowAndGreen() {
        for (r in listOf(0, 64, 128, 192, 255))
            for (g in listOf(0, 64, 128, 192, 255))
                for (b in listOf(0, 64, 128, 192, 255)) {
                    val tones = QorePalettePolicy.tones(0xFF000000.toInt() or (r shl 16) or (g shl 8) or b)
                    assertTrue(QorePalettePolicy.whiteContrast(tones.container) >= 4.5)
                    assertTrue(QorePalettePolicy.whiteContrast(tones.surface) >= 4.5)
                    assertTrue(maxOf(QorePalettePolicy.whiteContrast(tones.accent), QorePalettePolicy.blackContrast(tones.accent)) >= 4.5)
                }
    }

    private fun channel(color: Int, shift: Int) = (color ushr shift) and 255
    private fun isGray(color: Int) = channel(color, 16) == channel(color, 8) && channel(color, 8) == channel(color, 0)

    private fun luminance(argb: Long): Double {
        fun gamma(shift: Int): Double {
            val value = ((argb shr shift) and 255).toDouble() / 255
            return if (value <= .04045) value / 12.92 else ((value + .055) / 1.055).pow(2.4)
        }
        return .2126 * gamma(16) + .7152 * gamma(8) + .0722 * gamma(0)
    }
}
