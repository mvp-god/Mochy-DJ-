// HiQore Local — native dashboard and on-device browsing. It uses the existing shelf,
// file grants, metadata, and finite playback queues; no scanner/player of its own.
package com.mochyy.mochymusic.ui.screens.library

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.db.entities.Song
import com.mochyy.mochymusic.importer.LocalFolders
import com.mochyy.mochymusic.ui.screens.search.SearchColors
import com.mochyy.mochymusic.ui.screens.search.SearchHorizontalPadding
import com.mochyy.mochymusic.ui.theme.RoundedCornerShape
import com.mochyy.mochymusic.ui.theme.qoreGlassSurface
import com.mochyy.mochymusic.utils.makeTimeString
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.Locale
import kotlin.random.Random

/** These are internal Local pages inside the existing library tab, not a second service. */
internal enum class QoreLocalPage { Overview, Songs, Folders, FolderSongs }

@Immutable
internal data class QoreLocalFolder(
    val key: String,
    val title: String?,
    val ordinal: Int,
    val songs: List<Song>,
    val ungrouped: Boolean = false,
)

/** Display names only from a granted storage provider. Never turn opaque document IDs into paths. */
private fun folderName(context: Context, tree: Uri): String? = runCatching {
    val document = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
    context.contentResolver.query(
        document, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null,
    )?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0)?.takeIf { it.isNotBlank() } else null
    }
}.getOrNull()

/** Read only the existing persisted grants. MediaStore/picked files with no tree stay ungrouped. */
private fun localFolderRows(context: Context, files: List<Song>): List<QoreLocalFolder> {
    val trees = LocalFolders.read(context).mapNotNull { uri ->
        LocalFolders.treeKey(uri)?.let { key -> key to uri }
    }.distinctBy { it.first }
    val members = files.groupBy { song ->
        song.song.localUri?.let { LocalFolders.treeKey(Uri.parse(it)) }
    }
    val knownKeys = trees.mapTo(HashSet()) { it.first }
    val result = trees.mapIndexed { index, (key, tree) ->
        QoreLocalFolder(key, folderName(context, tree), index + 1, members[key].orEmpty())
    }.toMutableList()
    // A song from the phone-wide scanner or a single document has no guaranteed folder grant.
    // Show it honestly under ungrouped files instead of guessing a filesystem location.
    val ungrouped = members.filterKeys { key -> key == null || key !in knownKeys }.values.flatten()
    if (ungrouped.isNotEmpty()) {
        result += QoreLocalFolder("__hiqore_ungrouped__", null, 0, ungrouped, ungrouped = true)
    }
    return result
}

@Composable
internal fun rememberQoreLocalFolders(files: List<Song>, revision: Int, importing: Boolean): List<QoreLocalFolder>? {
    val context = LocalContext.current.applicationContext
    val rows by produceState<List<QoreLocalFolder>?>(null, files, revision, importing) {
        value = withContext(Dispatchers.IO) { localFolderRows(context, files) }
    }
    return rows
}

@Composable
internal fun QoreLocalFolder.displayTitle(): String = when {
    ungrouped -> stringResource(R.string.hiqore_local_ungrouped)
    title != null -> title
    else -> stringResource(R.string.hiqore_local_folder_number, ordinal)
}

/** A finite, deterministic local mix for the day; no provider calls or history mutation. */
internal object QoreLocalPolicy {
    fun <T> dailyMix(items: List<T>, epochDay: Long, limit: Int = 50): List<T> =
        items.shuffled(Random(epochDay)).take(limit.coerceAtLeast(0))

    fun <T> mostPlayed(items: List<T>, playTime: (T) -> Long, limit: Int = 50): List<T> =
        items.filter { playTime(it) > 0L }.sortedByDescending(playTime).take(limit.coerceAtLeast(0))
}

@Immutable
private data class LocalMix(
    @StringRes val title: Int,
    @DrawableRes val icon: Int,
    val songs: List<Song>,
)

internal fun LazyListScope.libraryLocalTab(
    data: ShelfTabData,
    folders: List<QoreLocalFolder>?,
    hasStorageAccess: Boolean,
    scanning: Boolean,
    importing: Boolean,
    canPlay: Boolean,
    onImport: () -> Unit,
    onScan: () -> Unit,
    onAddFolder: () -> Unit,
    onRescan: () -> Unit,
    onManage: () -> Unit,
    onSongs: () -> Unit,
    onFolders: () -> Unit,
    onPlay: (String, List<Song>, Int) -> Unit,
    navController: NavController,
) {
    item(key = "local_overview") {
        val allTitle = stringResource(R.string.hiqore_local_all_tracks)
        LocalSurface(modifier = Modifier.padding(horizontal = SearchHorizontalPadding)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.hiqore_local_offline),
                        color = SearchColors.Secondary,
                        fontSize = 13.sp, fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = data.songs.size.toString(),
                        fontSize = 46.sp, lineHeight = 52.sp,
                        color = SearchColors.Primary, fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = pluralStringResource(R.plurals.n_song, data.songs.size, data.songs.size),
                        color = SearchColors.Primary, fontSize = 16.sp,
                    )
                }
                val art = data.songs.firstNotNullOfOrNull { it.thumbnailUrl }
                LibraryGridArtwork(
                    url = art, corner = 20.dp, modifier = Modifier.size(94.dp),
                )
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = stringResource(
                    R.string.hiqore_local_source_counts, data.files.size,
                    (data.songs.size - data.files.size).coerceAtLeast(0),
                ),
                color = SearchColors.Secondary, fontSize = 13.sp,
            )
            if (data.songs.isNotEmpty() && canPlay) {
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LocalAction(
                        R.drawable.play, stringResource(R.string.hiqore_local_play),
                        modifier = Modifier.weight(1f),
                        onClick = { onPlay(allTitle, data.songs, 0) },
                    )
                    LocalAction(
                        R.drawable.shuffle, stringResource(R.string.hiqore_local_shuffle),
                        modifier = Modifier.weight(1f),
                        onClick = { onPlay(allTitle, data.songs.shuffled(), 0) },
                    )
                }
            }
        }
    }

    item(key = "local_import_actions") {
        Spacer(Modifier.height(12.dp))
        LocalSurface(modifier = Modifier.padding(horizontal = SearchHorizontalPadding)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.hiqore_local_add_music),
                    color = SearchColors.Primary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    when {
                        scanning -> stringResource(R.string.hiqore_local_scanning)
                        importing -> stringResource(R.string.hiqore_local_importing)
                        else -> stringResource(R.string.hiqore_local_scan_ready)
                    },
                    color = SearchColors.Secondary, fontSize = 12.sp,
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LocalAction(R.drawable.library_add, stringResource(R.string.hiqore_local_import_files), Modifier.weight(1f), onImport)
                LocalAction(
                    R.drawable.storage,
                    stringResource(if (hasStorageAccess) R.string.hiqore_local_scan else R.string.hiqore_local_scan_access),
                    Modifier.weight(1f), onScan,
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LocalAction(R.drawable.library_music, stringResource(R.string.hiqore_local_add_folder), Modifier.weight(1f), onAddFolder)
                LocalAction(R.drawable.refresh, stringResource(R.string.hiqore_local_rescan), Modifier.weight(1f), onRescan)
            }
        }
    }

    if (data.songs.isEmpty()) {
        item(key = "local_empty") {
            LibraryEmptyState(text = stringResource(R.string.hiqore_local_empty))
        }
    } else {
        item(key = "local_mix_section") {
            val day = LocalDate.now().toEpochDay()
            val mixes = remember(data.songs, day) {
                listOf(
                    LocalMix(R.string.hiqore_local_daily_mix, R.drawable.shuffle, QoreLocalPolicy.dailyMix(data.songs, day)),
                    LocalMix(R.string.hiqore_local_most_played, R.drawable.history,
                        QoreLocalPolicy.mostPlayed(data.songs, { it.song.totalPlayTime })),
                    LocalMix(R.string.hiqore_local_recent_mix, R.drawable.music_note, data.songs.take(50)),
                ).filter { it.songs.isNotEmpty() }
            }
            Spacer(Modifier.height(22.dp))
            LibrarySectionTitle(stringResource(R.string.hiqore_local_mixes))
            Spacer(Modifier.height(10.dp))
            Column(
                modifier = Modifier.padding(horizontal = SearchHorizontalPadding),
                verticalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                mixes.forEach { mix ->
                    val title = stringResource(mix.title)
                    LocalMixRow(
                        title = title, icon = mix.icon, songs = mix.songs,
                        canPlay = canPlay,
                        onClick = { onPlay(title, mix.songs, 0) },
                    )
                }
            }
        }
    }

    item(key = "local_categories") {
        Spacer(Modifier.height(22.dp))
        LibrarySectionTitle(stringResource(R.string.hiqore_local_explore))
        Spacer(Modifier.height(10.dp))
        Column(
            modifier = Modifier.padding(horizontal = SearchHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LocalCategory(R.drawable.music_note, stringResource(R.string.songs), data.songs.size, Modifier.weight(1f), onSongs)
                LocalCategory(R.drawable.album, stringResource(R.string.albums), data.albums.size, Modifier.weight(1f)) {
                    navController.navigate("library/local/albums")
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LocalCategory(R.drawable.artist, stringResource(R.string.artists), data.artists.size, Modifier.weight(1f)) {
                    navController.navigate("library/local/artists")
                }
                LocalCategory(R.drawable.storage, stringResource(R.string.hiqore_local_folders),
                    folders?.count { !it.ungrouped }, Modifier.weight(1f), onFolders)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LocalCategory(R.drawable.queue_music, stringResource(R.string.playlists), data.playlists.size, Modifier.weight(1f)) {
                    navController.navigate("library/local/playlists")
                }
                LocalCategory(R.drawable.favorite, stringResource(R.string.liked), data.liked.size, Modifier.weight(1f)) {
                    navController.navigate("auto_playlist/local_liked")
                }
            }
        }
    }

    if (data.songs.isNotEmpty()) {
        item(key = "local_recent") {
            Spacer(Modifier.height(16.dp))
            LibraryWideCard(
                title = stringResource(R.string.library_recently_added),
                count = data.songs.size,
                covers = data.songs.take(4).map { it.thumbnailUrl },
                onClick = { navController.navigate("library/local/added") },
                modifier = Modifier.padding(horizontal = SearchHorizontalPadding),
            )
        }
    }

    item(key = "local_manage") {
        Spacer(Modifier.height(14.dp))
        LibraryManagePill(text = stringResource(R.string.lib_manage_local_pill), onClick = onManage)
    }
}

@Composable
private fun LocalSurface(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        modifier = modifier.fillMaxWidth()
            .qoreGlassSurface(RoundedCornerShape(24.dp), SearchColors.Tile)
            .padding(18.dp),
        content = { content() },
    )
}

@Composable
private fun LocalAction(
    @DrawableRes icon: Int,
    title: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier = modifier
            .qoreGlassSurface(RoundedCornerShape(15.dp), SearchColors.TileHigh)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 52.dp)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = SearchColors.Primary, modifier = Modifier.size(20.dp))
        Text(title, color = SearchColors.Primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun LocalCategory(
    @DrawableRes icon: Int,
    title: String,
    count: Int?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier = modifier.qoreGlassSurface(RoundedCornerShape(20.dp), SearchColors.Tile)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 100.dp)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = SearchColors.Primary, modifier = Modifier.size(23.dp))
        Text(title, color = SearchColors.Primary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (count != null) Text(count.toString(), color = SearchColors.Secondary, fontSize = 14.sp)
    }
}

@Composable
private fun LocalMixRow(title: String, @DrawableRes icon: Int, songs: List<Song>, canPlay: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .qoreGlassSurface(RoundedCornerShape(18.dp), SearchColors.Tile)
            .clickable(enabled = canPlay, role = Role.Button, onClick = onClick)
            .heightIn(min = 74.dp).padding(11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val art = songs.firstNotNullOfOrNull { it.thumbnailUrl }
        if (art == null) {
            Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) {
                Icon(painterResource(icon), null, tint = SearchColors.Primary, modifier = Modifier.size(27.dp))
            }
        } else {
            LibraryGridArtwork(url = art, corner = 12.dp, modifier = Modifier.size(52.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, color = SearchColors.Primary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
            Text(pluralStringResource(R.plurals.n_song, songs.size, songs.size), color = SearchColors.Secondary, fontSize = 13.sp)
        }
        Icon(painterResource(R.drawable.play), contentDescription = null, tint = SearchColors.Primary)
    }
}

@Composable
internal fun QoreLocalBack(onBack: () -> Unit) {
    Row(
        modifier = Modifier.padding(horizontal = SearchHorizontalPadding).fillMaxWidth()
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(painterResource(R.drawable.arrow_back), stringResource(R.string.hiqore_local_back), tint = SearchColors.Primary)
        }
        Text(stringResource(R.string.hiqore_local_back), color = SearchColors.Primary, fontSize = 14.sp,
            modifier = Modifier.clickable(role = Role.Button, onClick = onBack).padding(vertical = 10.dp))
    }
}

internal fun LazyListScope.libraryLocalFolders(
    folders: List<QoreLocalFolder>?,
    query: String,
    onOpen: (QoreLocalFolder) -> Unit,
    onAdd: () -> Unit,
) {
    if (folders == null) {
        item("local_folders_loading") { LibraryEmptyState(text = stringResource(R.string.hiqore_local_loading)) }
        return
    }
    item("local_folder_manage") {
        LocalSurface(Modifier.padding(horizontal = SearchHorizontalPadding)) {
            Text(stringResource(R.string.hiqore_local_folder_hint), color = SearchColors.Secondary, fontSize = 13.sp)
            Spacer(Modifier.height(10.dp))
            LocalAction(R.drawable.library_add, stringResource(R.string.hiqore_local_add_folder), Modifier.fillMaxWidth(), onAdd)
        }
        Spacer(Modifier.height(12.dp))
    }
    // Folder labels are resolved before matching; fallback labels are matched in the row.
    items(folders, key = { "local_folder_${it.key}" }) { folder ->
        val label = folder.displayTitle()
        if (query.isBlank() || label.contains(query.trim(), ignoreCase = true)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = SearchHorizontalPadding, vertical = 5.dp)
                    .qoreGlassSurface(RoundedCornerShape(18.dp), SearchColors.Tile)
                    .clickable(role = Role.Button) { onOpen(folder) }
                    .heightIn(min = 70.dp).padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.storage), null, modifier = Modifier.size(28.dp), tint = SearchColors.Primary)
                Column(Modifier.weight(1f)) {
                    Text(label, color = SearchColors.Primary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(pluralStringResource(R.plurals.n_song, folder.songs.size, folder.songs.size),
                        color = SearchColors.Secondary, fontSize = 13.sp)
                }
                Icon(painterResource(R.drawable.arrow_forward), null, tint = SearchColors.Secondary)
            }
        }
    }
    if (folders.isEmpty()) item("local_no_folders") { LibraryEmptyState(text = stringResource(R.string.hiqore_local_no_folders)) }
}

internal class QoreLocalTrackLayout(
    val groups: List<Pair<IndexSection, List<Song>>>,
    val ordered: List<Song>,
    val positions: Map<String, Int>,
)

@Composable
internal fun rememberQoreLocalTracks(songs: List<Song>?, query: String): QoreLocalTrackLayout? {
    val layout by produceState<QoreLocalTrackLayout?>(null, songs, query) {
        value = songs?.let { source ->
            withContext(Dispatchers.Default) {
                val term = query.trim()
                val filtered = if (term.isEmpty()) source else source.filter {
                    it.title.contains(term, true) || it.artists.any { artist -> artist.name.contains(term, true) } ||
                        it.song.albumName?.contains(term, true) == true
                }
                val groups = indexSections(filtered) { it.title }
                val positions = LinkedHashMap<String, Int>()
                // The parent has one back row, then our header/index row, then the groups.
                var start = 2
                groups.forEach { (section, tracks) ->
                    positions[section.key] = start
                    start += 1 + tracks.size
                }
                QoreLocalTrackLayout(groups, groups.flatMap { it.second }, positions)
            }
        }
    }
    return layout
}

internal fun LazyListScope.libraryLocalTracks(
    layout: QoreLocalTrackLayout?,
    canPlay: Boolean,
    nowPlayingId: () -> String?,
    isPlaying: () -> Boolean,
    onPlay: (List<Song>, Int) -> Unit,
    onIndex: (Int) -> Unit,
    onDetails: (Song) -> Unit,
    onMenu: (Song) -> Unit,
) {
    if (layout == null) {
        item("local_tracks_loading") { LibraryEmptyState(text = stringResource(R.string.hiqore_local_loading)) }
        return
    }
    item("local_tracks_header") {
        LocalSurface(Modifier.padding(horizontal = SearchHorizontalPadding)) {
            Text(pluralStringResource(R.plurals.n_song, layout.ordered.size, layout.ordered.size),
                color = SearchColors.Primary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            if (layout.ordered.isNotEmpty() && canPlay) {
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LocalAction(R.drawable.play, stringResource(R.string.hiqore_local_play), Modifier.weight(1f)) {
                        onPlay(layout.ordered, 0)
                    }
                    LocalAction(R.drawable.shuffle, stringResource(R.string.hiqore_local_shuffle), Modifier.weight(1f)) {
                        onPlay(layout.ordered.shuffled(), 0)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    layout.groups.forEach { (section, _) ->
                        Text(
                            section.label, color = SearchColors.Primary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
                            modifier = Modifier.heightIn(min = 48.dp)
                                .clickable(role = Role.Button) { layout.positions[section.key]?.let(onIndex) }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
    if (layout.ordered.isEmpty()) {
        item("local_tracks_empty") { LibraryEmptyState(text = stringResource(R.string.hiqore_local_no_tracks)) }
        return
    }
    var position = 0
    layout.groups.forEach { (section, tracks) ->
        item(key = "local_tracks_heading_${section.key}") { LibraryLetterHeader(section.label) }
        val first = position
        items(tracks.size, key = { i -> "local_tracks_${tracks[i].id}" }) { i ->
            val song = tracks[i]
            val active = nowPlayingId() == song.id
            Row(verticalAlignment = Alignment.CenterVertically) {
                LibraryListRow(
                    title = song.title,
                    subtitle = listOfNotNull(
                        song.artists.joinToString { it.name }.ifBlank { null },
                        song.song.duration.takeIf { it > 0 }?.let { makeTimeString(it * 1000L) },
                        song.format?.mimeType?.substringAfter('/')?.uppercase(Locale.ROOT)?.takeIf { it.isNotBlank() },
                    ).joinToString(" • "),
                    thumbnailUrl = song.thumbnailUrl,
                    onClick = { if (canPlay) onPlay(layout.ordered, first + i) },
                    onLongClick = { onMenu(song) },
                    modifier = Modifier.weight(1f),
                    isActive = active,
                    isPlaying = active && isPlaying(),
                    songId = song.id,
                )
                IconButton(onClick = { onDetails(song) }) {
                    Icon(
                        painterResource(R.drawable.info), stringResource(R.string.hiqore_local_track_info),
                        tint = SearchColors.Secondary, modifier = Modifier.size(21.dp),
                    )
                }
            }
        }
        position += tracks.size
    }
}

/** Only metadata already read by the real importer/database. Unknown fields are not invented. */
@Composable
internal fun QoreLocalTrackDetails(song: Song, onDismiss: () -> Unit) {
    val format = song.format
    val rows = listOfNotNull(
        song.artists.joinToString { it.name }.takeIf { it.isNotBlank() }?.let { stringResource(R.string.artists) to it },
        song.song.albumName?.takeIf { it.isNotBlank() }?.let { stringResource(R.string.albums) to it },
        song.song.year?.let { stringResource(R.string.hiqore_local_year) to it.toString() },
        song.song.duration.takeIf { it > 0 }?.let { stringResource(R.string.hiqore_local_duration) to makeTimeString(it * 1000L) },
        format?.mimeType?.takeIf { it.isNotBlank() }?.let { stringResource(R.string.hiqore_local_format) to it },
        format?.codecs?.takeIf { it.isNotBlank() }?.let { stringResource(R.string.hiqore_local_codec) to it },
        format?.sampleRate?.takeIf { it > 0 }?.let { stringResource(R.string.hiqore_local_sample_rate) to stringResource(R.string.hiqore_local_hz, it) },
        format?.bitrate?.takeIf { it > 0 }?.let { stringResource(R.string.hiqore_local_bitrate) to stringResource(R.string.hiqore_local_kbps, it / 1000) },
        format?.contentLength?.takeIf { it > 0L }?.let {
            stringResource(R.string.hiqore_local_size) to android.text.format.Formatter.formatFileSize(LocalContext.current, it)
        },
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(song.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                rows.forEach { (label, value) ->
                    Column {
                        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        Text(value, fontSize = 15.sp)
                    }
                }
                if (format == null) Text(stringResource(R.string.hiqore_local_no_format))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.hiqore_local_close)) } },
    )
}
