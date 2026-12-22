package com.mochyy.mochymusic.ui.screens.settings.smartcanvas

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.ui.component.AppSwitch
import com.mochyy.mochymusic.ui.player.video.QoreSmartCanvasCache
import com.mochyy.mochymusic.ui.player.video.QoreSmartCanvasConfig
import com.mochyy.mochymusic.ui.player.video.QoreSmartCanvasDurationMode
import com.mochyy.mochymusic.ui.player.video.QoreSmartCanvasPreferences
import com.mochyy.mochymusic.ui.player.video.QoreSmartCanvasQualityMode
import com.mochyy.mochymusic.ui.theme.LocalQoreAppearance
import com.mochyy.mochymusic.ui.theme.QoreSignatureTokens
import com.mochyy.mochymusic.ui.theme.qoreGlassSurface

@Immutable
data class QoreSmartCanvasUiState(
    val config: QoreSmartCanvasConfig = QoreSmartCanvasConfig(),
    val cacheUsedBytes: Long = 0L,
    val effectiveQualityLines: Int = 720,
    val activeSourceCacheable: Boolean = false,
) {
    val formattedCacheUsed: String get() = QoreSmartCanvasCache.formatBytes(cacheUsedBytes)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QoreSmartCanvasControlPanel(
    state: QoreSmartCanvasUiState,
    onToggleEnabled: (Boolean) -> Unit,
    onSelectDuration: (QoreSmartCanvasDurationMode) -> Unit,
    onSelectQuality: (QoreSmartCanvasQualityMode) -> Unit,
    onToggleSync: (Boolean) -> Unit,
    onToggleAutoOptimize: (Boolean) -> Unit,
    onSelectCacheLimit: (Int) -> Unit,
    onClearCache: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val appearance = LocalQoreAppearance.current
    val accent = QoreSignatureTokens.resolvedPrimaryAccent(appearance)
    val lime = QoreSignatureTokens.resolvedSecondaryAccent(appearance)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Master toggle
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .qoreGlassSurface(RoundedCornerShape(22.dp), QoreSignatureTokens.Obsidian.copy(alpha = 0.86f))
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = stringResource(R.string.qore_smart_canvas_enable),
                    color = QoreSignatureTokens.Pearl,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = stringResource(R.string.qore_smart_canvas_subtitle),
                    color = QoreSignatureTokens.Pearl.copy(alpha = 0.65f),
                    fontSize = 12.sp,
                )
            }
            AppSwitch(checked = state.config.enabled, onCheckedChange = onToggleEnabled)
        }

        // Loop duration chips
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .qoreGlassSurface(RoundedCornerShape(22.dp), QoreSignatureTokens.Obsidian.copy(alpha = 0.86f))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.qore_smart_canvas_duration_title),
                color = QoreSignatureTokens.Pearl,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                QoreSmartCanvasDurationMode.entries.forEach { mode ->
                    val selected = state.config.durationMode == mode
                    QoreSelectablePill(
                        label = durationLabel(mode),
                        selected = selected,
                        accent = accent,
                        onClick = { onSelectDuration(mode) },
                    )
                }
            }
        }

        // Quality cap chips
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .qoreGlassSurface(RoundedCornerShape(22.dp), QoreSignatureTokens.Obsidian.copy(alpha = 0.86f))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.qore_smart_canvas_quality_title),
                color = QoreSignatureTokens.Pearl,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                QoreSmartCanvasQualityMode.entries.forEach { mode ->
                    QoreSelectablePill(
                        label = if (mode == QoreSmartCanvasQualityMode.AUTO) {
                            "${stringResource(R.string.qore_smart_canvas_mode_auto)} (${state.effectiveQualityLines}p)"
                        } else {
                            mode.storedValue
                        },
                        selected = state.config.qualityMode == mode,
                        accent = lime,
                        onClick = { onSelectQuality(mode) },
                    )
                }
            }
        }

        // Sync & Thermal toggles
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .qoreGlassSurface(RoundedCornerShape(22.dp), QoreSignatureTokens.Obsidian.copy(alpha = 0.86f))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = stringResource(R.string.qore_smart_canvas_sync_title),
                        color = QoreSignatureTokens.Pearl,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.qore_smart_canvas_sync_desc),
                        color = QoreSignatureTokens.Pearl.copy(alpha = 0.65f),
                        fontSize = 12.sp,
                    )
                }
                AppSwitch(checked = state.config.syncWithTrack, onCheckedChange = onToggleSync)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = stringResource(R.string.qore_smart_canvas_auto_opt_title),
                        color = QoreSignatureTokens.Pearl,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.qore_smart_canvas_auto_opt_desc),
                        color = QoreSignatureTokens.Pearl.copy(alpha = 0.65f),
                        fontSize = 12.sp,
                    )
                }
                AppSwitch(checked = state.config.autoOptimize, onCheckedChange = onToggleAutoOptimize)
            }
        }

        // Dedicated Cache Panel
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .qoreGlassSurface(RoundedCornerShape(22.dp), QoreSignatureTokens.Obsidian.copy(alpha = 0.86f))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.qore_smart_canvas_cache_title),
                color = QoreSignatureTokens.Pearl,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(
                    R.string.qore_smart_canvas_cache_usage,
                    state.formattedCacheUsed,
                    state.config.cacheLimitMiB,
                ),
                color = accent,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                QoreSmartCanvasPreferences.AllowedCacheLimitsMiB.forEach { limit ->
                    QoreSelectablePill(
                        label = "$limit MiB",
                        selected = state.config.cacheLimitMiB == limit,
                        accent = accent,
                        onClick = { onSelectCacheLimit(limit) },
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.qore_smart_canvas_cache_notice),
                color = QoreSignatureTokens.Pearl.copy(alpha = 0.64f),
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = stringResource(R.string.qore_smart_canvas_cache_clear),
                color = lime,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(QoreSignatureTokens.Forest.copy(alpha = 0.45f))
                    .clickable(onClick = onClearCache)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            )
        }
    }
}

@Composable
private fun durationLabel(mode: QoreSmartCanvasDurationMode): String = when (mode) {
    QoreSmartCanvasDurationMode.AUTO -> stringResource(R.string.qore_smart_canvas_mode_auto)
    QoreSmartCanvasDurationMode.LOOP_10 -> stringResource(R.string.qore_smart_canvas_mode_10s)
    QoreSmartCanvasDurationMode.LOOP_15 -> stringResource(R.string.qore_smart_canvas_mode_15s)
    QoreSmartCanvasDurationMode.LOOP_30 -> stringResource(R.string.qore_smart_canvas_mode_30s)
    QoreSmartCanvasDurationMode.LOOP_60 -> stringResource(R.string.qore_smart_canvas_mode_60s)
    QoreSmartCanvasDurationMode.FULL -> stringResource(R.string.qore_smart_canvas_mode_full)
}

@Composable
private fun QoreSelectablePill(
    label: String,
    selected: Boolean,
    accent: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit,
) {
    Text(
        text = label,
        color = if (selected) QoreSignatureTokens.Obsidian else QoreSignatureTokens.Pearl,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) accent else QoreSignatureTokens.Forest.copy(alpha = 0.35f))
            .border(1.dp, if (selected) accent else QoreSignatureTokens.Pearl.copy(alpha = 0.14f), RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    )
}
