package com.mochyy.mochymusic.ui.component

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.mochyy.mochymusic.playback.PlayerConnection
import com.mochyy.mochymusic.playback.dj.DjVoice
import kotlin.math.roundToInt

/** Exactly one accessible overlay in the expanded player, independent of skins and pages. */
@Composable
internal fun LyraFloatingControl(player: PlayerConnection, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val prefs = remember(context) { DjVoice.prefs(context) }
    var visible by remember(prefs) { mutableStateOf(prefs.getBoolean("lyraFloatVisible", true)) }
    var buttonDp by remember(prefs) { mutableIntStateOf(LyraFloatingPolicy.size(prefs.getInt("lyraFloatSize",56))) }
    var opacity by remember(prefs) { mutableFloatStateOf(LyraFloatingPolicy.opacity(prefs.getFloat("lyraFloatOpacity",.90f))) }
    var x by remember(prefs) { mutableFloatStateOf(LyraFloatingPolicy.fraction(prefs.getFloat("lyraFloatX",LyraFloatingPolicy.DefaultX),LyraFloatingPolicy.DefaultX)) }
    var y by remember(prefs) { mutableFloatStateOf(LyraFloatingPolicy.fraction(prefs.getFloat("lyraFloatY",LyraFloatingPolicy.DefaultY),LyraFloatingPolicy.DefaultY)) }
    DisposableEffect(prefs) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            when (key) {
                "lyraFloatVisible" -> visible = prefs.getBoolean(key,true)
                "lyraFloatSize" -> buttonDp = LyraFloatingPolicy.size(prefs.getInt(key,56))
                "lyraFloatOpacity" -> opacity = LyraFloatingPolicy.opacity(prefs.getFloat(key,.90f))
                "lyraFloatX" -> x = LyraFloatingPolicy.fraction(prefs.getFloat(key,LyraFloatingPolicy.DefaultX),LyraFloatingPolicy.DefaultX)
                "lyraFloatY" -> y = LyraFloatingPolicy.fraction(prefs.getFloat(key,LyraFloatingPolicy.DefaultY),LyraFloatingPolicy.DefaultY)
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    if (!visible) return
    BoxWithConstraints(modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(8.dp)) {
        val density = LocalDensity.current
        val width = with(density) { (maxWidth - buttonDp.dp).toPx().coerceAtLeast(0f) }
        val height = with(density) { (maxHeight - buttonDp.dp).toPx().coerceAtLeast(0f) }
        LyraHomePanel(database = player.database, player = player, familiar = emptyList(), recommendations = emptyList(),
            compact = true, compactOpacity = opacity,
            modifier = Modifier.absoluteOffset { IntOffset((x * width).roundToInt(),(y * height).roundToInt()) }.size(buttonDp.dp),
            onCompactDrag = { delta ->
                x = LyraFloatingPolicy.shift(x,delta.x,width)
                y = LyraFloatingPolicy.shift(y,delta.y,height)
            },
            onCompactDragEnd = { prefs.edit().putFloat("lyraFloatX",x).putFloat("lyraFloatY",y).apply() })
    }
}
