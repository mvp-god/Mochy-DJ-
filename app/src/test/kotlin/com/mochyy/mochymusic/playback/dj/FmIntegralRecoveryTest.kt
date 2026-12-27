package com.mochyy.mochymusic.playback.dj

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class FmIntegralRecoveryTest {
    private val clip = byteArrayOf(1, 2, 3, 4)

    @Test
    fun confirmedFishReservationIsConsumedByHandoffAfterFiveFourteenAndTwentyFiveSeconds() = runBlocking {
        for (latencyMs in listOf(5_000L, 14_000L, 25_000L)) {
            val staged = FmCachedStage(keepUntilCleared = true)
            val response = CompletableDeferred<ByteArray>()
            val exact = "model/voice/personality/confirmed B/title and artist"
            val token = staged.begin()
            var requests = 0
            var elapsed = 0L
            val reservation = launch(start = CoroutineStart.UNDISPATCHED) {
                requests++
                val bytes = response.await()
                staged.put(exact, bytes, elapsed, cloud = true, token = token)
            }
            assertEquals(1, requests)
            elapsed = latencyMs
            response.complete(clip)
            reservation.join()
            assertTrue(elapsed < 30_000L)
            elapsed = 30_000L
            val delivered = FmSessionSyncPolicy.takeConfirmedVoice(reservation) {
                staged.takeClip(exact, elapsed) ?: error("Expected the existing Fish response at handoff")
            }
            assertTrue(delivered.cloud)
            assertArrayEquals(clip, delivered.bytes)
            assertEquals(1, requests)
            assertEquals(30_000L, elapsed)
            assertNull(staged.takeClip(exact, elapsed))
        }
    }

    @Test
    fun promotionAwaitsExactInFlightClipAndDifferentSelectionRejectsOldCompletion() = runBlocking {
        val staged = FmCachedStage(keepUntilCleared = true)
        val bToken = staged.begin()
        val bResponse = CompletableDeferred<ByteArray>()
        val b = launch(start = CoroutineStart.UNDISPATCHED) {
            staged.put("B", bResponse.await(), 14_000L, token = bToken)
        }
        val promotedB = async(start = CoroutineStart.UNDISPATCHED) {
            FmSessionSyncPolicy.takeConfirmedVoice(b) { staged.take("B", 14_100L) }
        }
        assertFalse(promotedB.isCompleted)
        bResponse.complete(clip)
        assertArrayEquals(clip, promotedB.await())

        val superseded = staged.begin()
        val replacement = staged.begin()
        staged.put("C", clip, 25_000L, token = replacement)
        staged.put("B", clip, 25_100L, token = superseded)
        assertNull(staged.take("B", 26_000L))
        assertArrayEquals(clip, staged.take("C", 26_000L))
    }

    @Test
    fun titleFinishesBeforeIndependentClockAndNextSlotStaysAligned() {
        val s = FmSmartScheduler()
        val timer = HourSchedule(240_000L)
        val slot = Instant.parse("2026-12-26T16:20:00Z").toEpochMilli()
        val interval = 5
        assertNotNull(LyraTimeSync.upcomingHourWallMs(slot - 30_000L, interval, true,
            LyraTimeSync.adaptiveClockPrestageLeadMs(listOf(14_000L), djMode = false)))
        assertFalse(timer.tick(0L, slot - 30_000L, true, true, interval, true))
        assertTrue(timer.tick(30_000L, slot, true, true, interval, true))
        assertEquals(slot, timer.pendingClockSlot())
        val song = FmIntervention.SONG
        val hour = FmIntervention.HOUR
        val title = s.select(30_000L, setOf(song, hour), false, preferOpening = true)
        assertEquals(listOf(song), title)
        s.finished(title, 33_000L)
        assertTrue(timer.pending(33_000L))
        assertEquals(listOf(hour), s.select(33_000L, setOf(hour), false, urgentClock = true))
        assertFalse(LyraTimeSync.isSlotValidForDjClock(slot, slot + 60_000L))
        assertTrue(timer.tick(330_000L, slot + 300_000L, true, true, interval, true))
        assertEquals(slot + 300_000L, timer.pendingClockSlot())
    }

    @Test
    fun clockCorrectionDiscardsPendingOldSlot() {
        val timer = HourSchedule(240_000L)
        val slot = Instant.parse("2026-12-26T16:20:00Z").toEpochMilli()
        assertFalse(timer.tick(0, slot - 1_000L, true, true, 5, true))
        assertTrue(timer.tick(1_000L, slot, true, true, 5, true))
        assertFalse(timer.tick(2_000L, slot + 3_600_000L, true, true, 5, true))
        assertNull(timer.pendingClockSlot())
    }
}
