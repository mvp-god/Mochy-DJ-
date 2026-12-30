package com.mochyy.mochymusic.playback.dj

import java.io.File
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

/** Frozen approved release inputs, not approximate counts or a generated substitute. */
class Lyra3512AssetContractTest {
    private fun asset(name: String): File =
        listOf(File("src/main/assets/fm_personality", name), File("app/src/main/assets/fm_personality", name))
            .first { it.isFile }

    private fun rows(name: String): List<Map<String, String>> {
        val lines = asset(name).readLines(Charsets.UTF_8).filter { it.isNotBlank() }
        val header = lines.first().split('\t')
        assertEquals(header.size, header.toSet().size)
        return lines.drop(1).map { line ->
            val values = line.split('\t')
            assertEquals("$name row width", header.size, values.size)
            header.zip(values).toMap()
        }
    }

    private fun digest(name: String): String = MessageDigest.getInstance("SHA-256")
        .digest(asset(name).readBytes()).joinToString("") { "%02x".format(it.toInt() and 255) }

    @Test fun approvedAssetsMatchExactManifestDigests() {
        val expected = mapOf(
            "lyra_3512_editorial_policy_v3.tsv" to "312daf1dd1513bc29f48d03ae4da9ef2d72786e6c928b1c57530fbc471ed2854",
            "lyra_3512_editorial.tsv" to "e1e9c8f54cde4aa52e0bd745e4e0d7a5ff4354d6f12b4e4e8f10f06c08b8b601",
            "lyra_interactive.tsv" to "7b7f0298a6daf87cdd1f861cd16b696e36c4acf181afa4a1133ef842c9686f96",
            "lyra_commands_v2.tsv" to "a6b99e0ee6c6bac2e489a31fcaa3b4d6bd661a61de52027544d6d1f794207196",
            "lyra_3512_migration.tsv" to "de99403c0739a89603851dd850207a0124953114d699c8de9740f17263da71f9",
            "lyra_3512_context_policy.tsv" to "447f1d653ee99b627021b182c0c45861580c653556f19e3ef5305ead0ccfc0e3",
        )
        for ((file, sha) in expected) assertEquals(file, sha, digest(file))
    }

    @Test fun activeSidecarsRetainExactIdentityOrderAndEvidenceContract() {
        val bank = rows("lyra_3512_editorial.tsv")
        val editorial = bank.filter { it.getValue("category") in setOf("song", "temporal", "greeting") }
        val context = rows("lyra_3512_context_policy.tsv")
        val v3 = rows("lyra_3512_editorial_policy_v3.tsv")
        assertEquals(3397, bank.size)
        assertEquals(3397, context.size)
        assertEquals(2397, editorial.size)
        assertEquals(2397, v3.size)
        assertEquals(bank.map { it.getValue("id") }.toSet(), context.map { it.getValue("id") }.toSet())
        assertEquals(editorial.map { it.getValue("id") }.toSet(), v3.map { it.getValue("id") }.toSet())
        assertEquals(2397, v3.map { it.getValue("concept") }.toSet().size)
        assertEquals(2397, v3.map { it.getValue("idea") }.toSet().size)
        val byId = bank.associateBy { it.getValue("id") }
        for (row in v3) {
            val phrase = byId.getValue(row.getValue("id"))
            assertEquals(phrase.getValue("idea_a"), row.getValue("idea"))
            assertEquals(phrase.getValue("required_evidence"), row.getValue("required_evidence"))
            val text = phrase.getValue("text")
            val expectedOrder = if (phrase.getValue("category") == "greeting") "none"
                else if (text.indexOf("{canción}") < text.indexOf("{artista}")) "title_first"
                else "artist_first"
            assertEquals(phrase.getValue("id"), expectedOrder, row.getValue("order"))
        }
        val expectedFacades = mapOf("professional" to 285, "charismatic" to 368, "playful" to 192,
            "humor" to 1103, "energy" to 87, "reflective" to 362)
        assertEquals(expectedFacades, v3.groupingBy { it.getValue("facade") }.eachCount())
        assertEquals(64, v3.count { it.getValue("genre_hint") != "ANY" })
    }

    @Test fun informationalRecordsAreTheUnmodifiedArchiveRows() {
        val informative = setOf("context", "fact", "weather")
        val archived = rows("lyra_4800.tsv").filter { it.getValue("category") in informative }
        val current = rows("lyra_3512_editorial.tsv").filter { it.getValue("category") in informative }
        assertEquals(1000, archived.size)
        assertEquals(archived, current)
        assertEquals(mapOf("context" to 400, "fact" to 300, "weather" to 300),
            current.groupingBy { it.getValue("category") }.eachCount())
    }

    @Test fun migrationReferencesExactNewConceptAndOldEvidenceAnchorsIncludingOneToMany() {
        val migration = rows("lyra_3512_migration.tsv")
        val current = rows("lyra_3512_editorial_policy_v3.tsv").associateBy { it.getValue("id") }
        val old = rows("lyra_4800.tsv").associateBy { it.getValue("id") }
        val oldContext = rows("lyra_context_policy.tsv").associateBy { it.getValue("id") }
        assertEquals(131, migration.size)
        assertEquals(131, migration.map { it.getValue("new_id") }.toSet().size)
        assertTrue("Old source IDs may map to multiple distinct retained ideas",
            migration.groupBy { it.getValue("old_source_id") }.any { it.value.size > 1 })
        for (row in migration) {
            val previous = old.getValue(row.getValue("old_source_id"))
            val previousContext = oldContext.getValue(row.getValue("old_source_id"))
            assertEquals(current.getValue(row.getValue("new_id")).getValue("concept"), row.getValue("concept"))
            assertEquals(previous.getValue("idea_a"), row.getValue("old_idea_a"))
            assertEquals(previous.getValue("idea_b"), row.getValue("old_idea_b"))
            assertEquals(previousContext.getValue("spoken_anchor_a"), row.getValue("old_spoken_anchor_a"))
            assertEquals(previousContext.getValue("spoken_anchor_b"), row.getValue("old_spoken_anchor_b"))
            assertEquals("preserve_heard_conservatively_if_source_was_heard", row.getValue("rule"))
        }
    }
}
