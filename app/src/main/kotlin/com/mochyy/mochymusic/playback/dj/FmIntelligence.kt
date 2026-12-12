package com.mochyy.mochymusic.playback.dj

/** Session-scoped deterministic content. A failed synthesis never consumes an event. */
internal class FmIntelligence {
    private var greeted = false
    private var greetingRetryAt = 0L
    private var greetingFailures = 0
    private var factIndex = 0

    fun greetingDue(enabled: Boolean, now: Long): Boolean =
        enabled && !greeted && greetingFailures < 3 && now >= greetingRetryAt

    fun consumeGreeting() { greeted = true }
    fun failGreeting(now: Long) { greetingFailures++; greetingRetryAt = now + 5000L }
    fun resetGreeting() { greeted = false; greetingFailures = 0; greetingRetryAt = 0L }

    fun greeting(hour: Int): String = when (hour) {
        in 0..5 -> "Buena madrugada. Estás en Mochy DJ."
        in 6..11 -> "Buenos días. Bienvenido a Mochy DJ."
        in 12..18 -> "Buenas tardes. Disfruta la música con Mochy DJ."
        else -> "Buenas noches. La música sigue en Mochy DJ."
    }

    private val facts = listOf(
        "Un dato musical: el tempo indica la velocidad del pulso, que suele medirse en pulsaciones por minuto.",
        "Un dato musical: el timbre permite distinguir sonidos de instrumentos incluso si tocan la misma nota.",
        "Un dato musical: la dinámica describe las variaciones de intensidad en una interpretación.",
        "Un dato musical: una versión instrumental puede conservar la melodía sin incluir la voz principal.",
        "Un dato musical: la armonía estudia cómo se combinan las notas que suenan juntas."
    )

    fun fact(): String = facts[factIndex]
    fun consumeFact() { factIndex = (factIndex + 1) % facts.size }
}
