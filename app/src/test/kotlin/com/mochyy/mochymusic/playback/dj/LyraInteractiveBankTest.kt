package com.mochyy.mochymusic.playback.dj

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 3.5.10 A3 regression tests for `lyra_interactive.tsv` (174 phrases, 17 events, 6 profiles),
 * slot verification, mood-context fallback, persistent rotation, and audible-only consumption.
 */
class LyraInteractiveBankTest {

    private val bank by lazy {
        val rel = LyraInteractiveBank.Asset
        LyraInteractiveBank.parse(
            listOf(File("src/main/assets", rel), File("app/src/main/assets", rel))
                .first { it.isFile }.readText(Charsets.UTF_8)
        )
    }

    @Test fun everyEventAndProfileProducesCleanRenderedTextWithValidSlots() {
        val profiles = listOf("original", "professional", "charismatic", "humor", "energy", "relax")
        val slotsByEvent = mapOf(
            "surprise" to mapOf("artista" to "Daft Punk", "canción" to "Voyager"),
            "song" to mapOf("artista" to "Soda Stereo", "canción" to "Persiana Americana"),
            "artist" to mapOf("artista" to "Romeo Santos", "canción" to "Propuesta Indecente"),
            "mood_genre" to mapOf("artista" to "Bonobo", "canción" to "Kerala"),
            "next" to mapOf("artista" to "Bad Bunny", "canción" to "Moscow Mule"),
            "queued" to mapOf("artista" to "Karol G", "canción" to "Provenza"),
            "mixed_add" to mapOf("artista" to "Romeo Santos", "cantidad" to "4"),
            "mixed_deferred" to mapOf("artista" to "Romeo Santos", "cantidad" to "4"),
            "already_queued" to mapOf("artista" to "Romeo Santos", "canción" to "Obsesión"),
            "command_success" to emptyMap(),
            "error_asr" to emptyMap(),
            "error_no_match" to emptyMap(),
            "error_ambiguous" to mapOf("opcion1" to "Propuesta Indecente", "opcion2" to "Eres Mía"),
            "error_timeout" to emptyMap(),
            "error_provider" to emptyMap(),
            "error_offline" to emptyMap(),
            "unavailable_capability" to emptyMap(),
        )
        val rot = LyraInteractiveRotation(bank, draw = { 0 })
        for ((event, slots) in slotsByEvent) {
            for (profile in profiles) {
                val res = rot.reserve("ev:$event:$profile", event, profile, LyraMoodContext.NEUTRAL, slots, remember = false)
                assertNotNull("Missing interactive phrase for event=$event profile=$profile", res)
                val text = res!!.spokenText
                assertFalse("Unresolved brace in $text", '{' in text || '}' in text)
                assertFalse("Leaked cue bracket in $text", '[' in text || ']' in text)
                rot.cancel(res)
            }
        }
    }

    @Test fun missingRequiredSlotsNeverLeakLiteralBraces() {
        val rot = LyraInteractiveRotation(bank, draw = { 0 })
        // error_ambiguous requires opcion1,opcion2 -> missing slots must return null (caller uses factual fallback)
        assertNull(rot.reserve("amb:missing", "error_ambiguous", "original", LyraMoodContext.NEUTRAL, emptyMap(), remember = false))
        // surprise requires artista,canción -> missing artista must return null
        assertNull(rot.reserve("surp:missing", "surprise", "original", LyraMoodContext.UPBEAT, mapOf("canción" to "Solo"), remember = false))
    }

    @Test fun persistentRotationSurvivesRestartAndOnlyConsumesWhenAudible() {
        var saved: String? = null
        fun makeRot() = LyraInteractiveRotation(bank, read = { saved }, write = { saved = it }, draw = { 0 })
        val slots = mapOf("artista" to "Daft Punk", "canción" to "Around the World")

        val rot1 = makeRot()
        val cancelled = rot1.reserve("s1", "surprise", "original", LyraMoodContext.UPBEAT, slots, remember = true)!!
        rot1.cancel(cancelled)
        assertNull("Cancelled reservation must not persist as heard", saved)

        val first = rot1.reserve("s1", "surprise", "original", LyraMoodContext.UPBEAT, slots, remember = true)!!
        assertEquals(cancelled.phrase.id, first.phrase.id)
        assertTrue(rot1.markAudible(first))
        assertNotNull(saved)

        // Simulate restart -> must not immediately repeat first ID
        val rot2 = makeRot()
        val second = rot2.reserve("s2", "surprise", "original", LyraMoodContext.UPBEAT, slots, remember = true)!!
        assertFalse("Restart must rotate past heard ID ${first.phrase.id}", second.phrase.id == first.phrase.id)
    }
}
