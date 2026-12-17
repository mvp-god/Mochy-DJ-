package com.mochyy.mochymusic.ui.player

import androidx.datastore.preferences.core.intPreferencesKey
import androidx.compose.ui.graphics.Color

internal object CinematicLyricsStyle {
    val SizeKey = intPreferencesKey("mochi_overlay_size")
    val InitialKey = intPreferencesKey("mochi_overlay_initial")
    val SungKey = intPreferencesKey("mochi_overlay_sung")
    val sizes = listOf(15,17,19)
    val initialColors = listOf(0xFFFFFFFF.toInt(),0xFFFFF2CC.toInt(),0xFFC5EAFF.toInt())
    val sungColors = listOf(0xFFFF525C.toInt(),0xFFFFB565.toInt(),0xFF70D9FF.toInt(),0xFFC19AFF.toInt(),0xFFFFFFFF.toInt())
    fun size(value: Int) = value.takeIf { it in sizes } ?: 17
    fun color(value: Int, palette: List<Int>): Color = Color(value.takeIf { it in palette } ?: palette.first())
}
