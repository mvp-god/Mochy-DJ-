package com.mochyy.mochymusic.crossmix

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

class NativeCrossmixPolicyTest {
    private fun track(
        millis: Long = 4_000L, complete: Boolean = true,
        rms: FloatArray = floatArrayOf(0f, .001f, .1f, .1f),
        voice: FloatArray = floatArrayOf(0f, .1f, .9f, .1f),
    ) = TrackAnalysis(millis, complete, 120f, .9f,
        LongArray(16) { it * 250L }, intArrayOf(0, 4, 8, 12), intArrayOf(0),
        "C major", .8f, 0L, millis, floatArrayOf(0f, .1f, .8f, .7f),
        floatArrayOf(.1f, .2f), floatArrayOf(.3f, .4f), Vibe(.5f, .6f, .7f, .8f, false),
        voice, floatArrayOf(.1f, .3f, .6f), rms)

    private fun source(key: String? = "track", uri: String = "track") =
        NativeAnalysisPolicy.sourceFingerprint("track", key, uri)

    @Test fun resolvedUrlRotationDoesNotInvalidateStableProviderKey() {
        assertEquals(source("module|track", "https://a.test/stream?token=1"),
            source("module|track", "https://b.test/stream?token=2"))
    }
    @Test fun changingProviderCacheKeyChangesSource() {
        assertNotEquals(source("module|track"), source("track"))
    }
    @Test fun localSourceMoveChangesFingerprint() {
        assertNotEquals(source(uri = "content://local/1"), source(uri = "content://local/2"))
    }
    @Test fun directUnknownSourceWithoutCacheKeyIsNotReused() {
        assertNotEquals(source(null, "https://a.test/audio"), source(null, "https://b.test/audio"))
    }
    @Test fun fingerprintHasFixedSizeAndNoRawMetadata() {
        assertTrue(source("private|secret").matches(Regex("[0-9a-f]{64}")))
        assertFalse(source("private|secret").contains("secret"))
    }
    @Test fun completeShortTrackSatisfiesEitherRequest() {
        assertTrue(NativeAnalysisPolicy.usable(track(), true))
        assertTrue(NativeAnalysisPolicy.usable(track(), false))
    }
    @Test fun shortIncompleteHeadIsNotCachedAsEnough() {
        assertFalse(NativeAnalysisPolicy.usable(track(99_000L, false), false))
    }
    @Test fun fullHeadAnswersHeadButNotWhole() {
        val head = track(150_000L, false)
        assertTrue(NativeAnalysisPolicy.usable(head, false))
        assertFalse(NativeAnalysisPolicy.usable(head, true))
    }
    @Test fun cappedLongTrackDoesNotBecomeComplete() {
        val capped = track(NativeAnalysisPolicy.MaxTrackMs, false)
        assertTrue(NativeAnalysisPolicy.usable(capped, true))
        assertFalse(capped.complete)
        assertNull(capped.localGrid(NativeAnalysisPolicy.MaxTrackMs + 5000))
    }
    @Test fun trueEndCanHaveUnknownDuration() {
        assertTrue(NativeAnalysisPolicy.wholeStream(true, 0, 100_000_000))
    }
    @Test fun durationLimitIsNotNaturalEnd() {
        assertFalse(NativeAnalysisPolicy.wholeStream(false, 900_000_000, 900_000_000))
    }
    @Test fun prematurelyEndedKnownDurationIsNotComplete() {
        assertFalse(NativeAnalysisPolicy.wholeStream(true, 900_000_000, 100_000_000))
    }
    @Test fun completeCacheWinsAgainstPartial() {
        assertTrue(NativeAnalysisPolicy.preferExisting(track(), track(150_000L, false)))
    }
    @Test fun longerIncompleteCacheWinsAgainstShorterOne() {
        assertTrue(NativeAnalysisPolicy.preferExisting(track(150_000L, false), track(20_000L, false)))
        assertFalse(NativeAnalysisPolicy.preferExisting(track(20_000L, false), track(150_000L, false)))
    }
    @Test fun fullyMeasuredSilenceAllowsQuietWindow() {
        assertEquals(true, NativeAnalysisPolicy.quietWindow(track(), 50, 1_900))
    }
    @Test fun loudNormalizedZeroVocalIsUnknownNotQuiet() {
        assertNull(NativeAnalysisPolicy.quietWindow(track(voice = floatArrayOf(0f, 0f, 0f, 0f)), 2100, 2800))
    }
    @Test fun strongEstimatedVocalActivityRejectsQuietWindow() {
        assertEquals(false, NativeAnalysisPolicy.quietWindow(track(), 900, 2500))
    }
    @Test fun unmeasuredTailIsUnknown() {
        assertNull(NativeAnalysisPolicy.quietWindow(track(150_000, false), 150_000, 151_000))
        assertNull(NativeAnalysisPolicy.quietWindow(track(150_000, false), 100_000, 101_000))
    }
    @Test fun oldOrPreviewEvidenceCannotClaimQuiet() {
        assertNull(NativeAnalysisPolicy.quietWindow(track(rms = floatArrayOf()), 0, 1000))
    }
    @Test fun nonfiniteEvidenceCannotClaimQuiet() {
        assertNull(NativeAnalysisPolicy.quietWindow(track(rms = floatArrayOf(Float.NaN)), 0, 1000))
    }
    @Test fun invalidWindowIsUnknown() {
        assertNull(NativeAnalysisPolicy.quietWindow(track(), -1, 1))
        assertNull(NativeAnalysisPolicy.quietWindow(track(), 4, 4))
        assertNull(NativeAnalysisPolicy.quietWindow(track(), 20, 10))
    }
    @Test fun ambiguousSecondPreventsAQuietVerdict() {
        assertNull(NativeAnalysisPolicy.quietWindow(track(voice = floatArrayOf(0f, 0f, 0f, 0f)), 100, 3999))
    }
    @Test fun joinReusesWorkAndUpgradesHeadDemandBeforeExecution() {
        val registry = NativeAnalysisRequests<String>()
        val first = registry.acquire("id", false, false) { "one" }!!
        val second = registry.acquire("id", true, true) { error("duplicate") }!!
        assertSame(first.demand, second.demand)
        assertEquals(first.work, second.work)
        assertTrue(second.joined)
        assertTrue(first.demand.wholeTrack)
        assertTrue(first.demand.forEditor)
        assertNull(registry.release(second))
        assertFalse(first.demand.forEditor)
        assertFalse(first.demand.wholeTrack)
        assertEquals("one", registry.release(first))
    }
    @Test fun differentSourceKeysHaveDifferentWork() {
        val r = NativeAnalysisRequests<String>()
        assertNotEquals(r.acquire("id|source1", false, false) { "one" }!!.work,
            r.acquire("id|source2", false, false) { "two" }!!.work)
    }
    @Test fun cancellationIsOwnedByLastWaitingConsumer() {
        val r = NativeAnalysisRequests<String>()
        val a = r.acquire("id", false, false) { "one" }!!
        val b = r.acquire("id", false, false) { error("duplicate") }!!
        assertNull(r.release(a))
        assertNull(r.release(a))
        assertEquals("one", r.release(b))
        assertEquals("two", r.acquire("id", false, false) { "two" }!!.work)
    }
    @Test fun completedDemandCannotRemoveNewWork() {
        val r = NativeAnalysisRequests<String>()
        val a = r.acquire("id", false, false) { "one" }!!
        r.finished("id", a.demand)
        val b = r.acquire("id", true, true) { "two" }!!
        r.finished("id", a.demand)
        assertNull(r.release(a))
        assertEquals("two", r.release(b))
    }
    @Test fun queueLimitRejectsNewKeysButNotJoins() {
        val r = NativeAnalysisRequests<String>(1)
        val a = r.acquire("a", false, false) { "a" }!!
        val joined = r.acquire("a", true, false) { error("duplicate") }!!
        assertNull(r.acquire("b", false, false) { error("capacity") })
        assertNull(r.release(joined))
        assertEquals("a", r.release(a))
        assertNotNull(r.acquire("b", false, false) { "b" })
    }
    @Test fun automaticAnalysisYieldsToThermalBudget() {
        assertFalse(NativeAnalysisPolicy.allowed(false, true, false, false, false, true))
        assertTrue(NativeAnalysisPolicy.allowed(true, true, false, false, false, true))
    }
    @Test fun automaticAnalysisYieldsToLyraAndSettings() {
        assertFalse(NativeAnalysisPolicy.allowed(true, true, false, true, false, true))
        assertFalse(NativeAnalysisPolicy.allowed(true, true, false, false, true, true))
    }
    @Test fun explicitEditorDoesNotOverrideSevereOrLowMemoryLimits() {
        assertFalse(NativeAnalysisPolicy.allowed(false, false, true, false, false, true))
        assertFalse(NativeAnalysisPolicy.allowed(true, true, true, false, false, false))
        assertTrue(NativeAnalysisPolicy.allowed(false, true, true, false, false, true))
    }
    @Test fun cacheRoundTripRetainsObservedData() {
        withFile { file ->
            val original = track()
            NativeAnalysisCacheCodec.write(file, source(), original)
            val stored = NativeAnalysisCacheCodec.read(file, source())!!
            assertEquals(source(), stored.source)
            assertEquals(original.bpm, stored.analysis.bpm)
            assertEquals(original.complete, stored.analysis.complete)
            assertArrayEquals(original.beatsMs, stored.analysis.beatsMs)
            assertArrayEquals(original.barBeats, stored.analysis.barBeats)
            assertArrayEquals(original.peakRms, stored.analysis.peakRms, 0f)
            assertArrayEquals(original.vocal, stored.analysis.vocal, 0f)
            assertEquals(true, NativeAnalysisPolicy.quietWindow(stored.analysis, 0, 1900))
        }
    }
    @Test fun oldAlgorithmVersionIsNotTreatedAsCurrentEvidence() {
        withFile { file ->
            NativeAnalysisCacheCodec.write(file, source(), track())
            RandomAccessFile(file, "rw").use { it.writeInt(NativeAnalysisCacheCodec.Version - 1) }
            assertNull(NativeAnalysisCacheCodec.read(file))
            assertNull(NativeAnalysisCacheCodec.readReliableBpm(file))
        }
    }
    @Test fun cacheRejectsMismatchedSource() {
        withFile { file ->
            NativeAnalysisCacheCodec.write(file, source(), track())
            assertNull(NativeAnalysisCacheCodec.read(file, source("other")))
        }
    }
    @Test fun cacheRejectsTruncatedAndTrailingData() {
        withFile { file ->
            NativeAnalysisCacheCodec.write(file, source(), track())
            file.appendBytes(byteArrayOf(99))
            assertNull(NativeAnalysisCacheCodec.read(file))
            file.writeBytes(byteArrayOf(1,2))
            assertNull(NativeAnalysisCacheCodec.read(file))
        }
    }
    @Test fun cacheRejectsInvalidArrayLengthBeforeAllocation() {
        withFile { file ->
            NativeAnalysisCacheCodec.write(file, source(), track())
            // Version + fingerprint UTF (2+64 bytes) + analyzedMs + complete + BPM + BPM confidence.
            RandomAccessFile(file, "rw").use { it.seek(4+2+64+8+1+4+4L); it.writeInt(Int.MAX_VALUE) }
            assertNull(NativeAnalysisCacheCodec.read(file))
        }
    }
    @Test fun cachedHeaderReportsRealReliableBpmOnly() {
        withFile { file ->
            NativeAnalysisCacheCodec.write(file, source(), track())
            assertEquals(120, NativeAnalysisCacheCodec.readReliableBpm(file))
            NativeAnalysisCacheCodec.write(file, source(), track().copy(bpmConfidence = .1f))
            assertNull(NativeAnalysisCacheCodec.readReliableBpm(file))
        }
    }
    @Test fun actualDspSilenceProducesMeasuredQuietEvidence() {
        val a = analyze(12) { 0f }
        assertEquals(true, NativeAnalysisPolicy.quietWindow(a, 1000, 10_000))
        assertFalse(a.isBeatReliable)
    }
    @Test fun actualDspConstantToneDoesNotBecomeQuietThroughNormalization() {
        val rate = StreamingTrackAnalyzer.SampleRate
        val a = analyze(12) { (.35 * sin(2 * PI * 440.0 * it / rate)).toFloat() }
        assertTrue(a.peakRms.any { it > .1f })
        assertNotEquals(true, NativeAnalysisPolicy.quietWindow(a, 1000, 10_000))
    }
    @Test fun actualDspPulseTrackRetainsTempoAndBeatCoverage() {
        val rate = StreamingTrackAnalyzer.SampleRate
        val a = analyze(45) { i ->
            val t = i % (rate / 2)
            val kick = if (t < rate / 9) .8 * exp(-t / (.025 * rate)) * sin(2*PI*75*t/rate) else 0.0
            (kick + .03 * sin(2*PI*220*i/rate)).toFloat()
        }
        assertNotNull(a.bpm)
        assertEquals(120f, a.bpm!!, 2f)
        assertTrue(a.beatsMs.size >= 16)
        assertTrue(a.analyzedMs >= 44_000)
    }
    @Test fun nativeDspFftEvidenceDoesNotDependOnPcmChunkPartition() {
        val rate = StreamingTrackAnalyzer.SampleRate
        val signal: (Int) -> Float = { (.3 * sin(2*PI*197.0*it/rate)).toFloat() }
        val a = analyze(10, 257, signal)
        val b = analyze(10, 4096, signal)
        assertArrayEquals(a.peakRms, b.peakRms, 0f)
        assertArrayEquals(a.vocal, b.vocal, 0f)
        assertEquals(a.analyzedMs,b.analyzedMs)
    }
    @Test fun fallbackNeverExceedsRemainingTrackDuration() {
        assertEquals(3000.0, NativeAnalysisPolicy.boundedFadeMs(9000.0, 3000), 0.0)
        assertEquals(9000.0, NativeAnalysisPolicy.boundedFadeMs(9000.0, 20_000), 0.0)
    }

    @Test fun antiphaseStereoCannotBeMisreportedAsQuiet() {
        val rate = StreamingTrackAnalyzer.SampleRate
        val analyzer = StreamingTrackAnalyzer()
        val resampler = MonoResampler()
        val chunk = ShortArray(rate * 2) { if (it % 2 == 0) 12_000 else -12_000 }
        repeat(12) { resampler.push(java.nio.ShortBuffer.wrap(chunk), 2, rate, analyzer) }
        val measured = analyzer.finish(true)!!.copy(peakRms = resampler.measuredPeakLevels())
        assertTrue(measured.peakRms.all { it > .3f })
        assertNotEquals(true, NativeAnalysisPolicy.quietWindow(measured, 1000, 10_000))
    }
    @Test fun resamplerPreservesConstantSourceLevelAcrossIrregularChunks() {
        val rate = 48_000
        val analyzer = StreamingTrackAnalyzer()
        val resampler = MonoResampler()
        val chunk = ShortArray(333 * 2) { 8192 }
        repeat(1600) { resampler.push(java.nio.ShortBuffer.wrap(chunk), 2, rate, analyzer) }
        val result = resampler.measuredPeakLevels()
        assertTrue(result.size >= 10)
        assertTrue(result.all { kotlin.math.abs(it - .25f) < 0.0001f })
    }

    private fun withFile(block: (File)->Unit) {
        val file = File.createTempFile("native-track", ".bin")
        try { block(file) } finally { file.delete() }
    }
    private fun analyze(seconds: Int, chunk: Int = 4096, signal: (Int)->Float): TrackAnalysis {
        val analyzer = StreamingTrackAnalyzer()
        val samples = FloatArray(chunk)
        var offset = 0
        val total = seconds * StreamingTrackAnalyzer.SampleRate
        while (offset < total) {
            val n = minOf(chunk, total - offset)
            for (i in 0 until n) samples[i] = signal(offset+i)
            analyzer.feed(samples, n); offset += n
        }
        return analyzer.finish(true)!!
    }
}
