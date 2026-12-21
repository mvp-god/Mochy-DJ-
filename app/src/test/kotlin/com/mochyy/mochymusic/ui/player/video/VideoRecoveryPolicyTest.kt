package com.mochyy.mochymusic.ui.player.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoRecoveryPolicyTest {
    @Test fun negativeMappedPositionUsesFirstFrame() {
        assertEquals(0L, VideoRecoveryPolicy.clamp(-4_000L, 180_000L))
    }

    @Test fun inRangeAndLateSeeksUsePlayablePosition() {
        assertEquals(108_000L, VideoRecoveryPolicy.clamp(108_000L, 180_000L))
        assertEquals(162_000L, VideoRecoveryPolicy.clamp(162_000L, 180_000L))
        assertEquals(178_200L, VideoRecoveryPolicy.clamp(178_200L, 180_000L))
    }

    @Test fun endAndOutroNeverSeekPastLastFrame() {
        assertEquals(179_999L, VideoRecoveryPolicy.clamp(180_000L, 180_000L))
        assertEquals(179_999L, VideoRecoveryPolicy.clamp(195_000L, 180_000L))
    }

    @Test fun unknownDurationKeepsNonnegativeTarget() {
        assertEquals(10_000L, VideoRecoveryPolicy.clamp(10_000L, -1L))
        assertEquals(0L, VideoRecoveryPolicy.clamp(-2L, 0L))
    }

    @Test fun endedVideoCanRestartAfterSeekBack() {
        assertTrue(VideoRecoveryPolicy.restartEnded(18_000L, 180_000L))
        assertTrue(VideoRecoveryPolicy.restartEnded(179_500L, 180_000L))
    }

    @Test fun normalEndingDoesNotRepeatedlySeek() {
        assertFalse(VideoRecoveryPolicy.restartEnded(179_900L, 180_000L))
        assertFalse(VideoRecoveryPolicy.restartEnded(179_999L, 180_000L))
        assertFalse(VideoRecoveryPolicy.restartEnded(0L, 0L))
    }

    @Test fun consecutiveRecoveryAttemptsAreBounded() {
        var count = 0
        repeat(20) { count = VideoRecoveryPolicy.nextFailure(count) }
        assertEquals(VideoRecoveryPolicy.MaxRefreshes + 1, count)
        assertFalse(count in 1..VideoRecoveryPolicy.MaxRefreshes)
    }
}
