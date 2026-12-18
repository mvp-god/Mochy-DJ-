package com.mochyy.mochymusic.playback.dj

/** Time-of-day uses the device's local clock, not location or a network lookup. */
internal enum class FmTimeBand(val id: String) {
    DAWN("dawn"), MORNING("morning"), AFTERNOON("afternoon"), NIGHT("night");
    companion object {
        fun fromHour(hour: Int): FmTimeBand = when (hour.coerceIn(0,23)) {
            in 0..5 -> DAWN
            in 6..11 -> MORNING
            in 12..18 -> AFTERNOON
            else -> NIGHT
        }
    }
}

/** Separate category: not scheduled as an additional intervention. */
internal class FmTemporalBank private constructor(private val groups: Map<Pair<FmTimeBand,FmPersonality>,List<String>>) {
    fun entries(band: FmTimeBand, profile: FmPersonality) = groups.getValue(band to profile)
    fun rotationKey(band: FmTimeBand, profile: FmPersonality) = "temporal_v1_" + band.id + "_" + profile.id

    companion object {
        const val PER_BAND = 50
        const val TOTAL = 200
        fun count(profile: FmPersonality) = if (profile == FmPersonality.ORIGINAL || profile == FmPersonality.PROFESSIONAL) 9 else 8
        fun parse(text: String): FmTemporalBank {
            val rows = text.lineSequence().filter(String::isNotBlank).map { line ->
                val fields = line.split('\t', limit = 3)
                require(fields.size == 3)
                val band = FmTimeBand.values().first { it.id == fields[0] }
                val profile = FmPersonality.values().first { it.id == fields[1] }
                val phrase = fields[2].trim()
                require(phrase.isNotBlank() && phrase.length <= 420 && !phrase.contains('{') && !phrase.contains('}'))
                (band to profile) to phrase
            }.toList()
            require(rows.size == TOTAL && rows.map { it.second }.distinct().size == TOTAL)
            val groups = rows.groupBy({it.first}, {it.second})
            FmTimeBand.values().forEach { band ->
                FmPersonality.values().forEach { profile -> require(groups.getValue(band to profile).size == count(profile)) }
            }
            return FmTemporalBank(groups)
        }
    }
}

/** Stable pending draw for each recording during preparation, with consumption only on actual speech.
 * Conditional probability 3/7 after an ordinary announcement gives ~30% among eligible announcements,
 * with no consecutive temporal announcements. Failed/cancelled synthesis does not advance it. */
internal class FmTemporalCadence(private val draw: (Int) -> Int = { kotlin.random.Random.nextInt(it) }) {
    private var lastTemporal = false
    private var pendingId: String? = null
    private var pendingTemporal = false

    fun prefersTemporal(mediaId: String): Boolean {
        if (lastTemporal) return false
        if (pendingId != mediaId) {
            pendingId = mediaId
            pendingTemporal = draw(7) < 3
        }
        return pendingTemporal
    }

    fun consumed(temporal: Boolean) {
        lastTemporal = temporal
        pendingId = null
        pendingTemporal = false
    }
}
