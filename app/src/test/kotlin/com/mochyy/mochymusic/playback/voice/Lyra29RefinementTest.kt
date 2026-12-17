package com.mochyy.mochymusic.playback.voice

import org.junit.Assert.*
import org.junit.Test
import com.mochyy.mochymusic.models.QueueData
import com.mochyy.mochymusic.models.PersistQueue
import com.mochyy.mochymusic.models.QueueType
import java.io.*

class Lyra29RefinementTest {
    @Test fun romanticCommand() { assertEquals("romantic", LyraRefinementPolicy.parse("Pon canciones más románticas")) }
    @Test fun calmCommand() { assertEquals("calm", LyraRefinementPolicy.parse("Ahora algo más tranquilo")) }
    @Test fun explicitNewGenreIsNotRefinement() { assertNull(LyraRefinementPolicy.parse("Pon bachata")) }
    @Test fun romanticTagIsEvidence() { assertTrue(LyraRefinementPolicy.matches("romantic", listOf("bachata romántica"))) }
    @Test fun unknownTagsNeverBroadenQueue() { assertFalse(LyraRefinementPolicy.matches("romantic", listOf("bachata"))) }
    @Test fun contextRoundTrip() {
        val original = PersistQueue("Bachata", emptyList(), 0, 100, QueueType.LIST,
            QueueData.LyraData("bachata", "Genre", false, "romantic"))
        val bytes = ByteArrayOutputStream().also { output -> ObjectOutputStream(output).use { it.writeObject(original) } }.toByteArray()
        val restored = ObjectInputStream(ByteArrayInputStream(bytes)).use { it.readObject() as PersistQueue }
        assertEquals(original.queueData, restored.queueData)
    }
}
