package com.mochyy.mochymusic.playback.dj

import com.mochyy.mochymusic.utils.QoreBugReport
import org.junit.Assert.*
import org.junit.Test

class LyraPlaybackConsistencyTest {
    @Test fun releasedIncomingDeckGetsOnlyItsOwnShortOpening() {
        assertTrue(FmLyraReliability.safeHandoffWindow(20_000, 20_000))
        assertTrue(FmLyraReliability.safeHandoffWindow(28_000, 20_000))
        assertFalse(FmLyraReliability.safeHandoffWindow(28_001, 20_000))
        assertFalse(FmLyraReliability.safeHandoffWindow(19_999, 20_000))
    }

    @Test fun incomingCuePositionDoesNotBecomeSpeechDeadlineAfterNaturalRelease() {
        val handoff = FmPerformanceHandoff()
        handoff.begin("entry-B", 7, 1_000)
        assertTrue(handoff.inWindow("entry-B", 7, 15_000, preparing = true))
        handoff.release("entry-B", 7, 16_000)
        assertTrue(handoff.inWindow("entry-B", 7, 16_000, preparing = false))
        assertFalse(handoff.inWindow("entry-C", 7, 16_000, preparing = false))
        assertFalse(handoff.inWindow("entry-B", 8, 16_000, preparing = false))
        assertFalse(handoff.inWindow("entry-B", 7, 30_001, preparing = false))
    }

    @Test fun actualMixBlocksButReleasedTempoTailDoesNot() {
        assertTrue(FmTransitionPolicy.blocks(armed = false, outgoingStillActive = true))
        assertFalse(FmTransitionPolicy.blocks(armed = false, outgoingStillActive = false))
        assertTrue(FmTransitionPolicy.blocks(armed = true, outgoingStillActive = false))
    }

    @Test fun clockCanRescueItsSlotWithoutImmediatelyInterruptingPriorityPreparation() {
        assertFalse(FmLyraReliability.clockMayPreemptUnheard(true, 29_999))
        assertTrue(FmLyraReliability.clockMayPreemptUnheard(true, 30_000))
        assertTrue(FmLyraReliability.clockMayPreemptUnheard(false, 0))
        assertTrue(LyraTimeSync.ClockDispatchDeadlineMs < 60_000)
    }

    @Test fun progressiveUnknownDurationCanUseBoundedAdaptivePauseEstimate() {
        val estimate = FmLyraReliability.estimatedSpeechMs(song = true, greeting = false, hour = false)
        assertTrue(FmAdaptivePolicy.shouldPause("adaptive", true, false, true, estimate))
        assertFalse(FmAdaptivePolicy.shouldPause("overlay", true, false, true, estimate))
        assertFalse(FmAdaptivePolicy.shouldPause("adaptive", true, false, false, estimate))
        assertFalse(FmAdaptivePolicy.shouldPause("adaptive", false, false, true, estimate))
    }

    @Test fun genuineNewListeningSessionAfterAfternoonIdleClearsSchedulerCooldown() {
        val scheduler = FmSmartScheduler()
        scheduler.observePlayback(0, true, 2026361)
        scheduler.finished(listOf(FmIntervention.SONG), 1_000)
        scheduler.observePlayback(2_000, false, 2026361)
        assertEquals(FmSmartScheduler.PlaybackChange.NEW_SESSION,
            scheduler.observePlayback(2_000 + 15 * 60_000, true, 2026361))
        assertEquals(listOf(FmIntervention.GREETING, FmIntervention.SONG), scheduler.select(
            2_000 + 15 * 60_000, setOf(FmIntervention.GREETING, FmIntervention.SONG), false, true))
    }

    @Test fun heardGreetingCannotBeRearmedButUnheardExhaustionCanRecoverOnce() {
        val gate = FmIntelligence()
        gate.failGreeting(0)
        gate.failGreeting(6_000)
        gate.failGreeting(12_000)
        assertTrue(gate.greetingExhausted())
        assertTrue(gate.rearmUnheardOnResume())
        assertTrue(gate.greetingDue(true, 18_000))
        gate.consumeGreeting()
        assertFalse(gate.rearmUnheardOnResume())
        assertFalse(gate.greetingDue(true, 100_000))
    }

    @Test fun editorialCueIsControlledAndMinimalClockHasNoExtraSpeech() {
        assertEquals("[calm] Una canción.", FmExpressiveVoice.fishText(
            "s3-pro", FmPersonality.CHARISMATIC, "Una canción.", true, false, "calm"))
        assertEquals("Son las cinco.", FmExpressiveVoice.fishText(
            "s3-pro", FmPersonality.CHARISMATIC, "Son las cinco.", true, false, "neutral"))
        assertEquals("Una canción.", FmExpressiveVoice.fishText(
            "s3-pro", FmPersonality.CHARISMATIC, "Una canción.", false, false, "calm"))
        assertEquals("[calm, clear] Boletín.", FmExpressiveVoice.fishText(
            "s3-pro", FmPersonality.HUMOR, "Boletín.", true, true, "chuckling"))
    }

    @Test fun actualAudibleAnnouncementIsNotRetriedOnTheSameEntry() {
        val gate = DjAnnouncementGate()
        gate.observe("A")
        assertTrue(gate.canStart(0, 0))
        gate.completed(1_000)
        gate.interrupted(2_000)
        gate.failed(3_000)
        assertFalse(gate.canStart(8_000, 0))
        gate.observe("B")
        assertTrue(gate.canStart(8_000, 0))
    }

    @Test fun recentOmissionExportContainsOnlyFixedPublicReasonLabels() {
        assertEquals(listOf("SONG_WINDOW_MISSED", "CLOCK_DEADLINE", "HANDOFF_RELEASE"),
            QoreBugReport.lyraEvents("SONG_WINDOW_MISSED;private title;CLOCK_DEADLINE;sk-secret;HANDOFF_RELEASE"))
    }
}
