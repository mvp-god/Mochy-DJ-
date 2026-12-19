package com.mochyy.mochymusic.playback.dj

import java.text.Normalizer
import java.util.Locale

/**
 * A bounded, local history of static template and family fingerprints, never
 * rendered song/artist data. Today's exclusions survive process restarts;
 * older days are ranked before a recent repetition, even across personalities.
 */
internal class FmPhraseDiversity(
    saved: String? = null,
    private val day: () -> Int = { java.util.Calendar.getInstance().let {
        it.get(java.util.Calendar.YEAR) * 1000 + it.get(java.util.Calendar.DAY_OF_YEAR)
    } },
    private val persist: (String) -> Unit = {}
) {
    private val used = LinkedHashMap<Long, Int>()
    init {
        saved.orEmpty().take(270_000).split(',').takeLast(MaxEntries).forEach { entry ->
            val fields = entry.split(':', limit = 2)
            val key = fields.getOrNull(0)?.toLongOrNull()
            val date = fields.getOrNull(1)?.toIntOrNull()
            if (key != null && date != null && date in 1..9_999_366) used[key] = date
        }
    }
    private fun last(phrase: String, map: Map<Long, Int>): Int =
        signatures(phrase).maxOfOrNull { map[it] ?: 0 } ?: 0

    fun blocked(phrases: List<String>): Set<Int> {
        val today = day()
        return phrases.indices.filter { last(phrases[it], used) >= today }.toSet()
    }

    fun preferred(phrases: List<String>): Set<Int> {
        if (phrases.isEmpty()) return emptySet()
        val dates = phrases.map { last(it, used) }
        val oldest = dates.minOrNull()
        return phrases.indices.filter { dates[it] == oldest }.toSet()
    }

    /** Capture before suspending: the cache reader may run on the IO dispatcher. */
    fun rankSnapshot(): (String) -> Int {
        val snapshot = used.toMap()
        return { phrase -> last(phrase, snapshot) }
    }

    fun freshness(): (String) -> Boolean {
        val rank = rankSnapshot()
        val today = day()
        return { phrase -> rank(phrase) < today }
    }

    fun consume(phrase: String) = consumeAll(listOf(phrase))

    fun consumeAll(phrases: List<String>) {
        val today = day()
        val keys = phrases.flatMap { signatures(it) }.distinct()
        if (keys.isEmpty()) return
        keys.forEach { key -> used.remove(key); used[key] = today }
        while (used.size > MaxEntries) used.remove(used.keys.first())
        persist(used.entries.joinToString(",") { "${it.key}:${it.value}" })
    }

    companion object {
        private const val MaxEntries = 8192
        private val marks = Regex("[.!?:;¡¿]+")
        private val accents = Regex("\\p{M}+")
        private val other = Regex("[^\\p{L}\\p{N}]+")
        private val variables = Regex("\\{(?:data|clock|greeting|artist)\\}")
        internal fun normalized(text: String): String =
            Normalizer.normalize(text.replace("Mochy DJ", "Mochi DJ"), Normalizer.Form.NFD)
                .replace(accents, "").lowercase(Locale.ROOT)
                .replace(other, " ").trim()
        // A 64-bit content-derived identifier remains stable when rows are
        // reordered or the same substantive clause is delivered by another profile.
        private fun fingerprint(text: String): Long {
            var h = -3750763034362895579L
            text.forEach { h = (h xor it.code.toLong()) * 1099511628211L }
            return h
        }
        private fun signatures(text: String): Set<Long> {
            val raw = text.replace(variables, " ")
            val entire = normalized(raw)
            if (entire.isBlank()) return emptySet()
            val family = raw.split(marks).map(::normalized).filter { it.isNotBlank() }
                .maxByOrNull { it.length } ?: entire
            return setOf(fingerprint("template:" + entire), fingerprint("family:" + family))
        }
    }
}

/** Index of the actual static text spoken by a cached or freshly generated clip. */
internal data class FmPhraseUse(
    val template: String, val key: String? = null, val index: Int = -1,
    val size: Int = 0, val temporal: Boolean = false
)

/**
 * Match only known rendered template alternatives or a legacy song lead with
 * the exact title suffix. Persist only the static lead fingerprint, not the
 * title/artist. Other-time temporal leads may not be reused as a fallback.
 */
internal class FmPhraseAlternatives(
    rendered: List<Pair<String, FmPhraseUse>>,
    private val detail: String,
    private val greeting: String?,
    private val wrongTimeLeads: Set<String> = emptySet()
) {
    private val known = rendered.associate { FmPhraseDiversity.normalized(it.first) to it.second }
    fun resolve(text: String): FmPhraseUse? {
        known[FmPhraseDiversity.normalized(text)]?.let { return it }
        val raw = if (greeting != null) text.removePrefix(greeting).trimStart() else text
        val suffix = ": $detail"
        if (raw.length > 500 || !raw.endsWith(suffix)) return null
        val lead = raw.removeSuffix(suffix).trim()
        if (lead.isBlank() || FmPhraseDiversity.normalized(lead) in wrongTimeLeads) return null
        return FmPhraseUse(lead)
    }
}

/** One style per plan; choice advances only after actual playback. */
internal class FmDeliveryDirector {
    private var last: FmPersonality? = null
    fun select(plan: List<FmIntervention>, genre: String?, hour: Int): FmPersonality {
        val candidates = when {
            FmIntervention.NEWS in plan -> listOf(FmPersonality.PROFESSIONAL)
            plan.any { it in setOf(FmIntervention.HOUR,FmIntervention.WEATHER,FmIntervention.CONTEXT,FmIntervention.FACT) } ->
                listOf(FmPersonality.PROFESSIONAL,FmPersonality.CHARISMATIC,FmPersonality.RELAX)
            FmIntervention.GREETING in plan ->
                if (hour in 0..5 || hour >= 22) listOf(FmPersonality.RELAX,FmPersonality.CHARISMATIC)
                else listOf(FmPersonality.CHARISMATIC,FmPersonality.ORIGINAL,FmPersonality.PROFESSIONAL)
            else -> {
                val tags = genre.orEmpty().lowercase(Locale.ROOT).split(",").map(String::trim).toSet()
                when {
                    tags.any { it in setOf("rock","hard rock","metal","heavy metal","dance","electrónica","electronic","dance pop") } ->
                        listOf(FmPersonality.ENERGY,FmPersonality.CHARISMATIC,FmPersonality.ORIGINAL)
                    tags.any { it in setOf("salsa","salsa romántica","bachata","cumbia","merengue") } ->
                        listOf(FmPersonality.CHARISMATIC,FmPersonality.ORIGINAL,FmPersonality.ENERGY)
                    tags.any { it in setOf("jazz","ambient","instrumental","clásica","música clásica") } || hour in 0..5 || hour >= 22 ->
                        listOf(FmPersonality.RELAX,FmPersonality.PROFESSIONAL,FmPersonality.CHARISMATIC)
                    else -> listOf(FmPersonality.ORIGINAL,FmPersonality.CHARISMATIC,FmPersonality.PROFESSIONAL,FmPersonality.HUMOR,FmPersonality.ENERGY,FmPersonality.RELAX)
                }
            }
        }
        return candidates[(candidates.indexOf(last)+1)%candidates.size]
    }
    fun consumed(profile: FmPersonality) { last = profile }
}

