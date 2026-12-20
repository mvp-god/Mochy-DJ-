package com.mochyy.mochymusic.ui.player

import org.junit.Assert.*
import org.junit.Test

class CinematicLyricsStyleTest {
    @Test fun supportedSizesPreserved() {
        for (size in listOf(15,17,19)) assertEquals(size,CinematicLyricsStyle.size(size))
    }
    @Test fun invalidSizesUseDefault() {
        assertEquals(CinematicLyricsStyle.DefaultSize,CinematicLyricsStyle.size(0))
        assertEquals(CinematicLyricsStyle.DefaultSize,CinematicLyricsStyle.size(100))
    }
    @Test fun paletteSupportsClassicWhite() {
        assertTrue(CinematicLyricsStyle.sungColors.contains(0xFFFFFFFF.toInt()))
    }
    @Test fun customSizesSupported() {
        for (size in 12..22) assertEquals(size, CinematicLyricsStyle.size(size))
    }
    @Test fun customHexRoundTrip() {
        val color = 0xFF12AB34.toInt()
        assertEquals(color, CinematicLyricsStyle.parseHex(" #12ab34 ") ?: 0)
        assertEquals(color, CinematicLyricsStyle.parseHex("12AB34") ?: 0)
        assertEquals("#12AB34", CinematicLyricsStyle.hex(color))
        assertEquals(color, CinematicLyricsStyle.opaque(0x0012AB34))
    }
    @Test fun invalidHexDoesNotReplaceSavedValue() {
        for (bad in listOf("", "#ABC", "#12345g", "+12345", "#FF12AB34", "###123456")) {
            assertNull(CinematicLyricsStyle.parseHex(bad))
        }
    }
    @Test fun wheelHandlesAllPrimaryAndNeutralColors() {
        for (rgb in listOf(0xFF0000, 0x00FF00, 0x0000FF, 0xFFFFFF, 0x000000, 0x12AB34, 0xFFEBC0)) {
            val opaque = CinematicLyricsStyle.opaque(rgb)
            assertEquals(opaque, CinematicLyricsStyle.rgb(CinematicLyricsStyle.hsv(opaque)))
        }
    }
    @Test fun wheelWrapsHueAndBoundsBrightness() {
        val style = CinematicLyricsStyle
        assertEquals(0xFFFF0000.toInt(), style.rgb(CinematicLyricsStyle.Hsv(360f, 1f, 1f)))
        assertEquals(0xFF0000FF.toInt(), style.rgb(CinematicLyricsStyle.Hsv(-120f, 2f, 2f)))
        assertEquals(0xFF000000.toInt(), style.rgb(CinematicLyricsStyle.Hsv(60f, 1f, -1f)))
    }
    @Test fun shadowCanBeDisabledAndBounded() {
        assertEquals(0f, CinematicLyricsStyle.shadowFraction(-1), 0f)
        assertEquals(1f, CinematicLyricsStyle.shadowFraction(400), 0f)
        assertEquals(.62f, CinematicLyricsStyle.shadowFraction(62), .0001f)
    }
}
