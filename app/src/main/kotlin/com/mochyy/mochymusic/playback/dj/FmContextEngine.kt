package com.mochyy.mochymusic.playback.dj

import java.util.Locale
import com.mochyy.mochymusic.utils.MusicKnowledge

internal enum class FmContextKind(val prefKey: String, val label: String) {
    TRACK("fmContextTrack", "Lanzamiento de la canción"),
    ALBUM("fmContextAlbum", "Información del álbum"),
    ARTIST("fmContextArtist", "Información del intérprete"),
    GENRE("fmContextGenre", "Género musical"),
    CREDITS("fmContextCredits", "Composición, producción y sello")
}

internal data class FmValue(val value: String, val source: String)
internal data class FmContextSnapshot(
    val trackId: String,
    val title: String,
    val artist: String?,
    val album: FmValue? = null,
    val year: FmValue? = null,
    val genre: FmValue? = null,
    val writers: FmValue? = null,
    val producers: FmValue? = null,
    val label: FmValue? = null,
    val releaseDate: FmValue? = null
)
internal data class FmContextFact(val kind: FmContextKind, val key: String, val text: String, val source: String)

/** Prefer an existing structured source. Only read recording tags, never guess a genre from the artist. */
internal fun FmContextSnapshot.withRecordingGenres(tags: List<String>): FmContextSnapshot {
    if (genre != null) return this
    val safe = tags.filter { it.length <= 40 && it.all { c ->
        c.isLetterOrDigit() || c in " -&'./"
    } && it.any(Char::isLetter) }
    val names = MusicKnowledge.genreList(safe.take(2)) ?: return this
    return copy(genre = FmValue(names, "MusicBrainz"))
}

/** Factual templates only. No free-text provider content or inferred biographical claims. */
internal class FmContextEngine(
    private val alreadySpoken: (String) -> Boolean = { false },
    private val rememberSpoken: (String) -> Unit = {}
) {
    private val used = LinkedHashSet<String>()
    private var cursor = 0
    private val voices = IntArray(FmContextKind.values().size)

    fun select(snapshot: FmContextSnapshot, enabled: Set<FmContextKind>): FmContextFact? {
        val title = clean(snapshot.title) ?: return null
        val artist = clean(snapshot.artist)
        val candidates = mutableListOf<FmContextFact>()
        fun editorial(kind: FmContextKind, first: String, second: String, third: String) =
            when (voices[kind.ordinal]) { 0 -> first; 1 -> second; else -> third }
        fun add(kind: FmContextKind, key: String, text: String, source: String) {
            if (kind in enabled && key !in used && !alreadySpoken(key)) candidates += FmContextFact(kind, key, text, clean(source) ?: "Metadatos")
        }
        fun norm(value: String) = value.lowercase(Locale.ROOT).trim()
        val track = snapshot.trackId
        val artistKey = artist?.let(::norm).orEmpty()
        snapshot.year?.let { field ->
            val year = clean(field.value)?.takeIf { it.length == 4 && it.toIntOrNull() in 1000..2099 }
            val date = snapshot.releaseDate?.takeIf { it.source == field.source && it.value.take(4) == year }?.value?.let(MusicKnowledge::date)
            if (year != null) {
                val whenText = when {
                    date == null || date == year -> "en $year"
                    date.first().isDigit() -> "el $date"
                    else -> "en $date"
                }
                val text = if (date == null) "La ficha musical de $title indica el año $year."
                    else editorial(FmContextKind.TRACK, "$title se publicó $whenText.",
                        "El lanzamiento de $title fue $whenText.", "Esta canción salió $whenText.")
                add(FmContextKind.TRACK, "year:$track:$year", text, field.source)
            }
        }
        snapshot.album?.let { field ->
            clean(field.value)?.let { album ->
                add(FmContextKind.ALBUM, "album:$artistKey:${norm(album)}",
                    editorial(FmContextKind.ALBUM, "$title forma parte del álbum $album.",
                        "Puedes encontrar $title en el disco $album.", "Esta pista aparece en $album."), field.source)
            }
        }
        // Artist biographies are supplied by FmArtistKnowledge, not by repeating the song introduction.
        snapshot.genre?.let { field ->
            MusicKnowledge.genreList(field.value.split(", "))?.let(::clean)?.let { genre ->
                val text = if (field.source == "MusicBrainz") "En MusicBrainz, esta grabación lleva la etiqueta de $genre."
                    else editorial(FmContextKind.GENRE, "El catálogo clasifica esta canción dentro de $genre.",
                        "$title figura en la categoría de $genre.", "En la ficha de esta canción aparece el género $genre.")
                add(FmContextKind.GENRE, "genre:${norm(genre)}", text, field.source)
            }
        }
        snapshot.writers?.let { field ->
            clean(field.value)?.let { names ->
                add(FmContextKind.CREDITS, "writers:$track:${norm(names)}", "En los créditos de composición de $title figuran $names.", field.source)
            }
        }
        snapshot.producers?.let { field ->
            clean(field.value)?.let { names ->
                add(FmContextKind.CREDITS, "producers:$track:${norm(names)}", "En los créditos de producción de $title figuran $names.", field.source)
            }
        }
        snapshot.label?.let { field ->
            clean(field.value)?.let { label ->
                add(FmContextKind.CREDITS, "label:$artistKey:${norm(label)}", "La ficha musical indica el sello discográfico $label.", field.source)
            }
        }
        val kinds = FmContextKind.values()
        for (offset in kinds.indices) {
            val kind = kinds[(cursor + offset) % kinds.size]
            candidates.firstOrNull { it.kind == kind }?.let { return it }
        }
        return null
    }

    fun consume(fact: FmContextFact) {
        used += fact.key
        rememberSpoken(fact.key)
        voices[fact.kind.ordinal] = (voices[fact.kind.ordinal] + 1) % 3
        if (used.size > 128) used.remove(used.first())
        cursor = (fact.kind.ordinal + 1) % FmContextKind.values().size
    }

    fun reset() { used.clear(); cursor = 0; voices.fill(0) }

    private fun clean(raw: String?): String? {
        return MusicKnowledge.clean(raw, 110)?.takeIf { '[' !in it && ']' !in it }
    }
}
