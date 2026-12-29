package com.mochyy.mochymusic.playback.dj

import kotlin.random.Random

/**
 * 3.5.10 A3: Interactive Lyra response bank (`lyra_interactive.tsv`, 174 rows across 17 events
 * and 6 profiles). Selects strictly by real event, verified slots, mood context guard, and
 * persistent ID rotation; never leaks `{slot}` braces or emotion cues into spoken text.
 */
internal data class LyraInteractivePhrase(
    val id: String,
    val event: String,
    val profile: String,
    val emotion: String,
    val contextGuard: Set<String>,
    val requiredSlots: Set<String>,
    val text: String,
) {
    private val slotNames = Slots.findAll(text).map { it.groupValues[1] }.toList()

    fun contextAllowed(mood: LyraMoodContext): Boolean {
        if ("ANY" in contextGuard) return true
        return mood.name in contextGuard
    }

    fun render(rawSlots: Map<String, String?>): String? {
        val cleaned = rawSlots.mapValues { (_, v) -> clean(v) }
        for (req in requiredSlots) {
            if (cleaned[req].isNullOrBlank()) return null
        }
        if (slotNames.any { cleaned[it].isNullOrBlank() }) return null
        val rendered = Slots.replace(text) { cleaned.getValue(it.groupValues[1]).orEmpty() }.trim()
        if (rendered.isBlank() || '{' in rendered || '}' in rendered || '[' in rendered || ']' in rendered) return null
        return rendered
    }

    companion object {
        internal val Slots = Regex("\\{([^{}]+)\\}")
        private val Unsafe = Regex("[\\[\\]{}<>\\p{Cntrl}\\p{Cf}]")
        private val Spaces = Regex("\\s+")
        private fun clean(value: String?): String? {
            if (value.isNullOrBlank() || value.length > 250) return null
            return value.replace(Unsafe, " ").replace(Spaces, " ").trim().takeIf { it.isNotBlank() }
        }
    }
}

internal class LyraInteractiveBank private constructor(val phrases: List<LyraInteractivePhrase>) {
    val byId: Map<String, LyraInteractivePhrase> = phrases.associateBy { it.id }
    private val byEvent = phrases.groupBy { it.event }

    fun candidates(
        event: String,
        mood: LyraMoodContext,
        slots: Map<String, String?>,
    ): List<LyraInteractivePhrase> = byEvent[event].orEmpty().filter { ph ->
        ph.contextAllowed(mood) && ph.render(slots) != null
    }

    companion object {
        const val Asset = "fm_personality/lyra_interactive.tsv"
        private val Header = listOf("id", "event", "profile", "emotion", "context_guard", "required_slots", "text")
        private val Profiles = setOf("original", "professional", "charismatic", "humor", "energy", "relax")
        private val IdPattern = Regex("LY-INT-[0-9]{4}")

        fun eventFor(kind: LyraSpeechKind): String = when (kind) {
            LyraSpeechKind.SURPRISE, LyraSpeechKind.DISCOVER -> "surprise"
            LyraSpeechKind.SONG -> "song"
            LyraSpeechKind.ARTIST -> "artist"
            LyraSpeechKind.GENRE, LyraSpeechKind.MOOD, LyraSpeechKind.ACTIVITY, LyraSpeechKind.ERA -> "mood_genre"
            LyraSpeechKind.FAVORITES, LyraSpeechKind.CHANGE -> "command_success"
            LyraSpeechKind.AMBIGUOUS -> "error_ambiguous"
            LyraSpeechKind.MISSING -> "error_no_match"
        }

        fun parse(raw: String): LyraInteractiveBank {
            val lines = raw.removePrefix("\uFEFF").lineSequence().filter { it.isNotBlank() }.iterator()
            require(lines.hasNext() && lines.next().split('\t') == Header) { "Interactive header" }
            val rows = ArrayList<LyraInteractivePhrase>(174)
            val seenIds = HashSet<String>(174)
            while (lines.hasNext()) {
                val parts = lines.next().split('\t')
                require(parts.size == Header.size) { "Interactive row shape" }
                val id = parts[0]
                require(IdPattern.matches(id) && seenIds.add(id)) { "Invalid/duplicate interactive id $id" }
                require(parts[2] in Profiles) { "Invalid profile ${parts[2]} for $id" }
                val guards = parts[4].split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
                val reqSlots = if (parts[5] == "none") emptySet()
                else parts[5].split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
                val text = parts[6]
                require(text.isNotBlank() && '[' !in text && ']' !in text) { "Invalid interactive text for $id" }
                val foundSlots = LyraInteractivePhrase.Slots.findAll(text).map { it.groupValues[1] }.toSet()
                require(foundSlots.all { it in reqSlots }) { "Undeclared slot in $id: $foundSlots vs $reqSlots" }
                require(LyraInteractivePhrase.Slots.replace(text, "").none { it == '{' || it == '}' }) { "Unbalanced brace in $id" }
                rows += LyraInteractivePhrase(id, parts[1], parts[2], parts[3], guards, reqSlots, text)
            }
            require(rows.size == 174) { "Expected 174 interactive phrases, got ${rows.size}" }
            return LyraInteractiveBank(rows)
        }
    }
}

internal class LyraInteractiveReservation internal constructor(
    val eventKey: String,
    val phrase: LyraInteractivePhrase,
    val spokenText: String,
    internal val remember: Boolean,
)

internal class LyraInteractiveRotation(
    private val bank: LyraInteractiveBank,
    private val read: () -> String? = { null },
    private val write: (String) -> Unit = {},
    private val draw: (Int) -> Int = { Random.nextInt(it) },
) {
    private class State(
        val heard: MutableMap<String, Long> = LinkedHashMap(),
        val pending: MutableMap<String, LyraInteractiveReservation> = LinkedHashMap(),
        var ordinal: Long = 0L,
    )

    private val publicState by lazy { restore(read()) }
    private val privateState = State()
    private fun state(remember: Boolean) = if (remember) publicState else privateState

    private fun restore(saved: String?): State {
        val result = State()
        if (saved == null || saved.length > 50_000 || !saved.startsWith("v1;")) return result
        saved.substringAfter(';').split(',').take(174).forEach { encoded ->
            val id = encoded.substringBefore(':')
            val ord = encoded.substringAfter(':', "").toLongOrNull()
            if (id in bank.byId && ord != null && ord > 0L) result.heard[id] = maxOf(ord, result.heard[id] ?: 0L)
        }
        result.ordinal = result.heard.values.maxOrNull() ?: 0L
        return result
    }

    @Synchronized
    fun reserve(
        eventKey: String,
        event: String,
        profile: String,
        mood: LyraMoodContext,
        slots: Map<String, String?>,
        remember: Boolean,
    ): LyraInteractiveReservation? {
        if (eventKey.isBlank()) return null
        val s = state(remember)
        s.pending[eventKey]?.let { return it }
        val all = bank.candidates(event, mood, slots)
        if (all.isEmpty()) return null
        // Prefer user's profile; fall back to neutral/compatible profiles when mood vetoes user's profile.
        val profilePool = all.filter { it.profile == profile }
            .ifEmpty { all.filter { it.profile in setOf("original", "professional", "relax") } }
            .ifEmpty { all }
        val takenIds = s.pending.values.map { it.phrase.id }.toSet()
        val lastId = s.heard.maxByOrNull { it.value }?.key
        val unheard = profilePool.filter { it.id !in s.heard && it.id !in takenIds }
        val pool = unheard.ifEmpty {
            profilePool.filter { it.id != lastId && it.id !in takenIds }.ifEmpty { profilePool }
        }
        val chosen = pool[Math.floorMod(draw(pool.size), pool.size)]
        val rendered = chosen.render(slots) ?: return null
        while (s.pending.size >= 8) s.pending.remove(s.pending.keys.first())
        return LyraInteractiveReservation(eventKey, chosen, rendered, remember).also { s.pending[eventKey] = it }
    }

    @Synchronized
    fun cancel(reservation: LyraInteractiveReservation) {
        val s = state(reservation.remember)
        if (s.pending[reservation.eventKey] === reservation) s.pending.remove(reservation.eventKey)
    }

    @Synchronized
    fun markAudible(reservation: LyraInteractiveReservation): Boolean {
        val s = state(reservation.remember)
        if (s.pending[reservation.eventKey] !== reservation) return false
        s.pending.remove(reservation.eventKey)
        s.heard[reservation.phrase.id] = ++s.ordinal
        if (reservation.remember) write("v1;" + s.heard.entries.joinToString(",") { "${it.key}:${it.value}" })
        return true
    }
}
