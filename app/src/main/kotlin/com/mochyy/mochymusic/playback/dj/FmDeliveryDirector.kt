package com.mochyy.mochymusic.playback.dj

import java.text.Normalizer
import java.util.Locale

/** Static template fingerprints only; no listener or song metadata. */
internal class FmPhraseDiversity(saved: String? = null, private val persist: (String) -> Unit = {}) {
    private val recent = ArrayDeque(saved.orEmpty().split(",").mapNotNull(String::toIntOrNull).takeLast(32))
    private fun signatures(text: String): Set<Int> =
        text.replace(Regex("\\{(?:data|clock|greeting)\\}"), ".")
            .split(Regex("[.!?:;¡¿]+"))
            .map { Normalizer.normalize(it, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
                .lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim() }
            .filter { it.split(' ').size >= 3 }.map { it.hashCode() }.toSet()
    fun blocked(phrases: List<String>): Set<Int> = phrases.indices.filter { i ->
        signatures(phrases[i]).any { it in recent }
    }.toSet()
    fun consume(phrase: String) {
        signatures(phrase).forEach { recent.remove(it); recent.addLast(it) }
        while (recent.size > 32) recent.removeFirst()
        persist(recent.joinToString(","))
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
