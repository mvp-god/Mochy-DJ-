package com.mochyy.mochymusic.playback.dj

/** Session-scoped deterministic content. A failed or interrupted presentation never consumes an event. */
internal class FmIntelligence(private val rotation: FmPhraseRotation = FmPhraseRotation()) {
    private var greeted = false
    private var greetingRetryAt = 0L
    private var greetingFailures = 0
    private var greetingResumeRetryUsed = false
    private var greetingKey: String? = null

    fun greetingDue(enabled: Boolean, now: Long): Boolean =
        enabled && !greeted && greetingFailures < 3 && now >= greetingRetryAt

    fun consumeGreeting() { greeted = true; greetingKey?.let { rotation.consume(it, 2) }; greetingKey = null }
    fun failGreeting(now: Long, providerRetryAt: Long? = null) {
        if (!greeted) { greetingFailures++; greetingRetryAt = maxOf(now + 5000L, providerRetryAt ?: 0L) }
    }
    fun deferGreetingUntil(until: Long) { if (!greeted) greetingRetryAt = maxOf(greetingRetryAt, until) }
    fun interruptGreeting(now: Long) {
        if (!greeted) greetingRetryAt = maxOf(greetingRetryAt, now + 500L)
    }
    fun wasGreeted() = greeted
    fun greetingExhausted() = !greeted && greetingFailures >= 3

    fun rearmUnheardOnResume(): Boolean {
        if (!greetingExhausted() || greetingResumeRetryUsed) return false
        greetingFailures = 2
        greetingResumeRetryUsed = true
        return true
    }
    /** Leaving DJ QORE: an unheard greeting gets a fresh budget; an audible one is never repeated. */
    fun restoreAfterDj() {
        if (greeted) return
        greetingFailures = 0
        greetingRetryAt = 0L
        greetingResumeRetryUsed = false
    }
    fun resetGreeting() {
        greeted = false
        greetingFailures = 0
        greetingResumeRetryUsed = false
        greetingRetryAt = 0L
        greetingKey = null
    }

    fun greeting(hour: Int): String {
        val band = when (hour) { in 0..5 -> 0; in 6..11 -> 1; in 12..18 -> 2; else -> 3 }
        val key = "greeting" + band
        greetingKey = key
        val old = listOf("Buena madrugada. Estás en Mochi DJ.", "Buenos días. Bienvenido a Mochi DJ.",
            "Buenas tardes. Disfruta la música con Mochi DJ.", "Buenas noches. La música sigue en Mochi DJ.")
        val extra = listOf("Buena madrugada. Oye, qué gusto acompañarte con música.",
            "Buenos días. ¡Arriba ese ánimo, que arranca la música!",
            "Buenas tardes. Qué gusto tenerte por aquí, seguimos con buena música.",
            "Buenas noches. A disfrutar de este momento con Mochi DJ.")
        return if (rotation.peek(key, 2) == 0) old[band] else extra[band]
    }

    private val facts = listOf(
        "Un dato musical: el tempo indica la velocidad del pulso, que suele medirse en pulsaciones por minuto.",
        "Un dato musical: el timbre permite distinguir sonidos de instrumentos incluso si tocan la misma nota.",
        "Un dato musical: la dinámica describe las variaciones de intensidad en una interpretación.",
        "Un dato musical: una versión instrumental puede conservar la melodía sin incluir la voz principal.",
        "Un dato musical: la armonía estudia cómo se combinan las notas que suenan juntas.",
        "Oye, un dato musical: el compás organiza los pulsos en grupos.",
        "Un dato musical: el estribillo suele ser la sección que vuelve a aparecer en una canción.",
        "¿Sabías que el crescendo indica un aumento gradual de intensidad?",
        "Un dato musical: el bajo suele aportar la base rítmica y armónica de una canción."
    )

    fun fact(): String = facts[rotation.peek("facts", facts.size)]
    fun consumeFact() { rotation.consume("facts", facts.size) }
}
