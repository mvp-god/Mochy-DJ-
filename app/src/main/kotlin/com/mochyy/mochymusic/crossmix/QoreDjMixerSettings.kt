package com.mochyy.mochymusic.crossmix

/**
 * Single immutable live control state for the DJ QORE Dynamic Mixer (3.5.5).
 * Persisted in DataStore on user commit; pushed live to active/incoming audio processors
 * without re-arming, flushing, seeking, or altering playback tempo/system volume.
 */
data class QoreDjMixerSettings(
    /** Independent Drops trim in dB (-18..+10 dB; 0 dB = calibrated audible baseline; +10 dB = x3.162 nominal). */
    val dropTrimDb: Float = 0f,
    /** Independent Beat/Percussion trim in dB (-18..+10 dB; 0 dB = calibrated audible baseline; +10 dB = x3.162 nominal). */
    val beatTrimDb: Float = 0f,
    /** DJ FX depth 0..1 (0 = no DJ decoration while preserving base crossfade; 1 = full sends/manipulation). */
    val fxDepth: Float = 1f,
    /** Auto Balance ON adapts bus gain to local track RMS; OFF uses a fixed stable reference + manual trim. */
    val autoBalance: Boolean = true,
    val dropMuted: Boolean = false,
    val beatMuted: Boolean = false,
    val fxMuted: Boolean = false,
    /** Independent DJ tempo selector (3.5.9). OFF = exactly 1.00x on both decks; ON = at most 1.06x absolute. */
    val tempoBoost: Boolean = false,
) {
    val effectiveFxDepth: Float get() = if (fxMuted) 0f else fxDepth.coerceIn(0f, 1f)

    fun sanitized(): QoreDjMixerSettings = copy(
        dropTrimDb = if (dropTrimDb.isFinite()) dropTrimDb.coerceIn(MinTrimDb, MaxTrimDb) else 0f,
        beatTrimDb = if (beatTrimDb.isFinite()) beatTrimDb.coerceIn(MinTrimDb, MaxTrimDb) else 0f,
        fxDepth = if (fxDepth.isFinite()) fxDepth.coerceIn(0f, 1f) else 1f,
    )

    companion object {
        const val MinTrimDb = -18f
        const val MaxTrimDb = 10f
        val Default = QoreDjMixerSettings()
    }
}

enum class QoreDjPreviewKind { DROP, BEAT, FX }

enum class QoreDjPreviewMode { SOLO, OVER_MUSIC }

enum class QoreDjEventStatus {
    IDLE,
    REQUESTED,
    ARMED,
    RENDERING,
    RENDERED,
    DELIVERED_ESTIMATE,
    CANCELLED,
    FAILED,
}

/** Per-bus or per-event auditable telemetry snapshot (privacy-safe, zero PII). */
data class QoreDjBusTelemetry(
    val status: QoreDjEventStatus = QoreDjEventStatus.IDLE,
    val token: Long = 0L,
    val label: String? = null,
    val activeRms: Float = 0f,
    val peak: Float = 0f,
    val dryRms: Float = 0f,
    val nominalGain: Float = 1f,
    val effectiveGain: Float = 1f,
    val limiterReductionDb: Float = 0f,
    val framesProcessed: Long = 0L,
    val reason: String? = null,
)
