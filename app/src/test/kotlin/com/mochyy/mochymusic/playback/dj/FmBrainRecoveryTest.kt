package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.*
import org.junit.Test

class FmBrainRecoveryTest {
    @Test fun noRecoveryBeforeDucking() {
        val r=FmVolumeRecovery(); r.changed(1f); assertFalse(r.shouldCheck())
    }
    @Test fun releaseRequiresSettling() {
        val r=FmVolumeRecovery(); r.changed(.2f); r.verified(100,.2f)
        r.changed(1f); r.verified(200,1f); assertTrue(r.shouldCheck())
        r.verified(1700,1f); assertFalse(r.shouldCheck())
    }
    @Test fun handoffRestartsSettling() {
        val r=FmVolumeRecovery(); r.changed(.1f); r.changed(1f); r.verified(100,1f)
        r.blocked(); r.verified(2000,1f); assertTrue(r.shouldCheck()); r.verified(3500,1f); assertFalse(r.shouldCheck())
    }
    @Test fun newDuckingInvalidatesRelease() {
        val r=FmVolumeRecovery(); r.changed(.3f); r.changed(1f); r.verified(100,1f)
        r.changed(.2f); r.verified(3000,.2f); assertTrue(r.shouldCheck())
        r.clear(); assertFalse(r.shouldCheck())
    }
    @Test fun legacyAndUnknownModelsNeverRequestPaidFallback() {
        assertNull(FmVoiceModelPolicy.cloudModel("s1")); assertNull(FmVoiceModelPolicy.cloudModel("typo"))
        assertEquals("s3-pro-free",FmVoiceModelPolicy.cloudModel(null))
        assertEquals("s3-pro",FmVoiceModelPolicy.cloudModel("s3-pro"))
    }
    @Test fun preferFullUtteranceOnPartialCache() {
        assertFalse(FmVoiceModelPolicy.reuseFragments(2,false)); assertTrue(FmVoiceModelPolicy.reuseFragments(2,true))
    }
    @Test fun planExpiresAndRejectsTrackOrTransportChange() {
        val p=FmSpeechPlan("entry",1,2,100,listOf(FmIntervention.SONG))
        assertTrue(p.valid("entry",1,2,45100))
        assertFalse(p.valid("entry",1,2,45101)); assertFalse(p.valid("other",1,2,200))
        assertFalse(p.valid("entry",1,3,200)); assertFalse(p.valid("entry",2,2,200))
    }
    @Test fun continuityRequiresEvidenceAndSpacing() {
        val c=FmContinuity()
        assertNull(c.prefix("1","a","salsa"))
        repeat(3) { c.consumed(it.toString(),"a","salsa") }
        assertTrue(c.prefix("4","a","salsa")!!.contains("mismo artista"))
        assertTrue(c.prefix("4","b","salsa")!!.contains("salsa"))
        assertNull(c.prefix("4","b",null)); c.reset(); assertNull(c.prefix("4","a","salsa"))
    }
}
