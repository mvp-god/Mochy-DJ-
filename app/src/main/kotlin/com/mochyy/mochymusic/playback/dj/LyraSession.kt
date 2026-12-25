package com.mochyy.mochymusic.playback.dj

import com.mochyy.mochymusic.utils.MusicKnowledge
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale
import kotlin.math.abs

/** Classical mode remains available; cinematic is an opt-in, real-speech presentation. */
internal enum class LyraPresentationMode(val opensPlayer: Boolean) {
    CLASSIC(false), AUTO_OPEN(true), CINEMATIC(true);

    companion object {
        const val Preference = "lyraPresentationMode"
        fun from(saved: String?) = entries.firstOrNull { it.name == saved } ?: AUTO_OPEN
    }
}

internal data class LyraSessionCompletion(val id: Long, val mediaId: String, val voiced: Boolean = true)

internal enum class LyraSessionStage { SELECTING, CONTEXT, VOICE, READY, SPEAKING, ERROR }
internal data class LyraSessionFrame(
    val id: Long, val stage: LyraSessionStage, val title: String, val artist: String,
    val script: String = "", val source: String = "", val error: String = ""
)

/** Owned by the service on the main thread. A disposed or replaced request cannot dismiss its successor. */
internal class LyraSession {
    private var sequence = 0L
    private val frames = MutableStateFlow<LyraSessionFrame?>(null)
    val state: StateFlow<LyraSessionFrame?> = frames
    // No replay: returning to the app later must never open an old player's UI.
    private val completions = MutableSharedFlow<LyraSessionCompletion>(extraBufferCapacity = 1)
    val completed: SharedFlow<LyraSessionCompletion> = completions

    fun selecting(): Long {
        val id = ++sequence
        frames.value = LyraSessionFrame(id, LyraSessionStage.SELECTING, "", "")
        return id
    }
    fun open(title: String, artist: String, selectionId: Long? = null): Long {
        val pending = frames.value?.takeIf {
            it.stage == LyraSessionStage.SELECTING ||
                selectionId != null && it.id == selectionId && it.stage == LyraSessionStage.CONTEXT
        }
        // A late queue may not overwrite a newer command's preparation window.
        if (selectionId != null && pending?.id != selectionId) return selectionId
        val id = pending?.id ?: ++sequence
        frames.value = LyraSessionFrame(id, LyraSessionStage.CONTEXT, title, artist)
        return id
    }
    fun advance(id: Long, stage: LyraSessionStage, script: String? = null, source: String? = null) {
        val old = frames.value ?: return
        if (old.id == id && stage != LyraSessionStage.ERROR && stage.ordinal == old.stage.ordinal + 1)
            frames.value = old.copy(stage = stage, script = script ?: old.script, source = source ?: old.source)
    }
    /** A real provider/output failure remains visible until the user decides. */
    fun fail(id: Long, reason: String): Boolean {
        val old = frames.value ?: return false
        if (old.id != id) return false
        frames.value = old.copy(stage = LyraSessionStage.ERROR, error = reason.take(200))
        return true
    }

    fun retry(id: Long): Boolean {
        val old = frames.value ?: return false
        if (old.id != id || old.stage != LyraSessionStage.ERROR) return false
        frames.value = old.copy(stage = LyraSessionStage.CONTEXT, error = "", script = "", source = "")
        return true
    }

    /** An explicit decision, not a successful voice completion. */
    fun continueWithoutVoice(id: Long, mediaId: String): Boolean {
        val old = frames.value ?: return false
        if (old.id != id || old.stage == LyraSessionStage.SELECTING || mediaId.isBlank()) return false
        frames.value = null
        completions.tryEmit(LyraSessionCompletion(id, mediaId, voiced = false))
        return true
    }

    fun updateReadySpeech(id: Long, script: String, source: String) {
        val old = frames.value ?: return
        if (old.id == id && old.stage == LyraSessionStage.READY)
            frames.value = old.copy(script = script,source = source)
    }
    fun finishSelection(id: Long) {
        if (frames.value?.stage == LyraSessionStage.SELECTING) close(id)
    }
    /** Only fully played pre-rolls that resumed their own deck may emit this event. */
    fun complete(id: Long, mediaId: String): Boolean {
        val current = frames.value ?: return false
        if (current.id != id || current.stage != LyraSessionStage.SPEAKING || mediaId.isBlank()) return false
        frames.value = null
        completions.tryEmit(LyraSessionCompletion(id, mediaId))
        return true
    }

    fun close(id: Long) {
        if (frames.value?.id == id) frames.value = null
    }
}

internal data class LyraOpening(val text: String, val fact: FmContextFact? = null)

/** Only factual fields from the identified recording. Never read articles, lyrics or provider descriptions. */
internal object LyraEditorial {
    private fun clean(value: String?, limit: Int = 72) = MusicKnowledge.clean(value, limit)
        ?.takeUnless { '[' in it || ']' in it || "www." in it.lowercase(Locale.ROOT) }

    fun editorial(kind: LyraSpeechKind) = kind == LyraSpeechKind.SURPRISE

    fun opening(
        id: String, kind: LyraSpeechKind, title: String, artist: String, profile: FmPersonality,
        snapshot: FmContextSnapshot?, biography: FmContextFact?, enabled: Set<FmContextKind>,
        speed: Float, variant: Int, greeting: String? = null, spoken: (String) -> Boolean
    ): LyraOpening {
        val song = clean(title, 100)
        val who = clean(artist, 90)
        val subject = when {
            song != null && who != null -> "$song, de $who"
            else -> song ?: who ?: "esta selección"
        }
        val welcome = greeting?.takeIf { it.isNotBlank() }?.let { "$it " }.orEmpty()
        if (!editorial(kind)) {
            val line = if (kind == LyraSpeechKind.SONG) "Aquí tienes $subject." else "Abrimos esta sesión con $subject."
            return LyraOpening(welcome + line)
        }
        val first = when (profile) {
            FmPersonality.PROFESSIONAL -> "Abrimos esta sesión con"
            FmPersonality.RELAX -> "Vamos con calma. Para empezar,"
            FmPersonality.CHARISMATIC -> "Me alegra tenerte por aquí. Empezamos con"
            FmPersonality.ENERGY -> "¡Vamos con todo! Arrancamos con"
            FmPersonality.HUMOR -> "Hoy me toca elegir. Va"
            FmPersonality.ORIGINAL -> "Tengo algo para ti. Arrancamos con"
        }
        val second = when (kind) {
            LyraSpeechKind.DISCOVER -> "Vamos a descubrir música. Primero,"
            LyraSpeechKind.FAVORITES -> "De tus favoritas, elegí"
            LyraSpeechKind.SURPRISE -> "Para sorprenderte, hoy elegí"
            else -> "Para abrir tu selección, elegí"
        }
        val leads = if (variant % 2 == 0) listOf(first, second) else listOf(second, first)
        val target = (17 * speed.coerceIn(.7f, 1.4f)).toInt()
        fun words(s: String) = s.count { it == ' ' } + 1
        fun norm(s: String) = s.trim().lowercase(Locale.ROOT)
        val data = snapshot?.takeIf { it.trackId == id && it.title.trim().equals(title.trim(), true) }
        val facts = mutableListOf<FmContextFact>()
        fun add(k: FmContextKind, key: String, value: FmValue, line: String) {
            val src = clean(value.source, 70) ?: return
            if (k in enabled && !spoken(key)) facts += FmContextFact(k, key, line, src)
        }
        if (data != null) {
            if (biography?.kind == FmContextKind.ARTIST && biography.kind in enabled &&
                clean(biography.text, 140) != null && clean(biography.source) != null &&
                !spoken(biography.key)) facts += biography
            data.producers?.let { v -> clean(v.value)?.let {
                add(FmContextKind.CREDITS, "producers:$id:${norm(it)}", v, "En la producción figura $it.")
            } }
            data.writers?.let { v -> clean(v.value)?.let {
                add(FmContextKind.CREDITS, "writers:$id:${norm(it)}", v, "En la composición participa $it.")
            } }
            data.genre?.let { v -> clean(v.value)?.let { raw ->
                clean(MusicKnowledge.genreList(raw.split(", ")))?.let {
                    add(FmContextKind.GENRE, "genre:${norm(it)}", v, "El estilo de esta grabación es ${it.lowercase(Locale.ROOT)}.")
                }
            } }
            data.album?.let { v -> clean(v.value)?.takeUnless { it.equals(song, true) || it.equals(who, true) }?.let {
                add(FmContextKind.ALBUM, "album:${norm(data.artist.orEmpty())}:${norm(it)}", v, "La encuentras en el álbum $it.")
            } }
            data.label?.let { v -> clean(v.value)?.let {
                add(FmContextKind.CREDITS, "label:${norm(data.artist.orEmpty())}:${norm(it)}", v, "El sello de esta grabación es $it.")
            } }
        }
        // Prefer a single useful detail, with enough room to pronounce names uncut.
        for (fact in facts.sortedBy { if (it.source.startsWith("Wikidata") || it.source == "Wikipedia") 0 else 1 }) {
            val head = if (fact.kind == FmContextKind.ARTIST && song != null) song else subject
            val candidates = (leads + "Empezamos con").map { "$welcome$it $head. ${fact.text}" }
            val line = candidates.filter { words(it) <= target + 4 && it.length <= 155 }
                .minByOrNull { abs(words(it) - target) }
            if (line != null) return LyraOpening(line, fact)
        }
        val intro = "$welcome${leads.first()} $subject."
        val extra = if (variant % 2 == 0) " Que disfrutes la música." else " Ponte cómodo y disfruta la sesión."
        return LyraOpening(if (words(intro) < target - 3) intro + extra else intro)
    }

    /** Adjust only small timing differences. Do not clip speech or override an explicit tempo by more than 10%. */
    fun playbackRate(durationMs: Long, preferred: Float): Float {
        val base = preferred.coerceIn(.7f, 1.4f)
        if (durationMs !in 1L..45_000L) return base
        return when {
            durationMs / base < 6000f -> durationMs / 6000f
            durationMs / base > 8000f -> durationMs / 8000f
            else -> base
        }.coerceIn(base * .9f, base * 1.1f).coerceIn(.7f, 1.4f)
    }
}
