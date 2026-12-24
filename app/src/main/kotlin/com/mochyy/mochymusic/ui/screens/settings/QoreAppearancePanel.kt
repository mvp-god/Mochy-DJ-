package com.mochyy.mochymusic.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mochyy.mochymusic.LocalAmbientGlassState
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.constants.BlurQuality
import com.mochyy.mochymusic.constants.BlurQualityKey
import com.mochyy.mochymusic.constants.DisableBlurKey
import com.mochyy.mochymusic.ui.component.DefaultBlurQuality
import com.mochyy.mochymusic.ui.component.QoreBackdropGlassBox
import com.mochyy.mochymusic.ui.component.SwitchPreference
import com.mochyy.mochymusic.ui.theme.LookTheme
import com.mochyy.mochymusic.ui.theme.QoreGlassArea
import com.mochyy.mochymusic.ui.theme.QoreAmbientWavesKey
import com.mochyy.mochymusic.ui.theme.QoreAmbientWaveIntensityKey
import com.mochyy.mochymusic.ui.theme.QoreAmbientThermalKey
import com.mochyy.mochymusic.ui.theme.QoreDefaultWaveIntensity
import com.mochyy.mochymusic.ui.theme.QoreGlassBarsKey
import com.mochyy.mochymusic.ui.theme.QoreGlassBendKey
import com.mochyy.mochymusic.ui.theme.QoreGlassBlurKey
import com.mochyy.mochymusic.ui.theme.QoreGlassCardsKey
import com.mochyy.mochymusic.ui.theme.QoreGlassColorLiftKey
import com.mochyy.mochymusic.ui.theme.QoreGlassDispersionKey
import com.mochyy.mochymusic.ui.theme.QoreGlassEdgeKey
import com.mochyy.mochymusic.ui.theme.QoreGlassEnabledKey
import com.mochyy.mochymusic.ui.theme.QoreGlassGlowModeKey
import com.mochyy.mochymusic.ui.theme.QoreGlassGlowStrengthKey
import com.mochyy.mochymusic.ui.theme.QoreGlassMiniRoundedKey
import com.mochyy.mochymusic.ui.theme.QoreGlassNavRoundedKey
import com.mochyy.mochymusic.ui.theme.QoreDefaultGlassTint
import com.mochyy.mochymusic.ui.theme.QoreGlassOpacityKey
import com.mochyy.mochymusic.ui.theme.QoreGlassOverlaysKey
import com.mochyy.mochymusic.ui.theme.QoreGlassTintKey
import com.mochyy.mochymusic.ui.theme.rememberRecoveredGlassPillMode
import com.mochyy.mochymusic.ui.theme.QoreGlassPillPlainKey
import com.mochyy.mochymusic.ui.theme.QoreGlassPlayerKey
import com.mochyy.mochymusic.ui.theme.QoreGlassRimStyleKey
import com.mochyy.mochymusic.ui.theme.QoreGlassRimWidthKey
import com.mochyy.mochymusic.ui.theme.QoreGlassStyleKey
import com.mochyy.mochymusic.ui.theme.QoreGlobalKey
import com.mochyy.mochymusic.ui.theme.QoreIntensityKey
import com.mochyy.mochymusic.ui.theme.QoreModeKey
import com.mochyy.mochymusic.ui.theme.QoreMotionKey
import com.mochyy.mochymusic.ui.theme.QoreMotionSpeedKey
import com.mochyy.mochymusic.ui.theme.QoreProfileKey
import com.mochyy.mochymusic.ui.theme.QoreShadeKey
import com.mochyy.mochymusic.ui.theme.RoundedCornerShape
import com.mochyy.mochymusic.ui.theme.qoreGlassContainerColor
import com.mochyy.mochymusic.ui.theme.qoreAreaGlassEnabled
import com.mochyy.mochymusic.ui.theme.qoreGlassSurface
import com.mochyy.mochymusic.ui.theme.qoreNestedGlassWell
import com.mochyy.mochymusic.ui.theme.qoreRange
import com.mochyy.mochymusic.ui.theme.qoreUnit
import com.mochyy.mochymusic.utils.rememberEnumPreference
import com.mochyy.mochymusic.utils.rememberPreference
import java.util.Locale
import kotlin.math.roundToInt

@Composable
internal fun QoreAppearancePanel(modifier: Modifier = Modifier) {
    var expanded by remember { mutableStateOf(false) }
    val (mode, setMode) = rememberPreference(QoreModeKey, "original")
    val (profile, setProfile) = rememberPreference(QoreProfileKey, "balanced")
    val (legacyHigh) = rememberPreference(com.mochyy.mochymusic.constants.EnableHighRefreshRateKey, true)
    val (displayMode, setDisplayMode) = rememberPreference(com.mochyy.mochymusic.ui.theme.QoreDisplayModeKey, "legacy")
    val effectiveDisplayMode = com.mochyy.mochymusic.ui.theme.QoreDisplayPolicy.mode(displayMode, legacyHigh).name.lowercase(Locale.ROOT)
    val (global, setGlobal) = rememberPreference(QoreGlobalKey, true)
    val (intensity, setIntensity) = rememberPreference(QoreIntensityKey, 0.68f)
    val (shade, setShade) = rememberPreference(QoreShadeKey, 0.32f)
    val (motion, setMotion) = rememberPreference(QoreMotionKey, true)
    val (glassEnabled, setGlassEnabled) = rememberPreference(QoreGlassEnabledKey, true)
    val (glassOpacity, setGlassOpacity) = rememberPreference(QoreGlassOpacityKey, .5f)
    val (glassTint, setGlassTint) = rememberPreference(QoreGlassTintKey, QoreDefaultGlassTint)
    val (glassEdge, setGlassEdge) = rememberPreference(QoreGlassEdgeKey, .5f)
    val (blurDisabled, setBlurDisabled) = rememberPreference(DisableBlurKey, false)
    val (glassBlur, setGlassBlur) = rememberPreference(QoreGlassBlurKey, true)
    val (motionSpeed, setMotionSpeed) = rememberPreference(QoreMotionSpeedKey, .5f)
    val (waves, setWaves) = rememberPreference(QoreAmbientWavesKey, true)
    val (waveIntensity, setWaveIntensity) = rememberPreference(QoreAmbientWaveIntensityKey, QoreDefaultWaveIntensity)
    val (earlyThermal, setEarlyThermal) = rememberPreference(QoreAmbientThermalKey, true)

    val (glassStyle, setGlassStyle) = rememberPreference(QoreGlassStyleKey, "regular")
    val (glassColorLift, setGlassColorLift) = rememberPreference(QoreGlassColorLiftKey, 0.35f)
    val (glassBend, setGlassBend) = rememberPreference(QoreGlassBendKey, "smooth")
    val (glassRimStyle, setGlassRimStyle) = rememberPreference(QoreGlassRimStyleKey, "normal")
    val (glassRimWidth, setGlassRimWidth) = rememberPreference(QoreGlassRimWidthKey, 0.6f)
    val (glassDispersion, setGlassDispersion) = rememberPreference(QoreGlassDispersionKey, 0f)
    val (glassGlowMode, setGlassGlowMode) = rememberPreference(QoreGlassGlowModeKey, "none")
    val (glassGlowStrength, setGlassGlowStrength) = rememberPreference(QoreGlassGlowStrengthKey, 0.03f)
    val (glassNavRounded, setGlassNavRounded) = rememberPreference(QoreGlassNavRoundedKey, false)
    val (glassMiniRounded, setGlassMiniRounded) = rememberPreference(QoreGlassMiniRoundedKey, true)
    val (glassPillMode, setGlassPillMode) = rememberRecoveredGlassPillMode()
    val (glassPillPlain, setGlassPillPlain) = rememberPreference(QoreGlassPillPlainKey, false)
    val (glassBars, setGlassBars) = rememberPreference(QoreGlassBarsKey, true)
    val (glassPlayer, setGlassPlayer) = rememberPreference(QoreGlassPlayerKey, true)
    val (glassOverlays, setGlassOverlays) = rememberPreference(QoreGlassOverlaysKey, true)
    val (glassCards, setGlassCards) = rememberPreference(QoreGlassCardsKey, true)
    val (blurQuality, setBlurQuality) = rememberEnumPreference(BlurQualityKey, DefaultBlurQuality)

    val shape = RoundedCornerShape(20.dp)
    val fallback = MaterialTheme.colorScheme.surfaceVariant
    val nativeGlass = qoreAreaGlassEnabled(QoreGlassArea.Cards)
    Card(
        modifier = modifier.fillMaxWidth().then(
            if (nativeGlass) Modifier.qoreGlassSurface(shape, fallback) else Modifier
        ),
        shape = shape,
        colors = CardDefaults.cardColors(containerColor = qoreGlassContainerColor(fallback)),
        border = if (nativeGlass) null else LookTheme.border,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Qore Ambient & Glass Studio", style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(R.string.qore_glass_studio_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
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
                QoreChoice(stringResource(R.string.qore_display_profile_title), effectiveDisplayMode, listOf(
                    "auto" to stringResource(R.string.qore_display_auto),
                    "max" to stringResource(R.string.qore_display_max),
                    "balanced" to stringResource(R.string.qore_balanced),
                    "economy" to stringResource(R.string.qore_economy),
                    "system" to stringResource(R.string.qore_display_system),
                ), setDisplayMode)
                Text(stringResource(R.string.qore_display_profile_desc), style = MaterialTheme.typography.bodySmall)
                SwitchPreference(title = { Text(stringResource(R.string.qore_global)) }, checked = global, onCheckedChange = setGlobal)
                SwitchPreference(title = { Text(stringResource(R.string.qore_motion)) }, checked = motion, onCheckedChange = setMotion)
                QoreSlider(stringResource(R.string.qore_intensity), intensity, setIntensity)
                QoreSlider(stringResource(R.string.qore_shade), shade, setShade)
                if (motion) QoreSlider(stringResource(R.string.qore_motion_speed), motionSpeed, setMotionSpeed)
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                Text(stringResource(R.string.qore_ambient_waves_title), style = MaterialTheme.typography.titleSmall)
                SwitchPreference(
                    title = { Text(stringResource(R.string.qore_ambient_waves)) },
                    description = stringResource(R.string.qore_ambient_waves_desc),
                    checked = waves,
                    onCheckedChange = setWaves,
                )
                if (waves) {
                    QoreSlider(stringResource(R.string.qore_ambient_wave_intensity), qoreUnit(waveIntensity, QoreDefaultWaveIntensity), setWaveIntensity)
                    SwitchPreference(
                        title = { Text(stringResource(R.string.qore_ambient_thermal_early)) },
                        description = stringResource(R.string.qore_ambient_thermal_desc),
                        checked = earlyThermal,
                        onCheckedChange = setEarlyThermal,
                    )
                }

                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                Text(stringResource(R.string.qore_glass_studio_title), style = MaterialTheme.typography.titleSmall)
                SwitchPreference(
                    title = { Text(stringResource(R.string.qore_liquid_glass)) },
                    checked = glassEnabled,
                    onCheckedChange = setGlassEnabled,
                )
                if (glassEnabled) {
                    val ambientGlassState = LocalAmbientGlassState.current
                    val previewShape = RoundedCornerShape(22.dp)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(74.dp)
                            .clip(previewShape),
                    ) {
                        QoreBackdropGlassBox(
                            state = ambientGlassState,
                            area = QoreGlassArea.Bars,
                            cornerRadiusDp = 22f,
                            fallbackColor = fallback,
                            respectGlobal = false,
                            modifier = Modifier.matchParentSize(),
                        )
                        Column(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                        ) {
                            Text(
                                stringResource(R.string.qore_glass_preview_label),
                                style = MaterialTheme.typography.labelLarge,
                                color = Color.White,
                            )
                            Text(
                                stringResource(R.string.qore_glass_preview_caption),
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.82f),
                            )
                        }
                    }

                    QoreChoice(
                        title = stringResource(R.string.qore_glass_style),
                        current = glassStyle,
                        options = listOf(
                            "regular" to stringResource(R.string.qore_glass_style_regular),
                            "clear" to stringResource(R.string.qore_glass_style_clear),
                            "frosted" to stringResource(R.string.qore_glass_style_frosted),
                            "classic" to stringResource(R.string.qore_glass_style_classic),
                        ),
                        onChange = setGlassStyle,
                    )
                    QoreSlider(stringResource(R.string.qore_glass_opacity), glassOpacity, setGlassOpacity)
                    QoreSlider(stringResource(R.string.qore_glass_tint), glassTint, setGlassTint)
                    QoreSlider(stringResource(R.string.qore_glass_highlight), glassEdge, setGlassEdge)
                    QoreRangeSlider(
                        title = stringResource(R.string.qore_glass_color_lift),
                        value = glassColorLift,
                        min = 0f,
                        max = 0.8f,
                        fallback = 0.35f,
                        format = { String.format(Locale.US, "%.2f", it) },
                        onChange = setGlassColorLift,
                    )

                    QoreChoice(
                        title = stringResource(R.string.qore_glass_bend),
                        current = glassBend,
                        options = listOf(
                            "subtle" to stringResource(R.string.qore_glass_bend_subtle),
                            "smooth" to stringResource(R.string.qore_glass_bend_smooth),
                            "strong" to stringResource(R.string.qore_glass_bend_strong),
                            "off" to stringResource(R.string.qore_glass_bend_off),
                        ),
                        onChange = setGlassBend,
                    )
                    QoreChoice(
                        title = stringResource(R.string.qore_glass_rim_style),
                        current = glassRimStyle,
                        options = listOf(
                            "normal" to stringResource(R.string.qore_glass_rim_normal),
                            "ios" to stringResource(R.string.qore_glass_rim_ios),
                            "coloros" to stringResource(R.string.qore_glass_rim_coloros),
                        ),
                        onChange = setGlassRimStyle,
                    )
                    QoreRangeSlider(
                        title = stringResource(R.string.qore_glass_rim_width),
                        value = glassRimWidth,
                        min = 0f,
                        max = 2.5f,
                        fallback = 0.6f,
                        format = { String.format(Locale.US, "%.2fx", it) },
                        onChange = setGlassRimWidth,
                    )
                    QoreRangeSlider(
                        title = stringResource(R.string.qore_glass_dispersion),
                        value = glassDispersion,
                        min = 0f,
                        max = 0.10f,
                        fallback = 0f,
                        format = { String.format(Locale.US, "%.3f", it) },
                        onChange = setGlassDispersion,
                    )

                    QoreChoice(
                        title = stringResource(R.string.qore_glass_glow_mode),
                        current = glassGlowMode,
                        options = listOf(
                            "none" to stringResource(R.string.qore_glass_glow_none),
                            "vertical" to stringResource(R.string.qore_glass_glow_vertical),
                            "all" to stringResource(R.string.qore_glass_glow_all),
                        ),
                        onChange = setGlassGlowMode,
                    )
                    if (glassGlowMode != "none") {
                        QoreRangeSlider(
                            title = stringResource(R.string.qore_glass_glow_strength),
                            value = glassGlowStrength,
                            min = 0f,
                            max = 0.12f,
                            fallback = 0.03f,
                            format = { String.format(Locale.US, "%.3f", it) },
                            onChange = setGlassGlowStrength,
                        )
                    }

                    QoreChoice(
                        title = stringResource(R.string.qore_glass_blur_quality),
                        current = blurQuality.name,
                        options = listOf(
                            BlurQuality.HIGH.name to stringResource(R.string.qore_glass_blur_high),
                            BlurQuality.LOW.name to stringResource(R.string.qore_glass_blur_low),
                        ),
                        onChange = { selected ->
                            setBlurQuality(if (selected == BlurQuality.LOW.name) BlurQuality.LOW else BlurQuality.HIGH)
                        },
                    )
                    SwitchPreference(
                        title = { Text(stringResource(R.string.qore_glass_blur)) },
                        description = if (blurDisabled) stringResource(R.string.qore_glass_blur_global_hint) else null,
                        checked = glassBlur && !blurDisabled,
                        onCheckedChange = { enabled ->
                            // Respect global blur-off until the user explicitly enables glass blur.
                            if (enabled && blurDisabled) setBlurDisabled(false)
                            setGlassBlur(enabled)
                        },
                    )
                    SwitchPreference(
                        title = { Text(stringResource(R.string.qore_glass_nav_rounded)) },
                        checked = glassNavRounded,
                        onCheckedChange = setGlassNavRounded,
                    )
                    SwitchPreference(
                        title = { Text(stringResource(R.string.qore_glass_mini_rounded)) },
                        checked = glassMiniRounded,
                        onCheckedChange = setGlassMiniRounded,
                    )
                    QoreChoice(
                        title = stringResource(R.string.qore_glass_pill_mode),
                        current = glassPillMode,
                        options = listOf(
                            "off" to stringResource(R.string.qore_glass_pill_off),
                            "pressed" to stringResource(R.string.qore_glass_pill_pressed),
                            "always" to stringResource(R.string.qore_glass_pill_always),
                        ),
                        onChange = setGlassPillMode,
                    )
                    if (glassPillMode != "off") {
                        SwitchPreference(
                            title = { Text(stringResource(R.string.qore_glass_pill_plain)) },
                            checked = glassPillPlain,
                            onCheckedChange = setGlassPillPlain,
                        )
                    }

                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    Text(stringResource(R.string.qore_glass_coverage_title), style = MaterialTheme.typography.titleSmall)
                    SwitchPreference(
                        title = { Text(stringResource(R.string.qore_glass_area_bars)) },
                        checked = glassBars,
                        onCheckedChange = setGlassBars,
                    )
                    SwitchPreference(
                        title = { Text(stringResource(R.string.qore_glass_area_player)) },
                        checked = glassPlayer,
                        onCheckedChange = setGlassPlayer,
                    )
                    SwitchPreference(
                        title = { Text(stringResource(R.string.qore_glass_area_overlays)) },
                        checked = glassOverlays,
                        onCheckedChange = setGlassOverlays,
                    )
                    SwitchPreference(
                        title = { Text(stringResource(R.string.qore_glass_area_cards)) },
                        checked = glassCards,
                        onCheckedChange = setGlassCards,
                    )

                    Text(stringResource(R.string.qore_glass_note), style = MaterialTheme.typography.bodySmall)
                    Text(
                        stringResource(R.string.qore_glass_credit),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = {
                        setGlassOpacity(.5f)
                        setGlassTint(QoreDefaultGlassTint)
                        setGlassEdge(.5f)
                        setGlassBlur(true)
                        setGlassStyle("regular")
                        setGlassColorLift(0.35f)
                        setGlassBend("smooth")
                        setGlassRimStyle("normal")
                        setGlassRimWidth(0.6f)
                        setGlassDispersion(0f)
                        setGlassGlowMode("none")
                        setGlassGlowStrength(0.03f)
                        setGlassNavRounded(false)
                        setGlassMiniRounded(true)
                        setGlassPillMode("always")
                        setGlassPillPlain(false)
                        setGlassBars(true)
                        setGlassPlayer(true)
                        setGlassOverlays(true)
                        setGlassCards(true)
                        setBlurQuality(BlurQuality.HIGH)
                    }) { Text(stringResource(R.string.qore_glass_reset)) }
                }
            }
        }
    }
}

@Composable
private fun QoreChoice(title: String, current: String, options: List<Pair<String, String>>, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val glassActive = qoreAreaGlassEnabled(QoreGlassArea.Cards)
    val choiceShape = RoundedCornerShape(16.dp)
    val selectedLabel = options.firstOrNull { it.first == current }?.second ?: options.first().second
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge)
        if (glassActive) {
            TextButton(
                onClick = { open = true },
                shape = choiceShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .qoreNestedGlassWell(choiceShape, MaterialTheme.colorScheme.surfaceVariant, QoreGlassArea.Cards),
            ) {
                Text(selectedLabel, color = Color.White)
            }
        } else {
            OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
                Text(selectedLabel)
            }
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

@Composable
private fun QoreRangeSlider(
    title: String,
    value: Float,
    min: Float,
    max: Float,
    fallback: Float,
    format: (Float) -> String,
    onChange: (Float) -> Unit,
) {
    var pending by remember(value, min, max) { mutableFloatStateOf(qoreRange(value, min, max, fallback)) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(title, modifier = Modifier.weight(1f))
        Text(format(pending))
    }
    Slider(
        value = pending,
        valueRange = min..max,
        onValueChange = { pending = it.coerceIn(min, max) },
        onValueChangeFinished = { onChange(pending.coerceIn(min, max)) },
    )
}
