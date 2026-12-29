package com.mochyy.mochymusic.playback.dj

import java.text.Normalizer
import java.util.Locale
import kotlin.random.Random

/** A static editorial identity, independent of the rendered recording, voice and date. */
internal data class LyraEditorialPhrase(
    val id: String,
    val category: String,
    val band: String,
    val profiles: String,
    val emotion: String,
    val semanticFamily: String,
    val secondaryFamily: String,
    val ideaA: String,
    val ideaB: String,
    val requiredEvidence: String,
    val text: String
) {
    val anchors: Set<String> = setOf(ideaA, ideaB).filterNot { it == "NONE" }.toSet()
    val families: Set<String> = setOf(semanticFamily, secondaryFamily).filterNot { it == "none" }.toSet()
    private val slotNames = Slots.findAll(text).map { it.groupValues[1] }.toList()

    internal fun canRender(request: LyraEditorialRequest, values: Map<String, String?>): Boolean =
        compatible(request) && slotNames.all { values[it] != null } &&
            text.length + slotNames.sumOf { (values[it]?.length ?: 0) - it.length - 2 } <= 760

    /** The caller supplies ONLY information confirmed in the existing playback/context services. */
    fun compatible(request: LyraEditorialRequest): Boolean {
        if (category != request.category || (band != "all" && band != request.band)) return false
        if (profiles != "compatible" && request.profile !in profiles.split(',')) return false
        return when (requiredEvidence) {
            "ninguno" -> true
            "cancion_confirmada" -> !request.song.isNullOrBlank() && !request.artist.isNullOrBlank()
            else -> requiredEvidence in request.evidence
        }
    }

    /** Substitute static slots in one pass: never recursively interpret untrusted metadata. */
    fun render(request: LyraEditorialRequest): String? {
        if (!compatible(request)) return null
        val values = renderedValues(request)
        if (slotNames.any { values[it] == null }) return null
        return Slots.replace(text) { values.getValue(it.groupValues[1]).orEmpty() }
            .takeIf { it.isNotBlank() && it.length <= 760 }
    }

    companion object {
        internal val Slots = Regex("\\{([^{}]+)\\}")
        private val UnsafeText = Regex("[\\[\\]{}<>\\p{Cntrl}\\p{Cf}]")
        private val Spaces = Regex("\\s+")
        internal fun renderedValues(request: LyraEditorialRequest): Map<String, String?> = mapOf(
            "canción" to clean(request.song, 250),
            "artista" to clean(request.artist, 200),
            "dato" to clean(request.fact, 500),
            "clima" to clean(request.weather, 500)
        )
        /** Reject oversized/empty values; remove cue delimiters rather than treating them as instructions. */
        private fun clean(value: String?, limit: Int): String? {
            if (value.isNullOrBlank() || value.length > limit) return null
            return value.replace(UnsafeText, " ").replace(Spaces, " ").trim().takeIf { it.isNotBlank() }
        }
    }
}

internal data class LyraEditorialRequest(
    val category: String,
    val band: String,
    val profile: String,
    val evidence: Set<String> = emptySet(),
    val song: String? = null,
    val artist: String? = null,
    val fact: String? = null,
    val weather: String? = null,
    val mood: LyraMoodContext = LyraMoodContext.UNKNOWN,
)

internal class LyraEditorialBank private constructor(val phrases: List<LyraEditorialPhrase>) {
    val byId: Map<String, LyraEditorialPhrase> = phrases.associateBy { it.id }
    private val byCategory = phrases.groupBy { it.category }

    fun candidates(request: LyraEditorialRequest): List<LyraEditorialPhrase> {
        if (request.band !in Bands || request.profile !in Profiles) return emptyList()
        val values = LyraEditorialPhrase.renderedValues(request)
        return byCategory[request.category].orEmpty().filter { it.canRender(request, values) }
    }

    companion object {
        const val Asset = "fm_personality/lyra_4800.tsv"
        internal val Counts = mapOf("song" to 2400, "temporal" to 800, "greeting" to 600,
            "context" to 400, "fact" to 300, "weather" to 300)
        private val Prefix = mapOf("song" to "SON", "temporal" to "TEM", "greeting" to "GRE",
            "context" to "CON", "fact" to "FAC", "weather" to "WEA")
        internal val Bands = setOf("dawn", "morning", "afternoon", "night")
        private val Profiles = setOf("original", "professional", "charismatic", "humor", "energy", "relax")
        private val SongEvidence = setOf("cancion_confirmada", "cambio_ambiente_confirmado", "energia_alta",
            "energia_baja", "favorita_confirmada", "epoca_verificada", "nuevo_para_sesion", "dato_musical_verificado")
        private val FactEvidence = setOf("dato_verificado", "dato_musical_verificado", "dato_grabacion_verificado",
            "dato_instrumento_verificado", "dato_artista_verificado", "dato_album_verificado",
            "dato_teoria_verificado", "dato_historico_verificado", "dato_genero_verificado")
        private val WeatherEvidence = setOf("clima_verificado", "viento_reportado", "temperatura_disponible",
            "lluvia_reportada", "alerta_meteorologica_verificada")
        private val Emotion = Regex("[a-z ]{1,48}")
        private val Family = Regex("[\\p{L}0-9_]{1,48}")
        private val Idea = Regex("(?:I[0-9a-f]{12}|NONE)")
        private val Id = Regex("LY-[A-Z]{3}-[0-9]{4}")
        private val UnsafeTemplate = Regex("[\\[\\]<>\\p{Cntrl}\\p{Cf}]")
        private val Header = listOf("id", "category", "bands", "profiles", "emotion", "semantic_family",
            "secondary_family", "idea_a", "idea_b", "required_evidence", "text")
        private val Marks = Regex("\\p{M}+")
        private val Delimiters = Regex("[^\\p{L}\\p{N}]+")
        private fun normalized(value: String): String =
            Normalizer.normalize(value, Normalizer.Form.NFD).replace(Marks, "")
                .lowercase(Locale.ROOT).replace(Delimiters, " ").trim()

        /** Fail closed on malformed assets, duplicate IDs/static text, cardinality or slot changes. */
        fun parse(raw: String): LyraEditorialBank {
            require(raw.length in 1..2_000_000) { "Editorial bank length" }
            val lines = raw.removePrefix("\uFEFF").lineSequence().filter { it.isNotBlank() }.iterator()
            require(lines.hasNext() && lines.next().split('\t') == Header) { "Editorial header" }
            val rows = ArrayList<LyraEditorialPhrase>(4800)
            while (lines.hasNext()) {
                require(rows.size < 4800) { "Editorial bank overflow" }
                val parts = lines.next().split('\t')
                require(parts.size == Header.size) { "Editorial row shape" }
                val phrase = LyraEditorialPhrase(parts[0], parts[1], parts[2], parts[3], parts[4],
                    parts[5], parts[6], parts[7], parts[8], parts[9], parts[10])
                require(phrase.category in Counts && Id.matches(phrase.id) &&
                    phrase.id.startsWith("LY-" + Prefix.getValue(phrase.category) + "-"))
                require(phrase.profiles == "compatible" || phrase.profiles.split(',').all { it in Profiles })
                require(Emotion.matches(phrase.emotion) && Family.matches(phrase.semanticFamily) &&
                    Family.matches(phrase.secondaryFamily) && phrase.semanticFamily != "none")
                require(Idea.matches(phrase.ideaA) && phrase.ideaA != "NONE" && Idea.matches(phrase.ideaB))
                require(phrase.text.isNotBlank() && phrase.text.length <= 420 &&
                    !UnsafeTemplate.containsMatchIn(phrase.text))
                val slots = LyraEditorialPhrase.Slots.findAll(phrase.text).map { it.groupValues[1] }.toList()
                require(LyraEditorialPhrase.Slots.replace(phrase.text, "").none { it == '{' || it == '}' })
                when (phrase.category) {
                    "song", "temporal" -> {
                        require(slots.sorted() == listOf("artista", "canción") && phrase.requiredEvidence in SongEvidence)
                        require(if (phrase.category == "temporal") phrase.band in Bands else phrase.band == "all")
                    }
                    "greeting" -> require(phrase.band in Bands && slots.isEmpty() && phrase.requiredEvidence == "ninguno")
                    "context", "fact" -> require(phrase.band == "all" && slots == listOf("dato") &&
                        phrase.requiredEvidence in FactEvidence)
                    "weather" -> require(phrase.band == "all" && slots == listOf("clima") &&
                        phrase.requiredEvidence in WeatherEvidence)
                }
                rows += phrase
            }
            require(rows.size == 4800 && rows.groupingBy { it.category }.eachCount() == Counts)
            require(rows.map { it.id }.toSet().size == rows.size)
            require(rows.map { normalized(it.text) }.toSet().size == rows.size)
            require(Counts.all { (category, count) ->
                rows.filter { it.category == category }.map { it.id.substringAfterLast('-').toInt() }.toSet() ==
                    (1..count).toSet()
            })
            require(rows.filter { it.category == "temporal" }.groupingBy { it.band }.eachCount() ==
                Bands.associateWith { 200 })
            require(rows.filter { it.category == "greeting" }.groupingBy { it.band }.eachCount() ==
                Bands.associateWith { 150 })
            return LyraEditorialBank(rows.toList())
        }

        fun band(hour: Int): String = when (hour) {
            in 0..5 -> "dawn"
            in 6..11 -> "morning"
            in 12..18 -> "afternoon"
            in 19..23 -> "night"
            else -> ""
        }
    }
}

internal class LyraEditorialReservation internal constructor(
    val eventKey: String,
    val phrase: LyraEditorialPhrase,
    val spokenText: String,
    internal val remember: Boolean,
    internal val band: String,
    internal val profile: String,
    internal val mood: LyraMoodContext = LyraMoodContext.UNKNOWN,
)

internal data class LyraEditorialProgress(
    val eligible: Int,
    val heard: Int,
    val pending: Int,
    val remaining: Int
)

/**
 * One bounded state machine per public/private scope; only static phrase IDs and audible ordinals
 * are persisted. Never persists event identifiers, metadata, rendered speech or secrets.
 * Reserve before synthesis, validate again before output (including prepared/cached speech).
 * Cancel unheard work; mark the exact reservation when its phrase actually becomes audible.
 */
internal class LyraEditorialRotation(
    private val bank: LyraEditorialBank,
    private val read: () -> String? = { null },
    private val write: (String) -> Unit = {},
    private val draw: (Int) -> Int = { Random.nextInt(it) },
    private val sidecar: LyraContextPolicySidecar? = null,
) {
    private class State(
        val heard: MutableMap<String, Long> = LinkedHashMap(),
        val pending: MutableMap<String, LyraEditorialReservation> = LinkedHashMap(),
        val lastIntentOrdinal: MutableMap<String, Long> = LinkedHashMap(),
        var ordinal: Long = 0,
        var songOrdinal: Long = 0,
    )

    private val publicState by lazy { restore(read()) }
    private val privateState = State()
    private fun state(remember: Boolean) = if (remember) publicState else privateState

    private fun restore(saved: String?): State {
        val result = State()
        if (saved == null || saved.length > 300_000 || !saved.startsWith("v1;")) return result
        saved.substringAfter(';').split(',').take(4800).forEach { encoded ->
            val id = encoded.substringBefore(':')
            val ordinal = encoded.substringAfter(':', "").toLongOrNull()
            if (id in bank.byId && ordinal != null && ordinal > 0L && ordinal < Long.MAX_VALUE) {
                result.heard[id] = maxOf(ordinal, result.heard[id] ?: 0L)
            }
        }
        result.ordinal = result.heard.values.maxOrNull() ?: 0L
        // Rebuild intent cooldowns from persisted heard ordinals when sidecar is active
        val sc = sidecar
        if (sc != null && result.heard.isNotEmpty()) {
            var songs = 0L
            result.heard.entries.sortedBy { it.value }.forEach { (id, _) ->
                val ph = bank.byId[id] ?: return@forEach
                if (ph.category == "song" || ph.category == "temporal") songs++
                sc.get(id)?.intent?.let { intent -> result.lastIntentOrdinal[intent] = songs }
            }
            result.songOrdinal = songs
        }
        return result
    }

    private fun anchorsOf(ph: LyraEditorialPhrase): Set<String> {
        val spoken = sidecar?.get(ph.id)?.spokenAnchors
        return if (spoken.isNullOrEmpty()) ph.anchors else ph.anchors + spoken
    }

    /** Never reuse a heard ID just because other unused options are staged. */
    private fun options(s: State, request: LyraEditorialRequest, ownEvent: String): List<LyraEditorialPhrase> {
        val rawCandidates = bank.candidates(request)
        val candidates = if (sidecar != null) {
            val nextSongOrd = s.songOrdinal + 1L
            rawCandidates.filter { ph ->
                sidecar.allows(ph, request.mood, request.evidence, nextSongOrd, s.lastIntentOrdinal)
            }
        } else rawCandidates
        if (candidates.isEmpty()) return emptyList()
        val unheard = candidates.filterNot { it.id in s.heard }
        val cycle = unheard.ifEmpty { candidates }
        val others = s.pending.values.filterNot { it.eventKey == ownEvent }.map { it.phrase }
        val takenIds = others.map { it.id }.toSet()
        val takenAnchors = others.flatMap(::anchorsOf).toSet()
        val takenFamilies = others.flatMap { it.families }.toSet()
        val recent40 = s.heard.entries.sortedByDescending { it.value }.take(40).mapNotNull { bank.byId[it.key] }
        val recent20 = recent40.take(20)
        val recent40Ids = recent40.map { it.id }.toSet()
        val recent40Anchors = recent40.flatMap(::anchorsOf).toSet()
        val recent20Ids = recent20.map { it.id }.toSet()
        val recent20Anchors = recent20.flatMap(::anchorsOf).toSet()
        val recentFamilies = recent20.take(4).flatMap { it.families }.toSet()
        // Hard exclusion across active reservations and the immediately preceding audible ID.
        val available = cycle.filter { ph ->
            ph.id !in takenIds && ph.id != recent20.firstOrNull()?.id &&
                anchorsOf(ph).none { it in takenAnchors }
        }
        val safe = available.filter { ph ->
            ph.id !in recent40Ids && anchorsOf(ph).none { it in recent40Anchors }
        }.ifEmpty {
            available.filter { ph ->
                ph.id !in recent20Ids && anchorsOf(ph).none { it in recent20Anchors }
            }
        }.ifEmpty {
            // Near cycle exhaustion every remaining identity may share a recent anchor. Rank
            // overlap by recency so the cycle does not become permanently stuck. Still exclude
            // pending anchors and the exact immediately preceding ID.
            fun overlap(ph: LyraEditorialPhrase): Int {
                val phAnchors = anchorsOf(ph)
                return recent20.mapIndexed { i, previous ->
                    if (previous.id == ph.id || phAnchors.any { it in anchorsOf(previous) }) 20 - i else 0
                }.sum()
            }
            val least = available.minOfOrNull(::overlap)
            available.filter { overlap(it) == least }
        }
        // Temporal bands intentionally share a broad primary family. Avoid recent families only
        // when a real alternative exists, then prefer other secondary families as well.
        val diverse = safe.filter { ph ->
            ph.families.none { it in takenFamilies || it in recentFamilies }
        }.ifEmpty {
            val secondary = (others + recent20.take(4)).map { it.secondaryFamily }.filterNot { it == "none" }.toSet()
            safe.filterNot { it.secondaryFamily != "none" && it.secondaryFamily in secondary }.ifEmpty { safe }
        }
        if (unheard.isNotEmpty() || diverse.isEmpty()) return diverse
        val oldest = diverse.minOf { s.heard[it.id] ?: 0L }
        return diverse.filter { (s.heard[it.id] ?: 0L) == oldest }
    }

    private fun weight(profile: String, phrase: LyraEditorialPhrase): Int {
        val compatible = when (profile) {
            "professional" -> setOf("confident", "neutral", "clear and calm", "clear and friendly", "serious and clear")
            "charismatic" -> setOf("happy", "friendly", "warm and friendly", "delighted", "enthusiastic")
            "humor" -> setOf("amused", "playful", "chuckling", "amused and playful", "playful and warm")
            "energy" -> setOf("excited", "enthusiastic", "happy", "optimistic")
            "relax" -> setOf("calm", "soft tone", "gentle", "relaxed", "warm and reflective")
            else -> setOf("playful", "playful and warm", "amused", "warm and friendly", "happy")
        }
        return if (phrase.emotion in compatible) 3 else 1
    }

    @Synchronized
    fun reserve(eventKey: String, request: LyraEditorialRequest, remember: Boolean): LyraEditorialReservation? {
        if (eventKey.isBlank() || eventKey.length > 1024) return null
        val s = state(remember)
        s.pending[eventKey]?.let { existing ->
            if (valid(existing, request, remember)) return existing
        }
        s.pending.remove(eventKey)
        val options = options(s, request, eventKey)
        if (options.isEmpty()) return null
        val weighted = options.map { it to weight(request.profile, it) }
        val total = weighted.sumOf { it.second }
        var index = Math.floorMod(draw(total), total)
        val phrase = weighted.first { (_, weight) ->
            if (index < weight) true else { index -= weight; false }
        }.first
        val text = phrase.render(request) ?: return null
        while (s.pending.size >= 16) s.pending.remove(s.pending.keys.first())
        return LyraEditorialReservation(eventKey, phrase, text, remember, request.band, request.profile, request.mood)
            .also { s.pending[eventKey] = it }
    }

    /** Validate identity, metadata, eligibility and intervening playback against a staged plan. */
    @Synchronized
    fun valid(reservation: LyraEditorialReservation, request: LyraEditorialRequest, remember: Boolean): Boolean {
        if (reservation.remember != remember ||
            (reservation.phrase.band != "all" && reservation.band != request.band) ||
            reservation.profile != request.profile ||
            reservation.mood != request.mood) return false
        val s = state(remember)
        if (s.pending[reservation.eventKey] !== reservation ||
            reservation.phrase.render(request) != reservation.spokenText) return false
        return options(s, request, reservation.eventKey).any { it.id == reservation.phrase.id }
    }

    @Synchronized
    fun cancel(reservation: LyraEditorialReservation) {
        val s = state(reservation.remember)
        if (s.pending[reservation.eventKey] === reservation) s.pending.remove(reservation.eventKey)
    }

    /** Called once only when this exact static phrase has become audible, even if interrupted later. */
    @Synchronized
    fun markAudible(reservation: LyraEditorialReservation): Boolean {
        val s = state(reservation.remember)
        if (s.pending[reservation.eventKey] !== reservation) return false
        s.pending.remove(reservation.eventKey)
        if (s.ordinal >= Long.MAX_VALUE - 1) {
            val ordered = s.heard.entries.sortedBy { it.value }.map { it.key }
            s.heard.clear()
            ordered.forEachIndexed { index, id -> s.heard[id] = index.toLong() + 1 }
            s.ordinal = ordered.size.toLong()
        }
        s.heard[reservation.phrase.id] = ++s.ordinal
        if (reservation.phrase.category == "song" || reservation.phrase.category == "temporal") {
            s.songOrdinal++
        }
        sidecar?.get(reservation.phrase.id)?.intent?.let { intent ->
            s.lastIntentOrdinal[intent] = s.songOrdinal
        }
        if (reservation.remember) write("v1;" + s.heard.entries.joinToString(",") { it.key + ":" + it.value })
        return true
    }

    @Synchronized
    fun clearPrivate() {
        privateState.heard.clear()
        privateState.pending.clear()
        privateState.lastIntentOrdinal.clear()
        privateState.ordinal = 0L
        privateState.songOrdinal = 0L
    }

    @Synchronized
    fun progress(request: LyraEditorialRequest, remember: Boolean): LyraEditorialProgress {
        val s = state(remember)
        val eligible = bank.candidates(request).map { it.id }.toSet()
        val heard = eligible.count { it in s.heard }
        val pending = s.pending.values.count { it.phrase.id in eligible }
        return LyraEditorialProgress(eligible.size, heard, pending, eligible.size - heard)
    }
}

