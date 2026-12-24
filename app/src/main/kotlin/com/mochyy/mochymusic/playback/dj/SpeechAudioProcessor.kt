package com.mochyy.mochymusic.playback.dj

import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder

@UnstableApi
@Suppress("DEPRECATION")
internal class SpeechAudioProcessor(private val gainDb: Int,
    private val profile: SpeechMasteringProfile = SpeechMasteringProfile.ADAPTIVE,
    private val positionMeterEnabled: Boolean = false) : AudioProcessor {
    private var pending = AudioProcessor.AudioFormat.NOT_SET
    private var buffer: ByteBuffer = AudioProcessor.EMPTY_BUFFER
    private var output: ByteBuffer = AudioProcessor.EMPTY_BUFFER
    private var ended = false
    private var frame = ShortArray(0)
    private var framesBeforeSignal = 0L
    @Volatile var firstSignalPositionMs: Long? = null
        private set
    @Volatile var hasSignal = false
        private set
    @Volatile var level = 0f
        private set
    @Volatile private var levelAtMs = 0L

    /** Ignore a decoder's last sample when the voice is buffering or draining. */
    fun recentLevel(now: Long): Float? =
        level.takeIf { levelAtMs > 0L && now - levelAtMs in 0L..320L }

    // Position buckets are only enabled for a single continuous local clip.
    @Volatile private var positionEnvelope: SpeechPositionEnvelope? = null
    private var positionLost = false

    fun positionedLevel(positionMs: Long): Float? = positionEnvelope?.levelAt(positionMs)

    private fun resetPositionEnvelope() {
        // A flush after data was processed invalidates the zero-origin mapping.
        // Fall back to the pre-existing recent PCM meter, not a guessed offset.
        if (positionEnvelope?.hasFrames == true) positionLost = true
        positionEnvelope = if (positionMeterEnabled && !positionLost && pending.sampleRate > 0)
            SpeechPositionEnvelope(pending.sampleRate) else null
    }

    private var limiter = SpeechLimiter(gainDb, 48000, balance = true)

    override fun configure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount < 1)
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        pending = inputAudioFormat
        return inputAudioFormat
    }
    override fun isActive(): Boolean = pending != AudioProcessor.AudioFormat.NOT_SET
    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytes = inputBuffer.remaining()
        if (bytes == 0) return
        check(frame.isNotEmpty() && bytes % (frame.size * 2) == 0)
        if (buffer.capacity() < bytes) buffer = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())
        else buffer.clear()
        inputBuffer.order(ByteOrder.nativeOrder())
        var peak = 0
        val envelope = positionEnvelope
        while (inputBuffer.hasRemaining()) {
            for (i in frame.indices) frame[i] = inputBuffer.short
            limiter.apply(frame)
            if (!hasSignal) {
                if (FmLyraReliability.audibleSignal(frame)) {
                    firstSignalPositionMs = framesBeforeSignal * 1000L / pending.sampleRate.coerceAtLeast(1)
                    hasSignal = true
                } else framesBeforeSignal++
            }
            var framePeak = 0
            for (sample in frame) {
                framePeak = maxOf(framePeak, kotlin.math.abs(sample.toInt()))
                buffer.putShort(sample)
            }
            peak = maxOf(peak, framePeak)
            envelope?.recordFrame(framePeak)
        }
        level = kotlin.math.sqrt(peak / 32768f).coerceIn(0f,1f)
        levelAtMs = SystemClock.elapsedRealtime()
        buffer.flip()
        output = buffer
    }
    override fun queueEndOfStream() { positionEnvelope?.finish(); ended = true }
    override fun getOutput(): ByteBuffer { val out = output; output = AudioProcessor.EMPTY_BUFFER; return out }
    override fun isEnded(): Boolean = ended && output === AudioProcessor.EMPTY_BUFFER
    @Deprecated("Deprecated in AudioProcessor")
    override fun flush() {
        output = AudioProcessor.EMPTY_BUFFER
        ended = false
        level = 0f
        levelAtMs = 0L
        resetPositionEnvelope()
        if (pending != AudioProcessor.AudioFormat.NOT_SET) {
            frame = ShortArray(pending.channelCount)
            limiter = SpeechLimiter(gainDb, pending.sampleRate, balance = true,
                profile = profile, channels = pending.channelCount)
        }
    }
    @Deprecated("Deprecated in AudioProcessor")
    override fun reset() {
        pending = AudioProcessor.AudioFormat.NOT_SET
        hasSignal = false
        firstSignalPositionMs = null
        framesBeforeSignal = 0L
        level = 0f
        flush()
        buffer = AudioProcessor.EMPTY_BUFFER
        frame = ShortArray(0)
    }
}

