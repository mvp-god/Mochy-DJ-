package com.mochyy.mochymusic.playback.dj

import com.mochyy.mochymusic.utils.MusicKnowledge
import java.util.concurrent.atomic.AtomicInteger

internal enum class LyraSpeechKind { ARTIST, GENRE, SONG, SURPRISE, DISCOVER, MOOD, ACTIVITY, ERA, FAVORITES, CHANGE, AMBIGUOUS, MISSING }

internal object LyraVoiceComposer {
    private val openingIndex = AtomicInteger()

    /** A local, brief introduction for a new Lyra session. Never fetch data on the audio path. */
    fun opening(kind: LyraSpeechKind, title: String, artist: String, album: String?): String {
        val song = spokenName(title, 250)
        val performer = spokenName(artist, 200)
        val record = spokenName(album, 50)?.takeUnless {
            it.equals(song, ignoreCase = true) || it.equals(performer, ignoreCase = true)
        }
        val subject = when {
            song != null && performer != null -> "$song, de $performer"
            else -> song ?: performer ?: "esta selección"
        }
        val index = Math.floorMod(openingIndex.getAndIncrement(), 4)
        val intro = when (index) {
            0 -> when (kind) {
                LyraSpeechKind.SURPRISE -> "Hoy te propongo $subject."
                LyraSpeechKind.FAVORITES -> "De tus favoritas, $subject."
                LyraSpeechKind.DISCOVER -> "Vamos a descubrir $subject."
                else -> "Abrimos con $subject."
            }
            1 -> if (song != null && performer != null) "Para empezar, $performer con $song." else "Para empezar, $subject."
            2 -> "La primera canción de esta sesión es $subject."
            else -> if (song != null && performer != null) "Escuchemos a $performer en $song." else "Escuchemos $subject."
        }
        return if (index == 2 && song != null && record != null && intro.length + record.length <= 108)
            "$intro Forma parte de $record." else intro
    }

    private fun spokenName(raw: String?, limit: Int): String? =
        MusicKnowledge.clean(raw, limit)?.takeIf { '[' !in it && ']' !in it }

    // Original Spanish fragments: independent short clauses, not third-party scripts.
    private val leads = listOf(
        listOf("Mira.", "Oye.", "Va.", "Aquí vamos.", "Sin vueltas.", "Atención.", "A ver.", "Listo.", "Qué tal.", "Vamos."),
        listOf("De acuerdo.", "Continuamos.", "Entendido.", "Enseguida.", "Muy bien.", "Confirmado.", "Ahora.", "Adelante.", "Perfecto.", "Escuchemos."),
        listOf("¡Eso!", "¡Genial!", "Qué buena elección.", "¡Hecho!", "¡Me gusta!", "¡Vamos allá!", "¡Excelente!", "¡Claro!", "¡Buenísimo!", "¡Ahí va!"),
        listOf("Trato hecho.", "Sin discursos.", "Al grano.", "Sin rodeos.", "Cambio de planes.", "La cabina responde.", "Qué ocurrencia.", "Bueno, bueno.", "Vale.", "Ni más ni menos."),
        listOf("¡Arrancamos!", "¡Con ritmo!", "¡Vamos!", "¡Eso es!", "¡En marcha!", "¡Dale!", "¡A disfrutar!", "¡Sube el ánimo!", "¡En acción!", "¡Allá vamos!"),
        listOf("Sin prisa.", "Con calma.", "Aquí estamos.", "A gusto.", "Un instante.", "Bien.", "Suavecito.", "A tu ritmo.", "Con tranquilidad.", "Poco a poco.")
    )
    private val bodies = mapOf(
        LyraSpeechKind.ARTIST to listOf("Suena {artist}.","Vamos con {artist}.","Ahora toca {artist}.","Elegí música de {artist}.","Una selección de {artist}.","Escucha a {artist}.","Seguimos con {artist}.","Le damos paso a {artist}.","Llega música de {artist}.","Turno de {artist}."),
        LyraSpeechKind.GENRE to listOf("Cambiamos de ritmo con {artist}.","Arranca la selección con {artist}.","Este ritmo llega con {artist}.","Abre la sesión {artist}.","Empezamos con {artist}.","Ponemos música de {artist}.","Un cambio de ambiente con {artist}.","La selección empieza con {artist}.","Escuchemos primero a {artist}.","Damos paso a {artist}."),
        LyraSpeechKind.SONG to listOf("Encontré tu canción.","Tu elección está lista.","Vamos con tu tema.","Ya tengo tu pedido.","Escucha tu canción.","Llega el tema solicitado.","Tu tema abre la sesión.","La pista que elegiste.","Aquí va tu elección.","Sonará {artist}."),
        LyraSpeechKind.SURPRISE to listOf("Prueba esta selección.","Tengo una sorpresa musical.","Dejemos que suene.","Esta va por ti.","Algo distinto para escuchar.","Te propongo este tema.","Escogí una canción.","Empieza una sorpresa.","Esta es mi elección.","Te dejo esta pista."),
        LyraSpeechKind.DISCOVER to listOf("Exploramos otra canción.","Una pista por descubrir.","Vamos a explorar.","Te propongo algo distinto.","Escucha esta sugerencia.","Abrimos otra selección.","Descubramos este tema.","Una nueva elección.","Probemos otra pista.","Explora este sonido."),
        LyraSpeechKind.MOOD to listOf("Cambiamos el ambiente.","Vamos con otra selección.","Música para este momento.","Aquí tienes otra pista.","Probemos este ambiente.","Elige el ritmo al escuchar.","Acompañamos este momento.","Una selección para hoy.","Escucha esta propuesta.","Empieza esta sesión."),
        LyraSpeechKind.ACTIVITY to listOf("Música para acompañar.","Empieza tu selección.","Una banda sonora para ahora.","Vamos con este ambiente.","Escucha esta sesión.","Una selección para tu momento.","Dejemos sonar la música.","Ponemos esta propuesta.","Arranca esta pista.","Tu sesión empieza aquí."),
        LyraSpeechKind.ERA to listOf("Vamos con esa época.","Un recorrido musical.","Empezamos con esta pista.","Escuchemos esa etapa.","La selección comienza aquí.","Un viaje musical.","Volvemos a ese sonido.","Ahora esta elección.","Disfruta esta propuesta.","Arranca el recorrido."),
        LyraSpeechKind.FAVORITES to listOf("Volvemos a tus favoritas.","Aquí están tus elegidas.","Rescatamos tus favoritas.","Suena tu selección.","Volvemos a tus canciones.","Música de tu biblioteca.","Escucha tus preferidas.","Recuperamos tu selección.","Vamos con tus elegidas.","Una de tus favoritas."),
        LyraSpeechKind.CHANGE to listOf("Cambiamos de rumbo.","Otro ritmo en marcha.","Hagamos un cambio.","Vamos con otra pista.","Probemos otro sonido.","Nueva dirección musical.","Cambiamos el ambiente.","Otra selección al aire.","Demos un giro musical.","Empezamos otro recorrido."),
        LyraSpeechKind.AMBIGUOUS to listOf("Hay varias coincidencias.","Necesito una pista más.","¿Cuál artista buscabas?","Confirma la coincidencia.","Hay resultados parecidos.","Podemos precisar la búsqueda.","¿Era otro artista?","Hay más de una opción.","Revisemos el nombre.","Aclaremos tu pedido."),
        LyraSpeechKind.MISSING to listOf("No encontré una coincidencia.","Probemos otro nombre.","No tengo ese resultado.","Revisa el título.","No encontré ese artista.","La búsqueda quedó vacía.","Intentemos otra consulta.","No hay una coincidencia clara.","Necesito otro dato.","No pude resolver tu pedido.")
    )
    fun templates(profile: FmPersonality, kind: LyraSpeechKind): List<String> =
        leads[profile.ordinal].flatMap { lead -> bodies.getValue(kind).map { body -> "$lead $body" } }
    /** Preserve phrase diversity while every actual song presentation identifies the exact recording. */
    fun render(template: String, artist: String, title: String? = null): String {
        val performer = spokenName(artist, 200)
        val base = template.replace("{artist}", performer ?: "esta selección")
        val song = spokenName(title, 250) ?: return base
        val subject = if (performer != null && "{artist}" !in template) "$song, de $performer" else song
        return "$base La canción es $subject."
    }
    fun clockStyle(configured: String?, previous: String?, draw: Int): String {
        val styles = listOf("minimal", "radio", "expressive")
        if (configured != "adaptive") return configured?.takeIf { it in styles } ?: "minimal"
        val available = styles.filterNot { it == previous }
        return available[Math.floorMod(draw, available.size)]
    }
    fun greeting(hour: Int) = when(hour) { in 0..5 -> "Buena madrugada."; in 6..11 -> "Buenos días."; in 12..18 -> "Buenas tardes."; else -> "Buenas noches." }
    fun clock(hour: Int, minute: Int) = (if (hour == 1) "Es la " else "Son las ") + hour + if (minute == 0) " en punto." else " y $minute."
}
