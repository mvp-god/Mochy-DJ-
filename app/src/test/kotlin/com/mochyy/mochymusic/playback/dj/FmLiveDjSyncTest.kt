package com.mochyy.mochymusic.playback.dj

import com.mochyy.mochymusic.crossmix.CrossmixProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FmLiveDjSyncTest {

    @Test fun clockOnlyAllowsOnlyHourDuringPerformanceWhenLyraEnabled() {
        assertTrue(FmClockOnlyPolicy.isClockOnlyActive(CrossmixProfile.Performance, lyraEnabled = true))
        assertFalse(FmClockOnlyPolicy.isClockOnlyActive(CrossmixProfile.Performance, lyraEnabled = false))
        assertFalse(FmClockOnlyPolicy.isClockOnlyActive(CrossmixProfile.Original, lyraEnabled = true))

        assertTrue(FmClockOnlyPolicy.allowsIntervention(FmIntervention.HOUR, CrossmixProfile.Performance, lyraEnabled = true))
        for (blocked in listOf(
            FmIntervention.SONG, FmIntervention.GREETING, FmIntervention.FACT,
            FmIntervention.CONTEXT, FmIntervention.WEATHER, FmIntervention.NEWS,
        )) {
            assertFalse(FmClockOnlyPolicy.allowsIntervention(blocked, CrossmixProfile.Performance, lyraEnabled = true))
            assertTrue(FmClockOnlyPolicy.allowsIntervention(blocked, CrossmixProfile.Original, lyraEnabled = true))
        }
        assertFalse(FmClockOnlyPolicy.allowsIntervention(FmIntervention.HOUR, CrossmixProfile.Performance, lyraEnabled = false))
    }

    @Test fun clockOnlyFilterRetainsOnlyHourAndSuppressesAutoReplies() {
        val all = FmIntervention.values().toSet()
        assertEquals(setOf(FmIntervention.HOUR), FmClockOnlyPolicy.filterReady(all, CrossmixProfile.Performance, true))
        assertTrue(FmClockOnlyPolicy.filterReady(all, CrossmixProfile.Performance, false).isEmpty())
        assertEquals(all, FmClockOnlyPolicy.filterReady(all, CrossmixProfile.Subtle, true))
        assertFalse(FmClockOnlyPolicy.allowsAutomaticReply(CrossmixProfile.Performance))
        assertTrue(FmClockOnlyPolicy.allowsAutomaticReply(CrossmixProfile.Original))
        assertFalse(FmClockOnlyPolicy.allowsResumeAnnouncement(CrossmixProfile.Performance))
        assertTrue(FmClockOnlyPolicy.allowsResumeAnnouncement(CrossmixProfile.Subtle))
    }

    @Test fun briefPausesStaySilentAndOnlyRealSessionReturnTriggersResume() {
        // 2-second, 30-second, and 5-minute pauses on same day must stay silent!
        assertFalse(FmSessionSyncPolicy.shouldTriggerResumeReply(2_000L, sameEntry = true, crossDay = false, taskRemovedWhileIdle = false))
        assertFalse(FmSessionSyncPolicy.shouldTriggerResumeReply(30_000L, sameEntry = true, crossDay = false, taskRemovedWhileIdle = false))
        assertFalse(FmSessionSyncPolicy.shouldTriggerResumeReply(5 * 60_000L, sameEntry = true, crossDay = false, taskRemovedWhileIdle = false))

        // Real long idle (>= 15 min), day change, or idle task removal trigger return.
        assertTrue(FmSessionSyncPolicy.shouldTriggerResumeReply(15 * 60_000L, sameEntry = true, crossDay = false, taskRemovedWhileIdle = false))
        assertTrue(FmSessionSyncPolicy.shouldTriggerResumeReply(60_000L, sameEntry = true, crossDay = true, taskRemovedWhileIdle = false))
        assertTrue(FmSessionSyncPolicy.shouldTriggerResumeReply(10_000L, sameEntry = true, crossDay = false, taskRemovedWhileIdle = true))
        assertFalse(FmSessionSyncPolicy.shouldTriggerResumeReply(20 * 60_000L, sameEntry = false, crossDay = true, taskRemovedWhileIdle = true))
    }

    @Test fun stagedFishSynthesisIsPreservedOnlyForMatchingIncomingPromotion() {
        assertTrue(FmSessionSyncPolicy.shouldPreserveStagedSynthesis(discardReplies = false, incomingMediaId = "trackB", reservedMediaId = "trackB"))
        assertFalse(FmSessionSyncPolicy.shouldPreserveStagedSynthesis(discardReplies = true, incomingMediaId = "trackB", reservedMediaId = "trackB"))
        assertFalse(FmSessionSyncPolicy.shouldPreserveStagedSynthesis(discardReplies = false, incomingMediaId = "trackC", reservedMediaId = "trackB"))
        assertFalse(FmSessionSyncPolicy.shouldPreserveStagedSynthesis(discardReplies = false, incomingMediaId = null, reservedMediaId = "trackB"))
    }

    @Test fun normalPlayIsImmediateWhileInteractiveSorprendemeKeepsOpening() {
        assertFalse(FmSessionSyncPolicy.shouldDelayPlayForOpening(isInteractiveRequest = false))
        assertTrue(FmSessionSyncPolicy.shouldDelayPlayForOpening(isInteractiveRequest = true))
    }
}
