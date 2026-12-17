package com.mochyy.mochymusic.playback.voice

import java.text.Normalizer
import java.util.Locale

/** Small, bounded command layer; actual catalog resolution remains in VoicePicker. */
internal sealed interface LyraRequest {
    data object Surprise : LyraRequest
    data object Discover : LyraRequest
    data object Resume : LyraRequest
    data class Native(val query: String, val kind: Kind = Kind.Search) : LyraRequest
    enum class Kind { Search, Artist, Favorites }
}

internal object LyraCommands {
    private fun normalized(text: String) = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").replace(Regex("[¿?¡!.,]"), "").trim()
        .replace(Regex("\\s+"), " ")

    fun parse(input: String): LyraRequest? {
        val clean = input.trim().replace(Regex("^lyra[,: ]+", RegexOption.IGNORE_CASE), "").trim().take(200)
        if (clean.isBlank()) return null
        val key = normalized(clean)
        return when {
            key in setOf("sorprendeme", "pon algo aleatorio", "pon musica aleatoria", "surprise me", "shuffle my music") -> LyraRequest.Surprise
            key in setOf("recomiendame algo nuevo", "descubre musica", "recomiendame musica", "discover music", "recommend something new") -> LyraRequest.Discover
            key in setOf("continua", "reanuda", "sigue reproduciendo", "resume", "continue") -> LyraRequest.Resume
            key in setOf("pon mis favoritas", "pon mis canciones favoritas", "reproduce mis favoritas", "mis favoritas", "play my favorites") -> LyraRequest.Native("", LyraRequest.Kind.Favorites)
            else -> {
                val artist = Regex("^(?:pon|reproduce|busca)\\s+(?:canciones|musica|música)\\s+de\\s+(.+)$", RegexOption.IGNORE_CASE).matchEntire(clean)
                if (artist != null) LyraRequest.Native(artist.groupValues[1].trim(), LyraRequest.Kind.Artist)
                else LyraRequest.Native(clean.replace(Regex("^(?:pon|reproduce|busca|play)\\s+", RegexOption.IGNORE_CASE), "").trim())
            }
        }
    }

    fun native(request: LyraRequest.Native): VoiceRequest = when (request.kind) {
        LyraRequest.Kind.Artist -> VoiceRequest.Artist(request.query)
        LyraRequest.Kind.Favorites -> VoiceRequest.Liked()
        LyraRequest.Kind.Search -> VoiceSearch.parse(request.query, focus = null)
    }
}
