package com.mochyy.mochymusic.ui.screens.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.ui.theme.LocalQoreAppearance
import com.mochyy.mochymusic.ui.theme.QoreSignatureTokens
import com.mochyy.mochymusic.ui.theme.qoreGlassSurface
import com.mochyy.mochymusic.viewmodels.ListenTotal
import com.mochyy.mochymusic.viewmodels.UserProfileViewModel

/**
 * Modelo derivado exclusivamente de datos reales de [UserProfileViewModel].
 * Corrección C07: elimina cualquier métrica simulada o de ejemplo.
 */
@Immutable
data class QoreRealProfileSummary(
    val totalSongsPlayed: Int,
    val totalMinutesPlayed: Long,
    val likedSongsCount: Int,
    val playlistsCount: Int,
    val topArtistsCount: Int,
    val hasHistory: Boolean,
)

object QoreProfileSummaryMapper {
    fun fromRealData(
        listens: List<ListenTotal>?,
        likedCount: Int,
        playlistsCount: Int,
        topArtistsCount: Int,
    ): QoreRealProfileSummary {
        val allTime = listens?.firstOrNull()
        val songs = allTime?.songs ?: 0
        val minutes = (allTime?.playTimeMs ?: 0L) / 60_000L
        return QoreRealProfileSummary(
            totalSongsPlayed = songs,
            totalMinutesPlayed = minutes,
            likedSongsCount = likedCount.coerceAtLeast(0),
            playlistsCount = playlistsCount.coerceAtLeast(0),
            topArtistsCount = topArtistsCount.coerceAtLeast(0),
            hasHistory = songs > 0 || minutes > 0L || likedCount > 0 || playlistsCount > 0,
        )
    }
}

@Composable
fun QoreProfileRecapBanner(
    viewModel: UserProfileViewModel,
    onOpenStats: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val listens by viewModel.listens.collectAsState()
    val likedCount by viewModel.likedCount.collectAsState()
    val playlists by viewModel.playlists.collectAsState()
    val topArtists by viewModel.topArtists.collectAsState()

    val summary = remember(listens, likedCount, playlists, topArtists) {
        QoreProfileSummaryMapper.fromRealData(
            listens = listens,
            likedCount = likedCount,
            playlistsCount = playlists?.size ?: 0,
            topArtistsCount = topArtists?.size ?: 0,
        )
    }

    val appearance = LocalQoreAppearance.current
    val accent = QoreSignatureTokens.resolvedPrimaryAccent(appearance)
    val lime = QoreSignatureTokens.resolvedSecondaryAccent(appearance)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .qoreGlassSurface(RoundedCornerShape(22.dp), QoreSignatureTokens.Obsidian.copy(alpha = 0.85f))
            .border(1.dp, accent.copy(alpha = 0.28f), RoundedCornerShape(22.dp))
            .clickable(onClick = onOpenStats)
            .padding(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.qore_profile_recap_title),
                color = QoreSignatureTokens.Pearl,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = stringResource(R.string.qore_profile_recap_open),
                color = lime,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.height(10.dp))
        if (!summary.hasHistory) {
            Text(
                text = stringResource(R.string.qore_profile_recap_empty),
                color = QoreSignatureTokens.Pearl.copy(alpha = 0.65f),
                fontSize = 13.sp,
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                QoreMetricPill(
                    value = "${summary.totalMinutesPlayed}",
                    label = stringResource(R.string.qore_profile_metric_minutes),
                    accent = accent,
                )
                QoreMetricPill(
                    value = "${summary.totalSongsPlayed}",
                    label = stringResource(R.string.qore_profile_metric_tracks),
                    accent = lime,
                )
                QoreMetricPill(
                    value = "${summary.likedSongsCount}",
                    label = stringResource(R.string.qore_profile_metric_liked),
                    accent = accent,
                )
                QoreMetricPill(
                    value = "${summary.playlistsCount}",
                    label = stringResource(R.string.qore_profile_metric_playlists),
                    accent = QoreSignatureTokens.Pearl,
                )
            }
        }
    }
}

@Composable
private fun QoreMetricPill(
    value: String,
    label: String,
    accent: androidx.compose.ui.graphics.Color,
) {
    Column(
        horizontalAlignment = Alignment.Start,
        modifier = Modifier
            .background(QoreSignatureTokens.Forest.copy(alpha = 0.32f), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Text(text = value, color = accent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Text(text = label, color = QoreSignatureTokens.Pearl.copy(alpha = 0.68f), fontSize = 11.sp)
    }
}
