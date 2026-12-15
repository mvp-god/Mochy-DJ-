package com.mochyy.mochymusic.playback.dj

/** Bounded local semantic memory, independent of personality and wording.
 * Store only hashes of known fact keys, not text or listening events. */
internal class FmContextMemory(saved: String? = null, private val persist: (String) -> Unit = {}) {
    private val used = LinkedHashSet(saved.orEmpty().split(",")
        .filter { it.matches(Regex("[0-9a-f]{64}")) }.takeLast(256))
    private fun fingerprint(key: String): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
    fun contains(key: String) = fingerprint(key) in used
    fun consume(key: String) {
        val id=fingerprint(key)
        used.remove(id); used.add(id)
        while(used.size>256) used.remove(used.first())
        persist(used.joinToString(","))
    }
}
