package com.mochyy.mochymusic.playback.queues

import org.junit.Assert.*
import org.junit.Test

class StudioEditionPolicyTest {
    private val atv = "MUSIC_VIDEO_TYPE_ATV"
    private val omv = "MUSIC_VIDEO_TYPE_OMV"
    @Test fun modesAndDefault() {
        assertEquals(StudioEditionMode.STRICT, StudioEditionMode.from(null))
        assertEquals(StudioEditionMode.STRICT, StudioEditionMode.from("invalid"))
        assertEquals(StudioEditionMode.PREFERRED, StudioEditionMode.from("preferred"))
        assertEquals(StudioEditionMode.NATIVE, StudioEditionMode.from("native"))
    }
    @Test fun strictNeedsCatalogEvidence() {
        assertTrue(StudioEditionPolicy.verifiedAudio(atv, "Tema"))
        assertFalse(StudioEditionPolicy.verifiedAudio(null, "Tema"))
        assertFalse(StudioEditionPolicy.verifiedAudio(omv, "Tema"))
        assertFalse(StudioEditionPolicy.verifiedAudio("MUSIC_VIDEO_TYPE_UGC", "Tema"))
    }
    @Test fun videoMarkersOverrideAudioFlag() {
        for (title in listOf("Tema (Official Video)", "Tema [Official Music Video]", "Tema - Video Oficial", "Tema Official Video", "Tema (Videoclip Oficial)")) {
            assertTrue(title, StudioEditionPolicy.videoMarker(title))
            assertFalse(title, StudioEditionPolicy.verifiedAudio(atv, title))
            assertEquals("Tema", StudioEditionPolicy.cleanTitle(title))
        }
    }
    @Test fun keepsActualEditionNames() {
        for (title in listOf("Tema (Remix)", "Tema (Acoustic)", "Video Games", "Live Forever")) {
            assertEquals(title, StudioEditionPolicy.cleanTitle(title))
            assertTrue(StudioEditionPolicy.verifiedAudio(atv, title))
        }
    }
    @Test fun rejectsMarkedLiveAndCovers() {
        for (title in listOf("Tema (Live at Lima)", "Tema - En vivo", "Tema [Cover]", "Tema (Karaoke)")) {
            assertFalse(StudioEditionPolicy.verifiedAudio(atv, title))
            assertFalse(StudioEditionPolicy.shouldResolve(StudioEditionMode.STRICT, atv, title))
        }
    }
    @Test fun preferredFallsBackButStrictDoesNot() {
        assertTrue(StudioEditionPolicy.mayKeepOriginal(StudioEditionMode.PREFERRED, omv, "Tema"))
        assertFalse(StudioEditionPolicy.mayKeepOriginal(StudioEditionMode.STRICT, omv, "Tema"))
        assertFalse(StudioEditionPolicy.mayKeepOriginal(StudioEditionMode.STRICT, null, "Tema"))
    }
    @Test fun nativeDoesNotResolve() {
        assertFalse(StudioEditionPolicy.shouldResolve(StudioEditionMode.NATIVE, omv, "Tema"))
        assertTrue(StudioEditionPolicy.mayKeepOriginal(StudioEditionMode.NATIVE, omv, "Tema"))
    }
    @Test fun strictCanResolveUnknownMetadata() {
        assertTrue(StudioEditionPolicy.shouldResolve(StudioEditionMode.STRICT, null, "Tema"))
        assertFalse(StudioEditionPolicy.shouldResolve(StudioEditionMode.PREFERRED, null, "Tema"))
        assertTrue(StudioEditionPolicy.shouldResolve(StudioEditionMode.PREFERRED, null, "Tema (Official Video)"))
    }
    @Test fun verifiedTrackNeedsNoSearch() {
        assertFalse(StudioEditionPolicy.shouldResolve(StudioEditionMode.STRICT, atv, "Tema"))
        assertTrue(StudioEditionPolicy.mayKeepOriginal(StudioEditionMode.STRICT, atv, "Tema"))
    }
    @Test fun expandedSuffixesStillRequireExactMatch() {
        assertTrue(StudioEditionResolver.exact("Tema Official Video", listOf("A","B"), 202, "Tema", listOf("B","A"), 200))
        assertFalse(StudioEditionResolver.exact("Tema (Remix) Official Video", listOf("A"), 202, "Tema", listOf("A"), 200))
    }
}
