package com.mochyy.mochymusic.ui.player

import org.junit.Assert.*
import org.junit.Test

class CinematicLyricsStyleTest {
    @Test fun supportedSizesPreserved() {
        for (size in listOf(15,17,19)) assertEquals(size,CinematicLyricsStyle.size(size))
    }
    @Test fun invalidSizesUseDefault() {
        assertEquals(17,CinematicLyricsStyle.size(0))
        assertEquals(17,CinematicLyricsStyle.size(100))
    }
    @Test fun paletteSupportsClassicWhite() {
        assertTrue(CinematicLyricsStyle.sungColors.contains(0xFFFFFFFF.toInt()))
    }
}
