package com.mochyy.mochymusic.ui.player

/** One crop per background video. Dark cuts and changing baked bars cannot pump zoom. */
internal class BackgroundCropLock {
    private val samples = mutableListOf<Pair<Float,Float>>()
    private var locked = false
    val isLocked: Boolean get() = locked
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

/** Keep the first valid display aspect for a background, including quality switches. */
internal object BackgroundAspectLock {
    fun choose(previous: Float, observed: Float): Float = when {
        previous.isFinite() && previous > 0f -> previous
        observed.isFinite() && observed > 0f -> observed
        else -> 0f
    }
}
