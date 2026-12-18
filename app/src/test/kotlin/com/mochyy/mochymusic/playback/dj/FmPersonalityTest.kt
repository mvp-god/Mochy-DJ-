package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.*
import org.junit.Test

class FmPersonalityTest {
    @Test fun sixProfilesAndDefaults() {
        assertEquals(6,FmPersonality.values().size)
        assertEquals(FmPersonality.ORIGINAL,FmPersonality.from("unknown"))
        assertEquals(FmPersonality.HUMOR,FmPersonality.from("humor"))
    }
    @Test fun bankCounts() {
        val stored = FmPersonality.values().sumOf { profile ->
            FmIntervention.values().sumOf { kind -> kind.countFor(profile) }
        }
        assertEquals(2800, stored)
        assertEquals(3000, stored + FmTemporalBank.TOTAL)
    }
    @Test fun independentRotationKeys() {
        val e = FmPersonalityEngine { error("no assets") }
        assertNotEquals(e.rotationKey(FmPersonality.HUMOR,FmIntervention.SONG),e.rotationKey(FmPersonality.PROFESSIONAL,FmIntervention.SONG))
        assertNotEquals(e.rotationKey(FmPersonality.HUMOR,FmIntervention.SONG),e.rotationKey(FmPersonality.HUMOR,FmIntervention.NEWS))
    }
    @Test fun textAndDataRemainSeparate() {
        assertEquals("Reporte. Según fuente: 18 grados.",FmExpressiveVoice.render("Reporte. {data}",data="Según fuente: 18 grados."))
        assertEquals("Buenos días. Hola.",FmExpressiveVoice.render("{greeting}. Hola.",greeting="Buenos días"))
    }
    @Test fun tagsOnlySupportedModels() {
        val plain = "Texto de prueba"
        assertEquals(plain,FmExpressiveVoice.fishText("s1",FmPersonality.HUMOR,plain,true,false))
        assertEquals(plain,FmExpressiveVoice.fishText("s3-pro-free",FmPersonality.HUMOR,plain,false,false))
    }
    @Test fun expressionDeterministicAndNewsNeutral() {
        val text = (0..100).map { "Noticia $it" }.first { (it.hashCode() and Int.MAX_VALUE)%3 == 0 }
        val a=FmExpressiveVoice.fishText("s3-pro-free",FmPersonality.HUMOR,text,true,true)
        assertEquals("[calm, clear] "+text,a)
        assertEquals(a,FmExpressiveVoice.fishText("s3-pro-free",FmPersonality.HUMOR,text,true,true))
    }
    @Test fun pauseOnlySongWithShortPreparedAudio() {
        assertTrue(FmAdaptivePolicy.shouldPause("adaptive",true,false,true,5000))
        assertFalse(FmAdaptivePolicy.shouldPause("adaptive",false,false,true,5000))
        assertFalse(FmAdaptivePolicy.shouldPause("adaptive",true,false,true,null))
        assertFalse(FmAdaptivePolicy.shouldPause("pause",true,false,true,21000))
    }
    @Test fun safeOverlayModes() {
        assertTrue(FmAdaptivePolicy.shouldOverlay("overlay",true,false,true))
        assertTrue(FmAdaptivePolicy.shouldOverlay("adaptive",true,false,false))
        assertFalse(FmAdaptivePolicy.shouldOverlay("intro",true,false,true))
    }
    @Test fun resumeRequiresUnchangedIntentAndOutput() {
        assertTrue(FmAdaptivePolicy.canResume(true,true,true,true,true,false))
        assertFalse(FmAdaptivePolicy.canResume(true,true,false,true,true,false))
        assertFalse(FmAdaptivePolicy.canResume(true,true,true,false,true,false))
        assertFalse(FmAdaptivePolicy.canResume(true,true,true,true,true,true))
    }
    @Test fun resumeRequiresSameTrackAndReady() {
        assertFalse(FmAdaptivePolicy.canResume(false,true,true,true,true,false))
        assertFalse(FmAdaptivePolicy.canResume(true,false,true,true,true,false))
        assertFalse(FmAdaptivePolicy.canResume(true,true,true,true,false,false))
    }
}
