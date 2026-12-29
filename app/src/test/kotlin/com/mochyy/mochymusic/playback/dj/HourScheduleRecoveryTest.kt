package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HourScheduleRecoveryTest {
    private val interval = 5
    private val slot0 = HourSchedule.clockSlot(1_800_000_000_000L, interval)
    private val nextSlot = slot0 + interval * 60_000L

    @Test fun boundaryCrossedWithIntentIsDueOnce() {
        val s = HourSchedule(240_000L)
        var now = 0L
        var wall = nextSlot - 3_000L
        assertFalse(s.tick(now, wall, true, true, interval, true, true))
        now += 1000; wall += 1000
        assertFalse(s.tick(now, wall, true, true, interval, true, true))
        now += 3000; wall += 3000
        assertTrue(s.tick(now, wall, true, true, interval, true, true))
        assertEquals(nextSlot, s.pendingClockSlot())
    }

    @Test fun briefIntentLossAtBoundaryIsRecoveredWhileFresh() {
        val s = HourSchedule(240_000L)
        var now = 0L
        var wall = nextSlot - 2_000L
        s.tick(now, wall, true, true, interval, true, true)
        now += 1000; wall += 1000
        s.tick(now, wall, true, true, interval, true, true)
        now += 2000; wall += 2000 // crosses boundary with no intent
        assertFalse(s.tick(now, wall, false, true, interval, true, false, recoverTransientGap = true))
        assertNull(s.pendingClockSlot())
        now += 4000; wall += 4000 // intent back 5 s after the boundary
        assertTrue(s.tick(now, wall, true, true, interval, true, true))
        assertEquals(nextSlot, s.pendingClockSlot())
    }

    @Test fun staleMissedSlotIsNeverAnnounced() {
        val s = HourSchedule(240_000L)
        var now = 0L
        var wall = nextSlot - 2_000L
        s.tick(now, wall, true, true, interval, true, true)
        now += 2500; wall += 2500
        s.tick(now, wall, false, true, interval, true, false, recoverTransientGap = true)
        now += HourSchedule.LateSlotGraceMs + 5_000L; wall += HourSchedule.LateSlotGraceMs + 5_000L
        assertFalse(s.tick(now, wall, true, true, interval, true, true))
        assertNull(s.pendingClockSlot())
    }

    @Test fun missedSlotDoesNotAccumulateAcrossSeveralSlots() {
        val s = HourSchedule(240_000L)
        var now = 0L
        var wall = nextSlot - 1_000L
        s.tick(now, wall, true, true, interval, true, false, recoverTransientGap = true)
        repeat(4) {
            now += interval * 60_000L; wall += interval * 60_000L
            s.tick(now, wall, true, true, interval, true, false, recoverTransientGap = true)
        }
        // Wall-clock jumps are treated as clock changes (reset), so nothing is queued.
        assertNull(s.pendingClockSlot())
        now += 1000; wall += 1000
        // Only the freshly crossed slot can be recovered (single event, never the four earlier ones).
        assertTrue(s.tick(now, wall, true, true, interval, true, true))
        assertEquals(HourSchedule.clockSlot(wall, interval), s.pendingClockSlot())
    }

    @Test fun dueSlotSurvivesShortHandoffWithoutResettingRetry() {
        val s = HourSchedule()
        s.tick(0L, nextSlot - 1000L, true, true, interval, true)
        assertTrue(s.tick(1000L, nextSlot, true, true, interval, true))
        s.failed(1000L)
        assertFalse(s.tick(2000L, nextSlot + 1000L, false, true, interval, true, false, recoverTransientGap = true))
        assertNull(s.pendingClockSlot())
        assertFalse(s.tick(4000L, nextSlot + 3000L, true, true, interval, true))
        assertTrue(s.tick(6000L, nextSlot + 5000L, true, true, interval, true))
        assertEquals(nextSlot, s.pendingClockSlot())
        s.consumed()
        assertFalse(s.tick(7000L, nextSlot + 6000L, true, true, interval, true))
    }

    @Test fun realPauseAfterTransientGapCancelsRecovery() {
        val s = HourSchedule()
        s.tick(0L, nextSlot - 1000L, true, true, interval, true)
        assertFalse(s.tick(1000L, nextSlot, false, true, interval, true, false, recoverTransientGap = true))
        s.cancelForUserPause()
        assertFalse(s.tick(2000L, nextSlot + 1000L, false, true, interval, true, false))
        assertFalse(s.tick(3000L, nextSlot + 2000L, true, true, interval, true))
        assertNull(s.pendingClockSlot())
    }

    @Test fun fourHoursWithFortyEightSlotsHandoffsAndRetry() {
        val s = HourSchedule()
        val heard = mutableSetOf<Long>()
        val origin = nextSlot - 1000L
        val failed = mutableSetOf<Long>()
        for (second in 0L..14_400L) {
            val now = second * 1000L
            val wall = origin + now
            val number = (wall - nextSlot).floorDiv(300_000L)
            val age = (wall - nextSlot).mod(300_000L)
            // Model transient handoffs at the boundary or shortly after a valid slot,
            // plus intermittent transport failures with legitimate retries.
            val interrupted = number >= 0L && when (number % 3L) {
                0L -> age in 0L..3000L
                1L -> age in 1000L..4000L
                else -> false
            }
            if (!s.tick(now, wall, !interrupted, true, interval, true, !interrupted, recoverTransientGap = interrupted)) continue
            val due = requireNotNull(s.pendingClockSlot())
            if (number % 4L == 1L && failed.add(due)) s.failed(now)
            else {
                assertTrue("Duplicate clock slot $due", heard.add(due))
                s.consumed()
            }
        }
        assertEquals(48, heard.size)
    }
}
