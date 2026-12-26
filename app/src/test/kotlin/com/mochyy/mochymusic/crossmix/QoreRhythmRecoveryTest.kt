package com.mochyy.mochymusic.crossmix

import org.junit.Assert.*
import org.junit.Test

class QoreRhythmRecoveryTest {
    private fun track(ms: Long = 20_000, complete: Boolean = false, reliable: Boolean = true,
                      beats: LongArray = if (reliable) LongArray(32) { 250L + 500L * it } else longArrayOf()): TrackAnalysis =
        TrackAnalysis(ms, complete, if (reliable) 120f else null, if (reliable) .8f else 0f,
            beats, if (beats.size >= 4) intArrayOf(0, 4) else intArrayOf(), intArrayOf(), null, 0f,
            0L, ms, floatArrayOf(.5f), floatArrayOf(.5f), floatArrayOf(.5f), Vibe(.5f,.5f,.5f,.5f,false))

    @Test fun unreliableCompleteIsUsableAsStructureButNotRhythm() {
        val a=track(90_000,true,false)
        assertTrue(NativeAnalysisPolicy.usable(a,false))
        assertFalse(NativeAnalysisPolicy.rhythmUsable(a,false,true))
    }
    @Test fun reliableCompleteMeetsRhythmDemand() {
        assertTrue(NativeAnalysisPolicy.rhythmUsable(track(90_000,true),true,true))
    }
    @Test fun partialRhythmRepairsCompleteStructuralRecord() {
        val complete=track(90_000,true,false); val observed=track()
        val merged=NativeAnalysisPolicy.mergeEvidence(complete,observed)
        assertTrue(merged.complete); assertEquals(90_000L,merged.analyzedMs)
        assertTrue(merged.isBeatReliable); assertArrayEquals(observed.beatsMs,merged.beatsMs)
    }
    @Test fun reliableRhythmIsNotDestroyedByUnreliableFullDecode() {
        val observed=track(); val full=track(100_000,true,false)
        val merged=NativeAnalysisPolicy.mergeEvidence(observed,full)
        assertTrue(merged.complete); assertTrue(merged.isBeatReliable); assertArrayEquals(observed.beatsMs,merged.beatsMs)
    }
    @Test fun longerReliableGridWins() {
        val first=track(); val later=track(40_000,true,true,LongArray(70){250L+it*500})
        assertArrayEquals(later.beatsMs,NativeAnalysisPolicy.mergeEvidence(later,first).beatsMs)
    }
    @Test fun mergedHeadCannotInventTailGrid() {
        val merged=NativeAnalysisPolicy.mergeEvidence(track(90_000,true,false),track())
        assertNotNull(merged.localGrid(8_000)); assertNull(merged.localGrid(80_000))
    }
    @Test fun observedWindowRejectsNonzeroOrigin() {
        assertFalse(NativeAnalysisPolicy.playbackWindowValid(44100*20,44100,100))
    }
    @Test fun observedWindowRejectsShortOrHugeInput() {
        assertFalse(NativeAnalysisPolicy.playbackWindowValid(44100*14,44100,0))
        assertFalse(NativeAnalysisPolicy.playbackWindowValid(44100*31,44100,0))
    }
    @Test fun legalRatesAndDurationBoundaries() {
        assertTrue(NativeAnalysisPolicy.playbackWindowValid(44100*15,44100,0))
        assertTrue(NativeAnalysisPolicy.playbackWindowValid(48000*30,48000,0))
        assertFalse(NativeAnalysisPolicy.playbackWindowValid(0,0,0))
    }
    @Test fun boundedRecoveryNeverImmediatelyRepeats() {
        val gate=NativeRhythmRetryGate(intervalMs=100)
        assertTrue(gate.allows("a",0)); gate.begin("a",0)
        assertFalse(gate.allows("a",99)); assertTrue(gate.allows("a",100))
        gate.begin("a",100); assertFalse(gate.allows("a",1_000))
    }
    @Test fun recoveredSourceAndOtherIdentityCanRetryIndependently() {
        val gate=NativeRhythmRetryGate(intervalMs=100)
        gate.begin("same|one",0)
        assertTrue(gate.allows("same|two",1)); assertFalse(gate.allows("same|one",1))
        gate.recovered("same|one"); assertTrue(gate.allows("same|one",1))
    }
    @Test fun rhythmLeaseIsSharedAndRevoked() {
        val r=NativeAnalysisRequests<String>()
        val a=r.acquire("a",false,false){"one"}!!
        val b=r.acquire("a",false,false,true){error("duplicate")}!!
        assertTrue(a.demand.rhythmRequired)
        assertNull(r.release(b)); assertFalse(a.demand.rhythmRequired)
        assertEquals("one",r.release(a))
    }
    @Test fun fusionRejectsSilenceEvenWithPlausibleCandidate() {
        val qm=LongArray(38){it*500L}
        assertNull(QoreRhythmEngine.fuse(qm,longArrayOf(),FloatArray(2000),{it*10L},20_000))
    }
    @Test fun fusionDoesNotChangeAlreadyCorrectGrid() {
        val qm=LongArray(35){250L+it*500}
        val onset=FloatArray(1800); qm.forEach{onset[(it/10).toInt()]=1f}
        assertNull(QoreRhythmEngine.fuse(qm,qm,onset,{it*10L},18_000))
    }
    @Test fun fusionCanRecoverAValidatedBeatGrid() {
        val qm=LongArray(35){250L+it*500}
        val onset=FloatArray(1800); qm.forEach{onset[(it/10).toInt()]=1f}
        val result=QoreRhythmEngine.fuse(qm,longArrayOf(),onset,{it*10L},18_000)!!
        assertEquals(120f,result.bpm,0.01f); assertTrue(result.confidence>=.75f)
    }
    @Test fun validatedQmHeadRepairsEvenConfidentFoldedLegacyGrid() {
        val legacy=track(90_000,true,true,LongArray(100){250L+it*500})
        val corrected=track().copy(bpm=60f,beatsMs=LongArray(18){250L+it*1000},queenMaryRhythm=true,queenMaryReviewed=true)
        val merged=NativeAnalysisPolicy.mergeEvidence(legacy,corrected)
        assertEquals(60f,merged.bpm!!,0f); assertTrue(merged.queenMaryReviewed); assertTrue(merged.complete)
        assertNull(merged.localGrid(70_000))
    }
    @Test fun versionEightCacheRetainsLegacyStructureWithoutClaimingNativeReview() {
        val file=java.io.File.createTempFile("rhythm-legacy","bin")
        try {
            val source=NativeAnalysisPolicy.sourceFingerprint("a",null,"a")
            NativeAnalysisCacheCodec.write(file,source,track(90_000,true))
            java.io.RandomAccessFile(file,"rw").use { it.writeInt(8); it.setLength(it.length()-2) }
            val legacy=NativeAnalysisCacheCodec.read(file,source)!!
            assertTrue(legacy.analysis.complete); assertFalse(legacy.analysis.queenMaryReviewed)
            assertEquals(120,NativeAnalysisCacheCodec.readReliableBpm(file))
        } finally { file.delete() }
    }
    @Test fun currentCachePersistsActualFusionProvenance() {
        val file=java.io.File.createTempFile("rhythm-fusion","bin")
        try {
            val source=NativeAnalysisPolicy.sourceFingerprint("a",null,"a")
            NativeAnalysisCacheCodec.write(file,source,track().copy(queenMaryRhythm=true,queenMaryReviewed=true))
            val cached=NativeAnalysisCacheCodec.read(file,source)!!.analysis
            assertTrue(cached.queenMaryRhythm); assertTrue(cached.queenMaryReviewed)
        } finally { file.delete() }
    }
}
