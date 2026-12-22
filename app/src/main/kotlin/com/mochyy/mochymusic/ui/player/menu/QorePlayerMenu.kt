package com.mochyy.mochymusic.ui.player.menu

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.ui.theme.LocalQoreAppearance
import com.mochyy.mochymusic.ui.theme.QoreSignatureTokens
import com.mochyy.mochymusic.ui.theme.qoreGlassSurface

/**
 * Acciones rápidas del reproductor conectadas en producción desde [PlayerActionMenu].
 * Corrección C04: sin bandera muerta useQoreVisualMenu=false; activo por defecto preservando
 * todas las acciones de Mochy Music con la identidad visual HiQore Signature.
 */
@Immutable
data class QorePlayerQuickDeckState(
    val backdropLabel: String,
    val videoQualityLabel: String,
    val smartCanvasEnabled: Boolean,
    val hasVideoSource: Boolean,
    val outputDeviceLabel: String,
    val syncWithTrack: Boolean,
)

object QorePlayerMenuPolicy {
    val requiredActionIds: Set<String> = setOf(
        "backdrop_mode",
        "wrong_video",
        "video_quality",
        "smart_canvas",
        "output_devices",
        "volume_speed",
    )

    fun activeByDefault(): Boolean = true
}

@Composable
fun QorePlayerQuickDeck(
    state: QorePlayerQuickDeckState,
    onSelectBackdrop: () -> Unit,
    onWrongVideo: () -> Unit,
    onVideoQuality: () -> Unit,
    onOpenSmartCanvas: () -> Unit,
    onOutputDevices: () -> Unit,
    onPlaybackSpeed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val appearance = LocalQoreAppearance.current
    val accent = QoreSignatureTokens.resolvedPrimaryAccent(appearance)
    val lime = QoreSignatureTokens.resolvedSecondaryAccent(appearance)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .qoreGlassSurface(RoundedCornerShape(22.dp), QoreSignatureTokens.Obsidian.copy(alpha = 0.86f))
            .border(1.dp, accent.copy(alpha = 0.24f), RoundedCornerShape(22.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.qore_player_deck_title),
                color = QoreSignatureTokens.Pearl,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = if (state.smartCanvasEnabled) {
                    if (state.syncWithTrack) stringResource(R.string.qore_smart_canvas_sync_short)
                    else stringResource(R.string.qore_smart_canvas_independent_short)
                } else {
                    stringResource(R.string.qore_smart_canvas_off_short)
                },
                color = if (state.smartCanvasEnabled) lime else QoreSignatureTokens.Pearl.copy(alpha = 0.55f),
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            QoreDeckChip(
                label = stringResource(R.string.qore_player_action_backdrop),
                value = state.backdropLabel,
                iconRes = R.drawable.ic_qore_smart_canvas,
                accent = accent,
                onClick = onSelectBackdrop,
                modifier = Modifier.weight(1f),
            )
            QoreDeckChip(
                label = stringResource(R.string.qore_player_action_quality),
                value = state.videoQualityLabel,
                iconRes = R.drawable.ic_qore_cat_appearance,
                accent = accent,
                onClick = onVideoQuality,
                modifier = Modifier.weight(1f),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            QoreDeckChip(
                label = stringResource(R.string.qore_player_action_wrong_video),
                value = if (state.hasVideoSource) stringResource(R.string.qore_player_action_replace)
                else stringResource(R.string.qore_player_action_pick),
                iconRes = R.drawable.ic_qore_cat_library,
                accent = lime,
                onClick = onWrongVideo,
                modifier = Modifier.weight(1f),
            )
            QoreDeckChip(
                label = stringResource(R.string.qore_player_action_output),
                value = state.outputDeviceLabel,
                iconRes = R.drawable.ic_qore_cat_audio,
                accent = accent,
                onClick = onOutputDevices,
                modifier = Modifier.weight(1f),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            QoreDeckChip(
                label = stringResource(R.string.qore_player_action_smart_canvas),
                value = stringResource(R.string.qore_player_action_configure),
                iconRes = R.drawable.ic_qore_cat_performance,
                accent = lime,
                onClick = onOpenSmartCanvas,
                modifier = Modifier.weight(1f),
            )
            QoreDeckChip(
                label = stringResource(R.string.qore_player_action_speed_volume),
                value = stringResource(R.string.qore_player_action_adjust),
                iconRes = R.drawable.ic_qore_cat_stats,
                accent = accent,
                onClick = onPlaybackSpeed,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun QoreDeckChip(
    label: String,
    value: String,
    iconRes: Int,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(QoreSignatureTokens.Forest.copy(alpha = 0.34f))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                color = QoreSignatureTokens.Pearl,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = value,
                color = QoreSignatureTokens.Pearl.copy(alpha = 0.65f),
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
