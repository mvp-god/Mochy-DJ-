package com.mochyy.mochymusic.ui.component

import com.mochyy.mochymusic.crossmix.CrossmixStyle
import com.mochyy.mochymusic.crossmix.DjSessionPhase
import com.mochyy.mochymusic.crossmix.MergeFxFamily
import java.util.Locale
import kotlin.math.roundToInt

/** Planned and audible measurements must never be merged across pair/epoch boundaries. */
data class DjQorePair(
    val pairId: String,
    val sessionId: Long,
    val epoch: Long,
    val style: CrossmixStyle? = null,
    val family: MergeFxFamily? = null,
    val beatMatched: Boolean = false,
    val targetPeak: Float? = null,
    val acceptedPeak: Float? = null,
    val dropName: String? = null,
    val instruments: String? = null,
    val dropRms: Float? = null,
    val dropPeak: Float? = null,
    val beatRms: Float? = null,
    val beatPeak: Float? = null,
    val fallbackReason: String? = null,
    val dryRms: Float? = null,
    val wetRms: Float? = null,
    val masterPeak: Float? = null,
)

data class QoreDjLayerCounts(val eligible: Int = 0, val armed: Int = 0, val audible: Int = 0)

data class DjQoreMonitorSnapshot(
    val phase: DjSessionPhase = DjSessionPhase.OFF,
    val effectiveSpeed: Float? = null,
    val baseSpeed: Float? = null,
    val outgoingBpm: Float? = null,
    val incomingBpm: Float? = null,
    val outgoingConfidence: Float? = null,
    val incomingConfidence: Float? = null,
    val nextTitle: String? = null,
    val nextPositionMs: Long? = null,
    val planned: DjQorePair? = null,
    val active: DjQorePair? = null,
    val last: DjQorePair? = null,
    val transitions: Int = 0,
    val blockedReason: String? = null,
    val analysisReason: String? = null,
    val outgoingSpeed: Float? = null,
    val incomingSpeed: Float? = null,
    val sessionId: Long? = null,
    val epoch: Long? = null,
    val sessionBeatRms: Float? = null,
    val sessionBeatPeak: Float? = null,
    val sessionDrop: String? = null,
    val sessionDropRms: Float? = null,
    val sessionDropPeak: Float? = null,
    val sessionBeatPattern: String? = null,
    val lastPreviewDrop: String? = null,
    val lastPreviewRms: Float? = null,
    val lastPreviewPeak: Float? = null,
    val outgoingAnalysisReason: String? = null,
    val incomingAnalysisReason: String? = null,
    val history: List<String> = emptyList(),
    val beatBus: com.mochyy.mochymusic.crossmix.QoreDjBusTelemetry? = null,
    val sessionDropBus: com.mochyy.mochymusic.crossmix.QoreDjBusTelemetry? = null,
    val previewBus: com.mochyy.mochymusic.crossmix.QoreDjBusTelemetry? = null,
    val dropLayerCounts: QoreDjLayerCounts? = null,
    val fxLayerCounts: QoreDjLayerCounts? = null,
    val beatLayerCounts: QoreDjLayerCounts? = null,
    val pairDiagnostics: com.mochyy.mochymusic.crossmix.DjPairDiagnostics? = null,
) {
    private val mixing get() = phase in setOf(DjSessionPhase.BUILD, DjSessionPhase.RELEASE, DjSessionPhase.DROP, DjSessionPhase.TAIL, DjSessionPhase.SETTLE)
    private fun current(pair: DjQorePair?) = pair?.takeIf {
        (sessionId == null || it.sessionId == sessionId) && (epoch == null || it.epoch == epoch)
    }
    fun displayedPlan(): DjQorePair? = if (phase == DjSessionPhase.OFF || mixing) null else current(planned)
    fun displayedActive(): DjQorePair? = if (mixing && blockedReason == null) current(active) else null
    fun displayedLast(): DjQorePair? = last?.takeIf { phase != DjSessionPhase.OFF &&
        (sessionId == null || it.sessionId == sessionId) && (epoch == null || it.epoch <= epoch) }

    /** No titles, IDs, free-form reasons, instrument descriptors or other potentially personal text. */
    fun privateReport(): String = buildString {
        append("DJ QORE: ").append(phaseLabel(false))
        append("; base=").append(speedText(baseSpeed)).append("; effective=").append(speedText(effectiveSpeed))
        append("; tracks=").append(bpmText(outgoingBpm)).append("/").append(bpmText(incomingBpm))
        append("; audible=").append(bpmText(audibleBpm(outgoingBpm, outgoingSpeed))).append("/").append(bpmText(audibleBpm(incomingBpm, incomingSpeed)))
        append("; confidence=").append(confidenceText(outgoingConfidence)).append("/").append(confidenceText(incomingConfidence))
        append("; deckStatus=").append(privateReason(outgoingAnalysisReason)).append("/").append(privateReason(incomingAnalysisReason))
        append("; transitions=").append(transitions.coerceAtLeast(0))
        append("; session beat RMS/peak=").append(levelText(sessionBeatRms)).append("/").append(levelText(sessionBeatPeak))
        append("; session drop RMS/peak=").append(levelText(sessionDropRms)).append("/").append(levelText(sessionDropPeak))
        append("; layer status=").append(privateReason(beatBus?.reason)).append("/").append(privateReason(sessionDropBus?.reason))
        if (dropLayerCounts != null || fxLayerCounts != null || beatLayerCounts != null) {
            fun countsText(c: QoreDjLayerCounts?) = c?.let { "${it.eligible}/${it.armed}/${it.audible}" } ?: "0/0/0"
            append("; layer counts(e/a/r) drop=").append(countsText(dropLayerCounts))
                .append(" fx=").append(countsText(fxLayerCounts))
                .append(" beat=").append(countsText(beatLayerCounts))
        }
        pairDiagnostics?.let { append("; ").append(it.privateText()) }
        append("; last preview RMS/peak=").append(levelText(lastPreviewRms)).append("/").append(levelText(lastPreviewPeak))
        append("; blocked=").append(privateReason(blockedReason)).append("; analysis fallback=").append(privateReason(analysisReason))
        append("; history=").append(history.size.coerceIn(0, 16))
        listOf("planned" to displayedPlan(), "active" to displayedActive(), "last" to displayedLast()).forEach { (label, pair) ->
            pair?.let {
                append("\n").append(label).append(": ").append(it.style?.label ?: "—")
                append("; ").append(it.family?.label ?: "—")
                append("; matched=").append(it.beatMatched)
                append("; target=").append(speedText(it.targetPeak)).append("; accepted=").append(speedText(it.acceptedPeak.takeUnless { label == "planned" }))
                if (label != "planned") {
                    append("; drop=").append(it.dropName?.takeIf { id ->
                        com.mochyy.mochymusic.playback.audio.CrossmixDjDrops.bank.any { preset -> preset.id == id }
                    } ?: "—")
                    append("; drop RMS/peak=").append(levelText(it.dropRms)).append("/").append(levelText(it.dropPeak))
                    append("; beat RMS/peak=").append(levelText(it.beatRms)).append("/").append(levelText(it.beatPeak))
                    append("; dry/wet/master=").append(levelText(it.dryRms)).append("/").append(levelText(it.wetRms)).append("/").append(levelText(it.masterPeak))
                }
                append("; fallback=").append(privateReason(it.fallbackReason))
            }
        }
    }

    fun phaseLabel(spanish: Boolean): String = when {
        blockedReason != null -> if (spanish) "En espera" else "Waiting"
        mixing -> if (spanish) "Mezclando" else "Mixing"
        phase in setOf(DjSessionPhase.SELECT, DjSessionPhase.PREPARE, DjSessionPhase.ARMED) -> if (spanish) "Preparando" else "Preparing"
        phase == DjSessionPhase.READY -> if (spanish) "Listo" else "Ready"
        phase == DjSessionPhase.OFF -> if (spanish) "Desactivado" else "Off"
        else -> if (spanish) "En espera" else "Waiting"
    }
}

internal fun speedText(value: Float?) = positiveText(value, "%.2f×")
internal fun bpmText(value: Float?) = positiveText(value, "%.1f")
internal fun levelText(value: Float?): String = value?.takeIf { it.isFinite() && it >= 0f }?.let { String.format(Locale.ROOT, "%.4f", it) } ?: "—"
internal fun relativeDbText(layerRms: Float?, dryRms: Float?): String {
    if (layerRms == null || dryRms == null || !layerRms.isFinite() || !dryRms.isFinite() || layerRms <= 1e-6f || dryRms <= 1e-6f) return "—"
    val db = 20.0 * kotlin.math.log10((layerRms / dryRms).toDouble())
    return if (db.isFinite()) String.format(Locale.ROOT, "%+.1f dB", db) else "—"
}
internal fun confidenceText(value: Float?): String = value?.takeIf { it.isFinite() && it in 0f..1f }?.let { "${(it * 100).roundToInt()}%" } ?: "—"
internal fun audibleBpm(bpm: Float?, speed: Float?): Float? =
    if (bpm != null && speed != null && bpm.isFinite() && speed.isFinite() && bpm > 0 && speed > 0) (bpm * speed).takeIf { it.isFinite() } else null
private fun positiveText(value: Float?, format: String): String =
    value?.takeIf { it.isFinite() && it > 0f }?.let { String.format(Locale.ROOT, format, it) } ?: "—"

private fun privateReason(reason: String?): String = when (reason) {
    null -> "—"
    "ready", "no_pcm", "source_unavailable", "insufficient_coverage", "timeout", "queued", "stale_cache",
    "low_confidence", "direct_only_provider", "no_local_phase", "budget_paused", "retry_cooldown", "queue_full",
    "route_incompatible_format", "mixing_in_progress", "muted_output", "layer_muted",
    "playback_suspended", "transition_owns_pcm", "insufficient_phrase_coverage",
    "route_incompatible", "incoming_deck_owns_source", "playback_paused", "low_memory", "playback_work_budget",
    "foreground_buffer", "offline", "data_saver", "metered", "preparing_prefix",
    "outgoing_grid_unavailable", "incoming_grid_unavailable", "vocal_unknown", "vocals_unknown", "vocal_safety_unknown",
    "tempo_out_of_range", "incompatible_bpm", "no_safe_local_lock", "tempo_restricted", "tempo_refused", "vocal_or_unmeasured",
    "low_energy", "recipe_keeps_tempo", "BitPerfect", "CrossMix OFF",
    "boundary_reserved", "transition_armed", "track_start", "no_analysis", "vocal_window", "calm_track",
    "base_free_running", "preparing_base", "audio_file_unavailable" -> reasonText(reason, false)
    else -> "Other"
}

/** Technical reason codes are translated for human readers, never shown as raw enums. */
internal fun reasonText(reason: String, spanish: Boolean): String = when (reason) {
    "ready" -> if (spanish) "Ritmo listo" else "Beat grid ready"
    "no_pcm" -> if (spanish) "Aún sin audio analizado" else "No PCM analyzed yet"
    "source_unavailable" -> if (spanish) "Fuente de audio no disponible para análisis" else "Audio source unavailable for analysis"
    "insufficient_coverage" -> if (spanish) "Cobertura de análisis insuficiente" else "Insufficient analysis coverage"
    "timeout" -> if (spanish) "Tiempo de análisis agotado" else "Analysis timed out"
    "queued" -> if (spanish) "En cola de análisis rítmico" else "Queued for beat analysis"
    "stale_cache" -> if (spanish) "Caché antigua pendiente de revisión rítmica" else "Stale cache awaiting rhythm review"
    "low_confidence" -> if (spanish) "Baja confianza rítmica en el audio observado" else "Low beat confidence in observed audio"
    "direct_only_provider" -> if (spanish) "Fuente experimental directa sin análisis secundario" else "Experimental direct source without secondary analysis"
    "no_local_phase" -> if (spanish) "Sin fase rítmica local estable" else "No stable local beat phase"
    "budget_paused" -> if (spanish) "Análisis en pausa por presupuesto térmico/energético" else "Analysis paused by thermal/energy budget"
    "retry_cooldown" -> if (spanish) "Esperando enfriamiento antes de reintentar análisis" else "Waiting for analysis retry cooldown"
    "queue_full" -> if (spanish) "Cola de análisis rítmico ocupada" else "Beat analysis queue busy"
    "route_incompatible_format" -> if (spanish) "Ruta de audio actual no admite DSP PCM 16-bit" else "Current audio route does not support 16-bit PCM DSP"
    "mixing_in_progress" -> if (spanish) "Preescucha no disponible durante mezcla activa" else "Preview unavailable during active mix"
    "muted_output" -> if (spanish) "Salida silenciada" else "Output muted"
    "layer_muted" -> if (spanish) "Capa silenciada o con intensidad cero" else "Layer muted or at zero intensity"
    "playback_suspended" -> if (spanish) "La reproducción no admite capas en este momento" else "Playback cannot render layers right now"
    "transition_owns_pcm" -> if (spanish) "La transición controla la mezcla de audio" else "The transition controls the audio mix"
    "insufficient_phrase_coverage" -> if (spanish) "Fase medida insuficiente para la siguiente frase rítmica" else "Insufficient measured phase for the next beat phrase"
    "route_incompatible" -> if (spanish) "Ruta incompatible con la precarga DJ" else "Route does not support DJ preloading"
    "incoming_deck_owns_source" -> if (spanish) "La pista entrante ya tiene la fuente" else "Incoming deck already owns the source"
    "playback_paused" -> if (spanish) "Reproducción en pausa" else "Playback paused"
    "low_memory" -> if (spanish) "Precarga en pausa por memoria baja" else "Preloading paused due to low memory"
    "playback_work_budget" -> if (spanish) "Precarga en pausa por presupuesto de reproducción" else "Preloading paused by playback budget"
    "foreground_buffer" -> if (spanish) "El búfer de la pista actual tiene prioridad" else "Current track buffer takes priority"
    "offline" -> if (spanish) "Próxima pista sin acceso sin conexión" else "Next track unavailable offline"
    "data_saver" -> if (spanish) "Precarga en pausa por ahorro de datos" else "Preloading paused by Data Saver"
    "metered" -> if (spanish) "La red medida no permite la precarga" else "Metered network does not allow preloading"
    "preparing_prefix" -> if (spanish) "Preparando el inicio de la próxima pista" else "Preparing the start of the next track"
    "user_stopped" -> if (spanish) "Detenido por el usuario" else "Stopped by user"
    "outgoing_grid_unavailable" -> if (spanish) "Falta una cuadrícula rítmica fiable en la pista actual" else "No reliable beat grid for the current track"
    "incoming_grid_unavailable" -> if (spanish) "Falta una cuadrícula rítmica fiable en la próxima pista" else "No reliable beat grid for the next track"
    "vocal_unknown", "vocals_unknown", "vocal_safety_unknown" -> if (spanish) "No se conoce la seguridad vocal" else "Vocal safety unknown"
    "tempo_out_of_range", "incompatible_bpm" -> if (spanish) "Tempos fuera del rango de ajuste seguro" else "Tempo outside safe matching range"
    "no_safe_local_lock" -> if (spanish) "Sin sincronización rítmica segura en esta frase" else "No safe beat lock for this phrase"
    "tempo_refused", "Tempo refused" -> if (spanish) "La salida no aceptó el cambio de tempo" else "Output refused the tempo change"
    "tempo_restricted" -> if (spanish) "El ajuste de tempo está restringido" else "Tempo adjustment is restricted"
    "vocal_or_unmeasured" -> if (spanish) "Voz presente o análisis vocal incompleto" else "Vocals present or vocal analysis incomplete"
    "low_energy" -> if (spanish) "Energía baja: se conserva el tempo" else "Low energy: retaining tempo"
    "recipe_keeps_tempo" -> if (spanish) "La receta conserva el tempo" else "Recipe retains tempo"
    "CrossMix OFF", "Crossfade is off" -> if (spanish) "CrossMix está desactivado" else "CrossMix is off"
    "STUDIO_PURE", "ADAPTIVE_HIFI", "ENERGY_SAVER" -> if (spanish) "No disponible con el perfil de audio actual" else "Unavailable with the current audio profile"
    "BitPerfect" -> if (spanish) "No disponible con BitPerfect" else "Unavailable with BitPerfect"
    "Experimental source: direct playback only" -> if (spanish) "Esta fuente requiere reproducción directa" else "This source requires direct playback"
    "CrossMix is suspended by the Qore audio profile" -> if (spanish) "El perfil de audio suspende CrossMix" else "The audio profile suspends CrossMix"
    "A plain crossfade is running" -> if (spanish) "Hay un fundido en curso" else "Crossfade in progress"
    "Repeat one plays the song straight round" -> if (spanish) "Repetición de una sola pista" else "Single-track repeat"
    "Casting: Crossmix waits until you're back" -> if (spanish) "CrossMix espera a que termine Cast" else "CrossMix is waiting for Cast to end"
    "The sleep timer stops after this song" -> if (spanish) "El temporizador detendrá la reproducción al finalizar la pista" else "Sleep timer stops playback after this track"
    "CrossMix · esperando conexión" -> if (spanish) "Esperando conexión" else "Waiting for connection"
    "Unconfigured pairs use Auto Crossfade" -> if (spanish) "Mix It indica fundido automático para este par" else "Mix It specifies automatic crossfade for this pair"
    "Unconfigured pairs have no transition" -> if (spanish) "Mix It no indica transición para este par" else "Mix It specifies no transition for this pair"
    else -> if (reason.matches(Regex("[a-z0-9_]+"))) reason.replace('_', ' ').replaceFirstChar { it.uppercase() } else reason
}
