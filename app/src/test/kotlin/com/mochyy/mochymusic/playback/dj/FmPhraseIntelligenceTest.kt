package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.*
import org.junit.Test

class FmPhraseIntelligenceTest {
    @Test fun familySurvivesReopeningAndPunctuation() {
        var saved = ""
        fun new() = FmPhraseDiversity(saved, day = { 2026353 }) { saved = it }
        new().consume("¡Esta melodía te puede sorprender! Vamos con:")
        val bank = listOf("Esta melodia te puede sorprender. Aquí va:", "Dale la bienvenida a este ritmo.")
        assertEquals(setOf(0), new().blocked(bank))
        assertFalse(saved.contains("melod"))
    }

    @Test fun oldestAndUnheardWinOnNextDay() {
        var localDay = 2026353
        val memory = FmPhraseDiversity(day = { localDay })
        val phrases = listOf("Una historia empieza con las melodías.", "Otra canción cambiará el ambiente.")
        memory.consume(phrases[0])
        assertEquals(setOf(0), memory.blocked(phrases))
        localDay++
        assertTrue(memory.blocked(phrases).isEmpty())
        assertEquals(setOf(1), memory.preferred(phrases))
        memory.consume(phrases[1])
        assertEquals(setOf(0), memory.preferred(phrases))
    }

    @Test fun actualCachedIndexNotThePendingDraw() {
        val bag = FmPhraseRotation(draw = { 0 })
        assertEquals(0, bag.peek("songs",3))
        bag.consume("songs",3,actualIndex = 2)
        assertEquals(0, bag.peek("songs",3))
        bag.consume("songs",3)
        assertEquals(1, bag.peek("songs",3))
    }

    @Test fun freshnessOverridesStalePendingAndExhaustedBag() {
        val bag = FmPhraseRotation(draw = { 0 })
        assertEquals(0,bag.peek("small",2))
        assertEquals(1,bag.peek("small",2,avoid = setOf(0)))
        bag.consume("small",2)
        assertEquals(1,bag.peek("small",2,avoid = setOf(0)))
        bag.consume("small",2)
        assertEquals(0,bag.peek("small",2,avoid = setOf(0,1)))
    }

    @Test fun resolutionIdentifiesActualTemplateWithoutStoringMetadata() {
        val first = FmPhraseUse("Una historia empieza con las melodías.", "songs", 0, 2)
        val second = FmPhraseUse("Otra canción cambiará el ambiente.", "songs", 1, 2)
        val choices = FmPhraseAlternatives(listOf("Una historia empieza con las melodías: Track, de Artist." to first,
            "Otra canción cambiará el ambiente: Track, de Artist." to second),"Track, de Artist.",null)
        val actual = choices.resolve("Otra canción cambiará el ambiente. Track, de Artist.")
        assertEquals(second, actual)
        var saved = ""
        val memory = FmPhraseDiversity(day = { 2026353 }) { saved = it }
        memory.consume(actual!!.template)
        assertEquals(setOf(1),memory.blocked(listOf(first.template,second.template)))
        assertFalse(saved.contains("Track"))
        assertFalse(saved.contains("Artist"))
    }

    @Test fun wrongBandAndWrongSongDoNotMatchLegacyCache() {
        val choices = FmPhraseAlternatives(emptyList(),"Track, de Artist.",null,
            setOf(FmPhraseDiversity.normalized("La mañana tiene música")))
        assertNull(choices.resolve("La mañana tiene música: Track, de Artist."))
        assertNull(choices.resolve("Continuamos con música: Otro título."))
        assertEquals("Continuamos con música",choices.resolve("Continuamos con música: Track, de Artist.")?.template)
    }

    @Test fun freshnessSnapshotDoesNotReadMutableStateFromIo() {
        val memory = FmPhraseDiversity(day = { 2026353 })
        val phrase = "La música empieza con buen ritmo."
        val old = memory.freshness()
        memory.consume(phrase)
        assertTrue(old(phrase))
        assertFalse(memory.freshness()(phrase))
    }

    @Test fun privateMemoryDoesNotModifyPersistedPublicHistory() {
        var saved = ""
        val publicMemory = FmPhraseDiversity(day = { 2026353 }) { saved = it }
        val privateMemory = FmPhraseDiversity(day = { 2026353 })
        publicMemory.consume("Compartimos esta melodía.")
        val before = saved
        privateMemory.consume("Una expresión diferente.")
        assertEquals(before,saved)
        assertTrue(publicMemory.freshness()("Una expresión diferente."))
    }
}
