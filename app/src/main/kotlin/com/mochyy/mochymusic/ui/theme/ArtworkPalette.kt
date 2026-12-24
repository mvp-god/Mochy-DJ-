package com.mochyy.mochymusic.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb

// a small material 3 style palette derived from the cover art, seeded from the artwork instead of the wallpaper so every material surface in the player follows the song, a tonal palette whose on colours are chosen by contrast so text stays legible over a cover of any brightness
data class ArtworkPalette(
    val accent: Color,
    val onAccent: Color,
    val container: Color,
    val onContainer: Color,
    val surface: Color,
) {
    companion object {
        val Neutral = ArtworkPalette(
            accent = Color.White,
            onAccent = Color.Black,
            container = Color.White.copy(alpha = 0.15f),
            onContainer = Color.White,
            surface = Color(0xFF121212),
        )

        // builds a palette around the seed, typically the artwork's theme colour, tones come from moving the seed's lightness instead of picking several colours from the image since separate swatches from one cover often clash
        fun from(seed: Color): ArtworkPalette {
            val tones = QorePalettePolicy.tones(seed.toArgb())
            return ArtworkPalette(
                accent = Color(tones.accent),
                onAccent = contrastingOn(tones.accent),
                container = Color(tones.container),
                onContainer = contrastingOn(tones.container),
                surface = Color(tones.surface),
            )
        }

        // Black or white, whichever has the better contrast against the actual opaque tone.
        private fun contrastingOn(argb: Int): Color =
            if (QorePalettePolicy.whiteContrast(argb) >= QorePalettePolicy.blackContrast(argb)) Color.White else Color.Black

    }
}
