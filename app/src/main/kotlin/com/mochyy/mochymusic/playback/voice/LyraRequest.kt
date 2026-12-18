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
    internal val genres = setOf("chicha", "chicha peruana", "tecnocumbia", "huayno", "cumbia amazonica", "cumbia peruana", "vallenato", "bachata", "salsa", "rock", "reggaeton", "regueton", "cumbia", "pop", "jazz", "merengue", "metal", "hip hop", "electronica")
    internal fun normalized(text: String) = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").replace(Regex("[¿?¡!.,]"), "").trim()
        .replace(Regex("\\s+"), " ")

    internal fun cleanInput(input: String): String = input.take(200).trim()
        .trim('¿', '¡', '?', '!', '.').trim()
        .replace(Regex("^(?:lyra|lira)[,: ]+", RegexOption.IGNORE_CASE), "")
        .replace(Regex("^(?:por favor|puedes|podr[ií]as)[, ]+", RegexOption.IGNORE_CASE), "")
        .replace(Regex("[, ]+por favor$", RegexOption.IGNORE_CASE), "")
        .trim()

    fun parse(input: String): LyraRequest? {
        val clean = cleanInput(input).replace(
            Regex("^(?:quiero (?:escuchar|o[ií]r)|me gustar[ií]a escuchar|toca|reproducir|reprod[uú]ceme|p[oó]nme|escuchar|play)\\s+", RegexOption.IGNORE_CASE),
            "Reproduce ",
        )
        if (clean.isBlank()) return null
        val key = normalized(clean)
        return when {
            key in setOf("sorprendeme", "reproduce algo aleatorio", "reproduce musica aleatoria", "pon algo aleatorio", "pon musica aleatoria", "surprise me", "shuffle my music") -> LyraRequest.Surprise
            key in setOf("recomiendame algo nuevo", "descubre algo nuevo", "recomiendame canciones", "quiero descubrir musica", "descubre musica", "recomiendame musica", "discover music", "recommend something new") -> LyraRequest.Discover
            key in setOf("continua", "reanuda", "sigue reproduciendo", "continua con la reproduccion", "reanuda la musica", "continua la reproduccion", "sigue con la musica", "resume", "continue") -> LyraRequest.Resume
            key in setOf("pon mis favoritas", "pon mis canciones favoritas", "reproduce mis favoritas", "reproduce mis canciones favoritas", "reproduce mis favoritos", "mis canciones favoritas", "reproduce my favorites", "mis favoritas", "play my favorites") -> LyraRequest.Native("", LyraRequest.Kind.Favorites)
            else -> {
                val specific = Regex("^(?:pon(?:me)?|reproduce(?:me)?|busca(?:me)?)\\s+(?:la canci[oó]n\\s+|el tema\\s+|the song\\s+)?(.+?)\\s+(?:de|by)\\s+(.+)$", RegexOption.IGNORE_CASE).matchEntire(clean)
                val artist = Regex("^(?:pon(?:me)?|reproduce(?:me)?|busca(?:me)?|sorpréndeme con)\\s+(?:algo|las canciones|la música|la musica|una canción|una cancion|canciones|musica|música|alguna canción|alguna cancion|un poco|songs|music|a song)\\s+(?:de|by)\\s+(.+)$", RegexOption.IGNORE_CASE).matchEntire(clean)
                val exclusive = Regex("^(?:(?:reproduce|pon)\\s+)?s[oó]lo\\s+(?:canciones|m[uú]sica)\\s+de\\s+(.+)$", RegexOption.IGNORE_CASE).matchEntire(clean)
                if (exclusive != null) {
                    val entity = exclusive.groupValues[1].trim()
                    LyraRequest.Native(entity, if (normalized(entity) in genres) LyraRequest.Kind.Genre else LyraRequest.Kind.Artist, exclusive = true)
                } else if (key.startsWith("sorprendeme con ")) { val entity = clean.replace(Regex("^sorpr[eé]ndeme\\s+con\\s+", RegexOption.IGNORE_CASE), "").trim(); LyraRequest.Native(entity, if (normalized(entity) in genres) LyraRequest.Kind.Genre else LyraRequest.Kind.Artist) }
                else if (artist != null) { val entity = artist.groupValues[1].trim(); LyraRequest.Native(entity, if (normalized(entity) in genres) LyraRequest.Kind.Genre else LyraRequest.Kind.Artist) }
                else if (specific != null) LyraRequest.Native(specific.groupValues[1].trim() + " " + specific.groupValues[2].trim(), LyraRequest.Kind.Song)
                else {
                    val query = clean.replace(Regex("^(?:pon(?:me)?|reproduce(?:me)?|busca(?:me)?|play)\\s+", RegexOption.IGNORE_CASE), "").trim()
                    val q = normalized(query)
                    val kind = when {
                        q.removePrefix("un poco de ").removePrefix("musica de ").removePrefix("musica ") in genres -> LyraRequest.Kind.Genre
                        q.contains("para estudiar") || q.contains("para entrenar") || q.contains("para trabajar") || q.contains("para dormir") -> LyraRequest.Kind.Activity
                        q.contains("tranquil") || q.contains("relaj") || q.contains("animad") -> LyraRequest.Kind.Mood
                        Regex("\\b(?:80|90|70|60|2000|2010|ochenta|noventa|setenta)\\b").containsMatchIn(q) -> LyraRequest.Kind.Era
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
