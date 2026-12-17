package com.mochyy.mochymusic.ui.component

import android.content.Context
import android.os.Build
import android.os.PowerManager
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.mochyy.mochymusic.playback.audio.LyraKaraokeState
import kotlin.math.roundToInt

@Composable
internal fun LyraKaraokeControl() {
    val context = LocalContext.current
    val es = context.resources.configuration.locales[0].language == "es"
    fun localized(spanish: String, english: String) = if (es) spanish else english
    val reduction by LyraKaraokeState.reduction.collectAsState()
    var open by remember { mutableStateOf(false) }
    var thermalBlocked by remember { mutableStateOf(false) }
    DisposableEffect(context) {
        val manager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (Build.VERSION.SDK_INT >= 29 && manager != null) {
            val listener = PowerManager.OnThermalStatusChangedListener { status ->
                thermalBlocked = status >= PowerManager.THERMAL_STATUS_SEVERE
                if (thermalBlocked) LyraKaraokeState.setReduction(0f)
            }
            thermalBlocked = manager.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
            manager.addThermalStatusListener(context.mainExecutor, listener)
            onDispose {
                manager.removeThermalStatusListener(listener)
                LyraKaraokeState.setReduction(0f)
            }
        } else onDispose { LyraKaraokeState.setReduction(0f) }
    }
    TextButton(onClick = { open = true }) {
        Text(if (reduction > 0f) "Lyra ${((1f - reduction) * 100).roundToInt()}%" else "Lyra Karaoke")
    }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("Lyra Karaoke") },
        text = {
            Column {
                Text(localized("Nivel vocal: ", "Vocal level: ") + "${((1f - reduction) * 100).roundToInt()}%")
                Slider(value = 1f - reduction, onValueChange = { LyraKaraokeState.setReduction(1f - it) }, enabled = !thermalBlocked)
                Text(localized(
                    "Modo experimental: atenúa el centro estéreo PCM16, incluidos algunos instrumentos. No actúa en BitPerfect ni en salidas incompatibles. Se restablece al cerrar las letras.",
                    "Experimental mode: attenuates the PCM16 stereo center, including some instruments. Inactive on BitPerfect or incompatible outputs. Resets when lyrics close.",
                ))
                if (thermalBlocked) Text(localized("Suspendido por temperatura", "Paused due to temperature"))
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text(localized("Aceptar", "Done")) } },
        dismissButton = { TextButton(onClick = { LyraKaraokeState.setReduction(0f); open = false }) {
            Text(localized("Audio original", "Original audio"))
        } },
    )
}
