package com.mochyy.mochymusic.playback.audio

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** Session-only, explicitly enabled; no model, worker or network request. */
internal object LyraKaraokeState {
    private val mutableReduction = MutableStateFlow(0f)
    val reduction = mutableReduction.asStateFlow()
    fun setReduction(value: Float) { mutableReduction.value = if (value.isFinite()) value.coerceIn(0f, 1f) else 0f }
}

internal object LyraCenterCut {
    fun centerDelta(left: Int, right: Int, reduction: Float): Int =
        ((left + right) * 0.5f * reduction.coerceIn(0f, 1f)).roundToInt()
    fun subtract(sample: Int, delta: Int): Short = (sample - delta).coerceIn(-32768, 32767).toShort()
}

/** PCM16 stereo only. Each deck owns its buffer and gain ramp. */
internal class LyraKaraokeStage {
    private var output = ByteBuffer.allocateDirect(0).order(ByteOrder.nativeOrder())
    private var previous = 0f
    fun process(input: ByteBuffer, reduction: Float, sampleRate: Int): ByteBuffer? {
        if (input.remaining() % 4 != 0 || sampleRate <= 0) { previous = 0f; return null }
        val target = reduction.coerceIn(0f, 1f)
        if (target == 0f && previous == 0f) return null
        val size = input.remaining()
        if (output.capacity() < size) output = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder())
        output.clear()
        val source = input.duplicate().order(ByteOrder.nativeOrder())
        val step = 1f / (sampleRate * 0.012f).coerceAtLeast(1f)
        while (source.remaining() >= 4) {
            previous += (target - previous).coerceIn(-step, step)
            val left = source.short.toInt()
            val right = source.short.toInt()
            val delta = LyraCenterCut.centerDelta(left, right, previous)
            output.putShort(LyraCenterCut.subtract(left, delta))
            output.putShort(LyraCenterCut.subtract(right, delta))
        }
        input.position(input.limit())
        output.flip()
        return output
    }
    fun reset() { previous = 0f }
}
