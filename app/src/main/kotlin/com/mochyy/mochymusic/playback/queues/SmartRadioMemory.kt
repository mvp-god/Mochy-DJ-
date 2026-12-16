package com.mochyy.mochymusic.playback.queues

import android.content.Context

/** Small, local, provider-scoped exposure memory. No remote feedback or new database. */
internal class SmartRadioMemory(context: Context) {
    private val prefs = context.getSharedPreferences("mochi_radio_exposure_v1", Context.MODE_PRIVATE)
    private fun key(provider: String, seed: String) = provider + "|" + seed
    private fun read(key: String): List<String> =
        prefs.getString(key, "").orEmpty().split('\n').filter { it.isNotBlank() }
    @Synchronized fun previous(provider: String, seed: String): Set<String> =
        read(key(provider, seed)).take(SmartRadioPolicy.MEMORY_LIMIT).toSet()
    @Synchronized fun remember(provider: String, seed: String, ids: List<String>) {
        if (ids.isEmpty()) return
        val k = key(provider, seed)
        val anchors = (listOf(k) + read("_anchors")).distinct()
        val retained = anchors.take(SmartRadioPolicy.ANCHOR_LIMIT)
        val editor = prefs.edit()
        anchors.drop(SmartRadioPolicy.ANCHOR_LIMIT).forEach { editor.remove(it) }
        editor.putString("_anchors", retained.joinToString("\n"))
        editor.putString(k, SmartRadioPolicy.remember(read(k),
            ids.filter { '\n' !in it && it.length <= 200 }).joinToString("\n"))
        editor.apply()
    }
    @Synchronized fun clear() { prefs.edit().clear().apply() }
}
