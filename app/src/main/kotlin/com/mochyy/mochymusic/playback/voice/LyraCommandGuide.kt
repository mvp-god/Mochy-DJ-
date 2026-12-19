package com.mochyy.mochymusic.playback.voice

/** Examples use the same grammar as the actual queue, discovery and transport handlers. */
internal object LyraCommandGuide {
    enum class Transport { Pause, Next, Previous }
    data class Example(val es: String, val en: String, val purposeEs: String, val purposeEn: String)
    val examples = listOf(
        Example("Reproduce Ride de Twenty One Pilots", "Play Ride by Twenty One Pilots", "Reproducir una canción", "Play a song"),
        Example("Reproduce canciones de Shakira", "Play songs by Shakira", "Elegir un artista", "Choose an artist"),
        Example("Agrega canciones de Shakira", "Add songs by Shakira", "Añadir sin reemplazar la cola", "Add without replacing the queue"),
        Example("Reproduce Ride de Twenty One Pilots después de esta", "Play Ride by Twenty One Pilots next", "Reproducir a continuación", "Play next"),
        Example("Conserva solo bachata", "Keep only bachata", "Mantener el género", "Keep the genre"),
        Example("Quita las canciones de Drake", "Remove songs by Drake", "Retirar de la cola", "Remove from queue"),
        Example("Pon canciones más románticas", "Play more romantic songs", "Refinar la sesión actual", "Refine current session"),
        Example("Sorpréndeme", "Surprise me", "Iniciar una radio personalizada", "Start a personal radio"),
        Example("Descubre música", "Discover music", "Explorar recomendaciones", "Explore recommendations"),
        Example("Pausa la música", "Pause music", "Pausar", "Pause"),
        Example("Reanuda", "Resume", "Continuar", "Resume"),
        Example("Siguiente canción", "Next song", "Avanzar", "Next"),
        Example("Canción anterior", "Previous song", "Retroceder", "Previous")
    )
    fun transport(raw: String): Transport? = when (LyraCommands.normalized(LyraCommands.cleanInput(raw))) {
        "pausa", "pausa la musica", "pausar", "pause", "pause music" -> Transport.Pause
        "siguiente", "siguiente cancion", "next", "next song", "salta esta cancion" -> Transport.Next
        "anterior", "cancion anterior", "previous", "previous song" -> Transport.Previous
        else -> null
    }
}
