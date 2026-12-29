package com.mochyy.mochymusic.playback.voice

/** Examples use the same grammar as the actual queue, discovery and transport handlers. */
internal object LyraCommandGuide {
    enum class Transport { Pause, Next, Previous }
    data class Example(
        val es: String,
        val en: String,
        val purposeEs: String,
        val purposeEn: String,
        val groupEs: String = "Escuchar",
        val groupEn: String = "Listen",
    )
    val examples = listOf(
        Example("Reproduce Ride de Twenty One Pilots", "Play Ride by Twenty One Pilots", "Reproducir una canción", "Play a song", "Escuchar", "Listen"),
        Example("Reproduce canciones de Shakira", "Play songs by Shakira", "Elegir un artista", "Choose an artist", "Escuchar", "Listen"),
        Example("Agrega canciones de Shakira", "Add songs by Shakira", "Añadir sin reemplazar la cola", "Add without replacing the queue", "Agregar / intercalar", "Add / interleave"),
        Example("Reproduce Ride de Twenty One Pilots después de esta", "Play Ride by Twenty One Pilots next", "Reproducir a continuación", "Play next", "Siguiente", "Play next"),
        Example("Conserva solo bachata", "Keep only bachata", "Mantener el género", "Keep the genre", "Agregar / intercalar", "Add / interleave"),
        Example("Quita las canciones de Drake", "Remove songs by Drake", "Retirar de la cola", "Remove from queue", "Agregar / intercalar", "Add / interleave"),
        Example("Sorpréndeme", "Surprise me", "Iniciar una radio personalizada", "Start a personal radio", "Descubrir", "Discover"),
        Example("Descubre música", "Discover music", "Explorar recomendaciones", "Explore recommendations", "Descubrir", "Discover"),
        Example("Pon techno", "Play techno", "Elegir género", "Choose a genre", "Ambiente", "Vibe"),
        Example("Pon música tranquila", "Play calm music", "Elegir estado de ánimo", "Choose a mood", "Ambiente", "Vibe"),
        Example("Pon canciones más románticas", "Play more romantic songs", "Refinar la sesión actual", "Refine current session", "Ambiente", "Vibe"),
        Example("Pon música para estudiar", "Play music for studying", "Elegir actividad", "Choose an activity", "Ambiente", "Vibe"),
        Example("Pon mis favoritas", "Play my favorites", "Escuchar favoritos", "Play favorites", "Favoritos", "Favorites"),
        Example("Pausa la música", "Pause music", "Pausar", "Pause", "Controles", "Controls"),
        Example("Reanuda", "Resume", "Continuar", "Resume", "Controles", "Controls"),
        Example("Siguiente canción", "Next song", "Avanzar", "Next", "Controles", "Controls"),
        Example("Canción anterior", "Previous song", "Retroceder", "Previous", "Controles", "Controls"),
    )
    fun transport(raw: String): Transport? = when (LyraCommands.normalized(LyraCommands.cleanInput(raw))) {
        "pausa", "pausa la musica", "pausar", "pausa esto", "pon pausa", "pause", "pause music" -> Transport.Pause
        "siguiente", "siguiente cancion", "next", "next song", "salta esta cancion", "salta esta", "pasa esta cancion", "cambia esta cancion" -> Transport.Next
        "anterior", "cancion anterior", "la anterior", "previous", "previous song" -> Transport.Previous
        else -> null
    }

    enum class QueueEditAction { Add, Keep, Remove }
    data class QueueEditSpec(val action: QueueEditAction, val target: String, val next: Boolean = false)

    fun parseQueueEdit(raw: String): QueueEditSpec? {
        val input = LyraCommands.cleanInput(raw).replace(Regex("\\s+"), " ")
        val norm = LyraCommands.normalized(input)
        // Explicit "en la lista, no ahora" or "quiero que tambien suene <artist>"
        if (norm.startsWith("quiero que tambien suene ")) {
            val target = input.substringAfter("suene ", "").trim()
            return if (target.isNotBlank()) QueueEditSpec(QueueEditAction.Add, "canciones de $target", next = false) else null
        }
        if (norm.startsWith("que la siguiente sea ")) {
            val target = input.substringAfter("sea ", "").trim()
            return if (target.isNotBlank()) QueueEditSpec(QueueEditAction.Add, target, next = true) else null
        }
        if (norm.startsWith("que despues suene ")) {
            val target = input.substringAfter("suene ", "").trim()
            return if (target.isNotBlank()) QueueEditSpec(QueueEditAction.Add, "una canción de $target", next = true) else null
        }
        val nextPattern = Regex(" (?:despu[eé]s de (?:esta|este|la canci[oó]n actual|esta canci[oó]n)|cuando termine esta(?: canci[oó]n)?|a continuaci[oó]n|como siguiente|next|after this(?: song)?)$", RegexOption.IGNORE_CASE)
        val listNotNow = Regex(" en la lista,? no ahora$", RegexOption.IGNORE_CASE).containsMatchIn(input)
        val next = nextPattern.containsMatchIn(input)
        val text = input.replace(nextPattern, "").replace(Regex(" en la lista,? no ahora$", RegexOption.IGNORE_CASE), "").trim()
        val firstWord = LyraCommands.normalized(text.substringBefore(' '))
        val action = when (firstWord) {
            "agrega", "agregar", "anade", "anadir", "incluye", "incluir", "suma", "mete", "meteme", "mezcla", "intercala", "add", "append" -> QueueEditAction.Add
            "reproduce", "reproduceme", "pon", "ponme", "toca", "play" -> if (next || listNotNow) QueueEditAction.Add else return null
            "conserva", "conservar", "manten", "deja", "keep" -> QueueEditAction.Keep
            "quita", "quitar", "elimina", "retira", "saca", "remove" -> QueueEditAction.Remove
            else -> return null
        }
        val target = text.substringAfter(' ', "")
            .replace(Regex("^(?:(?:a|de) la (?:cola|lista) |s[oó]lo |solamente |[uú]nicamente |only |m[aá]s )+", RegexOption.IGNORE_CASE), "")
            .replace(Regex(" (?:(?:a|de|en) (?:la (?:cola|lista)|esta (?:sesi[oó]n|lista))|con lo que estoy escuchando|sin cambiar la m[uú]sica|a lo que estoy escuchando|de lo que viene|(?:to|from) (?:the )?queue)$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("^(?:de|a) ", RegexOption.IGNORE_CASE), "canciones de ")
            .trim()
        return QueueEditSpec(action, target, next = next && action == QueueEditAction.Add)
    }
}
