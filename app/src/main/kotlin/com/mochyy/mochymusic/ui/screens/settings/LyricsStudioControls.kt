package com.mochyy.mochymusic.ui.screens.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.ui.player.CinematicLyricsStyle
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Keep continuous slider changes local; persist only when a gesture finishes. */
@Composable
internal fun LyricsStudioSlider(value: Int, range: IntRange, onChange: (Int) -> Unit,
                                steps: Int = range.last - range.first - 1) {
    var pending by remember(value) { mutableFloatStateOf(value.toFloat()) }
    Slider(
        value = pending,
        onValueChange = { pending = it },
        onValueChangeFinished = { onChange(pending.roundToInt().coerceIn(range)) },
        valueRange = range.first.toFloat()..range.last.toFloat(),
        steps = steps,
    )
}

@Composable
internal fun LyricsStudioColorControl(palette: List<Int>, selected: Int, onSelect: (Int) -> Unit) {
    var showPicker by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            palette.forEach { rgb ->
                TextButton(
                    onClick = { onSelect(rgb) },
                    modifier = Modifier.weight(1f).semantics { contentDescription = CinematicLyricsStyle.hex(rgb) },
                    contentPadding = PaddingValues(2.dp),
                ) {
                    Text(if (rgb == selected) "● ✓" else "●", color = CinematicLyricsStyle.color(rgb))
                }
            }
        }
        OutlinedButton(onClick = { showPicker = true }, modifier = Modifier.fillMaxWidth()) {
            Text("${stringResource(R.string.qore_lyrics_color)} · ${CinematicLyricsStyle.hex(selected)}")
        }
    }
    if (showPicker) {
        LyricsStudioColorDialog(selected, onDismiss = { showPicker = false }, onSave = {
            onSelect(it)
            showPicker = false
        })
    }
}

@Composable
private fun LyricsStudioColorDialog(selected: Int, onDismiss: () -> Unit, onSave: (Int) -> Unit) {
    val style = CinematicLyricsStyle
    var hsv by remember(selected) { mutableStateOf(style.hsv(selected)) }
    var hex by remember(selected) { mutableStateOf(style.hex(selected)) }
    val parsed = style.parseHex(hex)
    val hueLabel = stringResource(R.string.qore_lyrics_hue)
    val saturationLabel = stringResource(R.string.qore_lyrics_saturation)
    val brightnessLabel = stringResource(R.string.qore_lyrics_brightness)
    fun edit(value: CinematicLyricsStyle.Hsv) {
        hsv = value
        hex = style.hex(style.rgb(value))
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.qore_lyrics_color)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                LyricsStudioWheel(hsv, onPick = { hue, saturation -> edit(hsv.copy(hue = hue, saturation = saturation)) })
                Box(Modifier.fillMaxWidth().background(style.color(style.rgb(hsv))).padding(12.dp))
                OutlinedTextField(
                    value = hex,
                    onValueChange = { value ->
                        if (value.length <= 7) {
                            hex = value
                            style.parseHex(value)?.let { hsv = style.hsv(it) }
                        }
                    },
                    label = { Text(stringResource(R.string.qore_lyrics_hex)) },
                    supportingText = if (parsed == null) { { Text(stringResource(R.string.qore_lyrics_hex_invalid)) } } else null,
                    singleLine = true,
                    isError = parsed == null,
                    modifier = Modifier.fillMaxWidth(),
                )
                // Sliders make the same full color range available without a touch-wheel gesture.
                Text(stringResource(R.string.qore_lyrics_hue), modifier = Modifier.fillMaxWidth())
                Slider(value = hsv.hue, onValueChange = { edit(hsv.copy(hue = it)) }, valueRange = 0f..360f,
                    modifier = Modifier.semantics { contentDescription = hueLabel })
                Text(stringResource(R.string.qore_lyrics_saturation), modifier = Modifier.fillMaxWidth())
                Slider(value = hsv.saturation, onValueChange = { edit(hsv.copy(saturation = it)) },
                    modifier = Modifier.semantics { contentDescription = saturationLabel })
                Text(stringResource(R.string.qore_lyrics_brightness), modifier = Modifier.fillMaxWidth())
                Slider(value = hsv.value, onValueChange = { edit(hsv.copy(value = it)) },
                    modifier = Modifier.semantics { contentDescription = brightnessLabel })
            }
        },
        confirmButton = {
            TextButton(enabled = parsed != null, onClick = { parsed?.let(onSave) }) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

@Composable
private fun LyricsStudioWheel(hsv: CinematicLyricsStyle.Hsv, onPick: (Float, Float) -> Unit) {
    val latestPick by rememberUpdatedState(onPick)
    val title = stringResource(R.string.qore_lyrics_color)
    val colors = remember {
        listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)
    }
    Canvas(
        Modifier.size(168.dp)
            .semantics { contentDescription = title }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val radius = (minOf(size.width, size.height) / 2f - 8.dp.toPx()).coerceAtLeast(1f)
                    fun pick(position: Offset) {
                        val delta = position - center
                        val hue = ((atan2(delta.y, delta.x) * 180f / PI.toFloat()) + 360f) % 360f
                        val saturation = (sqrt(delta.x * delta.x + delta.y * delta.y) / radius).coerceIn(0f, 1f)
                        latestPick(hue, saturation)
                    }
                    pick(down.position)
                    down.consume()
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        pick(change.position)
                        change.consume()
                    }
                }
            }
    ) {
        val radius = (size.minDimension / 2f - 8.dp.toPx()).coerceAtLeast(1f)
        drawCircle(Brush.sweepGradient(colors, center), radius, center)
        drawCircle(Brush.radialGradient(listOf(Color.White, Color.Transparent), center, radius), radius, center)
        drawCircle(Color.Black.copy(alpha = 1f - hsv.value), radius, center)
        val angle = hsv.hue * PI.toFloat() / 180f
        val marker = center + Offset(cos(angle), sin(angle)) * (radius * hsv.saturation)
        drawCircle(Color.Black, 7.dp.toPx(), marker, style = Stroke(4.dp.toPx()))
        drawCircle(Color.White, 7.dp.toPx(), marker, style = Stroke(2.dp.toPx()))
    }
}

/** Preview uses the same text size, opaque colors and feathered backdrop as the player. */
@Composable
internal fun LyricsStudioPreview(size: Int, initial: Int, sung: Int, shadow: Int) {
    val style = CinematicLyricsStyle
    val backdrop = remember(shadow) { style.backdropBrush(shadow) }
    val textStyle = MaterialTheme.typography.bodyMedium.copy(
        fontSize = style.size(size).sp,
        fontWeight = FontWeight.Bold,
        shadow = style.textShadow(style.shadowFraction(shadow)),
    )
    Column(
        Modifier.fillMaxWidth().background(Color(0xFF476354)).background(backdrop).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.qore_lyrics_preview_initial), color = style.color(initial), style = textStyle)
        Text(stringResource(R.string.qore_lyrics_preview_sung), color = style.color(sung), style = textStyle)
    }
}
