package com.mochyy.mochymusic.crossmix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QoreLiveWindowPolicyTest {
    private fun vocal(v: Float, n: Int = 60) = FloatArray(n) { v }

    @Test fun strictAcceptsCleanEnergeticWindow() {
        assertTrue(QoreLiveWindowPolicy.evaluate(vocal(.1f), 10, 17, .6f, 0).ok)
    }
    @Test fun moderateVocalRejectedWhenStrictButAcceptedAfterMissedTrack() {
        val v = vocal(.3f)
        assertEquals("vocal_window", QoreLiveWindowPolicy.evaluate(v, 10, 17, .6f, 0).reason)
        assertTrue(QoreLiveWindowPolicy.evaluate(v, 10, 17, .6f, 1).ok)
    }
    @Test fun dominantVocalNeverForcedEvenAfterManyMisses() {
        assertFalse(QoreLiveWindowPolicy.evaluate(vocal(.6f), 10, 17, .9f, 3).ok)
        val spike = vocal(.1f).also { it[12] = .8f }
        assertFalse(QoreLiveWindowPolicy.evaluate(spike, 10, 17, .9f, 3).ok)
    }
    @Test fun calmTrackNeverForced() {
        assertEquals("calm_track", QoreLiveWindowPolicy.evaluate(vocal(0f), 10, 17, .2f, 3).reason)
        assertEquals("calm_track", QoreLiveWindowPolicy.evaluate(vocal(0f), 10, 17, .40f, 0).reason)
        assertTrue(QoreLiveWindowPolicy.evaluate(vocal(0f), 10, 17, .40f, 1).ok)
    }
    @Test fun missingEvidenceIsRejected() {
        assertFalse(QoreLiveWindowPolicy.evaluate(FloatArray(0), 0, 5, .9f, 3).ok)
        assertFalse(QoreLiveWindowPolicy.evaluate(vocal(0f, 10), 5, 20, .9f, 3).ok)
        assertFalse(QoreLiveWindowPolicy.evaluate(vocal(Float.NaN), 10, 17, .9f, 3).ok)
        assertFalse(QoreLiveWindowPolicy.evaluate(vocal(0f), 10, 17, Float.NaN, 3).ok)
    }
    @Test fun windowFollowsEffectDurationWithinBounds() {
        assertEquals(3, QoreLiveWindowPolicy.windowSeconds(500))
        assertEquals(4, QoreLiveWindowPolicy.windowSeconds(3_200))
        assertEquals(8, QoreLiveWindowPolicy.windowSeconds(30_000))
        assertEquals(2, QoreLiveWindowPolicy.MaxCreativePerTrack)
    }
    @Test fun alternatesDropsAndFxWhileRespectingMaxTwoCreativePerTrack() {
        assertTrue(QoreLiveWindowPolicy.alternatePrefersDrop(dropAllowed = true, fxAllowed = true, dropCooldownElapsed = true, nextIsDropTurn = true))
        assertFalse(QoreLiveWindowPolicy.alternatePrefersDrop(dropAllowed = true, fxAllowed = true, dropCooldownElapsed = true, nextIsDropTurn = false))
        assertTrue(QoreLiveWindowPolicy.alternatePrefersDrop(dropAllowed = true, fxAllowed = false, dropCooldownElapsed = true, nextIsDropTurn = false))
        assertFalse(QoreLiveWindowPolicy.alternatePrefersDrop(dropAllowed = true, fxAllowed = true, dropCooldownElapsed = false, nextIsDropTurn = true))

        assertTrue(QoreLiveWindowPolicy.canAddCreativeIntervention(usedOnTrack = 0, isTransition = false))
        assertFalse(QoreLiveWindowPolicy.canAddCreativeIntervention(usedOnTrack = 1, isTransition = false))
        assertTrue(QoreLiveWindowPolicy.canAddCreativeIntervention(usedOnTrack = 1, isTransition = true))
        assertFalse(QoreLiveWindowPolicy.canAddCreativeIntervention(usedOnTrack = 2, isTransition = true))
    }
}
