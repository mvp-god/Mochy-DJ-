package com.mochyy.mochymusic.ui.launch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QoreFirstDrawClockTest {
    @Test fun reportsFirstDrawOnly() {
        val clock = QoreFirstDrawClock()
        val token = clock.begin(100)
        assertNull(clock.firstFrameMs)
        clock.record(token, 180)
        clock.record(token, 190)
        assertEquals(80L, clock.firstFrameMs)
    }

    @Test fun staleDrawDoesNotReplaceNewActivity() {
        val clock = QoreFirstDrawClock()
        val stale = clock.begin(100)
        val current = clock.begin(100)
        clock.record(stale, 150)
        assertNull(clock.firstFrameMs)
        clock.record(current, 160)
        assertEquals(60L, clock.firstFrameMs)
    }

    @Test fun invalidClockDoesNotReportFakeZero() {
        val clock = QoreFirstDrawClock()
        val token = clock.begin(100)
        clock.record(token, 90)
        assertNull(clock.firstFrameMs)
    }
}
