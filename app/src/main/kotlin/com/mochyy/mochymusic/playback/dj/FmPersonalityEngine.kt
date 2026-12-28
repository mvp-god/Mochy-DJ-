package com.mochyy.mochymusic.playback.dj

internal enum class FmPersonality(val id: String, val label: String, val directions: List<String>) {
    ORIGINAL("original", "Pícaro y expresivo", listOf("playful", "warm", "amused")),
    PROFESSIONAL("professional", "Profesional FM", listOf("confident", "calm", "clear radio delivery")),
    CHARISMATIC("charismatic", "Carismático", listOf("happy", "warm", "enthusiastic")),
    HUMOR("humor", "Humorístico", listOf("amused", "lightly sarcastic", "playful")),
    ENERGY("energy", "Enérgico", listOf("excited", "enthusiastic", "happy")),
    RELAX("relax", "Relajado", listOf("calm", "gentle", "warm"));
    val ordinarySongCount: Int get() = if (this == ORIGINAL) 200 else 160
    companion object {
        fun from(id: String?) = values().firstOrNull { it.id == id } ?: ORIGINAL
    }
}

internal enum class FmIntervention(val id: String, val count: Int) {
    SONG("song", 200), GREETING("greeting", 50), HOUR("hour", 50), FACT("fact", 50),
    WEATHER("weather", 50), NEWS("news", 50), CONTEXT("context", 50);
    fun countFor(profile: FmPersonality): Int = if (this == SONG) profile.ordinarySongCount else count
}

internal class FmProfileBank private constructor(private val data: Map<FmIntervention, List<String>>) {
    fun entries(kind: FmIntervention): List<String> = data.getValue(kind)
    companion object {
        fun parse(profile: FmPersonality, text: String, original: List<String> = emptyList()): FmProfileBank {
            val groups = text.lineSequence().filter { it.isNotBlank() }.map { line ->
                val tab = line.indexOf('\t')
                require(tab > 0)
                val kind = FmIntervention.values().first { it.id == line.substring(0, tab) }
                kind to line.substring(tab+1).trim()
            }.groupBy({it.first},{it.second}).toMutableMap()
            if (profile == FmPersonality.ORIGINAL) groups[FmIntervention.SONG] = original
            FmIntervention.values().forEach { kind ->
                val values = groups.getValue(kind)
                val expected = kind.countFor(profile)
                require(values.size == expected && values.distinct().size == expected && values.none { it.isBlank() || it.length > 420 })
                if (kind in listOf(FmIntervention.WEATHER,FmIntervention.NEWS,FmIntervention.CONTEXT))
                    require(values.all { it.split("{data}").size == 2 })
            }
            return FmProfileBank(groups)
        }
    }
}

internal class FmPersonalityEngine(private val readAsset: (String) -> String) {
    private val banks = mutableMapOf<FmPersonality, FmProfileBank>()
    val temporal: FmTemporalBank by lazy { FmTemporalBank.parse(readAsset("fm_personality/temporal.tsv")) }
    fun bank(profile: FmPersonality): FmProfileBank = banks.getOrPut(profile) {
        val original = if (profile == FmPersonality.ORIGINAL)
            readAsset("radio_dj_phrases.txt").lineSequence().map(String::trim).filter(String::isNotBlank).toList() else emptyList()
        FmProfileBank.parse(profile, readAsset("fm_personality/" + profile.id + ".tsv"), original)
    }
    // The 50 general knowledge facts have identical fact order in all six banks.
    // Changing delivery style must not make those same facts eligible again.
    fun rotationKey(profile: FmPersonality, kind: FmIntervention) =
        if (kind == FmIntervention.FACT) "personality_v2_common_facts"
        else "personality_v4_" + profile.id + "_" + kind.id
}

internal object FmExpressiveVoice {
    // Deterministic, so an identical text and style can hit the same Fish cache.
    fun fishText(model: String, profile: FmPersonality?, rawText: String, enabled: Boolean, news: Boolean,
                 editorialDirection: String? = null): String {
        val text = LyraVoiceLibrary.normalizeSpeech(rawText)
        if (!enabled || profile == null || model !in setOf("s3-pro","s3-pro-free","s2.1-pro","s2.1-pro-free","s2-pro","drama-3")) return text
        // Editorial cues are validated static directions, never injected metadata.
        if (editorialDirection == "neutral") return text
        if (news) return "[calm, clear] $text"
        editorialDirection?.takeIf { it.matches(Regex("[a-z ,]{1,48}")) }?.let {
            return "[$it] $text"
        }
        val hash = text.hashCode() and Int.MAX_VALUE
        if (hash % 3 != 0) return text
        val direction = if (news) "calm, clear" else profile.directions[(hash / 3) % profile.directions.size]
        return "[" + direction + "] " + text
    }
    fun render(template: String, data: String = "", clock: String = "", greeting: String = "") =
        template.replace("{data}", data).replace("{clock}", clock).replace("{greeting}", greeting)
}

/** Policy is separate from transport; an owned pause is never resumed after a user/system command. */
internal object FmAdaptivePolicy {
    val modes = listOf("adaptive","intro","overlay","pause")
    fun mode(saved: String?) = saved?.takeIf { it in modes } ?: "adaptive"
    fun shouldPause(mode: String, song: Boolean, fits: Boolean, canPause: Boolean, duration: Long?) =
        song && canPause && duration != null && duration in 1L..20_000L && (mode == "pause" || (mode == "adaptive" && !fits))
    fun shouldOverlay(mode: String, song: Boolean, fits: Boolean, canPause: Boolean) =
        mode == "overlay" || (mode == "adaptive" && song && (fits || !canPause)) || (mode == "pause" && song && !canPause) || fits
    fun canResume(sameDeck: Boolean, sameTrack: Boolean, intentUnchanged: Boolean, routeUnchanged: Boolean, ready: Boolean, blocked: Boolean) =
        sameDeck && sameTrack && intentUnchanged && routeUnchanged && ready && !blocked
}

