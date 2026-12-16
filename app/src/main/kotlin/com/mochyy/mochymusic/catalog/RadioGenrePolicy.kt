package com.mochyy.mochymusic.catalog

internal object RadioGenrePolicy {
    enum class Family { RAP, DANCEHALL, AFROBEATS, REGGAETON, BACHATA, SALSA, CUMBIA, ROCK, POP, ELECTRONIC, CLASSICAL, JAZZ, METAL }
    enum class Affinity { COMPATIBLE, UNKNOWN, INCOMPATIBLE }
    private val tags = mapOf(
        "hip hop" to Family.RAP, "rap" to Family.RAP, "trap" to Family.RAP,
        "melodic rap" to Family.RAP, "dancehall" to Family.DANCEHALL, "reggae" to Family.DANCEHALL,
        "afrobeats" to Family.AFROBEATS, "afropop" to Family.AFROBEATS,
        "reggaeton" to Family.REGGAETON, "latin trap" to Family.REGGAETON,
        "bachata" to Family.BACHATA, "salsa" to Family.SALSA, "cumbia" to Family.CUMBIA,
        "rock" to Family.ROCK, "alternative rock" to Family.ROCK, "indie rock" to Family.ROCK,
        "pop" to Family.POP, "indie pop" to Family.POP, "dance pop" to Family.POP,
        "electronic" to Family.ELECTRONIC, "house" to Family.ELECTRONIC, "edm" to Family.ELECTRONIC,
        "classical" to Family.CLASSICAL, "jazz" to Family.JAZZ, "metal" to Family.METAL
    )
    fun families(raw: List<String>): Set<Family> {
        val keys = raw.map(MusicIdentity::key).filter { it.isNotBlank() }.distinct()
        // A partially understood tag set is not sufficient to exclude a recording.
        if (keys.isEmpty() || keys.any { it !in tags }) return emptySet()
        return keys.mapNotNull { tags[it] }.toSet()
    }
    private val neighbors = setOf(setOf(Family.RAP, Family.AFROBEATS),
        setOf(Family.DANCEHALL, Family.AFROBEATS), setOf(Family.ROCK, Family.METAL),
        setOf(Family.POP, Family.ROCK), setOf(Family.POP, Family.ELECTRONIC))
    fun affinity(anchor: Set<Family>, candidate: Set<Family>): Affinity {
        if (anchor.isEmpty() || candidate.isEmpty()) return Affinity.UNKNOWN
        return if (anchor.any { a -> candidate.any { b -> a == b || setOf(a,b) in neighbors } })
            Affinity.COMPATIBLE else Affinity.INCOMPATIBLE
    }
}
