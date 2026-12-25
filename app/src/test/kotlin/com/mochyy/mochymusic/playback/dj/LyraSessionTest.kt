package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.coroutines.flow.collect

class LyraSessionTest {
    private val track = FmContextSnapshot("a", "Sol", "Río",
        album = FmValue("Mar", "Biblioteca"), genre = FmValue("Bachata", "Wikipedia"),
        producers = FmValue("Luna", "Genius"))
    private fun compose(data: FmContextSnapshot? = track, kind: LyraSpeechKind = LyraSpeechKind.SURPRISE,
        fields: Set<FmContextKind> = FmContextKind.values().toSet(), fact: FmContextFact? = null,
        spoken: (String) -> Boolean = { false }) =
        LyraEditorial.opening("a", kind, "Sol", "Río", FmPersonality.PROFESSIONAL,
            data, fact, fields, 1f, 0, spoken = spoken)

    @Test fun handingOffDoesNotCloseTheOpening() {
        val session = LyraSession()
        val id = session.selecting()
        assertEquals(id, session.open("Sol", "Río"))
        session.finishSelection(id)
        assertEquals(LyraSessionStage.CONTEXT, session.state.value?.stage)
    }
    @Test fun lateEventsCannotReplaceAnotherSession() {
        val s = LyraSession()
        val old = s.open("A", "B")
        val current = s.open("C", "D")
        s.advance(old, LyraSessionStage.VOICE, "old")
        s.close(old)
        assertEquals(current, s.state.value?.id)
        assertEquals("", s.state.value?.script)
    }
    @Test fun actualTextSurvivesAllAudioStages() {
        val s = LyraSession()
        val id = s.open("Sol", "Río")
        s.advance(id, LyraSessionStage.SPEAKING)
        assertEquals(LyraSessionStage.CONTEXT, s.state.value?.stage)
        s.advance(id, LyraSessionStage.VOICE, "Hola", "Biblioteca")
        s.advance(id, LyraSessionStage.READY)
        s.advance(id, LyraSessionStage.SPEAKING)
        assertEquals("Hola", s.state.value?.script)
        assertEquals("Biblioteca", s.state.value?.source)
        s.close(id)
        assertNull(s.state.value)
    }
    @Test fun emptySelectionClearsTheWindow() {
        val s = LyraSession()
        s.finishSelection(s.selecting())
        assertNull(s.state.value)
    }
    @Test fun completedPlaybackEmitsOneEventAndNeverReplaysIt() = runBlocking {
        val s = LyraSession()
        val events = mutableListOf<LyraSessionCompletion>()
        val collector = launch(start = CoroutineStart.UNDISPATCHED) { s.completed.collect { events += it } }
        try {
            val id = s.open("Sol", "Río")
            assertFalse(s.complete(id, "track"))
            s.advance(id, LyraSessionStage.VOICE)
            s.advance(id, LyraSessionStage.READY)
            assertFalse(s.complete(id, "track"))
            s.advance(id, LyraSessionStage.SPEAKING)
            assertTrue(s.complete(id, "track"))
            assertFalse(s.complete(id, "track"))
            yield()
            assertEquals(listOf(LyraSessionCompletion(id, "track")), events)
            assertNull(s.state.value)
            assertTrue(s.completed.replayCache.isEmpty())
        } finally {
            collector.cancel()
        }
    }
    @Test fun canceledOrSupersededOpeningCannotEmitPlayerEvent() {
        val s = LyraSession()
        val old = s.selecting()
        val newer = s.selecting()
        s.open("New", "Artist", newer)
        s.open("Old", "Artist", old)
        assertEquals(newer, s.state.value?.id)
        assertFalse(s.complete(old, "track"))
        s.close(newer)
        assertFalse(s.complete(newer, "track"))
    }
    @Test fun presentationModesPreserveManualOption() {
        assertEquals(LyraPresentationMode.AUTO_OPEN, LyraPresentationMode.from(null))
        assertFalse(LyraPresentationMode.from("CLASSIC").opensPlayer)
        assertTrue(LyraPresentationMode.from("CINEMATIC").opensPlayer)
    }
    @Test fun explicitSongStaysBrief() {
        val line = compose(kind = LyraSpeechKind.SONG)
        assertNull(line.fact)
        assertEquals("Aquí tienes Sol, de Río.", line.text)
    }
    @Test fun verifiedWikiFactCarriesItsSource() {
        val line = compose()
        assertEquals("Wikipedia", line.fact?.source)
        assertTrue(line.text.contains("bachata"))
        assertFalse(line.text.contains("Luna"))
    }
    @Test fun staleRecordingAndTitleAreRejected() {
        assertNull(compose(track.copy(trackId = "b")).fact)
        assertNull(compose(track.copy(title = "Luna")).fact)
    }
    @Test fun disabledFieldsAndRecentFactsAreSkipped() {
        assertNull(compose(fields = emptySet()).fact)
        val line = compose(spoken = { it.startsWith("genre:") })
        assertEquals("Genius", line.fact?.source)
        assertTrue(line.text.contains("Luna"))
        assertNull(compose(spoken = { true }).fact)
    }
    @Test fun missingDataDoesNotInventContext() {
        val line = compose(null)
        assertNull(line.fact)
        assertTrue(line.text.contains("Sol, de Río"))
        assertFalse(line.text.contains("bachata"))
    }
    @Test fun markupAndSelfTitledAlbumDoNotLeak() {
        assertNull(compose(track.copy(producers = FmValue("[voice]", "Genius"),
            album = FmValue("Sol", "Catálogo"), genre = FmValue("https://example.org", "Wikipedia"))).fact)
    }
    @Test fun cachedArtistMilestoneCanLeadAnOpening() {
        val bio = FmContextFact(FmContextKind.ARTIST, "artistbio:id:wd:1", "Río se formó en Lima.", "Wikidata")
        assertEquals(bio, compose(fact = bio).fact)
        assertNull(compose(data = null, fact = bio).fact)
    }
    @Test fun nativeMusicBrainzGenreCanSupplyContext() {
        val data = track.copy(genre = null, producers = null).withRecordingGenres(listOf("latin pop"))
        assertEquals("MusicBrainz", compose(data).fact?.source)
    }
    @Test fun playbackRateDoesNotImposeAPreparationTimeout() {
        assertEquals(1f, LyraEditorial.playbackRate(7100, 1f), .001f)
        assertEquals(1f, LyraEditorial.playbackRate(-1, 1f), .001f)
    }
    @Test fun queueHandoffPreservesTheVisibleSelectionIdentity() {
        val s = LyraSession()
        val selection = s.selecting()
        assertEquals(LyraSessionStage.SELECTING, s.state.value?.stage)
        assertEquals(selection, s.open("Sol", "Río", selection))
        s.finishSelection(selection)
        assertEquals(LyraSessionStage.CONTEXT, s.state.value?.stage)
    }
    @Test fun replacedQueueCannotStealNewSelection() {
        val s = LyraSession()
        val old = s.selecting()
        val current = s.selecting()
        s.open("Sol", "Río", old)
        s.finishSelection(old)
        assertEquals(current, s.state.value?.id)
        assertEquals(LyraSessionStage.SELECTING, s.state.value?.stage)
    }
    @Test fun onlySurpriseUsesAnEditorialFact() {
        for (kind in LyraSpeechKind.values().filterNot { it == LyraSpeechKind.SURPRISE }) {
            assertFalse(LyraEditorial.editorial(kind))
            assertNull(compose(kind = kind).fact)
        }
        assertTrue(LyraEditorial.editorial(LyraSpeechKind.SURPRISE))
    }
    @Test fun openingHasTheActualGreetingAndVerifiedSubject() {
        val line = LyraEditorial.opening("a", LyraSpeechKind.SURPRISE, "Sol", "Río", FmPersonality.PROFESSIONAL,
            track, null, FmContextKind.values().toSet(), 1f, 0, LyraVoiceComposer.greeting(10)) { false }
        assertTrue(line.text.startsWith("Buenos días."))
        assertTrue(line.text.contains("Sol"))
        assertTrue(line.text.contains("Río"))
        assertNotNull(line.fact)
    }
    @Test fun errorPreservesIdentityAndRequiresExplicitRetry() {
        val s = LyraSession()
        val id = s.selecting()
        s.open("Sol", "Río", id)
        s.advance(id, LyraSessionStage.VOICE, "Hola")
        assertTrue(s.fail(id, "HTTP 429"))
        assertEquals(LyraSessionStage.ERROR, s.state.value?.stage)
        assertEquals("HTTP 429", s.state.value?.error)
        assertFalse(s.complete(id, "track"))
        s.finishSelection(id)
        assertEquals(id, s.state.value?.id)
        assertTrue(s.retry(id))
        assertEquals(id, s.open("Sol", "Río", id))
        assertEquals(LyraSessionStage.CONTEXT, s.state.value?.stage)
        assertEquals("", s.state.value?.error)
        assertFalse(s.retry(id))
    }

    @Test fun explicitContinueEmitsNonVoicedCompletionOnlyOnce() = runBlocking {
        val s = LyraSession()
        val events = mutableListOf<LyraSessionCompletion>()
        val collector = launch(start = CoroutineStart.UNDISPATCHED) { s.completed.collect { events += it } }
        try {
            val id = s.open("Sol", "Río")
            s.fail(id, "Sin conexión")
            assertTrue(s.continueWithoutVoice(id, "track"))
            assertFalse(s.continueWithoutVoice(id, "track"))
            yield()
            assertEquals(listOf(LyraSessionCompletion(id, "track", voiced = false)), events)
        } finally {
            collector.cancel()
        }
    }

    @Test fun obsoleteErrorAndRetryCannotReplaceNewSession() {
        val s = LyraSession()
        val old = s.open("Sol", "Río")
        val next = s.selecting()
        assertFalse(s.fail(old, "Viejo"))
        assertFalse(s.retry(old))
        assertFalse(s.continueWithoutVoice(old, "old"))
        assertEquals(next, s.state.value?.id)
        assertEquals(LyraSessionStage.SELECTING, s.state.value?.stage)
    }

    @Test fun ordinaryAdvanceCannotInventErrorOrVoiceCompletion() {
        val s = LyraSession()
        val id = s.open("Sol", "Río")
        s.advance(id, LyraSessionStage.VOICE)
        s.advance(id, LyraSessionStage.READY)
        s.advance(id, LyraSessionStage.SPEAKING)
        s.advance(id, LyraSessionStage.ERROR)
        assertEquals(LyraSessionStage.SPEAKING, s.state.value?.stage)
        s.close(id)
        assertFalse(s.complete(id, "track"))
    }

    @Test fun measuredRateNudgesWithoutClipping() {
        assertEquals(1.05f, LyraEditorial.playbackRate(8400, 1f), .001f)
        assertEquals(.95f, LyraEditorial.playbackRate(5700, 1f), .001f)
        assertEquals(1.1f, LyraEditorial.playbackRate(20000, 1f), .001f)
        assertEquals(.7f, LyraEditorial.playbackRate(2000, .7f), .001f)
    }
}
