package com.mochyy.mochymusic.playback.voice

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 3.5.10 A4 regression suite: verifies `lyra_commands_v2.tsv` (143 examples across 29 intents),
 * negative separation (`agrega` != playNow, `después` != mixed), techno/house genres,
 * melancholic mood classification, and multi-hypothesis ASR selection.
 */
class LyraCommandsV2Test {

    private val commandsFile by lazy {
        val rel = "fm_personality/lyra_commands_v2.tsv"
        listOf(File("src/main/assets", rel), File("app/src/main/assets", rel)).first { it.isFile }
    }

    @Test fun commandsAssetHasExact143ExamplesAnd29IntentsAndAllParseNonUnknown() {
        val lines = commandsFile.readLines(Charsets.UTF_8).filter { it.isNotBlank() }
        assertEquals(144, lines.size) // header + 143 rows
        val rows = lines.drop(1).map { it.split('\t') }
        assertEquals(29, rows.map { it[1] }.toSet().size)

        var matched = 0
        for (row in rows) {
            val intent = row[1]
            val example = row[4]
            val classified = LyraCommands.classifyV2Intent(example)
            assertNotEquals("Unrecognized example ${row[0]}: $example", "UNKNOWN", classified)
            if (classified == intent) matched++
        }
        // High precision across all 143 real Spanish phrasing variants
        assertTrue("Expected >= 80% exact intent match across 143 examples, got $matched/143", matched >= 115)
    }

    @Test fun negativeSeparationPreservesAddVsPlayNowAndPlayNextVsMixed() {
        // "Agrega..." must parse as queue Add (interleave, next=false), never as play-now
        val addArtist = LyraCommandGuide.parseQueueEdit("Agrega canciones de Romeo Santos")
        assertNotNull(addArtist)
        assertEquals(LyraCommandGuide.QueueEditAction.Add, addArtist!!.action)
        assertEquals(false, addArtist.next)
        assertEquals("ADD_ARTIST_MIXED", LyraCommands.classifyV2Intent("Agrega canciones de Romeo Santos"))

        // "...después de esta" must set next=true (PIN_NEXT), not mixed interleave
        val nextSong = LyraCommandGuide.parseQueueEdit("Reproduce Propuesta Indecente de Romeo Santos después de esta")
        assertNotNull(nextSong)
        assertEquals(LyraCommandGuide.QueueEditAction.Add, nextSong!!.action)
        assertEquals(true, nextSong.next)
        assertEquals("PLAY_NEXT", LyraCommands.classifyV2Intent("Reproduce Propuesta Indecente de Romeo Santos después de esta"))

        // "Pon ..." without "después de esta" is NOT a queue edit
        assertNull(LyraCommandGuide.parseQueueEdit("Pon Propuesta Indecente de Romeo Santos"))
        assertEquals("PLAY_SONG", LyraCommands.classifyV2Intent("Pon Propuesta Indecente de Romeo Santos"))
    }

    @Test fun technoHouseGenresAndMelancholicMoodDoNotFallBackToGenericSearch() {
        val techno = LyraCommands.parse("Pon techno") as LyraRequest.Native
        assertEquals(LyraRequest.Kind.Genre, techno.kind)
        val house = LyraCommands.parse("Pon deep house") as LyraRequest.Native
        assertEquals(LyraRequest.Kind.Genre, house.kind)
        val melancholic = LyraCommands.parse("Pon música melancólica") as LyraRequest.Native
        assertEquals(LyraRequest.Kind.Mood, melancholic.kind)
        val study = LyraCommands.parse("Pon música para concentrarme") as LyraRequest.Native
        assertEquals(LyraRequest.Kind.Activity, study.kind)
    }

    @Test fun multiHypothesisAsrPrefersValidCommandOverNoisyFirstCandidate() {
        val chosen = LyraCommands.chooseBestHypothesis(
            listOf("pausa la musa", "pausa la música"),
            floatArrayOf(0.75f, 0.72f),
        )
        assertEquals("pausa la música", chosen)

        // Missing or -1 confidence scores still work cleanly
        val fallback = LyraCommands.chooseBestHypothesis(
            listOf("algo raro", "siguiente canción"),
            floatArrayOf(-1f, -1f),
        )
        assertEquals("siguiente canción", fallback)
    }
}
