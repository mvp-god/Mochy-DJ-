package com.mochyy.mochymusic.ui.menu

import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.mochyy.mochymusic.LocalPlayerConnection
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.models.MediaMetadata
import com.mochyy.mochymusic.ui.component.Material3MenuGroup
import com.mochyy.mochymusic.ui.component.Material3MenuItemData

/** The same persistent local preference store used by the queue. */
@Composable
internal fun RecommendationFeedbackMenu(metadata: MediaMetadata, onDismiss: () -> Unit) {
    val connection = LocalPlayerConnection.current ?: return
    Material3MenuGroup(
        items = buildList {
            add(Material3MenuItemData(
                title = { Text(stringResource(R.string.mochi_reject_song)) },
                icon = { Icon(painterResource(R.drawable.thumb_down), contentDescription = null) },
                onClick = { onDismiss(); connection.rejectRecommendedSong(metadata) }
            ))
            metadata.artists.filter { it.name.isNotBlank() }.distinct().forEach { artist ->
                add(Material3MenuItemData(
                    title = { Text(stringResource(R.string.mochi_reject_artist, artist.name)) },
                    icon = { Icon(painterResource(R.drawable.thumb_down), contentDescription = null) },
                    onClick = { onDismiss(); connection.rejectRecommendedArtist(artist) }
                ))
            }
        }
    )
}
