package com.mochyy.mochymusic.ui.player

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mochyy.mochymusic.LocalPlayerConnection
import com.mochyy.mochymusic.backend.CatalogBackend
import com.mochyy.mochymusic.playback.queues.LocalQueueMood

@Composable
internal fun QueueMoodControls(currentMediaId: String?) {
    val connection = LocalPlayerConnection.current ?: return
    if (currentMediaId == null || currentMediaId.startsWith("LOCAL_")) return
    val available by CatalogBackend.isAvailable.collectAsState()
    val provider by CatalogBackend.activeProviderName.collectAsState()
    val supported by CatalogBackend.queueMoodsSupported.collectAsState()
    val enabled by CatalogBackend.queueMoodsEnabled.collectAsState()
    val chips by connection.queueMoodChips.collectAsState()
    val loading by connection.queueMoodLoading.collectAsState()
    val selectedLocal by connection.localQueueMood.collectAsState()
    LaunchedEffect(currentMediaId, provider, available, enabled) {
        connection.refreshQueueMoods()
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        if (!available) {
            Text("Radio: configura un catálogo de música en el gestor de módulos.", style = MaterialTheme.typography.labelSmall)
            return@Column
        }
        val native = supported && enabled && chips.isNotEmpty()
        if (supported && !enabled) {
            TextButton(onClick = { CatalogBackend.setQueueMoodsEnabled(true) }, enabled = !loading) {
                Text("Activar categorías de YouTube Music")
            }
        }
        Text(if (native) "Categorías del catálogo" else "Filtros locales · próxima tanda",
            style = MaterialTheme.typography.labelSmall)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (native) {
                items(chips, key = { it.title }) { chip ->
                    FilterChip(selected = chip.isSelected, enabled = !loading && chip.endpoint != null,
                        onClick = { connection.selectQueueMood(chip) }, label = { Text(chip.title) })
                }
            } else {
                items(LocalQueueMood.entries.toList(), key = { it.name }) { mode ->
                    FilterChip(selected = selectedLocal == mode, enabled = !loading,
                        onClick = { connection.selectLocalQueueMood(mode) }, label = { Text(mode.label) })
                }
            }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        else if (!native) Text("Conocidas y Por descubrir usan tu historial local.", style = MaterialTheme.typography.labelSmall)
    }
}
