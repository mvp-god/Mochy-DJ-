package com.mochyy.mochymusic.playback.dj

import java.text.Normalizer
import java.util.Locale

/** Editorial preferences only. Verified track metadata gates genre-specific lines. */
internal data class LyraEditorialPolicyEntry(
    val id: String,
    val concept: String,
    val topic: String,
    val facade: String,
    val preferredMoods: Set<String>,
    val order: String,
    val idea: String,
    val source: String,
    val requiredEvidence: String,
    val genreHint: String,
)

internal class LyraEditorialPolicyV3 private constructor(val entries: Map<String, LyraEditorialPolicyEntry>) {
    fun get(id: String): LyraEditorialPolicyEntry? = entries[id]

    /** Only exact normalized genre tags supplied by the existing verified metadata loader. */
    fun genreAllowed(entry: LyraEditorialPolicyEntry, verifiedGenre: String?): Boolean =
        entry.genreHint == "ANY" || verifiedGenre.orEmpty().split(',').any { normalizeGenre(it) == entry.genreHint }

    companion object {
        const val Asset = "fm_personality/lyra_3512_editorial_policy_v3.tsv"
        const val MigrationAsset = "fm_personality/lyra_3512_migration.tsv"
        private val Header = listOf("id", "concept", "topic_group", "facade", "preferred_moods", "order",
            "idea", "source", "required_evidence", "genre_hint")
        private val MigrationHeader = listOf("new_id", "concept", "old_source_id", "old_idea_a", "old_idea_b",
            "old_spoken_anchor_a", "old_spoken_anchor_b", "rule")
        internal val Facades = setOf("professional", "charismatic", "playful", "humor", "energy", "reflective")
        private val Genres = setOf("ANY", "techno", "bachata", "rap", "salsa", "reggaeton", "house", "cumbia",
            "clasica", "rock", "balada", "jazz", "acustica")

        private fun normalizeGenre(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "").trim().lowercase(Locale.ROOT)
            .let { if (it == "classical" || it == "musica clasica") "clasica" else if (it == "acoustic") "acustica" else it }

        fun parse(raw: String, bank: LyraEditorialBank): LyraEditorialPolicyV3 {
            val lines = raw.removePrefix("\uFEFF").lineSequence().filter { it.isNotBlank() }.iterator()
            require(lines.hasNext() && lines.next().split('\t') == Header) { "Editorial v3 header" }
            val map = LinkedHashMap<String, LyraEditorialPolicyEntry>(2397)
            val concepts = HashSet<String>()
            while (lines.hasNext()) {
                val p = lines.next().split('\t')
                require(p.size == Header.size && map.size < 2397)
                val e = LyraEditorialPolicyEntry(p[0], p[1], p[2], p[3], p[4].split(',').toSet(),
                    p[5], p[6], p[7], p[8], p[9])
                val phrase = requireNotNull(bank.byId[e.id])
                require(phrase.category in setOf("song", "temporal", "greeting"))
                require(e.facade in Facades && e.concept.isNotBlank() && concepts.add(e.concept))
                require(e.topic == phrase.semanticFamily && e.idea == phrase.ideaA &&
                    e.facade == phrase.secondaryFamily && e.requiredEvidence == phrase.requiredEvidence)
                require(e.preferredMoods.isNotEmpty() && e.preferredMoods.all {
                    it == "ANY" || LyraMoodContext.entries.any { mood -> mood.name == it }
                })
                require(e.genreHint in Genres)
                val expectedOrder = if (phrase.category == "greeting") "none"
                    else if (phrase.text.indexOf("{artista}") < phrase.text.indexOf("{canción}")) "artist_first" else "title_first"
                require(e.order == expectedOrder && map.put(e.id, e) == null)
            }
            require(map.size == 2397 && map.keys == bank.phrases.filter {
                it.category in setOf("song", "temporal", "greeting")
            }.map { it.id }.toSet())
            return LyraEditorialPolicyV3(map)
        }

        /** Invertible new-to-old mapping: preserves one-to-many retained ideas, not reused IDs. */
        fun parseMigration(raw: String, policy: LyraEditorialPolicyV3): Map<String, String> {
            val lines = raw.removePrefix("\uFEFF").lineSequence().filter { it.isNotBlank() }.iterator()
            require(lines.hasNext() && lines.next().split('\t') == MigrationHeader)
            val map = LinkedHashMap<String, String>()
            while (lines.hasNext()) {
                val p = lines.next().split('\t')
                require(p.size == MigrationHeader.size && map.size < 131)
                require(policy.get(p[0])?.concept == p[1] &&
                    Regex("LY-(SON|TEM|GRE)-[0-9]{4}").matches(p[2]) &&
                    p[7] == "preserve_heard_conservatively_if_source_was_heard")
                require(map.put(p[0], p[2]) == null)
            }
            require(map.size == 131)
            return map
        }
    }
}
