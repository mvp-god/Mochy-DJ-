package com.mochyy.mochymusic.crossmix

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import kotlin.math.roundToInt

/** Versioned source-scoped cache. Old v7 records lack absolute evidence/source identity; never infer either. */
internal object NativeAnalysisCacheCodec {
    const val Version = 10
    private const val LegacyVersion = 8
    private const val MaxCachedArray = 200_000
    private const val MaxFileBytes = 10L * 1024 * 1024
    private val fingerprint = Regex("[0-9a-f]{64}")
    data class Stored(val source: String, val analysis: TrackAnalysis)

    fun read(file: File, expectedSource: String? = null): Stored? = runCatching {
        require(file.isFile && file.length() in 1..MaxFileBytes)
        DataInputStream(BufferedInputStream(file.inputStream())).use { input ->
            val version = input.readInt()
            require(version == Version || version == LegacyVersion)
            val source = input.readUTF()
            require(fingerprint.matches(source) && (expectedSource == null || source == expectedSource))
            val analysis = TrackAnalysis(
                analyzedMs = input.readLong(),
                complete = input.readBoolean(),
                bpm = input.readFloat().takeUnless { it.isNaN() },
                bpmConfidence = input.readFloat(),
                beatsMs = input.readLongArray(),
                barBeats = input.readIntArray(),
                sectionBars = input.readIntArray(),
                key = input.readUTF().ifBlank { null },
                keyConfidence = input.readFloat(),
                leadingSilenceEndMs = input.readLong(),
                trailingSilenceStartMs = input.readLong(),
                energy = input.readFloatArray(),
                bass = input.readFloatArray(),
                brightness = input.readFloatArray(),
                vibe = Vibe(input.readFloat(), input.readFloat(), input.readFloat(), input.readFloat(), input.readBoolean()),
                vocal = input.readFloatArray(),
                waveform = input.readFloatArray(),
                peakRms = input.readFloatArray(),
                queenMaryRhythm = if (version == Version) input.readBoolean() else false,
                queenMaryReviewed = if (version == Version) input.readBoolean() else false,
            )
            require(input.read() == -1)
            require(analysis.analyzedMs > 0 && analysis.bpm?.let { it.isFinite() && it > 0 } != false)
            require(analysis.bpmConfidence in 0f..1f && analysis.keyConfidence in 0f..1f)
            require(analysis.barBeats.all { it in analysis.beatsMs.indices } && analysis.sectionBars.all { it in analysis.barBeats.indices })
            require(analysis.beatsMs.all { it in 0..analysis.analyzedMs + 1000L })
            require((1 until analysis.beatsMs.size).all { analysis.beatsMs[it] > analysis.beatsMs[it-1] })
            require(listOf(analysis.vibe.energy, analysis.vibe.brightness, analysis.vibe.danceability, analysis.vibe.bassWeight).all { it in 0f..1f })
            Stored(source, analysis)
        }
    }.getOrNull()

    /** Read only the short header for playlist BPM display. Decode no waveform arrays. */
    fun readReliableBpm(file: File): Int? = runCatching {
        require(file.isFile && file.length() in 1..MaxFileBytes)
        DataInputStream(BufferedInputStream(file.inputStream(), 128)).use { input ->
            val version = input.readInt()
            require((version == Version || version == LegacyVersion) && fingerprint.matches(input.readUTF()))
            require(input.readLong() > 0L)
            input.readBoolean()
            val bpm = input.readFloat()
            val confidence = input.readFloat()
            val count = input.readInt()
            if (bpm.isFinite() && bpm > 0f && confidence in 0.35f..1f && count in 16..MaxCachedArray &&
                file.length() >= count.toLong() * 8 + 96) bpm.roundToInt() else null
        }
    }.getOrNull()

    fun write(file: File, source: String, analysis: TrackAnalysis) {
        require(fingerprint.matches(source))
        DataOutputStream(BufferedOutputStream(file.outputStream())).use { out ->
            out.writeInt(Version)
            out.writeUTF(source)
            out.writeLong(analysis.analyzedMs)
            out.writeBoolean(analysis.complete)
            out.writeFloat(analysis.bpm ?: Float.NaN)
            out.writeFloat(analysis.bpmConfidence)
            out.writeLongArray(analysis.beatsMs)
            out.writeIntArray(analysis.barBeats)
            out.writeIntArray(analysis.sectionBars)
            out.writeUTF(analysis.key.orEmpty())
            out.writeFloat(analysis.keyConfidence)
            out.writeLong(analysis.leadingSilenceEndMs)
            out.writeLong(analysis.trailingSilenceStartMs)
            out.writeFloatArray(analysis.energy)
            out.writeFloatArray(analysis.bass)
            out.writeFloatArray(analysis.brightness)
            out.writeFloat(analysis.vibe.energy)
            out.writeFloat(analysis.vibe.danceability)
            out.writeFloat(analysis.vibe.brightness)
            out.writeFloat(analysis.vibe.bassWeight)
            out.writeBoolean(analysis.vibe.minor)
            out.writeFloatArray(analysis.vocal)
            out.writeFloatArray(analysis.waveform)
            out.writeFloatArray(analysis.peakRms)
            out.writeBoolean(analysis.queenMaryRhythm)
            out.writeBoolean(analysis.queenMaryReviewed)
        }
    }
    private fun DataInputStream.count(): Int = readInt().also { require(it in 0..MaxCachedArray) }
    private fun DataInputStream.readLongArray(): LongArray = LongArray(count()) { readLong() }
    private fun DataInputStream.readIntArray(): IntArray = IntArray(count()) { readInt() }
    private fun DataInputStream.readFloatArray(): FloatArray = FloatArray(count()) { readFloat().also { require(it in 0f..1f) } }
    private fun DataOutputStream.writeLongArray(values: LongArray) {
        require(values.size <= MaxCachedArray)
        writeInt(values.size); values.forEach(::writeLong)
    }
    private fun DataOutputStream.writeIntArray(values: IntArray) {
        require(values.size <= MaxCachedArray)
        writeInt(values.size); values.forEach(::writeInt)
    }
    private fun DataOutputStream.writeFloatArray(values: FloatArray) {
        require(values.size <= MaxCachedArray)
        writeInt(values.size); values.forEach(::writeFloat)
    }
}
