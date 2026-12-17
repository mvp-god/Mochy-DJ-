package com.mochyy.mochymusic.ui.player

/** One crop per background video. Dark cuts and changing baked bars cannot pump zoom. */
internal class BackgroundCropLock {
    private val samples = mutableListOf<Pair<Float,Float>>()
    private var locked = false
    fun offer(reading: FrameReading): Pair<Float,Float>? {
        if (locked) return null
        val y = (reading.vertical as? AxisReading.Inset)?.inset ?: return null
        val x = (reading.horizontal as? AxisReading.Inset)?.inset ?: return null
        samples += x to y
        if (samples.size < 5) return null
        locked = true
        return samples.map { it.first }.sorted()[2] to samples.map { it.second }.sorted()[2]
    }
}
