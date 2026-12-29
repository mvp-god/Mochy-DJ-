package com.mochyy.mochymusic.playback.voice

import java.text.Normalizer
import java.util.Locale

/** Small, bounded command layer; actual catalog resolution remains in VoicePicker. */
internal sealed interface LyraRequest {
    data object Surprise : LyraRequest
    data object Discover : LyraRequest
    data object Resume : LyraRequest
    data class Native(val query: String, val kind: Kind = Kind.Search, val exclusive: Boolean = false) : LyraRequest
    enum class Kind { Search, Artist, Favorites, Song, Genre, Mood, Activity, Era }
}

internal object LyraCommands {
    internal val genres = setOf(
        "chicha", "chicha peruana", "tecnocumbia", "huayno", "cumbia amazonica", "cumbia peruana",
        "vallenato", "bachata", "salsa", "rock", "reggaeton", "regueton", "cumbia", "pop", "jazz",
        "merengue", "metal", "hip hop", "electronica",
        "techno", "tecno", "house", "deep house", "tech house", "trance", "electro", "edm",
        "indie", "rap", "trap", "r&b", "rnb", "soul", "funk", "disco", "bolero", "balada", "baladas",
        "folk", "blues", "punk", "reggae", "ska", "clasica", "musica clasica", "lo-fi", "lofi",
        "ambient", "synthwave", "k-pop", "kpop", "rock en espanol", "pop latino", "criolla", "musica criolla",
    )
    internal fun normalized(text: String) = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").replace(Regex("[¿?¡!.,]"), "").trim()
        .replace(Regex("\\s+"), " ")

    internal fun cleanInput(input: String): String = input.take(200).trim()
        .trim('¿', '¡', '?', '!', '.').trim()
        .replace(Regex("^(?:lyra|lira)[,: ]+", RegexOption.IGNORE_CASE), "")
        .replace(Regex("^(?:por favor|puedes|podr[ií]as|oye|ey)[, ]+", RegexOption.IGNORE_CASE), "")
        .replace(Regex("[, ]+por favor$", RegexOption.IGNORE_CASE), "")
        .trim()

    /**
     * 3.5.10 A4: Selects the best ASR hypothesis from up to 5 Android SpeechRecognizer candidates.
     * Prefers a hypothesis that parses as a concrete transport/edit/command over noisy text,
     * weighting optional confidence scores (which may be missing or -1) without issuing extra requests.
     */
    fun chooseBestHypothesis(hypotheses: List<String>?, scores: FloatArray? = null): String? {
        val cleanList = hypotheses.orEmpty().map { it.trim() }.filter { it.isNotBlank() }.take(5)
        if (cleanList.isEmpty()) return null
        if (cleanList.size == 1) return cleanList.first()
        var best = cleanList.first()
        var bestScore = Float.NEGATIVE_INFINITY
        cleanList.forEachIndexed { idx, cand ->
            val conf = scores?.getOrNull(idx)?.takeIf { it.isFinite() && it >= 0f } ?: (0.85f - idx * 0.08f)
            val parsedBonus = when {
                LyraCommandGuide.transport(cand) != null -> 0.35f
                LyraCommandGuide.parseQueueEdit(cand) != null -> 0.30f
                classifyV2Intent(cand) != "UNKNOWN" -> 0.20f
                else -> 0f
            }
            val total = conf + parsedBonus
            if (total > bestScore) {
                bestScore = total
                best = cand
            }
        }
        return best
    }

    /**
     * Local deterministic intent classifier aligned with `lyra_commands_v2.tsv` (29 intents).
     * Never calls an external LLM; strictly separates play-now, interleave-add, play-next,
     * queue edits, library, mood/genre/activity/era, and transport/info controls.
     */
    fun classifyV2Intent(raw: String): String {
        val cleaned = cleanInput(raw)
        if (cleaned.isBlank()) return "UNKNOWN"
        val key = normalized(cleaned)
        // 1. Info / help
        if (key in setOf("que puedes hacer", "que comandos entiendes", "ayuda", "muestrame ejemplos", "muestrame los comandos", "como te uso", "que te puedo pedir") || key.startsWith("ayuda con los comandos")) return "HELP"
        if (Regex("^(?:que (?:cancion|tema|musica|artista) (?:esta sonando|suena|es esta)|como se llama esta(?: cancion)?|quien canta(?: esto)?|dime (?:que|quien) suena)").containsMatchIn(key)) return "NOW_PLAYING"
        // 2. Volume / shuffle / repeat / transport
        if (Regex("(?:sube|subele|aumenta|mas)\\b.*(?:volumen|la musica)|volumen arriba").containsMatchIn(key)) return "VOLUME_UP"
        if (Regex("(?:baja|bajale|reduce|menos)\\b.*(?:volumen|la musica)|volumen abajo").containsMatchIn(key)) return "VOLUME_DOWN"
        if (Regex("(?:desactiva|quita|apaga)\\b.*(?:aleatori|shuffle)|sin aleatorio").containsMatchIn(key)) return "SHUFFLE_OFF"
        if (Regex("(?:activa|pon|prende)\\b.*(?:aleatori|shuffle)|modo aleatorio|mezcla la cola").containsMatchIn(key)) return "SHUFFLE_ON"
        if (Regex("(?:deja de repetir|no repitas|desactiva(?: la)? repeticion|quita(?: el| la)? (?:repeat|repeticion))").containsMatchIn(key)) return "REPEAT_OFF"
        if (Regex("(?:repite esta(?: cancion)?|repetir esta|pon(?:la| esta cancion)? en bucle|activa(?: la)? repeticion)").containsMatchIn(key)) return "REPEAT_ONE"
        if (LyraCommandGuide.transport(cleaned) == LyraCommandGuide.Transport.Pause || key in setOf("deten la musica", "deten un momento", "para la musica", "pon pausa", "ponlo en pausa", "en pausa")) return "PAUSE"
        if (LyraCommandGuide.transport(cleaned) == LyraCommandGuide.Transport.Next || key in setOf("pasa esta", "pasa a la siguiente", "cambia de cancion", "otra cancion", "skip")) return "NEXT_TRACK"
        if (LyraCommandGuide.transport(cleaned) == LyraCommandGuide.Transport.Previous || key in setOf("vuelve a la anterior", "regresa a la anterior", "regresa una cancion", "regresa una", "atras")) return "PREVIOUS_TRACK"
        if (parse(cleaned) == LyraRequest.Resume || key in setOf("dale play", "sigue", "quita la pausa")) return "RESUME"
        // 3. Queue edits (keep / remove / play next / interleave add) — strictly BEFORE play-now!
        val edit = LyraCommandGuide.parseQueueEdit(cleaned)
        if (edit != null) {
            return when (edit.action) {
                LyraCommandGuide.QueueEditAction.Keep -> "KEEP_ARTIST"
                LyraCommandGuide.QueueEditAction.Remove -> "REMOVE_ARTIST"
                LyraCommandGuide.QueueEditAction.Add -> {
                    val tNorm = normalized(edit.target)
                    val isArtistBulk = Regex("^(?:canciones|unas canciones|unas|algunas|las mas populares|temas|musica|algo|un poco|exitos|una cancion|una|un tema) de ").containsMatchIn(tNorm) ||
                        (!tNorm.contains(" de ") && !tNorm.contains(" by ") && !tNorm.contains("esa cancion"))
                    when {
                        edit.next && Regex("^(?:una cancion|una|un tema|algo|musica|canciones) de ").containsMatchIn(tNorm) -> "ADD_ARTIST_NEXT"
                        edit.next -> "PLAY_NEXT"
                        isArtistBulk -> "ADD_ARTIST_MIXED"
                        else -> "ADD_SONG_MIXED"
                    }
                }
            }
        }
        // 4. Similar radio / surprise / library / album
        if (Regex("(?:mas canciones como esta|mas musica como la que|musica parecida a esta|parecidas? a esta|similar a esta|radio (?:de|desde) esta|como esta cancion|este estilo|more music like this)").containsMatchIn(key)) return "SIMILAR_RADIO"
        if (Regex("(?:sorprendeme|sorpresa musical|elige tu|descubreme|vaya con lo que escucho)").containsMatchIn(key)) return "SURPRISE"
        if (key.contains("descargad") || key.contains("mis descargas") || key.contains("sin conexion")) return "DOWNLOADS"
        if (key.contains("favorit") || key.contains("me gusta") || key.contains("canciones guardadas")) return "FAVORITES"
        if (Regex("\\b(?:album|disco)\\b").containsMatchIn(key)) return "ALBUM"
        if (Regex("^(?:quiero escuchar a|solo quiero escuchar a|escuchemos a)\\s+").containsMatchIn(key)) return "PLAY_ARTIST"
        val parsed = parse(cleaned)
        return when (parsed) {
            LyraRequest.Surprise, LyraRequest.Discover -> "SURPRISE"
            LyraRequest.Resume -> "RESUME"
            is LyraRequest.Native -> when (parsed.kind) {
                LyraRequest.Kind.Favorites -> "FAVORITES"
                LyraRequest.Kind.Genre -> "GENRE"
                LyraRequest.Kind.Mood -> "MOOD"
                LyraRequest.Kind.Activity -> "ACTIVITY"
                LyraRequest.Kind.Era -> "ERA"
                LyraRequest.Kind.Artist -> "PLAY_ARTIST"
                LyraRequest.Kind.Song -> "PLAY_SONG"
                LyraRequest.Kind.Search -> "PLAY_SONG"
            }
            null -> "UNKNOWN"
        }
    }

    fun parse(input: String): LyraRequest? {
        val clean = cleanInput(input).replace(
            Regex("^(?:quiero (?:escuchar|o[ií]r)|me gustar[ií]a escuchar|me apetece escuchar|p[aá]same|toca|reproducir|reprod[uú]ceme|p[oó]nme|ponle|mete|escuchar|play)\\s+", RegexOption.IGNORE_CASE),
            "Reproduce ",
        )
        if (clean.isBlank()) return null
        val key = normalized(clean)
        return when {
            key in setOf(
                "sorprendeme", "reproduce algo aleatorio", "reproduce musica aleatoria",
                "pon algo aleatorio", "pon musica aleatoria", "pon algo bueno", "elige tu",
                "elige tu la musica", "dame una sorpresa musical",
                "sorprendeme con algo", "reproduce algo al azar", "surprise me", "shuffle my music",
            ) -> LyraRequest.Surprise
            key in setOf(
                "recomiendame algo nuevo", "descubre algo nuevo", "recomiendame canciones",
                "quiero descubrir musica", "descubre musica", "recomiendame musica",
                "discover music", "recommend something new",
            ) -> LyraRequest.Discover
            key in setOf(
                "continua", "reanuda", "sigue reproduciendo", "continua con la reproduccion",
                "reanuda la musica", "continua la reproduccion", "sigue con la musica",
                "sigue", "dale play", "resume", "continue",
            ) -> LyraRequest.Resume
            key in setOf(
                "pon mis favoritas", "pon mis canciones favoritas", "reproduce mis favoritas",
                "reproduce mis canciones favoritas", "reproduce mis favoritos", "mis canciones favoritas",
                "reproduce my favorites", "mis favoritas", "play my favorites",
                "pon mi musica favorita", "reproduce las canciones que me gustan",
            ) -> LyraRequest.Native("", LyraRequest.Kind.Favorites)
            else -> {
                val specific = Regex("^(?:pon(?:me)?|reproduce(?:me)?|busca(?:me)?)\\s+(?:la canci[oó]n\\s+|el tema\\s+|the song\\s+)?(.+?)\\s+(?:de|by)\\s+(.+)$", RegexOption.IGNORE_CASE).matchEntire(clean)
                val artist = Regex("^(?:pon(?:me)?|reproduce(?:me)?|busca(?:me)?|sorpréndeme con)\\s+(?:algo|las canciones|las mejores|las populares|la música|la musica|una canción|una cancion|canciones|temas|éxitos|exitos|musica|música|alguna canción|alguna cancion|un poco|songs|music|a song)\\s+(?:de|by)\\s+(.+)$", RegexOption.IGNORE_CASE).matchEntire(clean)
                val exclusive = Regex("^(?:(?:reproduce|pon)\\s+)?s[oó]lo\\s+(?:canciones|m[uú]sica|temas)\\s+de\\s+(.+)$", RegexOption.IGNORE_CASE).matchEntire(clean)
                if (exclusive != null) {
                    val entity = exclusive.groupValues[1].trim()
                    LyraRequest.Native(entity, if (normalized(entity) in genres) LyraRequest.Kind.Genre else LyraRequest.Kind.Artist, exclusive = true)
                } else if (key.startsWith("sorprendeme con ")) { val entity = clean.replace(Regex("^sorpr[eé]ndeme\\s+con\\s+", RegexOption.IGNORE_CASE), "").trim(); LyraRequest.Native(entity, if (normalized(entity) in genres) LyraRequest.Kind.Genre else LyraRequest.Kind.Artist) }
                else if (artist != null) { val entity = artist.groupValues[1].trim(); LyraRequest.Native(entity, if (normalized(entity) in genres) LyraRequest.Kind.Genre else LyraRequest.Kind.Artist) }
                else if (specific != null) LyraRequest.Native(specific.groupValues[1].trim() + " " + specific.groupValues[2].trim(), LyraRequest.Kind.Song)
                else {
                    val query = clean.replace(Regex("^(?:pon(?:me)?|reproduce(?:me)?|busca(?:me)?|play)\\s+", RegexOption.IGNORE_CASE), "").trim()
                    val q = normalized(query)
                    val strippedGenre = q.removePrefix("un poco de ").removePrefix("musica de ").removePrefix("musica ")
                    val kind = when {
                        strippedGenre in genres -> LyraRequest.Kind.Genre
                        Regex("\\b(?:para )?(?:estudiar|entrenar|correr|gimnasio|gym|trabajar|concentrar(?:me)?|dormir|manejar|conducir|cocinar|viajar|leer|descansar)\\b").containsMatchIn(q) -> LyraRequest.Kind.Activity
                        Regex("\\b(?:tranquil|relaj|animad|triste|melancol|nostalg|romant|alegre|feliz|fiesta|energet|energic|motiv|suave|chill|oscur|intens|para bailar)").containsMatchIn(q) -> LyraRequest.Kind.Mood
                        Regex("\\b(?:80|90|70|60|2000|2010|ochenta|noventa|setenta|sesenta|dos mil|retro|viejitas)\\b").containsMatchIn(q) -> LyraRequest.Kind.Era
                        else -> LyraRequest.Kind.Search
                    }
                    LyraRequest.Native(query, kind)
                }
            }
        }
    }

    fun native(request: LyraRequest.Native): VoiceRequest = when (request.kind) {
        LyraRequest.Kind.Artist -> VoiceRequest.Artist(request.query, shuffle = true)
        LyraRequest.Kind.Favorites -> VoiceRequest.Liked()
        LyraRequest.Kind.Song -> VoiceRequest.Song(request.query)
        LyraRequest.Kind.Genre -> VoiceSearch.parse(if (normalized(request.query) == "chicha") "chicha peruana música" else request.query, focus = null)
        else -> VoiceSearch.parse(request.query, focus = null)
    }
    fun speechKind(request: LyraRequest): com.mochyy.mochymusic.playback.dj.LyraSpeechKind {
        val k = com.mochyy.mochymusic.playback.dj.LyraSpeechKind.values()
        return when(request) {
            LyraRequest.Surprise -> k[3]
            LyraRequest.Discover -> k[4]
            LyraRequest.Resume -> k[9]
            is LyraRequest.Native -> when(request.kind) {
                LyraRequest.Kind.Artist -> k[0]
                LyraRequest.Kind.Genre -> k[1]
                LyraRequest.Kind.Song, LyraRequest.Kind.Search -> k[2]
                LyraRequest.Kind.Mood -> k[5]
                LyraRequest.Kind.Activity -> k[6]
                LyraRequest.Kind.Era -> k[7]
                LyraRequest.Kind.Favorites -> k[8]
            }
        }
    }
}
