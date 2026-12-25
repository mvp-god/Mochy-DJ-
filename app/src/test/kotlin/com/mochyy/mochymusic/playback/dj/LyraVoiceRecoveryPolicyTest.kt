package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.*
import org.junit.Test

class LyraVoiceRecoveryPolicyTest {
    @Test fun explicitSessionHasLongerBoundedGenerationWindow() {
        assertEquals(35_000L, LyraProgressiveStreamPolicy.startTimeout(true))
        assertEquals(14_000L, LyraProgressiveStreamPolicy.startTimeout(false))
    }
    @Test fun freeModelDoesNotSelectPaidLatencyMode() {
        assertEquals("balanced", LyraProgressiveStreamPolicy.latency("s3-pro-free"))
        assertEquals("balanced", LyraProgressiveStreamPolicy.latency("s2-pro"))
        assertEquals("low", LyraProgressiveStreamPolicy.latency("s3-pro"))
    }
    @Test fun speculativeFailureCannotBlockActualVoiceUnlessServerRequiresIt() {
        assertFalse(LyraProgressiveStreamPolicy.speculativeBackoff(0, null))
        assertFalse(LyraProgressiveStreamPolicy.speculativeBackoff(500, null))
        assertTrue(LyraProgressiveStreamPolicy.speculativeBackoff(429, null))
        assertTrue(LyraProgressiveStreamPolicy.speculativeBackoff(503, "20"))
        assertTrue(LyraProgressiveStreamPolicy.speculativeBackoff(401, null))
    }
    @Test fun songTemplateWithoutArtistStillPresentsExactTrack() {
        val text = LyraVoiceComposer.render("Aquí va tu elección.", "La banda", "La canción")
        assertTrue(text.contains("La canción"))
        assertTrue(text.contains("La banda"))
    }
    @Test fun songTemplateWithArtistStillPresentsExactTrack() {
        val text = LyraVoiceComposer.render("Escucha a {artist}.", "La banda", "La canción larga")
        assertTrue(text.contains("La banda"))
        assertTrue(text.contains("La canción larga"))
        assertFalse(text.contains("{artist}"))
    }
    @Test fun invalidTitleNeverInjectedAsSpeechMarkup() {
        assertFalse(LyraVoiceComposer.render("Aquí va.", "Artista", "<invalid>").contains("<invalid>"))
    }
}
