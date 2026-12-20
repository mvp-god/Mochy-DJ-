package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.*
import org.junit.Test

class LyraSpeechVisualStateTest {
    @Test fun existingSubscriberSeesSpeechFromLaterVoiceDecks() {
        val state = LyraSpeechVisualState()
        val active = state.active
        val frame = state.frame
        assertFalse(active.value)
        val id = state.begin()
        assertTrue(active.value)
        state.update(id, .7f, .2f)
        assertEquals(.7f, frame.value.level!!, .001f)
        assertEquals(.2f, frame.value.progress!!, .001f)
        state.update(id, null, .8f)
        assertTrue(active.value)
        assertNull(frame.value.level)
        assertEquals(.8f, frame.value.progress!!, .001f)
        state.end(id)
        assertFalse(active.value)
        assertEquals(LyraSpeechFrame(), frame.value)
    }

    @Test fun lateUpdatesAndCancellationCannotResetAnotherActiveVoice() {
        val state = LyraSpeechVisualState()
        val old = state.begin()
        val current = state.begin()
        state.update(current, .9f, .5f)
        state.end(old)
        state.update(old, 1f, 1f)
        assertTrue(state.active.value)
        assertEquals(.9f, state.frame.value.level!!, .001f)
        assertEquals(.5f, state.frame.value.progress!!, .001f)
        state.end(current)
        assertFalse(state.active.value)
    }

    @Test fun closingPreviewRestoresOtherActiveVoice() {
        val state = LyraSpeechVisualState()
        val first = state.begin()
        state.update(first, .7f, .1f)
        val preview = state.begin()
        state.update(first, .3f, .8f)
        state.update(preview, .5f, .6f)
        state.end(preview)
        assertTrue(state.active.value)
        assertEquals(.3f, state.frame.value.level!!, .001f)
        assertEquals(.8f, state.frame.value.progress!!, .001f)
        state.end(first)
    }

    @Test fun invalidSamplesCannotForgeAudioAndProgressDoesNotMoveBackward() {
        val state = LyraSpeechVisualState()
        val id = state.begin()
        state.update(id, Float.NaN, Float.NaN)
        assertEquals(LyraSpeechFrame(), state.frame.value)
        state.update(id, 2f, .6f)
        state.update(id, -.2f, .3f)
        assertEquals(0f, state.frame.value.level!!, .001f)
        assertEquals(.6f, state.frame.value.progress!!, .001f)
        state.update(id, Float.POSITIVE_INFINITY, null)
        assertNull(state.frame.value.level)
        assertEquals(.6f, state.frame.value.progress!!, .001f)
        assertTrue(state.active.value)
    }

    @Test fun playlistProgressUsesRealClipPositions() {
        val time = LyraSpeechTimeline(longArrayOf(2000L, 3000L, 5000L))
        assertEquals(0f, time.fraction(0, 0L)!!, .001f)
        assertEquals(.2f, time.fraction(0, 3000L)!!, .001f)
        assertEquals(.2f, time.fraction(1, 0L)!!, .001f)
        assertEquals(.35f, time.fraction(1, 1500L)!!, .001f)
        assertEquals(.5f, time.fraction(2, 0L)!!, .001f)
        assertEquals(1f, time.fraction(2, 5000L)!!, .001f)
    }

    @Test fun unknownDurationsAndInvalidPositionsUseIndeterminateState() {
        assertNull(LyraSpeechTimeline(longArrayOf()).fraction(0, 0L))
        assertNull(LyraSpeechTimeline(longArrayOf(0L)).fraction(0, 0L))
        assertNull(LyraSpeechTimeline(longArrayOf(1000L, -1L)).fraction(0, 500L))
        val valid = LyraSpeechTimeline(longArrayOf(1000L))
        assertNull(valid.fraction(-1, 0L))
        assertNull(valid.fraction(1, 0L))
        assertNull(valid.fraction(0, -1L))
    }
}
