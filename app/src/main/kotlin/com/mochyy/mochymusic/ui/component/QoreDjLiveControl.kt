package com.mochyy.mochymusic.ui.component

import androidx.compose.foundation.combinedClickable
import androidx.compose.runtime.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import com.mochyy.mochymusic.playback.MusicService
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import com.mochyy.mochymusic.ui.theme.QoreGlassArea
import com.mochyy.mochymusic.ui.theme.qoreNestedGlassWell

@Composable
internal fun QoreDjLivePill(
    service: MusicService,
    modifier: Modifier = Modifier,
) {
    val status by service.djLive.collectAsState()
    val active = status.enabled && !status.waiting
    val blockedReason = status.reason
    var monitor by remember { mutableStateOf(false) }
    if (monitor) {
        var report by remember { mutableStateOf(service.liveMonitor()) }
        var pending by remember { mutableStateOf(service.mixNowPending()) }
        LaunchedEffect(service) {
            while (true) {
                report = service.liveMonitor()
                pending = service.mixNowPending()
                kotlinx.coroutines.delay(400)
            }
        }
        AlertDialog(
            onDismissRequest = { monitor = false },
            title = { Text(stringResource(R.string.qore_dj_live_label)) },
            text = {
                androidx.compose.foundation.layout.Column {
                    Text(blockedReason ?: report)
                    val family = service.liveFamily()
                    if (family != null) Row {
                        TextButton(onClick = { service.voteLive(family, true) }) { Text("+") }
                        TextButton(onClick = { service.voteLive(family, false) }) { Text("−") }
                        TextButton(onClick = { service.voteLive(null, null) }) {
                            Text(stringResource(R.string.qore_dj_taste_reset))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = active, onClick = { service.mixNow() }) {
                    Text(stringResource(if (pending) android.R.string.cancel else R.string.qore_dj_mix_now))
                }
            },
        )
    }
    val description = when {
        blockedReason != null -> blockedReason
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
