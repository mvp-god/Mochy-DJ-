package com.mochyy.mochymusic.playback.dj

import com.mochyy.mochymusic.crossmix.TrackAnalysis

/**
 * 3.5.10 A1: Conservative two-axis emotional/contextual adapter for Lyra.
 * Separates activation/energy from affective valence; never diagnoses the listener
 * and never assumes BPM alone proves happiness/sadness or that `vibe.minor == false`
 * means major when `key == null`.
 */
internal enum class LyraMoodContext {
    REFLECTIVE,
    CALM_POSITIVE,
    UPBEAT,
    INTENSE,
    MIXED,
    NEUTRAL,
    UNKNOWN,
    OPENING_NO_TRACK,
}

internal data class LyraMoodConfig(
    val minAnalyzedMs: Long = 20_000L,
    val preferredAnalyzedMs: Long = 25_000L,
    val minBpmConfidence: Float = 0.65f,
    val minKeyConfidence: Float = 0.60f,
    val reflectiveMaxBpm: Float = 95f,
    val reflectiveMaxEnergy: Float = 0.35f,
    val upbeatMinEnergy: Float = 0.68f,
    val upbeatMinDanceability: Float = 0.60f,
    val upbeatMinBpm: Float = 110f,
    val intenseMinEnergy: Float = 0.68f,
)

internal data class LyraMoodInput(
    val analyzedMs: Long = 0L,
    val bpm: Float? = null,
    val bpmConfidence: Float = 0f,
    val isBeatReliable: Boolean = false,
    val key: String? = null,
    val keyConfidence: Float = 0f,
    val energy: Float? = null,
    val danceability: Float? = null,
    val explicitMoodTag: String? = null,
    val isOpeningNoTrack: Boolean = false,
)

internal enum class LyraKeyMode { MAJOR, MINOR, UNKNOWN }

internal object LyraMoodPolicy {

    fun parseKeyMode(key: String?, keyConfidence: Float, config: LyraMoodConfig = LyraMoodConfig()): LyraKeyMode {
        if (key.isNullOrBlank() || !keyConfidence.isFinite() || keyConfidence < config.minKeyConfidence) {
            return LyraKeyMode.UNKNOWN
        }
        val trimmed = key.trim().lowercase()
        return when {
            trimmed.endsWith(" major") || trimmed == "major" -> LyraKeyMode.MAJOR
            trimmed.endsWith(" minor") || trimmed == "minor" -> LyraKeyMode.MINOR
            else -> LyraKeyMode.UNKNOWN
        }
    }

    fun fromTrackAnalysis(
        analysis: TrackAnalysis?,
        explicitMoodTag: String? = null,
        isOpeningNoTrack: Boolean = false,
    ): LyraMoodInput {
        if (isOpeningNoTrack) return LyraMoodInput(isOpeningNoTrack = true, explicitMoodTag = explicitMoodTag)
        if (analysis == null) return LyraMoodInput(explicitMoodTag = explicitMoodTag)
        return LyraMoodInput(
            analyzedMs = analysis.analyzedMs,
            bpm = analysis.bpm,
            bpmConfidence = analysis.bpmConfidence,
            isBeatReliable = analysis.isBeatReliable,
            key = analysis.key,
            keyConfidence = analysis.keyConfidence,
            energy = analysis.vibe.energy,
            danceability = analysis.vibe.danceability,
            explicitMoodTag = explicitMoodTag,
            isOpeningNoTrack = false,
        )
    }

    fun classify(input: LyraMoodInput, config: LyraMoodConfig = LyraMoodConfig()): LyraMoodContext {
        if (input.isOpeningNoTrack) return LyraMoodContext.OPENING_NO_TRACK

        val tag = input.explicitMoodTag?.trim()?.lowercase().orEmpty()
        val tagReflective = tag.isNotEmpty() && listOf("triste", "melanc", "sad", "nostalg", "reflexiv", "llorar", "despech").any { tag.contains(it) }
        val tagCalm = tag.isNotEmpty() && listOf("relax", "calm", "suave", "tranquil", "chill", "dormir", "estudiar").any { tag.contains(it) }
        val tagIntense = tag.isNotEmpty() && listOf("intens", "oscuro", "dark", "techno", "heavy", "metal", "agresiv").any { tag.contains(it) }
        val tagPositive = tag.isNotEmpty() && listOf("alegr", "feliz", "fiesta", "party", "upbeat", "energ", "bail").any { tag.contains(it) }

        if (tagReflective) return LyraMoodContext.REFLECTIVE

        val energy = input.energy?.takeIf { it.isFinite() && it in 0f..1f }
        val dance = input.danceability?.takeIf { it.isFinite() && it in 0f..1f }
        if (input.analyzedMs < config.minAnalyzedMs || energy == null || energy <= 0.01f) {
            return when {
                tagCalm -> LyraMoodContext.CALM_POSITIVE
                tagIntense -> LyraMoodContext.INTENSE
                else -> LyraMoodContext.UNKNOWN
            }
        }

        val reliableBpm = input.bpm?.takeIf {
            it.isFinite() && it in 40f..220f && input.isBeatReliable &&
                input.bpmConfidence.isFinite() && input.bpmConfidence >= config.minBpmConfidence
        }
        val mode = parseKeyMode(input.key, input.keyConfidence, config)

        // Half/double-time ambiguity check (e.g. 85 vs 170 BPM): treat as ambiguous/mixed when
        // pulse is slow (<92) with very high danceability/energy, or fast (>155) with low energy.
        val ambiguousTempo = reliableBpm != null && (
            (reliableBpm < 92f && energy >= 0.70f && (dance ?: 0f) >= 0.65f) ||
                (reliableBpm > 155f && energy <= 0.40f)
            )
        if (ambiguousTempo) return LyraMoodContext.MIXED

        // Low activation branch
        if (energy <= config.reflectiveMaxEnergy) {
            val tempoCalm = reliableBpm == null || reliableBpm <= config.reflectiveMaxBpm
            return when {
                mode == LyraKeyMode.MINOR && tempoCalm -> LyraMoodContext.REFLECTIVE
                mode == LyraKeyMode.MAJOR && tempoCalm && !tagIntense -> LyraMoodContext.CALM_POSITIVE
                mode == LyraKeyMode.MINOR && !tempoCalm -> LyraMoodContext.MIXED
                else -> if (tagCalm) LyraMoodContext.CALM_POSITIVE else LyraMoodContext.UNKNOWN
            }
        }

        // High activation branch
        if (energy >= config.upbeatMinEnergy) {
            val activeTempo = reliableBpm != null && reliableBpm >= config.upbeatMinBpm
            val groovy = dance != null && dance >= config.upbeatMinDanceability
            if (tagIntense) return LyraMoodContext.INTENSE
            if (mode == LyraKeyMode.MAJOR && activeTempo && groovy) return LyraMoodContext.UPBEAT
            if (tagPositive && activeTempo && groovy && mode != LyraKeyMode.MINOR) return LyraMoodContext.UPBEAT
            if (mode == LyraKeyMode.MINOR) return LyraMoodContext.INTENSE
            return LyraMoodContext.INTENSE
        }

        // Mid-energy conflicting or balanced branch
        if (reliableBpm != null && mode == LyraKeyMode.MINOR && reliableBpm >= 115f) {
            return LyraMoodContext.MIXED
        }
        if (reliableBpm != null && mode == LyraKeyMode.MAJOR && reliableBpm <= 85f && energy >= 0.55f) {
            return LyraMoodContext.MIXED
        }
        return if (reliableBpm != null || mode != LyraKeyMode.UNKNOWN) LyraMoodContext.NEUTRAL else LyraMoodContext.UNKNOWN
    }
}

internal data class LyraContextPolicyEntry(
    val id: String,
    val allowedContexts: Set<String>,
    val intent: String,
    val spokenAnchorA: String,
    val spokenAnchorB: String,
    val minSongGap: Int,
    val weatherGuard: String,
) {
    val spokenAnchors: Set<String> = setOf(spokenAnchorA, spokenAnchorB).filterNot { it == "NONE" || it.isBlank() }.toSet()
}

internal class LyraContextPolicySidecar private constructor(
    val entries: Map<String, LyraContextPolicyEntry>,
) {
    fun get(id: String): LyraContextPolicyEntry? = entries[id]

    /**
     * Checks sidecar allowed_contexts, intent/emotion compatibility with [mood], weather guard,
     * and min_song_gap cooldown (7 for humor, 5 for picardia).
     */
    fun allows(
        phrase: LyraEditorialPhrase,
        mood: LyraMoodContext,
        evidence: Set<String>,
        currentSongOrdinal: Long,
        lastIntentOrdinal: Map<String, Long>,
    ): Boolean {
        val entry = entries[phrase.id] ?: return true

        // Weather guard check
        if (entry.weatherGuard != "none" && entry.weatherGuard !in evidence) return false

        // Dance intent is strictly restricted to UPBEAT
        if (entry.intent == "dance" && mood != LyraMoodContext.UPBEAT) return false

        // Sidecar allowed_contexts check
        val anyContext = "ANY" in entry.allowedContexts
        if (!anyContext && mood.name !in entry.allowedContexts) return false

        // Even when allowed_contexts == ANY, block humor/party/playful cues in REFLECTIVE/MIXED/UNKNOWN
        val restrictedMood = mood == LyraMoodContext.REFLECTIVE || mood == LyraMoodContext.MIXED || mood == LyraMoodContext.UNKNOWN
        if (restrictedMood) {
            if (entry.intent in RestrictedIntents) return false
            if (phrase.emotion in RestrictedEmotions) return false
            if (phrase.semanticFamily in RestrictedFamilies || phrase.secondaryFamily in RestrictedFamilies) return false
        }
        // INTENSE permits energy, never party/comedy jokes
        if (mood == LyraMoodContext.INTENSE && entry.intent in setOf("humor", "picardia", "dance", "greet_humor", "greet_flirt")) {
            return false
        }

        // Honor min_song_gap (7 for humor, 5 for picardia)
        if (entry.minSongGap > 0) {
            val last = lastIntentOrdinal[entry.intent]
            if (last != null && currentSongOrdinal - last < entry.minSongGap) return false
        }

        return true
    }

    companion object {
        const val Asset = "fm_personality/lyra_3512_context_policy.tsv"
        const val LegacyAsset = "fm_personality/lyra_context_policy.tsv"
        private val Header = listOf("id", "allowed_contexts", "intent", "spoken_anchor_a", "spoken_anchor_b", "min_song_gap", "weather_guard")
        private val RestrictedIntents = setOf("humor", "picardia", "dance", "greet_humor", "greet_flirt")
        private val RestrictedEmotions = setOf("amused", "chuckling", "playful", "amused and playful", "excited", "delighted")
        private val RestrictedFamilies = setOf("humor", "picardia", "coqueteria", "fiesta", "baile")

        fun parse(raw: String): LyraContextPolicySidecar = parseContract(raw, 3397)
        fun parseLegacy(raw: String): LyraContextPolicySidecar = parseContract(raw, 4800)
        private fun parseContract(raw: String, expected: Int): LyraContextPolicySidecar {
            val lines = raw.removePrefix("\uFEFF").lineSequence().filter { it.isNotBlank() }.iterator()
            require(lines.hasNext() && lines.next().split('\t') == Header) { "Context policy header" }
            val map = LinkedHashMap<String, LyraContextPolicyEntry>(expected)
            while (lines.hasNext()) {
                val parts = lines.next().split('\t')
                require(parts.size == Header.size) { "Context policy row shape" }
                val id = parts[0]
                val contexts = parts[1].split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
                val gap = parts[5].toIntOrNull() ?: error("Invalid min_song_gap for $id")
                require(gap >= 0) { "Negative min_song_gap for $id" }
                val prev = map.put(id, LyraContextPolicyEntry(id, contexts, parts[2], parts[3], parts[4], gap, parts[6]))
                require(prev == null) { "Duplicate sidecar id $id" }
            }
            require(map.size == expected) { "Expected $expected sidecar rows, got ${map.size}" }
            return LyraContextPolicySidecar(map)
        }
    }
}
