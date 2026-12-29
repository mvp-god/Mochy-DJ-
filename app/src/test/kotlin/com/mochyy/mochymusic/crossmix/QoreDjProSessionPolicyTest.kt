package com.mochyy.mochymusic.crossmix

import com.mochyy.mochymusic.constants.CrossmixTempoMatch
import com.mochyy.mochymusic.playback.QoreSessionTempo
import com.mochyy.mochymusic.playback.CrossmixDirector
import com.mochyy.mochymusic.playback.audio.CrossmixDjDrops
import com.mochyy.mochymusic.ui.component.DjQoreMonitorSnapshot
import com.mochyy.mochymusic.ui.component.DjQorePair
import com.mochyy.mochymusic.ui.component.reasonText
import com.mochyy.mochymusic.ui.component.relativeDbText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QoreDjProSessionPolicyTest {

    private fun reliableTrack(
        bpm: Float = 124f,
        analyzedMs: Long = 200_000L,
        energy: Float = 0.72f,
        vocal: Float = 0.08f,
        queenMaryReviewed: Boolean = true,
    ): TrackAnalysis {
        val beatMs = 60_000.0 / bpm
        val beatCount = (analyzedMs / beatMs).toInt().coerceAtLeast(32)
        val beats = LongArray(beatCount) { (it * beatMs).toLong() }
        val bars = IntArray((beatCount + 3) / 4) { it * 4 }
        val seconds = (analyzedMs / 1_000L).toInt().coerceAtLeast(20)
        return TrackAnalysis(
            analyzedMs = analyzedMs,
            complete = analyzedMs >= 150_000L,
            bpm = bpm,
            bpmConfidence = 0.90f,
            beatsMs = beats,
            barBeats = bars,
            sectionBars = intArrayOf(0, 8, 16),
            key = "8A",
            keyConfidence = 0.9f,
            leadingSilenceEndMs = 0L,
            trailingSilenceStartMs = analyzedMs,
            energy = FloatArray(seconds) { energy },
            bass = FloatArray(seconds) { 0.6f },
            brightness = FloatArray(seconds) { 0.5f },
            vibe = Vibe(energy, 0.8f, 0.5f, 0.6f, false),
            vocal = FloatArray(seconds) { vocal },
            peakRms = FloatArray(seconds) { 0.35f },
            queenMaryRhythm = queenMaryReviewed,
            queenMaryReviewed = queenMaryReviewed,
        )
    }

    // --- T02: Rhythm Head Readiness & Structured Diagnostics ---

    @Test fun rhythmHeadReadyRequiresReliableQmReviewed15sCoverage() {
        assertTrue(NativeAnalysisPolicy.rhythmHeadReady(reliableTrack(analyzedMs = 20_000L)))
        assertFalse(NativeAnalysisPolicy.rhythmHeadReady(reliableTrack(analyzedMs = 10_000L)))
        assertFalse(NativeAnalysisPolicy.rhythmHeadReady(reliableTrack(analyzedMs = 20_000L, queenMaryReviewed = false)))
        assertFalse(NativeAnalysisPolicy.rhythmHeadReady(reliableTrack(analyzedMs = 20_000L).copy(bpmConfidence = 0.2f)))
        assertFalse(NativeAnalysisPolicy.rhythmHeadReady(null))
    }

    @Test fun diagnoseDeckRhythmReturnsExactStructuredReasons() {
        val good = reliableTrack()
        assertEquals("ready", NativeAnalysisPolicy.diagnoseDeckRhythm(good, null, false))
        assertEquals("direct_only_provider", NativeAnalysisPolicy.diagnoseDeckRhythm(null, null, true))
        assertEquals("timeout", NativeAnalysisPolicy.diagnoseDeckRhythm(null, "analysis timeout after 40s", false))
        assertEquals("low_confidence", NativeAnalysisPolicy.diagnoseDeckRhythm(null, "rhythm recovery bounded: low confidence", false))
        assertEquals("insufficient_coverage", NativeAnalysisPolicy.diagnoseDeckRhythm(null, "insufficient audio for analysis", false))
        assertEquals("source_unavailable", NativeAnalysisPolicy.diagnoseDeckRhythm(null, "analysis failed: IOException", false))
        assertEquals("queued", NativeAnalysisPolicy.diagnoseDeckRhythm(null, null, false, queued = true))
        assertEquals("stale_cache", NativeAnalysisPolicy.diagnoseDeckRhythm(good.copy(bpmConfidence = 0.2f, queenMaryReviewed = false), null, false))
        assertEquals("no_pcm", NativeAnalysisPolicy.diagnoseDeckRhythm(null, null, false))
    }

    @Test fun nativeAnalysisRequestsTracksActiveLeaseState() {
        val reqs = NativeAnalysisRequests<String>(4)
        assertFalse(reqs.isActive("k1"))
        val lease = reqs.acquire("k1", whole = false, editor = false, rhythm = true) { "work" }
        assertNotNull(lease)
        assertTrue(reqs.isActive("k1"))
        reqs.release(lease!!)
        assertFalse(reqs.isActive("k1"))
    }

    // --- T03: Full 33-Style Catalog, 8 Composite Recipes & Bag Rotation ---

    @Test fun styleCatalogPreserves33OrdinalsAndExpandsDjProEligible() {
        assertEquals(33, CrossmixStyle.entries.size)
        assertEquals(27, CrossmixStyle.SignatureEchoDrop.ordinal)
        assertEquals(6, CrossmixStyle.entries.count { it.isPerformance })
        assertEquals(28, CrossmixStyle.entries.count { it.isDjProEligible })
        assertFalse(CrossmixStyle.SilkBlend.isDjProEligible)
        assertFalse(CrossmixStyle.FarAway.isDjProEligible)
        assertFalse(CrossmixStyle.Dampen.isDjProEligible)
        assertTrue(CrossmixStyle.Backspin.isDjProEligible)
        assertTrue(CrossmixStyle.TapeStop.isDjProEligible)
        assertTrue(CrossmixStyle.LoopRoll.isDjProEligible)
        assertTrue(CrossmixStyle.StutterGate.isDjProEligible)
        assertTrue(CrossmixStyle.DubThrow.isDjProEligible)
    }

    @Test fun performanceProfileAllowsExpressiveFlavourStylesWithoutTouchingOriginalOrSubtle() {
        assertTrue(CrossmixProfile.Performance.allowsAutomatic(CrossmixStyle.DubThrow, stunts = true))
        assertTrue(CrossmixProfile.Performance.allowsAutomatic(CrossmixStyle.ReverbWash, stunts = true))
        assertTrue(CrossmixProfile.Performance.allowsAutomatic(CrossmixStyle.StutterGate, stunts = true))
        assertFalse(CrossmixProfile.Original.allowsAutomatic(CrossmixStyle.DubThrow, stunts = true))
        assertFalse(CrossmixProfile.Subtle.allowsAutomatic(CrossmixStyle.DubThrow, stunts = true))
        assertFalse(CrossmixProfile.Performance.allowsAutomatic(CrossmixStyle.DubThrow, stunts = false))
    }

    @Test fun qoreDjRecipeMapsAllEightCompositeRecipes() {
        assertEquals(QoreDjRecipe.CLUB_LIFT, QoreDjRecipe.forStyle(CrossmixStyle.ClubSweep))
        assertEquals(QoreDjRecipe.ECHO_RELEASE, QoreDjRecipe.forStyle(CrossmixStyle.SignatureEchoDrop))
        assertEquals(QoreDjRecipe.VINYL_SWITCH, QoreDjRecipe.forStyle(CrossmixStyle.Backspin, variation = 0))
        assertEquals(QoreDjRecipe.SCRATCH_BREAK, QoreDjRecipe.forStyle(CrossmixStyle.Backspin, variation = 2))
        assertEquals(QoreDjRecipe.LATIN_HEAT, QoreDjRecipe.forStyle(CrossmixStyle.DrumRollRelease))
        assertEquals(QoreDjRecipe.ATMOSPHERIC_FLOW, QoreDjRecipe.forStyle(CrossmixStyle.AtmosphericDrop))
        assertEquals(QoreDjRecipe.ENERGY_SWITCH, QoreDjRecipe.forStyle(CrossmixStyle.ReverseCymbal))
        assertEquals(QoreDjRecipe.HARMONIC_BLEND, QoreDjRecipe.forStyle(CrossmixStyle.BassSwap))
        assertEquals(8, QoreDjRecipe.entries.size)
    }

    @Test fun brainBagWithoutReplacementAvoidsImmediateFamilyAndStyleRepeatsOver12Turns() {
        val scores = mapOf(
            CrossmixStyle.SignatureEchoDrop to 5.0f,
            CrossmixStyle.ClubSweep to 5.0f,
            CrossmixStyle.DrumRollRelease to 5.0f,
            CrossmixStyle.AtmosphericDrop to 5.0f,
            CrossmixStyle.ReverseCymbal to 5.0f,
            CrossmixStyle.BeatLoopImpact to 5.0f,
            CrossmixStyle.Backspin to 5.0f,
            CrossmixStyle.BassSwap to 5.0f,
            CrossmixStyle.SilkBlend to 9.0f, // Plain fade excluded by isDjProEligible
        )
        val heardStyles = mutableListOf<CrossmixStyle>()
        val heardFamilies = mutableListOf<MergeFxFamily>()
        repeat(12) { turn ->
            val pick = CrossmixDjBrain.chooseExpressive(scores, heardStyles, heardFamilies, seed = 42 + turn)
            assertNotNull(pick)
            assertTrue(pick!!.isDjProEligible)
            if (heardStyles.isNotEmpty()) {
                assertNotEquals(heardStyles.last(), pick)
                assertNotEquals(heardFamilies.last(), MergeFxFamily.of(pick))
            }
            heardStyles += pick
            heardFamilies += MergeFxFamily.of(pick)
        }
        assertTrue(heardStyles.distinct().size >= 6)
        assertTrue(heardFamilies.distinct().size >= 5)
    }

    @Test fun plannerExpandsCatalogBeyondSixSignatureStylesAfterInitialRotation() {
        val a = CrossmixTrackInput("songA", 200_000L, reliableTrack(124f, energy = 0.55f), null)
        val b = CrossmixTrackInput("songB", 200_000L, reliableTrack(124f, energy = 0.55f), null)
        val settings = CrossmixSettings(profile = CrossmixProfile.Performance, stunts = true, alwaysMix = false)
        val rotation = CrossmixPerformanceRotation()
        val picked = mutableListOf<CrossmixStyle>()
        repeat(12) { idx ->
            val plan = CrossmixPlanner.plan(
                a.copy(mediaId = "a$idx"),
                b.copy(mediaId = "b$idx"),
                settings,
                rotation.snapshot(),
            )
            picked += plan.style
            rotation.record(plan.style)
        }
        assertTrue(picked.take(6).all { it.isPerformance })
        assertTrue(picked.drop(6).any { !it.isPerformance && it.isDjProEligible })
    }

    @Test fun nonBeatExpressiveStyleRotatesAcrossExpandedPoolWithoutLastTwoRepeat() {
        val heard = mutableListOf<CrossmixStyle>()
        repeat(5) {
            val style = CrossmixDjBrain.nonBeatExpressiveStyle(alwaysMix = false, heardStyles = heard, energyDelta = 0.05f)
            assertFalse(style in heard.takeLast(2))
            heard += style
        }
        assertTrue(heard.distinct().size >= 4)
    }

    @Test fun briefTempoPeakSupportsExpandedDjStylesWhenSafe() {
        assertEquals(1.55f, CrossmixDjBrain.briefTempoPeak(true, true, 0.1f, 0.7f, CrossmixStyle.LoopRoll), 0.001f)
        assertEquals(1.50f, CrossmixDjBrain.briefTempoPeak(true, true, 0.1f, 0.7f, CrossmixStyle.RiserBuild), 0.001f)
        assertEquals(1.50f, CrossmixDjBrain.briefTempoPeak(true, true, 0.1f, 0.7f, CrossmixStyle.ThunderDrop), 0.001f)
        assertEquals(1.0f, CrossmixDjBrain.briefTempoPeak(true, true, 0.5f, 0.7f, CrossmixStyle.LoopRoll), 0.001f)
    }

    // --- T04: Backspin Scratch Variation ---

    @Test fun backspinVariation2ActivatesDeckScratchWhileVariation0StaysSpinBack() {
        val fxScratch = FxParams()
        CrossmixStyle.Backspin.evaluate(CrossmixRole.Outgoing, beat = 7.0f, length = 8f, swap = 8f, variation = 2, out = fxScratch)
        assertEquals(FxParams.Deck.Scratch, fxScratch.deck)
        assertTrue(fxScratch.deckAmount > 0f)

        val fxSpin = FxParams()
        CrossmixStyle.Backspin.evaluate(CrossmixRole.Outgoing, beat = 7.0f, length = 8f, swap = 8f, variation = 0, out = fxSpin)
        assertEquals(FxParams.Deck.SpinBack, fxSpin.deck)
    }

    // --- T05: Flexible Session Phrases ---

    @Test fun eligibleSessionPhraseSupports8And16And32And64Pulses() {
        assertTrue(QoreSessionTempo.eligibleSessionPhrase(10_000L, 120_000L, 12_000L, 500f, 8, null))
        assertTrue(QoreSessionTempo.eligibleSessionPhrase(10_000L, 120_000L, 12_000L, 500f, 16, null))
        assertTrue(QoreSessionTempo.eligibleSessionPhrase(10_000L, 120_000L, 12_000L, 500f, 32, null))
        assertTrue(QoreSessionTempo.eligibleSessionPhrase(10_000L, 120_000L, 12_000L, 500f, 64, null))
        assertFalse(QoreSessionTempo.eligibleSessionPhrase(10_000L, 120_000L, 12_000L, 500f, 4, null))
        assertFalse(QoreSessionTempo.eligibleSessionPhrase(10_000L, 20_000L, 12_000L, 500f, 32, null))
        assertFalse(QoreSessionTempo.eligibleSessionPhrase(10_000L, 120_000L, 12_000L, 500f, 16, boundaryMs = 18_000L))
    }

    @Test fun accompanimentUsesCoveredLocalPhaseAfterThePcmPlayheadWithoutDeckB() {
        val track = reliableTrack(analyzedMs = 20_000L, energy = .13f, vocal = .8f)
        val phrase = checkNotNull(CrossmixDirector.sessionPhrase(track, 7_000L, 8_100L, -1L, 160_000L, null))
        assertTrue(phrase.anchorMs >= 8_220L)
        assertTrue(phrase.endMs <= track.beatsMs.last())
        assertTrue(phrase.chill)
        assertTrue(phrase.energy < .18f)
        assertTrue(CrossmixDirector.sessionPhrase(track, 22_000L, 23_000L, -1L, 160_000L, null) == null)
        assertTrue(CrossmixDirector.sessionPhrase(track.copy(bpmConfidence = .1f), 7_000L, 8_100L, -1L, 160_000L, null) == null)
    }

    // --- T06: Contextual Drop Spacing ---

    @Test fun contextualDropGateRespectsEnergySpacingVocalsAndLyraClock() {
        assertTrue(CrossmixDjDrops.shouldTriggerContextual(1, energyDelta = 0.20f, vocalActive = false, clockSpeechActive = false, isSessionOpening = false))
        assertFalse(CrossmixDjDrops.shouldTriggerContextual(1, energyDelta = 0.05f, vocalActive = false, clockSpeechActive = false, isSessionOpening = false))
        assertTrue(CrossmixDjDrops.shouldTriggerContextual(2, energyDelta = 0.05f, vocalActive = false, clockSpeechActive = false, isSessionOpening = false))
        assertFalse(CrossmixDjDrops.shouldTriggerContextual(3, energyDelta = 0.30f, vocalActive = true, clockSpeechActive = false, isSessionOpening = false))
        assertFalse(CrossmixDjDrops.shouldTriggerContextual(3, energyDelta = 0.30f, vocalActive = false, clockSpeechActive = true, isSessionOpening = false))
        assertTrue(CrossmixDjDrops.shouldTriggerContextual(0, energyDelta = 0f, vocalActive = false, clockSpeechActive = false, isSessionOpening = true))
    }

    // --- T10: Auditable Monitor, Privacy & Translations ---

    @Test fun monitorSeparatesSessionDropFromManualPreviewAndProtectsPrivacy() {
        val snap = DjQoreMonitorSnapshot(
            phase = DjSessionPhase.READY,
            effectiveSpeed = 1.06f,
            baseSpeed = 1.06f,
            outgoingBpm = 124f,
            incomingBpm = 126f,
            outgoingConfidence = 0.9f,
            incomingConfidence = 0.85f,
            nextTitle = "Secret Personal Song Title",
            sessionDrop = null,
            lastPreviewDrop = "dj_1",
            lastPreviewRms = 0.045f,
            lastPreviewPeak = 0.32f,
            outgoingAnalysisReason = "ready",
            incomingAnalysisReason = "queued",
            history = listOf("opening:dj_8", "beat:club:16"),
            last = DjQorePair(
                pairId = "secret-id-123",
                sessionId = 1L,
                epoch = 1L,
                style = CrossmixStyle.ClubSweep,
                family = MergeFxFamily.FILTER_BASS_SWAP,
                beatMatched = true,
                dryRms = 0.25f,
                wetRms = 0.08f,
                masterPeak = 0.88f,
            ),
            sessionId = 1L,
            epoch = 1L,
        )
        val report = snap.privateReport()
        assertFalse(report.contains("Secret Personal Song Title"))
        assertFalse(report.contains("secret-id-123"))
        assertTrue(report.contains("deckStatus=Beat grid ready/Queued for beat analysis"))
        assertTrue(report.contains("last preview RMS/peak=0.0450/0.3200"))
        assertTrue(report.contains("history=2"))
        assertTrue(report.contains("dry/wet/master=0.2500/0.0800/0.8800"))
    }

    @Test fun relativeDbTextComputesAccurateDecibelsAndHandlesInvalidInputs() {
        assertEquals("-6.0 dB", relativeDbText(0.10f, 0.20f))
        assertEquals("+0.0 dB", relativeDbText(0.20f, 0.20f))
        assertEquals("—", relativeDbText(0f, 0.20f))
        assertEquals("—", relativeDbText(0.10f, 0f))
        assertEquals("—", relativeDbText(Float.NaN, 0.20f))
        assertEquals("—", relativeDbText(null, 0.20f))
    }

    @Test fun reasonTextTranslatesAllNewDeckDiagnosticCodesInSpanishAndEnglish() {
        val codes = listOf(
            "ready", "no_pcm", "source_unavailable", "insufficient_coverage",
            "timeout", "queued", "stale_cache", "low_confidence",
            "direct_only_provider", "no_local_phase",
        )
        for (code in codes) {
            val es = reasonText(code, spanish = true)
            val en = reasonText(code, spanish = false)
            assertTrue("Spanish missing for $code", es.isNotBlank() && !es.contains('_'))
            assertTrue("English missing for $code", en.isNotBlank() && !en.contains('_'))
            assertNotEquals("Expected localized translation for $code", es, en)
        }
    }

    @Test fun noPlanExpandsBeyondThreeSignatureStylesAfterTheyHaveRotated() {
        val a = CrossmixTrackInput("songA", 200_000L, null, null)
        val b = CrossmixTrackInput("songB", 200_000L, null, null)
        val settings = CrossmixSettings(profile = CrossmixProfile.Performance, stunts = true, alwaysMix = false)
        val history = listOf(
            CrossmixStyle.AtmosphericDrop,
            CrossmixStyle.SignatureEchoDrop,
            CrossmixStyle.ReverseCymbal,
        )
        val plan = CrossmixPlanner.plan(a, b, settings, history)
        assertTrue(plan.style.isDjProEligible)
        assertFalse(plan.beatMatched)
        assertEquals("outgoing_grid_unavailable", plan.fallbackReason)
    }

    @Test fun djProSessionPreservesNoTempoStretchWhenTempoMatchOff() {
        val a = CrossmixTrackInput("a", 200_000L, reliableTrack(120f), null)
        val b = CrossmixTrackInput("b", 200_000L, reliableTrack(120f), null)
        val settings = CrossmixSettings(
            profile = CrossmixProfile.Performance,
            stunts = true,
            tempoMatch = CrossmixTempoMatch.OFF,
        )
        val plan = CrossmixPlanner.plan(a, b, settings)
        assertEquals(1f, plan.targetPeakTempo, 0.001f)
    }

    @Test fun sessionTempoOffIsUnityAndOnIsCappedAt106() {
        QoreSessionTempo.boost = false
        assertEquals(1f, QoreSessionTempo.Base, 0f)
        assertEquals(1f, QoreSessionTempo.Max, 0f)
        QoreSessionTempo.boost = true
        try {
            assertEquals(1.06f, QoreSessionTempo.Base, 0.0001f)
            assertEquals(1.06f, QoreSessionTempo.Max, 0.0001f)
            val matched = QoreSessionTempo.matched(1f, 1f, factor = 1f, targetPeak = 1f)
            assertEquals(1.06f, matched.outgoing, 0.0001f)
            assertEquals(1.06f, matched.incoming, 0.0001f)
        } finally { QoreSessionTempo.boost = false }
    }

    @Test fun vocalClipsStatusRemainsHonestPartialInstrumentalSynthOnly() {
        assertEquals(11, CrossmixDjDrops.bank.size)
        assertEquals(3, CrossmixDjDrops.bank.map { it.family }.distinct().size)
    }
}
