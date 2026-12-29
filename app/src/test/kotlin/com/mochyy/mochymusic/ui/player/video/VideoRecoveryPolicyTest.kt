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
    @Test fun synchronizedTargetUsesMappingOrSongModulo() {
        assertEquals(42_000L, VideoRecoveryPolicy.synchronizedTarget(102_000L, 60_000L, null))
        assertEquals(8_000L, VideoRecoveryPolicy.synchronizedTarget(102_000L, 60_000L) { 8_000L })
        assertEquals(null, VideoRecoveryPolicy.synchronizedTarget(102_000L, 0L, null))
    }

    @Test fun independentStartUsesVisualPositionEvenWithShorterVideo() {
        assertEquals(12_000L, VideoRecoveryPolicy.independentStart(12_000L, 60_000L))
        assertEquals(12_000L, VideoRecoveryPolicy.independentStart(72_000L, 60_000L))
        assertEquals(0L, VideoRecoveryPolicy.independentStart(60_000L, 60_000L))
    }

    @Test fun independentStartHandlesUnknownDurationAndInvalidPosition() {
        assertEquals(12_000L, VideoRecoveryPolicy.independentStart(12_000L, -1L))
        assertEquals(0L, VideoRecoveryPolicy.independentStart(-5L, 60_000L))
    }

    @Test fun visualCheckpointRestoresSameSelectionOnly() {
        val checkpoints = VisualPlaybackCheckpoint()
        val key = VisualPlaybackKey("song-a", "video", 1L)
        checkpoints.save(key, 25_000L)
        assertEquals(25_000L, checkpoints.position(key))
        assertEquals(null, checkpoints.position(key.copy(songId = "song-b")))
        assertEquals(null, checkpoints.position(key.copy(videoId = "other")))
        assertEquals(null, checkpoints.position(key.copy(selectionRevision = 2L)))
    }

    @Test fun visualCheckpointIsBoundedAndRecencyAware() {
        val checkpoints = VisualPlaybackCheckpoint(capacity = 2)
        val a = VisualPlaybackKey("a", "v", 1L)
        val b = a.copy(songId = "b")
        val c = a.copy(songId = "c")
        checkpoints.save(a, 1L)
        checkpoints.save(b, 2L)
        assertEquals(1L, checkpoints.position(a))
        checkpoints.save(c, 3L)
        assertEquals(null, checkpoints.position(b))
        assertEquals(3L, checkpoints.position(c))
        assertEquals(1L, checkpoints.position(a))
    }
    @Test fun syncedOutroLoopsButNegativeIntroRemainsMapped() {
        assertEquals(12_000L, VideoRecoveryPolicy.synchronizedLoopTarget(72_000L, 60_000L))
        assertEquals(-500L, VideoRecoveryPolicy.synchronizedLoopTarget(-500L, 60_000L))
        assertEquals(0L, VideoRecoveryPolicy.synchronizedLoopTarget(60_000L, 60_000L))
    }

    @Test fun visualDiagnosticsCountEventsRatherThanTrackData() {
        val before = VisualPlaybackDiagnostics.snapshot()
        VisualPlaybackDiagnostics.load(independent = true, retry = true, restored = true)
        VisualPlaybackDiagnostics.manualFailure()
        val after = VisualPlaybackDiagnostics.snapshot()
        assertEquals(before.independentLoads + 1L, after.independentLoads)
        assertEquals(before.retries + 1L, after.retries)
        assertEquals(before.restores + 1L, after.restores)
        assertEquals(before.manualFailures + 1L, after.manualFailures)
        assertEquals(before.audioSeeks, after.audioSeeks)
    }
    @Test fun recoveryTimeoutIsPerAttemptAndBounded() {
        assertEquals(15_000L, VideoRecoveryPolicy.recoveryWaitMs(0))
        assertEquals(26_000L, VideoRecoveryPolicy.recoveryWaitMs(1))
        assertEquals(34_000L, VideoRecoveryPolicy.recoveryWaitMs(3))
        assertFalse(VideoRecoveryPolicy.exhausted(3))
        assertTrue(VideoRecoveryPolicy.exhausted(4))
    }

    @Test fun pausedAndMappedLeadInNeverTriggerRecovery() {
        assertFalse(VideoRecoveryPolicy.shouldRecover(false, false, true))
        assertFalse(VideoRecoveryPolicy.shouldRecover(true, true, false))
        assertTrue(VideoRecoveryPolicy.shouldRecover(true, false, false))
        assertTrue(VideoRecoveryPolicy.shouldRecover(true, true, true))
    }
    @Test fun boundedVideoOnlyBufferAndAutomaticCap() {
        assertEquals(24 * 1024 * 1024, VideoRecoveryPolicy.VideoBufferBytes)
        assertEquals(8_000, VideoRecoveryPolicy.VideoMinBufferMs)
        assertEquals(24_000, VideoRecoveryPolicy.VideoMaxBufferMs)
        assertEquals(720, VideoRecoveryPolicy.backgroundAutoCap(false))
        assertEquals(480, VideoRecoveryPolicy.backgroundAutoCap(true))
    }

    @Test fun sustainedDropsTriggerDownshiftWithoutTreatingReleaseAsLoad() {
        assertFalse(VideoRecoveryPolicy.shouldStepDown(5, 3_000L))
        assertFalse(VideoRecoveryPolicy.shouldStepDown(40, 11_000L))
        assertTrue(VideoRecoveryPolicy.shouldStepDown(22, 9_000L))
        assertFalse(VideoRecoveryPolicy.shouldStepDown(18, 10_000L))
    }

    @Test fun healthyReattachmentRetainsDecoderButTerminalAttemptCanRecover() {
        assertFalse(VideoRecoveryPolicy.needsReload(false, false, true, false, false))
        assertFalse(VideoRecoveryPolicy.needsReload(false, false, true, true, true))
        assertTrue(VideoRecoveryPolicy.needsReload(true, false, true, false, true))
        assertTrue(VideoRecoveryPolicy.needsReload(false, true, true, false, true))
        assertTrue(VideoRecoveryPolicy.needsReload(false, false, false, false, false))
        assertTrue(VideoRecoveryPolicy.needsReload(false, false, true, true, false))
    }

    @Test fun visualDiagnosticCategoriesCountAndActivePlayerResolutionClears() {
        val before = VisualPlaybackDiagnostics.snapshot()
        VisualPlaybackDiagnostics.playerStarted()
        VisualPlaybackDiagnostics.resolution(720)
        VisualPlaybackDiagnostics.droppedFrames(17)
        VisualPlaybackDiagnostics.playerError(decoder = true)
        VisualPlaybackDiagnostics.playerError(network = true)
        VisualPlaybackDiagnostics.playerError()
        VisualPlaybackDiagnostics.qualityReload()
        VisualPlaybackDiagnostics.watchdogRecovery()
        val after = VisualPlaybackDiagnostics.snapshot()
        assertEquals(before.activeVideoPlayers + 1, after.activeVideoPlayers)
        assertEquals(720L, after.effectiveVideoLines)
        assertEquals(before.droppedVideoFrames + 17, after.droppedVideoFrames)
        assertEquals(before.decoderErrors + 1, after.decoderErrors)
        assertEquals(before.networkErrors + 1, after.networkErrors)
        assertEquals(before.otherErrors + 1, after.otherErrors)
        assertEquals(before.errors + 3, after.errors)
        assertEquals(before.qualityReloads + 1, after.qualityReloads)
        assertEquals(before.watchdogRecoveries + 1, after.watchdogRecoveries)
        VisualPlaybackDiagnostics.playerStopped()
        val stopped = VisualPlaybackDiagnostics.snapshot()
        assertEquals(before.activeVideoPlayers, stopped.activeVideoPlayers)
        if (before.activeVideoPlayers == 0L) assertEquals(0L, stopped.effectiveVideoLines)
    }
    @Test fun recoveredLateMapCannotJumpThePictureAtFiftyOrSeventyFivePercent() {
        val gate = StableVideoTimeline()
        val late: (Long) -> Long = { it + 12_000L }
        assertEquals(0L, gate.target(0, 180_000L, null, true, 0L))
        assertEquals(90_000L, gate.target(90_000L, 180_000L, late, true, 90_000L))
        assertEquals(135_000L, gate.target(135_000L, 180_000L, late, true, 135_000L))
        // Accept the verified map at a deliberate seek rather than an arbitrary mid-song jump.
        assertEquals(32_000L, gate.target(20_000L, 180_000L, late, true, 135_250L))
    }

    @Test fun earlyOrSmallAlignmentAndPausedAdjustmentCanApply() {
        val gate = StableVideoTimeline()
        val small: (Long) -> Long = { it + 700L }
        val larger: (Long) -> Long = { it + 6_000L }
        gate.target(0L, 180_000L, null, true, 0L)
        assertEquals(60_700L, gate.target(60_000L, 180_000L, small, true, 60_000L))
        assertEquals(66_000L, gate.target(60_000L, 180_000L, larger, false, 60_250L))
        val early = StableVideoTimeline()
        early.target(0L, 180_000L, null, true, 0L)
        assertEquals(8_000L, early.target(2_000L, 180_000L, larger, true, 2_000L))
    }

    @Test fun shortLoopBoundaryDoesNotCauseHardSeek() {
        assertEquals(-200L, VideoRecoveryPolicy.loopDrift(59_900L, 100L, 60_000L))
        assertEquals(200L, VideoRecoveryPolicy.loopDrift(100L, 59_900L, 60_000L))
        assertFalse(VideoRecoveryPolicy.mayHardSync(2_000L, 1_000L, false))
        assertTrue(VideoRecoveryPolicy.mayHardSync(2_000L, 1_000L, true))
        assertTrue(VideoRecoveryPolicy.mayHardSync(4_000L, 1_000L, false))
    }

    @Test fun exhaustedVisibleSessionAllowsOnlyOneCooldownBatch() {
        assertTrue(VideoRecoveryPolicy.allowCooldownRetry(true, false))
        assertFalse(VideoRecoveryPolicy.allowCooldownRetry(true, true))
        assertFalse(VideoRecoveryPolicy.allowCooldownRetry(false, false))
        assertEquals(30_000L, VideoRecoveryPolicy.RecoveryCooldownMs)
    }
    @Test fun driverLeasePrefersVisibleFullscreenAndRejectsStaleRemoval() {
        val arbiter = VideoDriverArbiter<String>()
        val background = Any(); val full = Any(); val next = Any()
        arbiter.register(background, "video-a", 0)
        arbiter.register(full, "video-a", 1)
        arbiter.register(next, "video-b", 0)
        assertEquals(full, arbiter.selected()?.token)
        arbiter.unregister(background)
        assertEquals(full, arbiter.selected()?.token)
        arbiter.unregister(full)
        assertEquals(next, arbiter.selected()?.token)
        arbiter.unregister(next)
        assertEquals(null, arbiter.selected())
    }

    @Test fun refreshDiagnosticsTrackOnlyQuartilesNotSongIdentifiers() {
        val before = VisualPlaybackDiagnostics.snapshot()
        VisualPlaybackDiagnostics.expiredSource()
        VisualPlaybackDiagnostics.refreshAttempt(90_000L, 180_000L)
        VisualPlaybackDiagnostics.refreshAttempt(135_000L, 180_000L)
        VisualPlaybackDiagnostics.refreshAttempt(0L, -1L)
        VisualPlaybackDiagnostics.refreshSuccess()
        VisualPlaybackDiagnostics.recoveryExhausted()
        val after = VisualPlaybackDiagnostics.snapshot()
        assertEquals(before.expiredSources + 1, after.expiredSources)
        assertEquals(before.refreshAttempts + 3, after.refreshAttempts)
        assertEquals(before.refreshSuccesses + 1, after.refreshSuccesses)
        assertEquals(before.recoveryExhaustions + 1, after.recoveryExhaustions)
        assertEquals(before.refreshQuartiles[2] + 1, after.refreshQuartiles[2])
        assertEquals(before.refreshQuartiles[3] + 1, after.refreshQuartiles[3])
    }

    @Test fun classifyErrorDistinguishesRecoverableSourceRenewalStepDownAndTerminal() {
        assertEquals(
            VideoRecoveryPolicy.ErrorDisposition.RECOVERABLE_NETWORK,
            VideoRecoveryPolicy.classifyError(2001),
        )
        assertEquals(
            VideoRecoveryPolicy.ErrorDisposition.RECOVERABLE_NETWORK,
            VideoRecoveryPolicy.classifyError(2004, httpStatusCode = 503),
        )
        assertEquals(
            VideoRecoveryPolicy.ErrorDisposition.RENEW_SOURCE,
            VideoRecoveryPolicy.classifyError(2004, httpStatusCode = 403),
        )
        assertEquals(
            VideoRecoveryPolicy.ErrorDisposition.RENEW_SOURCE,
            VideoRecoveryPolicy.classifyError(2004, httpStatusCode = 410),
        )
        assertEquals(
            VideoRecoveryPolicy.ErrorDisposition.TERMINAL,
            VideoRecoveryPolicy.classifyError(2004, httpStatusCode = 404),
        )
        assertEquals(
            VideoRecoveryPolicy.ErrorDisposition.TERMINAL,
            VideoRecoveryPolicy.classifyError(3003),
        )
        assertEquals(
            VideoRecoveryPolicy.ErrorDisposition.STEP_DOWN_OR_TERMINAL,
            VideoRecoveryPolicy.classifyError(4003, canStepDown = true),
        )
        assertEquals(
            VideoRecoveryPolicy.ErrorDisposition.TERMINAL,
            VideoRecoveryPolicy.classifyError(4003, canStepDown = false),
        )
    }

    @Test fun healthyIndependentReuseProgressVerificationAndLateCallbackGuard() {
        assertTrue(VideoRecoveryPolicy.shouldReuseHealthyIndependent(
            sameVisualKey = true, hasPlayer = true, reusableState = true, hasPlayerError = false, sameSource = true, retry = false))
        assertFalse(VideoRecoveryPolicy.shouldReuseHealthyIndependent(
            sameVisualKey = true, hasPlayer = true, reusableState = true, hasPlayerError = true, sameSource = true, retry = false))
        assertFalse(VideoRecoveryPolicy.shouldReuseHealthyIndependent(
            sameVisualKey = false, hasPlayer = true, reusableState = true, hasPlayerError = false, sameSource = true, retry = false))

        assertTrue(VideoRecoveryPolicy.progressedAfterRecovery(10_000L, 10_400L, 0, 120_000L))
        assertTrue(VideoRecoveryPolicy.progressedAfterRecovery(10_000L, 10_000L, 2, 120_000L))
        assertTrue(VideoRecoveryPolicy.progressedAfterRecovery(59_500L, 300L, 0, 60_000L))
        assertFalse(VideoRecoveryPolicy.progressedAfterRecovery(10_000L, 10_010L, 0, 120_000L))

        val t1 = Any(); val t2 = Any()
        assertTrue(VideoRecoveryPolicy.isCallbackCurrent(t1, t1, "songA", "songA", 3, 3, released = false))
        assertFalse(VideoRecoveryPolicy.isCallbackCurrent(t1, t2, "songA", "songA", 3, 3, released = false))
        assertFalse(VideoRecoveryPolicy.isCallbackCurrent(t1, t1, "songB", "songA", 3, 3, released = false))
        assertFalse(VideoRecoveryPolicy.isCallbackCurrent(t1, t1, "songA", "songA", 4, 3, released = false))
        assertFalse(VideoRecoveryPolicy.isCallbackCurrent(t1, t1, "songA", "songA", 3, 3, released = true))

        assertTrue(VideoRecoveryPolicy.isSameDeadSource(setOf("https://cdn/a"), setOf("https://cdn/a")))
        assertFalse(VideoRecoveryPolicy.isSameDeadSource(setOf("https://cdn/a"), setOf("https://cdn/b")))
    }

    @Test fun stationaryRetryFramesCannotResetTheBoundedFailureBudget() {
        var failures = 1
        repeat(VideoRecoveryPolicy.MaxRefreshes) {
            failures = VideoRecoveryPolicy.failuresAfterFirstFrame(failures, verifyingRecovery = true)
            assertFalse(VideoRecoveryPolicy.progressedAfterRecovery(1000L, 1000L, 0, 60_000L))
            failures = VideoRecoveryPolicy.nextFailure(failures)
        }
        assertTrue(VideoRecoveryPolicy.exhausted(failures))
        assertEquals(0, VideoRecoveryPolicy.failuresAfterFirstFrame(failures, verifyingRecovery = false))
    }

    @Test fun unrelatedErrorsAndTinyBackwardPositionsAreNotRecovery() {
        for (code in listOf(1000, 2006, 2007, 2008, 5001)) {
            assertEquals(VideoRecoveryPolicy.ErrorDisposition.TERMINAL, VideoRecoveryPolicy.classifyError(code))
        }
        assertFalse(VideoRecoveryPolicy.progressedAfterRecovery(59_900L, 59_800L, 0, 60_000L))
        assertFalse(VideoRecoveryPolicy.progressedAfterRecovery(59_995L, 10L, 0, 60_000L))
    }
}
