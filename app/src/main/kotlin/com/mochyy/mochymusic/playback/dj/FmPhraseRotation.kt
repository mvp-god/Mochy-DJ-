package com.mochyy.mochymusic.playback.dj

/** Small independent shuffle bags. Persist only consumed indexes, never audio or text. */
internal class FmPhraseRotation(
    private val read: (String) -> String? = { null },
    private val write: (String, String) -> Unit = { _, _ -> },
    private val draw: (Int) -> Int = { kotlin.random.Random.nextInt(it) }
) {
    private data class Bag(var used: Set<Int>, var last: Int, var pending: Int? = null)
    private val bags = mutableMapOf<String, Bag>()
    private fun bag(key: String, size: Int): Bag = bags.getOrPut(key) {
        val parts = read(key).orEmpty().split(";", limit = 2)
        Bag(parts.getOrNull(1).orEmpty().split(",").mapNotNull(String::toIntOrNull).filter { it in 0 until size }.toSet(),
            parts.firstOrNull()?.toIntOrNull()?.takeIf { it in 0 until size } ?: -1)
    }
    fun peek(key: String, size: Int, avoid: Set<Int> = emptySet(), preferred: Set<Int> = emptySet()): Int {
        require(size in 1..256)
        val b = bag(key, size)
        // Daily/family freshness wins over an earlier numeric shuffle cycle. A
        // prepared but unheard draw cannot override newly consumed exclusions.
        val all = (0 until size).toList()
        val allowed = all.filterNot { it in avoid }.ifEmpty { all }
        val prioritized = allowed.filter { it in preferred }.ifEmpty { allowed }
        val unseen = prioritized.filterNot { it in b.used }.ifEmpty { prioritized }
        val options = unseen.filterNot { it == b.last }.ifEmpty { unseen }
        b.pending?.takeIf { it in options }?.let { return it }
        return options[draw(options.size)].also { b.pending = it }
    }
    fun consume(key: String, size: Int, actualIndex: Int? = null) {
        val b = bag(key, size)
        val index = actualIndex ?: b.pending ?: return
        if (index !in 0 until size) return
        if ((0 until size).all { it in b.used }) b.used = emptySet()
        b.used = b.used + index
        b.last = index
        b.pending = null
        write(key, "${b.last};${b.used.joinToString(",")}")
    }

}

internal object FmVariedPhrases {
    const val HourCount = 8
    const val BulletinCount = 5
    fun hour(index: Int, time: String, singular: Boolean): String {
        val clock = (if (singular) "Es la " else "Son las ") + time + "."
        return when (index) {
            0 -> clock
            1 -> "Hora actual: $time."
            2 -> "Actualizamos la hora: $time."
            3 -> "$clock Seguimos con música."
            4 -> "Oye, hacemos una pausa para darte la hora: $time."
            5 -> "Seguimos acompañándote. $clock"
            6 -> "El reloj nos marca $time. Y la música sigue."
            else -> "Un vistazo al reloj: $time. Continuamos."
        }
    }
    fun bulletin(kind: BulletinKind, index: Int, original: String): String {
        if (index == 0) return original
        val lead = when (kind) {
            BulletinKind.WEATHER -> listOf("Oye, vamos con el clima.", "Un momento para conocer el tiempo.", "Así está el clima por ahora.", "Y antes de seguir, el reporte del tiempo.")
            BulletinKind.NEWS -> listOf("Oye, un vistazo a la actualidad.", "Un momento para informarnos.", "Y antes de seguir, una noticia.", "Seguimos con una breve novedad.")
        }
        return lead[(index - 1).coerceIn(0,3)] + " " + original
    }
}

