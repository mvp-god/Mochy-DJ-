package com.mochyy.mochymusic.playback.dj

/**
 * Pure policy for Lyra Voice Engine progressive Fish Audio playback (3.5.10 A2).
 * Verifies real complete decodable MPEG Layer-III frames after any leading ID3v2 tag
 * so progressive playback never clips initial syllables on ID3-only or partial-frame prefixes.
 */
internal object LyraProgressiveStreamPolicy {
    const val MinStartBytes = 16 * 1024L
    const val MinStartDecodableMs = 300L
    const val MaxProbeBytes = 96 * 1024
    const val ExplicitStartTimeoutMs = 35_000L
    const val NormalStartTimeoutMs = 14_000L
    fun startTimeout(opening: Boolean) = if (opening) ExplicitStartTimeoutMs else NormalStartTimeoutMs
    fun latency(model: String) = if (model == "s3-pro") "low" else "balanced"
    fun speculativeBackoff(status: Int, retryAfter: String?) =
        status in setOf(401, 402, 403, 429) || !retryAfter.isNullOrBlank()

    /** Verifies ID3 tag or MPEG audio frame sync header on initial stream bytes. */
    fun hasValidMp3Header(bytes: ByteArray, length: Int = bytes.size): Boolean {
        if (length < 4) return false
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF
        val isId3 = b0 == 'I'.code && b1 == 'D'.code && b2 == '3'.code
        val isMpegSync = b0 == 0xFF && (b1 and 0xE0) == 0xE0
        return isId3 || isMpegSync
    }

    /** Returns total byte size of a leading ID3v2 tag (0 if absent, -1 if header incomplete). */
    fun parseId3v2Size(bytes: ByteArray, length: Int = bytes.size): Int {
        if (length < 3) return -1
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF
        if (b0 != 'I'.code || b1 != 'D'.code || b2 != '3'.code) return 0
        if (length < 10) return -1
        val flags = bytes[5].toInt() and 0xFF
        val s0 = bytes[6].toInt() and 0x7F
        val s1 = bytes[7].toInt() and 0x7F
        val s2 = bytes[8].toInt() and 0x7F
        val s3 = bytes[9].toInt() and 0x7F
        val body = (s0 shl 21) or (s1 shl 14) or (s2 shl 7) or s3
        val footer = if ((flags and 0x10) != 0) 10 else 0
        return 10 + body + footer
    }

    private val Mpeg1L3Bitrates = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0)
    private val Mpeg2L3Bitrates = intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0)
    private val Mpeg1Rates = intArrayOf(44100, 48000, 32000, 0)
    private val Mpeg2Rates = intArrayOf(22050, 24000, 16000, 0)
    private val Mpeg25Rates = intArrayOf(11025, 12000, 8000, 0)

    /**
     * Counts total milliseconds of complete, decodable MPEG Layer-III frames present in
     * [bytes]`[0 until length]` after any leading ID3v2 tag. Never mutates or drops byte 0.
     */
    fun countDecodableMp3Ms(bytes: ByteArray, length: Int = bytes.size): Long {
        if (length < 4) return 0L
        var offset = parseId3v2Size(bytes, length)
        if (offset < 0 || offset + 4 > length) return 0L
        var totalMs = 0.0
        var scanned = 0
        while (offset + 4 <= length && scanned < 256) {
            val b0 = bytes[offset].toInt() and 0xFF
            val b1 = bytes[offset + 1].toInt() and 0xFF
            if (b0 != 0xFF || (b1 and 0xE0) != 0xE0) {
                offset++
                continue
            }
            val versionBits = (b1 ushr 3) and 0x03
            val layerBits = (b1 ushr 1) and 0x03
            val b2 = bytes[offset + 2].toInt() and 0xFF
            val bitrateIdx = (b2 ushr 4) and 0x0F
            val rateIdx = (b2 ushr 2) and 0x03
            val padding = (b2 ushr 1) and 0x01
            if (versionBits == 1 || layerBits != 1 || bitrateIdx !in 1..14 || rateIdx !in 0..2) {
                offset++
                continue
            }
            val mpeg1 = versionBits == 3
            val kbps = if (mpeg1) Mpeg1L3Bitrates[bitrateIdx] else Mpeg2L3Bitrates[bitrateIdx]
            val sampleRate = when (versionBits) {
                3 -> Mpeg1Rates[rateIdx]
                2 -> Mpeg2Rates[rateIdx]
                0 -> Mpeg25Rates[rateIdx]
                else -> 0
            }
            if (kbps <= 0 || sampleRate <= 0) {
                offset++
                continue
            }
            val coeff = if (mpeg1) 144_000 else 72_000
            val frameSize = (coeff * kbps) / sampleRate + padding
            if (frameSize < 4 || offset + frameSize > length) break
            val samplesPerFrame = if (mpeg1) 1152.0 else 576.0
            totalMs += samplesPerFrame * 1000.0 / sampleRate
            offset += frameSize
            scanned++
        }
        return totalMs.toLong()
    }

    /**
     * True when enough complete decodable MP3 frames have arrived to start progressive
     * playback without clipping initial syllables, OR when a short clip finished cleanly with valid frames.
     */
    fun hasStartBuffer(
        bytes: ByteArray,
        length: Int = bytes.size,
        streamFinished: Boolean,
        minDecodableMs: Long = MinStartDecodableMs,
    ): Boolean {
        val ms = countDecodableMp3Ms(bytes, length)
        if (ms >= minDecodableMs) return true
        return streamFinished && ms > 0L
    }

    /**
     * Progressive streaming is used only for uncached single-part Fish Audio
     * cloud synthesis; cached/staged hits already play locally with zero network wait.
     */
    fun shouldUseProgressive(
        provider: String,
        singlePart: Boolean,
        hasCacheHit: Boolean,
        hasStagedHit: Boolean,
    ): Boolean = provider == "fish" && singlePart && !hasCacheHit && !hasStagedHit
}
