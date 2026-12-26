package com.mochyy.mochymusic.playback.audio

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import java.nio.ByteBuffer

/** Bounded, pre-effects PCM observation. No decoder, network request, or coroutine on the audio thread.
 * The only cross-thread publication is a completed immutable window for the exact requested entry. */
class QorePlaybackRhythmTap {
    data class Window(val item: MediaItem, val epoch: Long, val samples: FloatArray, val sampleRate: Int)
    private class Capture(val item: MediaItem, val epoch: Long) {
        // Allocation off audio thread; worst case 24 kHz mono, 20 seconds.
        val data = FloatArray(480_000)
        var count = 0
        var frames = 0L
        var sum = 0f
        var grouped = 0
        var started = false
        @Volatile var result: Window? = null
        @Volatile var stopped = false
    }
    @Volatile private var capture: Capture? = null
    private var rate = 0
    private var channels = 0
    private var encoding = C.ENCODING_INVALID
    private var offsetUs = 0L
    private var timestamp = Long.MIN_VALUE

    fun arm(item: MediaItem?, epoch: Long) {
        val old = capture
        if (old?.item === item && old?.epoch == epoch) return
        capture = item?.let { Capture(it, epoch) }
    }
    fun takeCompleted(): Window? {
        val current = capture ?: return null
        val result = current.result ?: return null
        current.result = null
        return result
    }
    fun configure(format: Format) {
        if (rate != format.sampleRate || channels != format.channelCount || encoding != format.pcmEncoding) flush()
        rate = format.sampleRate
        channels = format.channelCount
        encoding = if (format.sampleMimeType == MimeTypes.AUDIO_RAW) format.pcmEncoding else C.ENCODING_INVALID
    }
    fun onStreamOffset(value: Long) {
        if (offsetUs != value) {
            offsetUs = value
            timestamp = Long.MIN_VALUE
            capture?.takeIf { it.started && !it.stopped }?.stopped = true
        }
    }
    fun flush() {
        timestamp = Long.MIN_VALUE
        capture?.takeIf { it.started && !it.stopped }?.stopped = true
    }
    fun onBuffer(buffer: ByteBuffer, presentationTimeUs: Long) {
        val c = capture ?: return
        if (c.stopped || presentationTimeUs == timestamp || rate !in 8_000..192_000 || channels !in 1..8) return
        val bytes = when (encoding) {
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_24BIT -> 3
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
            else -> return
        }
        val start = presentationTimeUs - offsetUs
        if (!c.started) {
            // A non-zero seek cannot supply a zero-origin grid. Never label it as complete.
            if (start !in 0..999L) { c.stopped = true; return }
            c.started = true
        } else if (kotlin.math.abs(start - c.frames * 1_000_000L / rate) > 80_000L) {
            c.stopped = true
            return
        }
        timestamp = presentationTimeUs
        val stride = ((rate + 23_999) / 24_000).coerceAtLeast(1)
        val outputRate = rate / stride
        val wanted = outputRate * 20
        val frameBytes = bytes * channels
        val base = buffer.position()
        val frameCount = buffer.remaining() / frameBytes
        for (f in 0 until frameCount) {
            var mono = 0f
            for (ch in 0 until channels) {
                val i = base + f * frameBytes + ch * bytes
                mono += when (encoding) {
                    C.ENCODING_PCM_16BIT -> buffer.getShort(i) / 32768f
                    C.ENCODING_PCM_FLOAT -> buffer.getFloat(i).takeIf { it.isFinite() } ?: 0f
                    C.ENCODING_PCM_32BIT -> buffer.getInt(i) / 2147483648f
                    else -> ((buffer.get(i).toInt() and 255) or ((buffer.get(i + 1).toInt() and 255) shl 8) or (buffer.get(i + 2).toInt() shl 16)) / 8388608f
                }
            }
            c.sum += mono / channels
            c.grouped++
            c.frames++
            if (c.grouped == stride) {
                c.data[c.count++] = c.sum / stride
                c.sum = 0f
                c.grouped = 0
                if (c.count >= wanted) {
                    c.stopped = true
                    // data is no longer written. Main thread trims before ingest, if needed.
                    c.result = Window(c.item, c.epoch, c.data, outputRate)
                    return
                }
            }
        }
    }
}
