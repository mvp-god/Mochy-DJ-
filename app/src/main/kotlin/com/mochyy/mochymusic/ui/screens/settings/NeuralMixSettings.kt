package com.mochyy.mochymusic.ui.screens.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.crossmix.NeuralMixModels
import com.mochyy.mochymusic.ui.screens.audiolab.LabColors
import com.mochyy.mochymusic.ui.screens.audiolab.LabSelect
import com.mochyy.mochymusic.ui.screens.audiolab.LabToggleRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun NeuralMixSettings() {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val state by NeuralMixModels.state.collectAsState()
    LaunchedEffect(context) { withContext(Dispatchers.IO) { NeuralMixModels.refresh(context) } }
    Spacer(Modifier.height(18.dp))
    Column(Modifier.padding(horizontal = 6.dp)) {
        Text(stringResource(R.string.neural_mix_title), fontSize = 16.sp, color = LabColors.Primary)
        Text(stringResource(R.string.neural_mix_desc), fontSize = 12.sp, color = LabColors.Secondary)
        if (state.downloading) {
            Text(stringResource(R.string.neural_mix_progress, (state.progress * 100).toInt()), color = LabColors.Primary)
        } else if (state.installed) {
            LabToggleRow(title = stringResource(R.string.neural_mix_enable), checked = state.enabled,
                onCheckedChange = { NeuralMixModels.setEnabled(context, it) })
            if (state.enabled) {
                Text(stringResource(R.string.neural_mix_profile), color = LabColors.Secondary)
                LabSelect(options = listOf(
                    stringResource(R.string.neural_mix_saver),
                    stringResource(R.string.neural_mix_balanced),
                    stringResource(R.string.neural_mix_performance),
                    stringResource(R.string.neural_mix_automatic)
                ), selectedIndex = state.profile, onSelect = { NeuralMixModels.setProfile(context, it) },
                    contentDescription = stringResource(R.string.neural_mix_profile))
            }
            TextButton(onClick = { scope.launch { NeuralMixModels.remove(context) } }) {
                Text(stringResource(R.string.neural_mix_remove))
            }
        } else {
            TextButton(onClick = { scope.launch { NeuralMixModels.download(context) } }) {
                Text(stringResource(R.string.neural_mix_download))
            }
        }
        if (state.safetyStopped) Text(stringResource(R.string.neural_mix_safety_stopped), color = LabColors.Secondary)
        if (state.failed) Text(stringResource(R.string.neural_mix_failed), color = LabColors.Secondary)
        Text(stringResource(R.string.neural_mix_thermal), fontSize = 12.sp, color = LabColors.Secondary)
    }
}
