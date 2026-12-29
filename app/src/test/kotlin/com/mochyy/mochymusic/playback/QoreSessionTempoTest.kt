package com.mochyy.mochymusic.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.After
import org.junit.Before
import org.junit.Test

class QoreSessionTempoTest {
    @Before fun boostOn() { QoreSessionTempo.boost = true }
    @After fun boostOff() { QoreSessionTempo.boost = false }

    @Test fun offIsExactlyUnityOnBothDecksForEveryInput() {
        QoreSessionTempo.boost = false
        assertEquals(1f, QoreSessionTempo.Base, 0f)
        assertEquals(1f, QoreSessionTempo.Max, 0f)
        for (a in listOf(.25f, .9f, 1f, 1.2f, 1.6f, 4f, Float.NaN)) {
            assertEquals(1f, QoreSessionTempo.absolute(a), 0f)
            assertEquals(1f, QoreSessionTempo.custom(a), 0f)
            for (c in listOf(.9f, 1f, 1.3f, Float.NaN)) for (f in listOf(1f, 1.5f, 4f)) {
                val pair = QoreSessionTempo.matched(a, c, f, 4f)
                assertEquals(1f, pair.outgoing, 0f)
                assertEquals(1f, pair.incoming, 0f)
            }
        }
    }
    @Test fun onNeverExceedsOnePointZeroSixAbsolute() {
        for (a in listOf(.25f, 1f, 1.6f, 3f, 4f)) for (c in listOf(.25f, 1f, 1.6f, 3f, 4f)) for (f in listOf(1f, 1.3f, 1.7f, 4f)) {
            val pair = QoreSessionTempo.matched(a, c, f, 4f)
            assertTrue(pair.outgoing > 0f && pair.outgoing <= 1.06f + 1e-5f)
            assertTrue(pair.incoming > 0f && pair.incoming <= 1.06f + 1e-5f)
        }
        assertEquals(1.06f, QoreSessionTempo.custom(4f), 0f)
        assertEquals(1.06f, QoreSessionTempo.absolute(1.6f), 0f)
    }
    @Test fun baseIsAbsoluteAndDoesNotMultiply() {
        repeat(20) {
            val pair = QoreSessionTempo.matched(1f, 1f)
            assertEquals(1.06f, pair.outgoing, .0001f)
            assertEquals(1.06f, pair.incoming, .0001f)
        }
    }
    @Test fun matchedDecksKeepCueRatio() {
        val speed = QoreSessionTempo.matched(1.14f, .98f, 1.25f, 1.55f)
        assertEquals(1.14f / .98f, speed.outgoing / speed.incoming, .0001f)
    }
    @Test fun peakIsAbsoluteNotRelativeToBase() {
        val speed = QoreSessionTempo.matched(1f, 1f, 1.55f, 1.55f)
        assertEquals(1.06f, speed.outgoing, .0001f)
    }
    @Test fun fasterDeckCapsAtAbsoluteCeiling() {
        val speed = QoreSessionTempo.matched(1.18f, 1f, 2.5f, 2.5f)
        assertEquals(1.06f, speed.outgoing, .0001f)
        assertEquals(1.18f, speed.outgoing / speed.incoming, .0001f)
    }
    @Test fun rampResolvesToMatchedBase() {
        val speed = QoreSessionTempo.matched(1.1f, 1f, 1f, 1.55f)
        assertEquals(1.06f, speed.outgoing, .0001f)
        assertEquals(1.06f / 1.1f, speed.incoming, .0001f)
    }
    @Test fun invalidNumbersCannotPoisonDeck() {
        val speed = QoreSessionTempo.matched(Float.NaN, -1f, Float.NaN, Float.NaN)
        assertEquals(1.06f, speed.outgoing, .0001f)
        assertEquals(1.06f, speed.incoming, .0001f)
    }
    @Test fun phraseHasEightBarsOrMeasuredPulses() {
        assertTrue(QoreSessionTempo.eligiblePhrase(5_000, 100_000, 6_000, 500f, 32, null))
        assertTrue(QoreSessionTempo.eligiblePhrase(5_000, 100_000, 6_000, 500f, 64, null))
        assertFalse(QoreSessionTempo.eligiblePhrase(5_000, 100_000, 6_000, 500f, 16, null))
    }
    @Test fun phraseCannotCrossTransitionOrEnd() {
        assertFalse(QoreSessionTempo.eligiblePhrase(5_000, 100_000, 6_000, 500f, 32, 20_000))
        assertFalse(QoreSessionTempo.eligiblePhrase(5_000, 20_000, 6_000, 500f, 32, null))
        assertFalse(QoreSessionTempo.eligiblePhrase(7_000, 100_000, 6_000, 500f, 32, null))
    }
    @Test fun invalidOrUnreliablePulseIsRejected() {
        assertFalse(QoreSessionTempo.eligiblePhrase(5_000, 100_000, 6_000, Float.NaN, 32, null))
        assertFalse(QoreSessionTempo.eligiblePhrase(5_000, 100_000, 6_000, 0f, 32, null))
    }
}
