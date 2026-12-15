package com.mochyy.mochymusic.catalog

import org.junit.Assert.*
import org.junit.Test

class CatalogHintPolicyTest {
    @Test fun spellingVariant() {
        assertEquals("eddie santiago mia", CatalogHintPolicy.choose("mia eddy", listOf(CatalogHintPolicy.Row("Mía","Eddie Santiago"))))
    }
    @Test fun duplicateRowsDoNotCreateAmbiguity() {
        val row = CatalogHintPolicy.Row("Mía","Eddie Santiago")
        assertEquals("eddie santiago mia", CatalogHintPolicy.choose("mia eddy", listOf(row,row)))
    }
    @Test fun ambiguousArtistIsNotGuessed() {
        assertNull(CatalogHintPolicy.choose("mia eddy", listOf(CatalogHintPolicy.Row("Mía","Eddie Santiago"),CatalogHintPolicy.Row("Mía","Eddy Herrera"))))
    }
    @Test fun typoWithFullArtist() {
        assertEquals("linkin park in the end", CatalogHintPolicy.choose("linkin park un the end", listOf(CatalogHintPolicy.Row("In the End","Linkin Park"))))
    }
    @Test fun noWrongArtistOrCover() {
        assertNull(CatalogHintPolicy.choose("one dance drake", listOf(CatalogHintPolicy.Row("One Dance","Lil Drake Savage"),CatalogHintPolicy.Row("One Dance (Cover)","Drake"))))
    }
    @Test fun boundedSplits() {
        assertEquals(4, CatalogHintPolicy.splits("mia eddie santiago").size)
        assertTrue(CatalogHintPolicy.splits("a b c d e f g h i j k").isEmpty())
    }
    @Test fun snapshotPinned() {
        assertTrue(CatalogSnapshot.matches(CatalogSnapshot.BYTES,CatalogSnapshot.SHA256,CatalogSnapshot.DATE,CatalogSnapshot.ROWS))
        assertFalse(CatalogSnapshot.matches(CatalogSnapshot.BYTES,"0".repeat(64),CatalogSnapshot.DATE,CatalogSnapshot.ROWS))
        assertFalse(CatalogSnapshot.matches(CatalogSnapshot.BYTES,CatalogSnapshot.SHA256,CatalogSnapshot.DATE,1))
    }
}
