package com.mochyy.mochymusic.ui.component

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.crossmix.CrossmixStyle
import com.mochyy.mochymusic.crossmix.QoreDjBusTelemetry
import com.mochyy.mochymusic.crossmix.QoreDjEventStatus
import com.mochyy.mochymusic.crossmix.QoreDjMixerSettings
import com.mochyy.mochymusic.crossmix.QoreDjPreviewKind
import com.mochyy.mochymusic.crossmix.QoreDjPreviewMode
import com.mochyy.mochymusic.playback.MusicService
import com.mochyy.mochymusic.playback.audio.CrossmixBeatPlayer
import com.mochyy.mochymusic.playback.audio.CrossmixDjDrops
import com.mochyy.mochymusic.ui.theme.QoreGlassArea
import com.mochyy.mochymusic.ui.theme.qoreNestedGlassWell
import java.util.Locale
import kotlin.math.roundToInt

@Composable
internal fun QoreDjLivePill(
    service: MusicService,
    modifier: Modifier = Modifier,
) {
    val status by service.djLive.collectAsState()
    val active = status.enabled && !status.waiting
    val blockedReason = status.reason
    var monitor by remember { mutableStateOf(false) }
    if (monitor) DjQoreMonitorDialog(service) { monitor = false }
    val description = when {
        blockedReason != null -> reasonText(blockedReason, LocalConfiguration.current.locales[0].language == "es")
        active -> stringResource(R.string.qore_dj_live_on)
        else -> stringResource(R.string.qore_dj_live_off)
    }

    Row(
        modifier = modifier
            .qoreNestedGlassWell(
                shape = CircleShape,
                fallback = if (active) Color(0xFF1F4B35) else Color(0xFF1E2226),
                area = QoreGlassArea.Player,
                selected = active,
            )
            .semantics {
                role = Role.Switch
                selected = active
                contentDescription = description
            }
            .combinedClickable(
                onClick = { service.toggleDjLive() },
                onLongClick = { monitor = true },
            )
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            painter = painterResource(R.drawable.equalizer),
            contentDescription = null,
            tint = if (active) Color(0xFFB7F322) else Color.White.copy(alpha = if (blockedReason == null) 0.85f else 0.45f),
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = stringResource(R.string.qore_dj_live_label) + when {
                blockedReason != null -> " !"
                status.enabled && status.waiting -> " …"
                else -> ""
            },
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            color = if (active) Color(0xFFB7F322) else Color.White.copy(alpha = if (blockedReason == null) 0.90f else 0.45f),
            maxLines = 1,
        )
    }
}

private val PreviewFxStyles = listOf(
    CrossmixStyle.Backspin,
    CrossmixStyle.TapeStop,
    CrossmixStyle.RewindWash,
    CrossmixStyle.EchoOut,
    CrossmixStyle.FilterSweep,
    CrossmixStyle.DrumRollRelease,
    CrossmixStyle.ReverbWash,
)

private val PreviewBeatPatterns = listOf("club", "latin", "build", "chill")

@Composable
internal fun DjQoreMonitorDialog(service: MusicService, onDismiss: () -> Unit) {
    val status by service.djLive.collectAsState()
    val intensity by service.djQoreIntensity.collectAsState()
    val mixer by service.djMixerSettings.collectAsState()
    val spanish = LocalConfiguration.current.locales[0].language == "es"
    fun t(es: String, en: String) = if (spanish) es else en

    var report by remember(service) { mutableStateOf(service.djQoreMonitor()) }
    var pending by remember(service) { mutableStateOf(service.mixNowPending()) }
    var previewKind by remember { mutableStateOf(QoreDjPreviewKind.DROP) }
    var previewMode by remember { mutableStateOf(QoreDjPreviewMode.SOLO) }
    var dropIndex by remember { mutableIntStateOf(0) }
    var beatIndex by remember { mutableIntStateOf(0) }
    var fxIndex by remember { mutableIntStateOf(0) }
    var previewFeedback by remember { mutableStateOf<String?>(null) }
    var showDiagnostics by remember { mutableStateOf(false) }

    val dropPresets = CrossmixDjDrops.bank
    val beatPatterns = PreviewBeatPatterns
    val selectedDrop = dropPresets.getOrNull(dropIndex)
    val selectedBeat = beatPatterns.getOrNull(beatIndex) ?: "club"
    val selectedFx = PreviewFxStyles.getOrNull(fxIndex) ?: CrossmixStyle.Backspin

    LaunchedEffect(service) {
        while (true) {
            report = service.djQoreMonitor()
            pending = service.mixNowPending()
            kotlinx.coroutines.delay(350)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.qore_dj_monitor_title)) },
        text = {
            Column(
                Modifier.heightIn(max = 500.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(report.phaseLabel(spanish), style = MaterialTheme.typography.titleMedium)
                    Text(
                        "${speedText(report.effectiveSpeed)} · ${bpmText(audibleBpm(report.outgoingBpm, report.outgoingSpeed))} BPM",
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                (status.reason ?: report.blockedReason)?.let { Text(reasonText(it, spanish)) }

                // ── MIXER FIRST (P03 / P06) ───────────────────────────────────
                HorizontalDivider()
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(t("Mezclador dinámico", "Dynamic Mixer"), style = MaterialTheme.typography.titleSmall)
                    TextButton(onClick = { service.resetDjMixerSettings() }) {
                        Text(t("Restablecer", "Reset"))
                    }
                }

                // Drops trim (-18..+10 dB) + Mute
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        t("Drops", "Drops") + ": " + if (mixer.dropMuted) t("Silenciado", "Muted") else formatTrimDb(mixer.dropTrimDb),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    TextButton(onClick = {
                        service.setDjMixerSettings(mixer.copy(dropMuted = !mixer.dropMuted), persist = true)
                    }) { Text(if (mixer.dropMuted) t("Activar", "Unmute") else t("Silenciar", "Mute")) }
                }
                Slider(
                    value = mixer.dropTrimDb.coerceIn(QoreDjMixerSettings.MinTrimDb, QoreDjMixerSettings.MaxTrimDb),
                    onValueChange = { v ->
                        service.setDjMixerSettings(mixer.copy(dropTrimDb = v, dropMuted = false), persist = false)
                    },
                    onValueChangeFinished = {
                        service.setDjMixerSettings(service.djMixerSettings.value, persist = true)
                    },
                    valueRange = QoreDjMixerSettings.MinTrimDb..QoreDjMixerSettings.MaxTrimDb,
                )

                // Beat trim (-18..+10 dB) + Mute
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        t("Base / Beat", "Beat") + ": " + if (mixer.beatMuted) t("Silenciado", "Muted") else formatTrimDb(mixer.beatTrimDb),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    TextButton(onClick = {
                        service.setDjMixerSettings(mixer.copy(beatMuted = !mixer.beatMuted), persist = true)
                    }) { Text(if (mixer.beatMuted) t("Activar", "Unmute") else t("Silenciar", "Mute")) }
                }
                Slider(
                    value = mixer.beatTrimDb.coerceIn(QoreDjMixerSettings.MinTrimDb, QoreDjMixerSettings.MaxTrimDb),
                    onValueChange = { v ->
                        service.setDjMixerSettings(mixer.copy(beatTrimDb = v, beatMuted = false), persist = false)
                    },
                    onValueChangeFinished = {
                        service.setDjMixerSettings(service.djMixerSettings.value, persist = true)
                    },
                    valueRange = QoreDjMixerSettings.MinTrimDb..QoreDjMixerSettings.MaxTrimDb,
                )

                // FX depth (0..100%) + Mute
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "FX: " + if (mixer.fxMuted) t("Silenciado", "Muted") else "${(mixer.fxDepth * 100f).roundToInt()}%",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    TextButton(onClick = {
                        service.setDjMixerSettings(mixer.copy(fxMuted = !mixer.fxMuted), persist = true)
                    }) { Text(if (mixer.fxMuted) t("Activar", "Unmute") else t("Silenciar", "Mute")) }
                }
                Slider(
                    value = mixer.fxDepth.coerceIn(0f, 1f),
                    onValueChange = { v ->
                        service.setDjMixerSettings(mixer.copy(fxDepth = v, fxMuted = false), persist = false)
                    },
                    onValueChangeFinished = {
                        service.setDjMixerSettings(service.djMixerSettings.value, persist = true)
                    },
                    valueRange = 0f..1f,
                )

                // Auto Balance
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(t("Auto Balance (adaptar a la canción)", "Auto Balance (adapt to song)"), style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = mixer.autoBalance,
                        onCheckedChange = { checked ->
                            service.setDjMixerSettings(mixer.copy(autoBalance = checked), persist = true)
                        },
                    )
                }

                // ── PREESCUCHA (DROP / BEAT / FX · SOLO / SOBRE MÚSICA) ───────
                HorizontalDivider()
                Text(t("Preescucha en vivo", "Live Preview"), style = MaterialTheme.typography.titleSmall)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { previewKind = QoreDjPreviewKind.DROP; previewFeedback = null }) {
                        Text(if (previewKind == QoreDjPreviewKind.DROP) "[Drop]" else "Drop")
                    }
                    TextButton(onClick = { previewKind = QoreDjPreviewKind.BEAT; previewFeedback = null }) {
                        Text(if (previewKind == QoreDjPreviewKind.BEAT) "[Beat]" else "Beat")
                    }
                    TextButton(onClick = { previewKind = QoreDjPreviewKind.FX; previewFeedback = null }) {
                        Text(if (previewKind == QoreDjPreviewKind.FX) "[FX]" else "FX")
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { previewMode = QoreDjPreviewMode.SOLO }) {
                        Text(if (previewMode == QoreDjPreviewMode.SOLO) "[SOLO]" else "SOLO")
                    }
                    TextButton(onClick = { previewMode = QoreDjPreviewMode.OVER_MUSIC }) {
                        Text(
                            if (previewMode == QoreDjPreviewMode.OVER_MUSIC) t("[Sobre música]", "[Over music]")
                            else t("Sobre música", "Over music"),
                        )
                    }
                }

                val currentVariantLabel = when (previewKind) {
                    QoreDjPreviewKind.DROP -> selectedDrop?.let { "${dropLabel(it.id, spanish)} · ${dropFamily(it.family, spanish)}" } ?: "—"
                    QoreDjPreviewKind.BEAT -> beatPatternLabel(selectedBeat, spanish)
                    QoreDjPreviewKind.FX -> selectedFx.label
                }
                Text(currentVariantLabel, style = MaterialTheme.typography.bodyMedium)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = {
                        when (previewKind) {
                            QoreDjPreviewKind.DROP -> dropIndex = (dropIndex + dropPresets.size - 1) % dropPresets.size
                            QoreDjPreviewKind.BEAT -> beatIndex = (beatIndex + beatPatterns.size - 1) % beatPatterns.size
                            QoreDjPreviewKind.FX -> fxIndex = (fxIndex + PreviewFxStyles.size - 1) % PreviewFxStyles.size
                        }
                        previewFeedback = null
                    }) { Text(t("Anterior", "Previous")) }
                    TextButton(onClick = {
                        when (previewKind) {
                            QoreDjPreviewKind.DROP -> dropIndex = (dropIndex + 1) % dropPresets.size
                            QoreDjPreviewKind.BEAT -> beatIndex = (beatIndex + 1) % beatPatterns.size
                            QoreDjPreviewKind.FX -> fxIndex = (fxIndex + 1) % PreviewFxStyles.size
                        }
                        previewFeedback = null
                    }) { Text(t("Siguiente", "Next")) }
                }

                if (!status.enabled || status.waiting) {
                    Text(t(
                        "Activa DJ QORE y reproduce una pista para escuchar en vivo.",
                        "Enable DJ QORE and play a track for live preview.",
                    ), style = MaterialTheme.typography.bodySmall)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(enabled = status.enabled && !status.waiting, onClick = {
                        val ok = when (previewKind) {
                            QoreDjPreviewKind.DROP -> selectedDrop?.let { service.previewDjDrop(it.id, previewMode) } == true
                            QoreDjPreviewKind.BEAT -> service.previewDjBeat(selectedBeat, previewMode)
                            QoreDjPreviewKind.FX -> service.previewDjFx(selectedFx, previewMode)
                        }
                        previewFeedback = if (ok) t("Preescucha armada en ruta PCM", "Preview armed in PCM route")
                        else t("Preescucha rechazada en esta ruta o estado", "Preview rejected on this route or state")
                    }) { Text(t("Escuchar", "Listen")) }
                    TextButton(enabled = status.enabled && !status.waiting, onClick = {
                        service.stopDjPreview()
                        previewFeedback = t("Preescucha detenida", "Preview stopped")
                    }) { Text(t("Detener", "Stop")) }
                }
                previewFeedback?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

                report.previewBus?.let { bus ->
                    BusTelemetryRow(t("Bus preescucha", "Preview bus"), bus, spanish)
                }

                // ── DIAGNÓSTICO TÉCNICO COLAPSABLE (P06) ──────────────────────
                HorizontalDivider()
                TextButton(onClick = { showDiagnostics = !showDiagnostics }) {
                    Text(
                        if (showDiagnostics) t("Ocultar diagnóstico técnico", "Hide technical diagnostics")
                        else t("Mostrar diagnóstico técnico", "Show technical diagnostics"),
                    )
                }

                if (showDiagnostics) {
                    Text(t("Velocidad efectiva · base", "Effective speed · base") +
                        ": ${speedText(report.effectiveSpeed)} · ${speedText(report.baseSpeed)}")
                    Text(t("BPM original / audible · confianza", "Original / audible BPM · confidence"))
                    Text("A: ${bpmText(report.outgoingBpm)} / ${bpmText(audibleBpm(report.outgoingBpm, report.outgoingSpeed))} · ${confidenceText(report.outgoingConfidence)}" +
                        (report.outgoingAnalysisReason?.takeIf { it != "ready" }?.let { " · ${reasonText(it, spanish)}" } ?: ""))
                    Text("B: ${bpmText(report.incomingBpm)} / ${bpmText(audibleBpm(report.incomingBpm, report.incomingSpeed))} · ${confidenceText(report.incomingConfidence)}" +
                        (report.incomingAnalysisReason?.takeIf { it != "ready" }?.let { " · ${reasonText(it, spanish)}" } ?: ""))
                    Text(t("Próxima pista", "Next track") + ": " + (report.nextTitle ?: "—"))
                    val position = report.nextPositionMs?.takeIf { it >= 0L }?.let {
                        String.format(Locale.ROOT, "%d:%02d", it / 60000, it / 1000 % 60)
                    } ?: "—"
                    Text(t("Posición de entrada", "Entry position") + ": " + position)
                    report.analysisReason?.let { Text(reasonText(it, spanish)) }
                    if (report.phase == com.mochyy.mochymusic.crossmix.DjSessionPhase.PREPARE &&
                        report.outgoingBpm == null && report.analysisReason == null) {
                        Text(t("Analizando ritmo", "Analyzing beat grid"))
                    }
                    DjQorePairDetails(t("Próxima mezcla", "Next mix"), report.displayedPlan(), spanish, planned = true)
                    DjQorePairDetails(t("Mezcla en curso", "Current mix"), report.displayedActive(), spanish)
                    DjQorePairDetails(t("Última mezcla ejecutada", "Last executed mix"), report.displayedLast(), spanish)
                    Text(t("Transiciones", "Transitions") + ": ${report.transitions.coerceAtLeast(0)}")

                    report.beatBus?.let { bus ->
                        BusTelemetryRow(t("Bus Beat automático", "Auto Beat bus"), bus, spanish)
                    }
                    report.sessionDropBus?.let { bus ->
                        BusTelemetryRow(t("Bus Drop sesión", "Session Drop bus"), bus, spanish)
                    }

                    val family = service.liveFamily()
                    if (family != null) {
                        Text(t("Valorar la última mezcla", "Rate last mix"), style = MaterialTheme.typography.labelLarge)
                        Row {
                            TextButton(onClick = { service.voteLive(family, true) }) { Text(stringResource(R.string.qore_dj_taste_like)) }
                            TextButton(onClick = { service.voteLive(family, false) }) { Text(stringResource(R.string.qore_dj_taste_dislike)) }
                        }
                        TextButton(onClick = { service.voteLive(null, null) }) { Text(stringResource(R.string.qore_dj_taste_reset)) }
                    }
                    Text(t("Intensidad global DJ QORE", "Global DJ QORE intensity"), style = MaterialTheme.typography.titleSmall)
                    Slider(value = intensity.coerceIn(0f, 1f), onValueChange = service::setDjQoreIntensity, valueRange = 0f..1f)
                    Text("${(intensity.coerceIn(0f, 1f) * 100).toInt()}%")
                }
            }
        },
        confirmButton = {
            TextButton(enabled = status.enabled && !status.waiting, onClick = { service.mixNow() }) {
                Text(stringResource(if (pending) android.R.string.cancel else R.string.qore_dj_mix_now))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.ok)) } },
    )
}

@Composable
private fun BusTelemetryRow(title: String, bus: QoreDjBusTelemetry, spanish: Boolean) {
    val label = bus.label?.let { dropLabel(it, spanish) } ?: "—"
    val statusStr = eventStatusText(bus.status, spanish)
    val relDb = relativeDbText(bus.activeRms, bus.dryRms)
    val limStr = bus.limiterReductionDb?.takeIf { it > 0.1f }?.let {
        String.format(Locale.ROOT, " · lim -%.1f dB", it)
    } ?: ""
    val reasonStr = bus.reason?.let { " · ${reasonText(it, spanish)}" } ?: ""
    Text(
        "$title: $statusStr ($label) · RMS ${levelText(bus.activeRms)} / ${levelText(bus.peak)} · $relDb$limStr$reasonStr",
        style = MaterialTheme.typography.bodySmall,
    )
}

private fun formatTrimDb(db: Float): String = String.format(Locale.ROOT, "%+.1f dB", db)

private fun eventStatusText(status: QoreDjEventStatus, spanish: Boolean): String = when (status) {
    QoreDjEventStatus.IDLE -> if (spanish) "Inactivo" else "Idle"
    QoreDjEventStatus.REQUESTED -> if (spanish) "Solicitado" else "Requested"
    QoreDjEventStatus.ARMED -> if (spanish) "Armado" else "Armed"
    QoreDjEventStatus.RENDERING -> if (spanish) "Renderizando" else "Rendering"
    QoreDjEventStatus.RENDERED -> if (spanish) "Renderizado" else "Rendered"
    QoreDjEventStatus.DELIVERED_ESTIMATE -> if (spanish) "Entregado (est.)" else "Delivered (est.)"
    QoreDjEventStatus.CANCELLED -> if (spanish) "Cancelado" else "Cancelled"
    QoreDjEventStatus.FAILED -> if (spanish) "Falló" else "Failed"
}

private fun beatPatternLabel(pattern: String, spanish: Boolean): String = when (pattern) {
    "latin" -> if (spanish) "Pulso Latino" else "Latin Pulse"
    "build" -> if (spanish) "Redoble / Build" else "Snare Build"
    "chill" -> "Chill"
    else -> if (spanish) "4x4 Club" else "Four on Floor"
}

@Composable
private fun DjQorePairDetails(title: String, pair: DjQorePair?, spanish: Boolean, planned: Boolean = false) {
    fun t(es: String, en: String) = if (spanish) es else en
    Text(title, style = MaterialTheme.typography.titleSmall)
    if (pair == null) {
        Text("—")
        return
    }
    Text(listOfNotNull(pair.style?.label, pair.family?.label).ifEmpty { listOf("—") }.joinToString(" · "))
    Text(t("Emparejamiento rítmico", "Beat match") + ": " +
        if (pair.beatMatched) t("Sí", "Yes") else t("No", "No"))
    Text(t("Pico de tempo previsto", "Target tempo peak") + ": " + speedText(pair.targetPeak))
    if (!planned) {
        Text(t("Pico de tempo aceptado", "Accepted tempo peak") + ": " + speedText(pair.acceptedPeak))
        Text(t("Drop", "Drop") + ": " + (pair.dropName?.let { dropLabel(it, spanish) } ?: "—"))
        Text(t("Instrumentos activos", "Active instruments") + ": " + (pair.instruments ?: "—"))
        Text(t("RMS / pico posmezcla (drop)", "Post-mix RMS / peak (drop)") + ": ${levelText(pair.dropRms)} / ${levelText(pair.dropPeak)}")
        Text(t("RMS / pico posmezcla (beat)", "Post-mix RMS / peak (beat)") + ": ${levelText(pair.beatRms)} / ${levelText(pair.beatPeak)}")
        Text(t("RMS música / efectos · pico máster", "Music / effects RMS · master peak") +
            ": ${levelText(pair.dryRms)} / ${levelText(pair.wetRms)} · ${levelText(pair.masterPeak)}")
    }
    pair.fallbackReason?.let { Text(reasonText(it, spanish)) }
}

private fun dropFamily(family: CrossmixDjDrops.Family, spanish: Boolean): String = when (family) {
    CrossmixDjDrops.Family.PARTY -> if (spanish) "Fiesta" else "Party"
    CrossmixDjDrops.Family.LATIN -> if (spanish) "Latino" else "Latin"
    CrossmixDjDrops.Family.CLUB -> "Club"
    CrossmixDjDrops.Family.CHILL -> "Chill"
    CrossmixDjDrops.Family.IDENTITY -> if (spanish) "Identidad" else "Identity"
}

private fun dropLabel(id: String, spanish: Boolean): String {
    val es = mapOf(
        "party_horn_up" to "Bocina ascendente", "party_crowd_swell" to "Multitud creciente",
        "party_stinger_double" to "Acento doble", "party_riser_pop" to "Subida pop", "party_celebration_hit" to "Golpe festivo",
        "latin_timbale_fill" to "Redoble de timbal", "latin_brass_stab" to "Acento de metales", "latin_clave_lift" to "Subida de clave",
        "latin_sabor_sweep" to "Barrido sabor", "latin_fiesta_burst" to "Explosión de fiesta",
        "club_sub_drop" to "Caída de subgraves", "club_laser_sweep" to "Barrido láser", "club_airhorn_triple" to "Bocina triple",
        "club_white_impact" to "Impacto de ruido blanco", "club_synth_riser" to "Subida sintética",
        "chill_warm_chime" to "Campanilla cálida", "chill_soft_wash" to "Ola suave", "chill_shimmer_pad" to "Colchón brillante",
        "chill_velvet_down" to "Descenso aterciopelado", "identity_qore_opening" to "Apertura QORE",
        "identity_qore_pulse" to "Pulso QORE", "identity_live_spark" to "Chispa en directo",
        "identity_session_chime" to "Campanilla de sesión", "identity_dj_signature" to "Firma DJ",
    )
    return if (spanish && id in es) es.getValue(id) else id.replace('_', ' ').replaceFirstChar { it.uppercase() }
}
