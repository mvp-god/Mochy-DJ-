package com.mochyy.mochymusic.playback.audio

import kotlin.math.abs
import kotlin.math.min

/** The supplied WAVs are the only DJ QORE drop sources. */
internal object CrossmixDjDrops {
    enum class Family { SHORT, MEDIUM, LONG }

    data class DropPreset(val id: String, val family: Family, val durationMs: Int, val rmsDb: Float)

    val bank = listOf(
        DropPreset("dj_1", Family.SHORT, 1025, -21.31f),
        DropPreset("dj_2", Family.MEDIUM, 2112, -17.56f),
        DropPreset("dj_3", Family.MEDIUM, 2400, -20.82f),
        DropPreset("dj_4", Family.MEDIUM, 2688, -23.31f),
        DropPreset("dj_5", Family.MEDIUM, 2592, -20.01f),
        DropPreset("dj_6", Family.MEDIUM, 1985, -16.1f),
        DropPreset("dj_7", Family.MEDIUM, 2064, -16.31f),
        DropPreset("dj_8", Family.SHORT, 1056, -20.67f),
        DropPreset("dj_9", Family.SHORT, 1724, -19.46f),
        DropPreset("dj_10", Family.LONG, 3250, -16.77f),
        DropPreset("dj_11", Family.LONG, 3565, -19.31f),
    )

    fun shouldTriggerContextual(
        transitionsSinceLastDrop: Int,
        energyDelta: Float,
        vocalActive: Boolean,
        clockSpeechActive: Boolean,
        isSessionOpening: Boolean,
    ): Boolean = !clockSpeechActive && !vocalActive &&
        (isSessionOpening || transitionsSinceLastDrop >= if (energyDelta >= .15f) 1 else 2)

    fun shouldTrigger(
        transitionsSinceLastDrop: Int,
        vocalActive: Boolean,
        clockSpeechActive: Boolean,
        isSessionOpening: Boolean,
    ): Boolean = !clockSpeechActive && !vocalActive && (isSessionOpening || transitionsSinceLastDrop >= 3)

    fun sessionAccentDue(positionMs: Long, durationMs: Long, elapsedSinceAccentMs: Long, localGridReady: Boolean): Boolean =
        positionMs >= 16_000L && durationMs > 0L && durationMs - positionMs >= 10_000L &&
            elapsedSinceAccentMs >= (if (localGridReady) 45_000L else 25_000L)

    fun selectWeightedPreset(
        family: Family?,
        recentIds: Collection<String>,
        energy: Float,
        vocalBusy: Boolean,
    ): DropPreset {
        val candidates = bank.filter { family == null || it.family == family }
        val pool = if (vocalBusy || energy < .45f) {
            candidates.filter { it.rmsDb <= -19f && it.family != Family.LONG }.ifEmpty { candidates }
        } else candidates
        val unheard = pool.filter { it.id !in recentIds }
        if (unheard.isEmpty()) {
            val oldest = recentIds.first { id -> pool.any { it.id == id } }
            return pool.first { it.id == oldest }
        }
        val last = bank.firstOrNull { it.id == recentIds.lastOrNull() }
        val ranked = unheard.filter { it.family != last?.family }.ifEmpty { unheard }
        val desiredRms = -23f + energy.coerceIn(0f, 1f) * 7f
        return ranked.minBy { abs(it.rmsDb - desiredRms) }
    }

    private const val MaxDecodedCacheBytes = 6 * 1024 * 1024
    @Volatile private var assetLoader: ((String) -> ByteArray?)? = null
    private val decodedCache = object : LinkedHashMap<String, FloatArray>(32, 0.75f, true) {
        private var cachedBytes = 0
        override fun put(key: String, value: FloatArray): FloatArray? {
            val prev = super.put(key, value)
            if (prev != null) cachedBytes -= prev.size * 4
            cachedBytes += value.size * 4
            val it = entries.iterator()
            while (cachedBytes > MaxDecodedCacheBytes && it.hasNext()) {
                val eldest = it.next()
                cachedBytes -= eldest.value.size * 4
                it.remove()
            }
            return prev
        }
        override fun clear() {
            super.clear()
            cachedBytes = 0
        }
    }

    /** Installs a custom asset byte reader (Android AssetManager or unit-test file reader). */
    fun installAssetLoader(loader: ((String) -> ByteArray?)?) {
        synchronized(decodedCache) {
            if (assetLoader !== loader) {
                assetLoader = loader
                decodedCache.clear()
            }
        }
    }

    fun loadBasePcm(): FloatArray? = load("base", 48_000)?.takeIf { it.size == 354_462 }

    fun loadPcm(preset: DropPreset, sampleRate: Int): FloatArray =
        load(preset.id, sampleRate.coerceIn(8_000, 96_000)) ?: FloatArray(0)

    private fun load(id: String, rate: Int): FloatArray? {
        val key = "$id@$rate"
        val loader = synchronized(decodedCache) {
            decodedCache[key]?.let { return it }
            assetLoader
        } ?: return null
        val pcm = loader("dj_qore/sfx/$id.wav")?.let { decodeWavMono16(it, rate) } ?: return null
        return synchronized(decodedCache) {
            if (assetLoader !== loader) return@synchronized null
            decodedCache[key] = pcm
            pcm
        }
    }

    /** Minimal RIFF/WAVE PCM16 mono parser with linear resampling (zero external dependencies). */
    internal fun decodeWavMono16(bytes: ByteArray, targetRate: Int): FloatArray? {
        if (bytes.size < 44) return null
        var pcmFormatFound = false
        if (bytes[0] != 'R'.code.toByte() || bytes[1] != 'I'.code.toByte() ||
            bytes[2] != 'F'.code.toByte() || bytes[3] != 'F'.code.toByte() ||
            bytes[8] != 'W'.code.toByte() || bytes[9] != 'A'.code.toByte() ||
            bytes[10] != 'V'.code.toByte() || bytes[11] != 'E'.code.toByte()
        ) return null
        fun u16(off: Int): Int = (bytes[off].toInt() and 0xFF) or ((bytes[off + 1].toInt() and 0xFF) shl 8)
        fun u32(off: Int): Int = u16(off) or (u16(off + 2) shl 16)
        var pos = 12
        var channels = 1
        var srcRate = 48_000
        var bits = 16
        var dataOffset = -1
        var dataSize = 0
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4, Charsets.US_ASCII)
            val size = u32(pos + 4)
            if (size < 0 || size > bytes.size - pos - 8) break
            if (id == "fmt " && size >= 16) {
                val audioFmt = u16(pos + 8)
                if (audioFmt != 1) return null
                channels = u16(pos + 10)
                srcRate = u32(pos + 12)
                if (channels !in 1..2 || srcRate !in 8_000..96_000) return null
                bits = u16(pos + 22)
                if (bits != 16) return null
                pcmFormatFound = true
            } else if (id == "data") {
                dataOffset = pos + 8
                dataSize = size
                break
            }
            pos += 8 + size + (size and 1)
        }
        if (!pcmFormatFound || dataOffset < 0 || dataSize < 4 || targetRate !in 8_000..96_000) return null
        val frameBytes = channels * 2
        val srcFrames = dataSize / frameBytes
        if (srcFrames <= 0) return null
        val mono = FloatArray(srcFrames)
        var p = dataOffset
        for (i in 0 until srcFrames) {
            var acc = 0f
            for (ch in 0 until channels) {
                val s = (bytes[p].toInt() and 0xFF) or (bytes[p + 1].toInt() shl 8)
                acc += s / 32768f
                p += 2
            }
            mono[i] = acc / channels
        }
        if (srcRate == targetRate) return mono
        val dstFrames = ((srcFrames.toLong() * targetRate) / srcRate).toInt().coerceAtLeast(1)
        val resampled = FloatArray(dstFrames)
        val ratio = srcRate.toDouble() / targetRate.toDouble()
        for (i in 0 until dstFrames) {
            val srcPos = i * ratio
            val idx = srcPos.toInt().coerceIn(0, srcFrames - 1)
            val next = (idx + 1).coerceAtMost(srcFrames - 1)
            val frac = (srcPos - idx).toFloat()
            resampled[i] = mono[idx] + (mono[next] - mono[idx]) * frac
        }
        return resampled
    }

}

/** One arm owns one clip. The PCM clock may jump forward, but a repeated timestamp
 * must never play an already consumed transient a second time. */
internal class RenderDrop(
    val preset: CrossmixDjDrops.DropPreset,
    val token: Long,
    val startFrame: Int,
    val rate: Int,
) {
    private val pcm = CrossmixDjDrops.loadPcm(preset, rate)
    val activeRms: Float = CrossmixMasterBalance.activeWindowRms(pcm, threshold = 0.01f).coerceAtLeast(0.08f)
    @Volatile var cursor = 0
        private set
    val complete get() = cursor >= pcm.size
    @Volatile var peak = 0f
        private set
    @Volatile private var squares = 0.0
    val rms get() = kotlin.math.sqrt(squares / cursor.coerceAtLeast(1)).toFloat()

    fun openingSample(outputFrame: Long, outputRate: Int, gain: Float = 1f): Float {
        val position = outputFrame * rate.toDouble() / outputRate
        val index = position.toInt()
        if (index >= pcm.lastIndex) {
            cursor = pcm.size
            return 0f
        }
        val interpolated = pcm[index] + (pcm[index + 1] - pcm[index]) * (position - index).toFloat()
        val fadeOut = min(1f, (pcm.size - index) * 200f / rate)
        val value = CrossmixMasterBalance.softBusCompress(interpolated * gain * fadeOut)
        peak = maxOf(peak, kotlin.math.abs(value))
        squares += value.toDouble() * value * rate / outputRate
        cursor = index
        return value
    }

    private val outputMeter = CrossmixMasterBalance.Meter()
    val outputPeak get() = outputMeter.peak
    val outputRms get() = outputMeter.rms
    fun observeOutput(value: Float) { outputMeter.observe(value) }

    fun sample(frame: Int, level: Float): Float {
        if (frame < cursor || complete) return 0f
        if (frame >= pcm.size) {
            cursor = pcm.size
            return 0f
        }
        cursor = frame + 1
        val value = pcm[frame] * level * min(1f, (pcm.size - frame) * 200f / rate)
        peak = maxOf(peak, kotlin.math.abs(value))
        squares += value.toDouble() * value
        return value
    }
}
