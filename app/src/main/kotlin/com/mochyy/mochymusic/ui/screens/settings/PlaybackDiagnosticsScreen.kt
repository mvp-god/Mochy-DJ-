package com.mochyy.mochymusic.ui.screens.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.TextButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.ui.component.SettingsGroup
import com.mochyy.mochymusic.ui.component.SettingsGroupStyle
import com.mochyy.mochymusic.ui.component.SettingsItem
import com.mochyy.mochymusic.ui.component.SubSettingsScaffold
import com.mochyy.mochymusic.backend.CatalogBackend
import com.mochyy.mochymusic.ui.theme.CircleShape
import com.mochyy.mochymusic.utils.PlaybackLogEntry
import com.mochyy.mochymusic.utils.PlaybackLogLevel
import com.mochyy.mochymusic.utils.PlaybackLogManager
import com.mochyy.mochymusic.utils.QoreDeviceDiagnostics
import com.mochyy.mochymusic.utils.QoreDiagnosticSnapshot
import com.mochyy.mochymusic.utils.QoreBugReport
import com.mochyy.mochymusic.utils.captureQoreBugReport
import com.mochyy.mochymusic.ui.launch.QoreLaunchTiming

/** newest entries first, capped so the scrolling column stays responsive */
private const val VISIBLE_ENTRIES = 200

@Composable
fun PlaybackDiagnosticsScreen(navController: NavController) {
    val context = LocalContext.current
    val logs by PlaybackLogManager.logs.collectAsStateWithLifecycle()

    val recent = remember(logs) { logs.asReversed().take(VISIBLE_ENTRIES) }

    val lastValidated = remember(logs) { logs.lastOrNull { it.message == "Stream validated" } }
    val hasPoToken = CatalogBackend.hasSessionToken
    val connection = com.mochyy.mochymusic.LocalPlayerConnection.current
    val scope = rememberCoroutineScope()
    var djMonitor by remember { mutableStateOf(false) }
    connection?.service?.let { service ->
        if (djMonitor) com.mochyy.mochymusic.ui.component.DjQoreMonitorDialog(service) { djMonitor = false }
    }
    var snapshot by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var lyraStatus by remember { mutableStateOf<String?>(null) }
    var measuring by remember { mutableStateOf(false) }
    var measurementFailed by remember { mutableStateOf(false) }
    var reportPreview by rememberSaveable { mutableStateOf<String?>(null) }
    var creatingReport by remember { mutableStateOf(false) }
    var savingReport by remember { mutableStateOf(false) }
    val documentPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val report = reportPreview
        if (uri == null || report == null) {
            savingReport = false
        } else {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val stream = context.contentResolver.openOutputStream(uri, "wt")
                            ?: throw java.io.IOException("Document unavailable")
                        stream.bufferedWriter().use { it.write(report) }
                    }
                    Toast.makeText(context, R.string.qore_bug_report_saved, Toast.LENGTH_SHORT).show()
                    reportPreview = null
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    Toast.makeText(context, R.string.qore_bug_report_save_failed, Toast.LENGTH_SHORT).show()
                } finally {
                    savingReport = false
                }
            }
        }
    }
    reportPreview?.let { report ->
        AlertDialog(
            title = { Text(stringResource(R.string.qore_bug_report_title)) },
            onDismissRequest = { if (!savingReport) reportPreview = null },
            text = {
                Column(Modifier.heightIn(max = 420.dp)) {
                    Text(stringResource(R.string.qore_bug_report_privacy), style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(12.dp))
                    SelectionContainer {
                        Text(report, Modifier.verticalScroll(rememberScrollState()), fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = !savingReport, onClick = {
                    savingReport = true
                    try {
                        documentPicker.launch("hiqore-bug-report.txt")
                    } catch (_: Exception) {
                        savingReport = false
                        Toast.makeText(context, R.string.qore_bug_report_save_failed, Toast.LENGTH_SHORT).show()
                    }
                }) { Text(stringResource(R.string.qore_bug_report_save)) }
            },
            dismissButton = {
                TextButton(enabled = !savingReport, onClick = { reportPreview = null }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }

    SubSettingsScaffold(
        title = stringResource(R.string.playback_diagnostics_title),
        onBack = { navController.navigateUp() },
    ) {
        Card(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            colors =
                CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text =
                        if (hasPoToken) {
                            stringResource(
                                R.string.playback_potoken_ready,
                            )
                        } else {
                            stringResource(R.string.playback_no_potoken)
                        },
                    style = MaterialTheme.typography.titleMedium,
                    color =
                        if (hasPoToken) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                )

                Spacer(Modifier.height(8.dp))

                DiagnosticsRow(stringResource(R.string.playback_last_stream), lastValidated?.details ?: "—")
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.qore_diag_title), style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(R.string.qore_diag_scope),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(enabled = !measuring && !creatingReport, onClick = {
                    measuring = true
                    measurementFailed = false
                    snapshot = emptyList()
                    lyraStatus = null
                    scope.launch {
                        try {
                            val measured = QoreDeviceDiagnostics.capture(context)
                            val stream = connection?.let { it.service.inspectorOf(it.player)?.details?.value }
                            val work = com.mochyy.mochymusic.playback.queues.PlaybackWorkBudget.current(context)
                            val fm = com.mochyy.mochymusic.playback.dj.DjVoice.prefs(context)
                            val cache = withContext(Dispatchers.IO) {
                                com.mochyy.mochymusic.playback.dj.DjVoice.cacheStats(context)
                            }
                            val unavailable = context.getString(R.string.qore_diag_unavailable)
                            val startup = QoreLaunchTiming.firstFrameMs
                            val energy = if (work.extraPrefetch) R.string.qore_diag_normal else R.string.qore_diag_limited
                            lyraStatus = fm.getString("automaticStatus", unavailable) ?: unavailable
                            snapshot = diagnosticRows(context, measured) + listOf(
                                context.getString(R.string.qore_diag_startup) to
                                    (startup?.let { context.getString(R.string.qore_diag_ms, it) } ?: unavailable),
                                context.getString(R.string.qore_diag_work) to context.getString(energy),
                                context.getString(R.string.qore_diag_scan_interval) to
                                    context.getString(R.string.qore_diag_ms, work.scanIntervalMs),
                                context.getString(R.string.qore_diag_parallel_searches) to work.parallelSearches.toString(),
                                context.getString(R.string.qore_diag_studio_searches) to work.studioSearches.toString(),
                                context.getString(R.string.qore_diag_metadata) to diagnosticOnOff(context, work.metadataReserve),
                                context.getString(R.string.qore_diag_source_rate) to (stream?.sampleRate?.toString() ?: unavailable),
                                context.getString(R.string.qore_diag_sink_rate) to (stream?.outputSampleRate?.toString() ?: unavailable),
                                context.getString(R.string.qore_diag_underruns) to (stream?.underruns?.toString() ?: unavailable),
                                context.getString(R.string.qore_diag_cache) to
                                    context.getString(R.string.qore_diag_cache_value, cache.first, cache.second / 1_048_576.0),
                            )
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (_: Exception) {
                            measurementFailed = true
                        } finally {
                            measuring = false
                        }
                    }
                }) {
                    Text(stringResource(if (measuring) R.string.qore_diag_measuring else R.string.qore_diag_measure))
                }
                if (measurementFailed) {
                    Text(stringResource(R.string.qore_diag_failed), color = MaterialTheme.colorScheme.error)
                }
                snapshot.forEach { (name, value) -> DiagnosticsRow(name, value) }
                lyraStatus?.let { DiagnosticsRow("Lyra FM", it) }
                if (snapshot.isNotEmpty()) {
                    TextButton(onClick = {
                        // The free-form Lyra status stays on screen and is never copied.
                        val report = snapshot.joinToString("\n") { (name, value) -> "$name: $value" }
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        clipboard?.setPrimaryClip(ClipData.newPlainText("Qore Diagnostics", report))
                        Toast.makeText(context, context.getString(R.string.qore_diag_copied), Toast.LENGTH_SHORT).show()
                    }) { Text(stringResource(R.string.qore_diag_copy)) }
                }
                Spacer(Modifier.height(8.dp))
                if (connection != null) {
                    TextButton(onClick = { djMonitor = true }) { Text(stringResource(R.string.qore_dj_monitor_title)) }
                }
                Text(stringResource(R.string.qore_bug_report_title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.qore_bug_report_privacy), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(enabled = !creatingReport && !measuring && !savingReport, onClick = {
                    creatingReport = true
                    scope.launch {
                        try {
                            val measured = QoreDeviceDiagnostics.capture(context, requestedMs = 10_000L)
                            val stream = connection?.let { it.service.inspectorOf(it.player)?.details?.value }
                            reportPreview = captureQoreBugReport(
                                context, measured, stream, connection?.service?.performancePreloadSummary(),
                                connection?.service?.djQoreMonitor(),
                            )
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (_: Exception) {
                            Toast.makeText(context, R.string.qore_bug_report_capture_failed, Toast.LENGTH_SHORT).show()
                        } finally {
                            creatingReport = false
                        }
                    }
                }) { Text(stringResource(if (creatingReport) R.string.qore_diag_measuring else R.string.qore_bug_report_preview)) }
            }
        }

        SettingsGroup(
            style = SettingsGroupStyle.Grouped,
            items =
                listOf(
                    SettingsItem(
                        title = { Text(stringResource(R.string.qore_bug_report_copy_summary)) },
                        icon = painterResource(R.drawable.key),
                        iconShape = CircleShape,
                        onClick = {
                            copyLogs(context, logs)
                            Toast.makeText(context, context.getString(R.string.playback_logs_copied_toast), Toast.LENGTH_SHORT).show()
                        },
                    ),
                    SettingsItem(
                        title = { Text(stringResource(R.string.playback_clear_logs_title)) },
                        icon = painterResource(R.drawable.delete),
                        iconShape = CircleShape,
                        onClick = { PlaybackLogManager.clearLogs() },
                    ),
                ),
        )

        if (recent.isEmpty()) {
            Text(
                text = stringResource(R.string.playback_logs_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
            )
        }

        recent.forEach { entry ->
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 4.dp),
            ) {
                Text(
                    text = "${entry.timestamp}  ${entry.message}",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = entry.level.tint(),
                )
                entry.details?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        Spacer(Modifier.height(24.dp))
    }
}

private fun diagnosticOnOff(context: Context, value: Boolean?): String = context.getString(
    when (value) {
        true -> R.string.qore_diag_on
        false -> R.string.qore_diag_off
        null -> R.string.qore_diag_unavailable
    }
)

private fun diagnosticRows(context: Context, measured: QoreDiagnosticSnapshot): List<Pair<String, String>> {
    val unavailable = context.getString(R.string.qore_diag_unavailable)
    val thermal = when (measured.thermalStatus) {
        0 -> R.string.qore_diag_thermal_none
        1 -> R.string.qore_diag_thermal_light
        2 -> R.string.qore_diag_thermal_moderate
        3 -> R.string.qore_diag_thermal_severe
        4 -> R.string.qore_diag_thermal_critical
        5 -> R.string.qore_diag_thermal_emergency
        6 -> R.string.qore_diag_thermal_shutdown
        else -> R.string.qore_diag_unavailable
    }
    return listOf(
        context.getString(R.string.qore_diag_sample) to context.getString(R.string.qore_diag_ms, measured.sampleMs),
        context.getString(R.string.qore_diag_cpu) to
            (measured.mainProcessCpuPercent?.let { context.getString(R.string.qore_diag_cpu_value, it) } ?: unavailable),
        context.getString(R.string.qore_diag_pss) to
            (measured.mainProcessPssKiB?.let { context.getString(R.string.qore_diag_mib, it / 1024.0) } ?: unavailable),
        context.getString(R.string.qore_diag_ram) to
            (measured.availableRamBytes?.let { context.getString(R.string.qore_diag_mib, it / 1_048_576.0) } ?: unavailable),
        context.getString(R.string.qore_diag_low_memory) to diagnosticOnOff(context, measured.lowMemory),
        context.getString(R.string.qore_diag_thermal) to context.getString(thermal),
        context.getString(R.string.qore_diag_saver) to diagnosticOnOff(context, measured.powerSaver),
        context.getString(R.string.qore_diag_battery) to
            (measured.batteryPercent?.let { context.getString(R.string.qore_diag_battery_value, it) } ?: unavailable),
        context.getString(R.string.qore_diag_battery_temperature) to
            (measured.batteryCelsius?.let { context.getString(R.string.qore_diag_temp_value, it) } ?: unavailable),
        context.getString(R.string.qore_diag_battery_current) to
            (measured.batteryCurrentMa?.let { context.getString(R.string.qore_diag_current_value, it) } ?: unavailable),
    )
}

@Composable
private fun PlaybackLogLevel.tint(): Color =
    when (this) {
        PlaybackLogLevel.ERROR -> MaterialTheme.colorScheme.error
        PlaybackLogLevel.WARNING -> MaterialTheme.colorScheme.tertiary
        PlaybackLogLevel.INFO -> MaterialTheme.colorScheme.primary
        PlaybackLogLevel.BOT -> MaterialTheme.colorScheme.secondary
        PlaybackLogLevel.DEBUG -> MaterialTheme.colorScheme.onSurfaceVariant
    }

@Composable
private fun DiagnosticsRow(
    label: String,
    value: String,
) {
    Column(modifier = Modifier.padding(vertical = 4.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = FontFamily.Monospace,
        )
    }
}

private fun copyLogs(
    context: Context,
    logs: List<PlaybackLogEntry>,
) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.setPrimaryClip(ClipData.newPlainText("HiQore event summary", QoreBugReport.logSummary(logs)))
}
