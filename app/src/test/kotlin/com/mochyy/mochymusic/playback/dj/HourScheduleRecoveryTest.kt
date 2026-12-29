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
        assertFalse(s.tick(now, wall, false, true, interval, true, false))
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
        s.tick(now, wall, false, true, interval, true, false)
        now += HourSchedule.LateSlotGraceMs + 5_000L; wall += HourSchedule.LateSlotGraceMs + 5_000L
        assertFalse(s.tick(now, wall, true, true, interval, true, true))
        assertNull(s.pendingClockSlot())
    }

    @Test fun missedSlotDoesNotAccumulateAcrossSeveralSlots() {
        val s = HourSchedule(240_000L)
        var now = 0L
        var wall = nextSlot - 1_000L
        s.tick(now, wall, true, true, interval, true, false)
        repeat(4) {
            now += interval * 60_000L; wall += interval * 60_000L
            s.tick(now, wall, true, true, interval, true, false)
        }
        // Wall-clock jumps are treated as clock changes (reset), so nothing is queued.
        assertNull(s.pendingClockSlot())
        now += 1000; wall += 1000
        // Only the freshly crossed slot can be recovered (single event, never the four earlier ones).
        assertTrue(s.tick(now, wall, true, true, interval, true, true))
        assertEquals(HourSchedule.clockSlot(wall, interval), s.pendingClockSlot())
    }
}
