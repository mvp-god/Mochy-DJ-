package com.mochyy.mochymusic.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class QoreSessionTempoTest {
    @Test fun baseIsAbsoluteAndDoesNotMultiply() {
        repeat(20) {
            val pair = QoreSessionTempo.matched(1f, 1f)
            assertEquals(1.05f, pair.outgoing, .0001f)
            assertEquals(1.05f, pair.incoming, .0001f)
        }
    }
    @Test fun matchedDecksKeepCueRatio() {
        val speed = QoreSessionTempo.matched(1.14f, .98f, 1.25f, 1.55f)
        assertEquals(1.14f / .98f, speed.outgoing / speed.incoming, .0001f)
    }
    @Test fun peakIsAbsoluteNotRelativeToBase() {
        val speed = QoreSessionTempo.matched(1f, 1f, 1.55f, 1.55f)
        assertEquals(1.55f, speed.outgoing, .0001f)
    }
    @Test fun fasterDeckCapsAtAbsoluteCeiling() {
        val speed = QoreSessionTempo.matched(1.18f, 1f, 2.5f, 2.5f)
        assertEquals(1.6f, speed.outgoing, .0001f)
        assertEquals(1.18f, speed.outgoing / speed.incoming, .0001f)
    }
    @Test fun rampResolvesToMatchedBase() {
        val speed = QoreSessionTempo.matched(1.1f, 1f, 1f, 1.55f)
        assertEquals(1.155f, speed.outgoing, .0001f)
        assertEquals(1.05f, speed.incoming, .0001f)
    }
    @Test fun invalidNumbersCannotPoisonDeck() {
        val speed = QoreSessionTempo.matched(Float.NaN, -1f, Float.NaN, Float.NaN)
        assertEquals(1.05f, speed.outgoing, .0001f)
        assertEquals(1.05f, speed.incoming, .0001f)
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
