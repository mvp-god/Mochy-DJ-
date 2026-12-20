package com.mochyy.mochymusic.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.ui.component.SwitchPreference
import com.mochyy.mochymusic.ui.theme.QoreModeKey
import com.mochyy.mochymusic.ui.theme.QoreProfileKey
import com.mochyy.mochymusic.ui.theme.QoreGlobalKey
import com.mochyy.mochymusic.ui.theme.QoreIntensityKey
import com.mochyy.mochymusic.ui.theme.QoreShadeKey
import com.mochyy.mochymusic.ui.theme.QoreMotionKey
import com.mochyy.mochymusic.ui.theme.QoreGlassEnabledKey
import com.mochyy.mochymusic.ui.theme.QoreGlassOpacityKey
import com.mochyy.mochymusic.ui.theme.QoreGlassEdgeKey
import com.mochyy.mochymusic.ui.theme.QoreGlassBlurKey
import com.mochyy.mochymusic.ui.theme.QoreMotionSpeedKey
import com.mochyy.mochymusic.ui.theme.qoreUnit
import kotlin.math.roundToInt
import com.mochyy.mochymusic.ui.theme.RoundedCornerShape
import com.mochyy.mochymusic.ui.theme.LookTheme
import com.mochyy.mochymusic.ui.theme.qoreGlassEnabled
import com.mochyy.mochymusic.ui.theme.qoreGlassSurface
import com.mochyy.mochymusic.ui.theme.qoreGlassContainerColor
import com.mochyy.mochymusic.utils.rememberPreference

@Composable
internal fun QoreAppearancePanel(modifier: Modifier = Modifier) {
    var expanded by remember { mutableStateOf(false) }
    val (mode, setMode) = rememberPreference(QoreModeKey, "original")
    val (profile, setProfile) = rememberPreference(QoreProfileKey, "balanced")
    val (global, setGlobal) = rememberPreference(QoreGlobalKey, true)
    val (intensity, setIntensity) = rememberPreference(QoreIntensityKey, 0.68f)
    val (shade, setShade) = rememberPreference(QoreShadeKey, 0.32f)
    val (motion, setMotion) = rememberPreference(QoreMotionKey, true)
    val (glassEnabled, setGlassEnabled) = rememberPreference(QoreGlassEnabledKey, true)
    val (glassOpacity, setGlassOpacity) = rememberPreference(QoreGlassOpacityKey, .5f)
    val (glassEdge, setGlassEdge) = rememberPreference(QoreGlassEdgeKey, .5f)
    val (glassBlur, setGlassBlur) = rememberPreference(QoreGlassBlurKey, true)
    val (motionSpeed, setMotionSpeed) = rememberPreference(QoreMotionSpeedKey, .5f)
    val shape = RoundedCornerShape(20.dp)
    val fallback = MaterialTheme.colorScheme.surfaceVariant
    val nativeGlass = qoreGlassEnabled()
    Card(
        modifier = modifier.fillMaxWidth().then(
            if (nativeGlass) Modifier.qoreGlassSurface(shape, fallback) else Modifier
        ),
        shape = shape,
        colors = CardDefaults.cardColors(containerColor = qoreGlassContainerColor(fallback)),
        border = if (nativeGlass) null else LookTheme.border,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Qore Ambient", style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = { expanded = !expanded }) {
                    Text(stringResource(if (expanded) R.string.qore_close else R.string.qore_customize))
                }
            }
            if (expanded) {
                QoreChoice(stringResource(R.string.qore_environment), mode, listOf(
                    "original" to "HiQore Original", "dynamic" to "HiQore Dynamic",
                    "amoled" to "HiQore AMOLED", "cinema" to "HiQore Cinema"
                ), setMode)
                QoreChoice(stringResource(R.string.qore_profile), profile, listOf(
                    "economy" to stringResource(R.string.qore_economy),
                    "balanced" to stringResource(R.string.qore_balanced),
                    "immersive" to stringResource(R.string.qore_immersive),
                    "auto" to stringResource(R.string.qore_visual_auto)
                ), setProfile)
                if (profile == "auto") Text(stringResource(R.string.qore_visual_auto_desc), style = MaterialTheme.typography.bodySmall)
                SwitchPreference(title = { Text(stringResource(R.string.qore_global)) }, checked = global, onCheckedChange = setGlobal)
                SwitchPreference(title = { Text(stringResource(R.string.qore_motion)) }, checked = motion, onCheckedChange = setMotion)
                QoreSlider(stringResource(R.string.qore_intensity), intensity, setIntensity)
                QoreSlider(stringResource(R.string.qore_shade), shade, setShade)
                if (motion) QoreSlider(stringResource(R.string.qore_motion_speed), motionSpeed, setMotionSpeed)
                SwitchPreference(
                    title = { Text(stringResource(R.string.qore_liquid_glass)) },
                    checked = glassEnabled,
                    onCheckedChange = setGlassEnabled,
                )
                if (glassEnabled) {
                    QoreSlider(stringResource(R.string.qore_glass_opacity), glassOpacity, setGlassOpacity)
                    QoreSlider(stringResource(R.string.qore_glass_highlight), glassEdge, setGlassEdge)
                    SwitchPreference(
                        title = { Text(stringResource(R.string.qore_glass_blur)) },
                        checked = glassBlur,
                        onCheckedChange = setGlassBlur,
                    )
                    Text(stringResource(R.string.qore_glass_note), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = {
                        setGlassOpacity(.5f)
                        setGlassEdge(.5f)
                        setGlassBlur(true)
                    }) { Text(stringResource(R.string.qore_glass_reset)) }
                }
            }
        }
    }
}

@Composable
private fun QoreChoice(title: String, current: String, options: List<Pair<String, String>>, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column {
        Text(title, style = MaterialTheme.typography.labelLarge)
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
            Text(options.firstOrNull { it.first == current }?.second ?: options.first().second)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { (value, label) ->
                DropdownMenuItem(text = { Text(label) }, onClick = { onChange(value); open = false })
            }
        }
    }
}

@Composable
private fun QoreSlider(title: String, value: Float, onChange: (Float) -> Unit) {
    var pending by remember(value) { mutableFloatStateOf(qoreUnit(value)) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(title, modifier = Modifier.weight(1f))
        Text("${(pending * 100f).roundToInt()}%")
    }
    Slider(value = pending, onValueChange = { pending = it }, onValueChangeFinished = { onChange(pending) })
}
