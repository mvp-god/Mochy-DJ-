package com.mochyy.mochymusic.importer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalAudioTagsTest {
    @Test fun `numbered discs and tracks are parsed without total count`() {
        assertEquals(3, positiveTrackNumber("03/12"))
        assertEquals(2, positiveTrackNumber(" 2 / 4 "))
        assertEquals(1, positiveTrackNumber("1"))
    }

    @Test fun `unavailable or invalid positions are not inserted as album offsets`() {
        listOf(null, "", "-", "0", "-2", "disc 1", "/12").forEach {
            assertNull(positiveTrackNumber(it))
        }
    }
}
