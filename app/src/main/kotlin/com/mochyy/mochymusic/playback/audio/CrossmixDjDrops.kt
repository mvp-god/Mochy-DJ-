package com.mochyy.mochymusic.playback.audio

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/**
 * Original procedural non-vocal DJ Drop bank (24 distinct synthesized variants across
 * 5 families) for Qore Live DJ.
 *
 * Per 3.5.1 specification (A3): zero commercial samples, zero remote calls per mix,
 * zero Android TTS substitution. Spoken vocal DJ drops remain explicitly partial
 * until user-provided or Fish-authorized local clips are supplied.
 */
internal object CrossmixDjDrops {
    const val VocalClipsStatus = "PARTIAL_INSTRUMENTAL_SYNTH_ONLY"

    enum class Family { PARTY, LATIN, CLUB, CHILL, IDENTITY }

    data class DropPreset(
        val id: String,
        val family: Family,
        val baseFreqHz: Float,
        val sweepHz: Float,
        val durationMs: Int,
        val bursts: Int,
        val noiseMix: Float,
    ) {
        /** These fill patterns require a proven local pulse. Sweeps, chimes and impacts do not. */
        val requiresGrid get() = id in rhythmicIds
    }
    private val rhythmicIds = setOf("latin_timbale_fill", "latin_clave_lift")

    /** 24 original non-vocal procedural drop presets across all 5 families. */
    val bank: List<DropPreset> = listOf(
        // PARTY (5)
        DropPreset("party_horn_up", Family.PARTY, 440f, 220f, 650, 2, 0.15f),
        DropPreset("party_crowd_swell", Family.PARTY, 260f, 180f, 900, 1, 0.72f),
        DropPreset("party_stinger_double", Family.PARTY, 520f, -120f, 520, 2, 0.20f),
        DropPreset("party_riser_pop", Family.PARTY, 320f, 480f, 750, 1, 0.45f),
        DropPreset("party_celebration_hit", Family.PARTY, 392f, 140f, 600, 3, 0.28f),
        // LATIN (5)
        DropPreset("latin_timbale_fill", Family.LATIN, 310f, 90f, 550, 3, 0.35f),
        DropPreset("latin_brass_stab", Family.LATIN, 466f, 60f, 480, 2, 0.12f),
        DropPreset("latin_clave_lift", Family.LATIN, 620f, 140f, 420, 3, 0.25f),
        DropPreset("latin_sabor_sweep", Family.LATIN, 280f, 340f, 720, 1, 0.55f),
        DropPreset("latin_fiesta_burst", Family.LATIN, 500f, 190f, 580, 2, 0.22f),
        // CLUB (5)
        DropPreset("club_sub_drop", Family.CLUB, 110f, -72f, 850, 1, 0.10f),
        DropPreset("club_laser_sweep", Family.CLUB, 980f, -760f, 500, 1, 0.18f),
        DropPreset("club_airhorn_triple", Family.CLUB, 390f, 45f, 700, 3, 0.14f),
        DropPreset("club_white_impact", Family.CLUB, 180f, -90f, 680, 1, 0.78f),
        DropPreset("club_synth_riser", Family.CLUB, 240f, 620f, 820, 1, 0.35f),
        // CHILL (4)
        DropPreset("chill_warm_chime", Family.CHILL, 528f, 0f, 900, 1, 0.08f),
        DropPreset("chill_soft_wash", Family.CHILL, 220f, 110f, 950, 1, 0.60f),
        DropPreset("chill_shimmer_pad", Family.CHILL, 432f, 40f, 880, 2, 0.18f),
        DropPreset("chill_velvet_down", Family.CHILL, 300f, -140f, 800, 1, 0.42f),
        // IDENTITY (5)
        DropPreset("identity_qore_opening", Family.IDENTITY, 330f, 330f, 1100, 2, 0.30f),
        DropPreset("identity_qore_pulse", Family.IDENTITY, 440f, 110f, 620, 2, 0.20f),
        DropPreset("identity_live_spark", Family.IDENTITY, 587f, 180f, 540, 2, 0.25f),
        DropPreset("identity_session_chime", Family.IDENTITY, 494f, 90f, 760, 1, 0.16f),
        DropPreset("identity_dj_signature", Family.IDENTITY, 370f, 250f, 680, 3, 0.24f),
    )

    /** Spacing & safety gate: never overlap vocals, clock speech, or consecutive drops. */
    fun shouldTrigger(
        transitionsSinceLastDrop: Int,
        vocalActive: Boolean,
        clockSpeechActive: Boolean,
        isSessionOpening: Boolean,
    ): Boolean {
        if (clockSpeechActive) return false
        if (isSessionOpening) return !vocalActive
        return !vocalActive && transitionsSinceLastDrop >= 3
    }

    /** Contextual DJ QORE drop gate: triggers on energy lifts or every 2 transitions, never consecutive or during Lyra clock. */
    fun shouldTriggerContextual(
        transitionsSinceLastDrop: Int,
        energyDelta: Float,
        vocalActive: Boolean,
        clockSpeechActive: Boolean,
        isSessionOpening: Boolean,
    ): Boolean {
        if (clockSpeechActive || vocalActive) return false
        if (isSessionOpening) return true
        val minSpacing = if (energyDelta >= 0.15f) 1 else 2
        return transitionsSinceLastDrop >= minSpacing
    }

    /** Rotates preset cleanly without repeating the last used ID or family when possible. */
    /** A non-grid one-shot is a musical accent, not a beat-match. Keep it away from
     * track boundaries, with an explicit session cooldown independent of deck B. */
    fun sessionAccentDue(positionMs: Long, durationMs: Long, elapsedSinceAccentMs: Long, localGridReady: Boolean): Boolean =
        positionMs >= 16_000L && durationMs > 0L && durationMs - positionMs >= 10_000L &&
            elapsedSinceAccentMs >= (if (localGridReady) 45_000L else 25_000L)

    fun selectPreset(
        family: Family,
        lastPresetId: String?,
        seed: Int,
    ): DropPreset = selectWeightedPreset(
        family = family,
        recentIds = if (lastPresetId != null) listOf(lastPresetId) else emptyList(),
        energy = 0.7f,
        vocalBusy = false,
        seed = seed,
    )

    /**
     * P03-A01: Bag-without-replacement selection by family, energy, and vocal safety.
     * Never repeats any compatible candidate until the eligible pool is exhausted.
     */
    fun selectWeightedPreset(
        family: Family?,
        recentIds: Collection<String>,
        energy: Float,
        vocalBusy: Boolean,
        seed: Int,
        beatMatched: Boolean = true,
    ): DropPreset {
        val recent = recentIds.toSet()
        val compatible = bank.filter { p ->
            (beatMatched || !p.requiresGrid) &&
                (!vocalBusy || p.family == Family.CHILL || p.family == Family.IDENTITY || p.bursts <= 2)
        }
        val basePool = compatible.filter { family == null || it.family == family }.ifEmpty { compatible }
        // A new rotation cycle stays within the compatible pool: never escape into an
        // incompatible grid-dependent or vocal-heavy preset simply to avoid repetition.
        val fresh = basePool.filter { it.id !in recent }.ifEmpty { basePool }
        val preferred = if (energy < 0.45f) {
            fresh.filter { it.family == Family.CHILL || it.family == Family.IDENTITY }.ifEmpty { fresh }
        } else {
            fresh
        }
        return preferred[(seed and Int.MAX_VALUE) % preferred.size]
    }

    // ── P02-A03/A04: Pure-Kotlin lazy, bounded (<= 6 MiB) WAV PCM16 Signature Sound Bank ──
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
    @Synchronized fun installAssetLoader(loader: ((String) -> ByteArray?)?) {
        if (assetLoader !== loader) {
            assetLoader = loader
            decodedCache.clear()
        }
    }

    /** Loads the original WAV one-shot from assets/dj_qore/sfx/<id>.wav, falling back to procedural synth. */
    fun loadPcm(preset: DropPreset, sampleRate: Int): FloatArray {
        val rate = sampleRate.coerceIn(8_000, 96_000)
        val cacheKey = "${preset.id}@$rate"
        synchronized(decodedCache) {
            decodedCache[cacheKey]?.let { return it }
        }
        val wavBytes = assetLoader?.invoke("dj_qore/sfx/${preset.id}.wav")
        val decoded = wavBytes?.let { decodeWavMono16(it, rate) } ?: synthesize(preset, rate)
        synchronized(decodedCache) {
            decodedCache[cacheKey] = decoded
        }
        return decoded
    }

    /** Minimal RIFF/WAVE PCM16 mono parser with linear resampling (zero external dependencies). */
    internal fun decodeWavMono16(bytes: ByteArray, targetRate: Int): FloatArray? {
        if (bytes.size < 44) return null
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
            if (size < 0 || pos + 8 + size > bytes.size) break
            if (id == "fmt " && size >= 16) {
                val audioFmt = u16(pos + 8)
                if (audioFmt != 1) return null
                channels = u16(pos + 10).coerceIn(1, 2)
                srcRate = u32(pos + 12).coerceIn(8_000, 96_000)
                bits = u16(pos + 22)
                if (bits != 16) return null
            } else if (id == "data") {
                dataOffset = pos + 8
                dataSize = size
                break
            }
            pos += 8 + size + (size and 1)
        }
        if (dataOffset < 0 || dataSize < 4) return null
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

    /** Synthesizes a bounded mono PCM buffer with phase-accumulated family-distinct DSP outside the audio callback. */
    fun synthesize(preset: DropPreset, sampleRate: Int): FloatArray {
        val rate = sampleRate.coerceIn(8_000, 96_000)
        val total = ((rate.toLong() * preset.durationMs) / 1_000L).toInt().coerceIn(256, rate * 2)
        val out = FloatArray(total)
        val burstLen = (total / preset.bursts.coerceAtLeast(1)).coerceAtLeast(64)
        var seed = preset.id.hashCode() xor 0x5F37_59DF
        var prev = 0f
        var lp = 0f
        var phase1 = 0.0
        var phase2 = 0.0
        var phase3 = 0.0
        for (i in 0 until total) {
            seed = seed * 1_664_525 + 1_013_904_223
            val white = (seed ushr 9) * (1f / 4_194_304f) - 1f
            val bright = (white - prev) * 0.5f
            prev = white
            lp += (white - lp) * 0.14f
            val p = i.toFloat() / total
            val localP = (i % burstLen).toFloat() / burstLen
            val freq = (preset.baseFreqHz + preset.sweepHz * p).coerceAtLeast(32f).toDouble()
            phase1 += 2.0 * PI * freq / rate
            val tone = when (preset.family) {
                Family.PARTY -> {
                    // Brassy detuned horn stack (1x + 1.007x + 2x harmonic)
                    phase2 += 2.0 * PI * (freq * 1.007) / rate
                    phase3 += 2.0 * PI * (freq * 2.0) / rate
                    (sin(phase1) * 0.52 + sin(phase2) * 0.34 + sin(phase3) * 0.22).toFloat()
                }
                Family.LATIN -> {
                    // Resonant metallic timbale/clave partials (1x + 1.58x + 2.42x)
                    phase2 += 2.0 * PI * (freq * 1.58) / rate
                    phase3 += 2.0 * PI * (freq * 2.42) / rate
                    (sin(phase1) * 0.58 + sin(phase2) * 0.28 + sin(phase3) * 0.16).toFloat()
                }
                Family.CLUB -> {
                    // Punchy sub/laser/airhorn with sub-octave weight & fifth
                    phase2 += 2.0 * PI * (freq * 0.5) / rate
                    phase3 += 2.0 * PI * (freq * 1.498) / rate
                    val raw = sin(phase1) * 0.62 + sin(phase2) * 0.28 + sin(phase3) * 0.20
                    kotlin.math.tanh(raw * 1.25).toFloat()
                }
                Family.CHILL -> {
                    // Warm harmonic bell/chime (1x + 1.5x + 2x soft sine)
                    phase2 += 2.0 * PI * (freq * 1.5) / rate
                    phase3 += 2.0 * PI * (freq * 2.0) / rate
                    (sin(phase1) * 0.65 + sin(phase2) * 0.22 + sin(phase3) * 0.13).toFloat()
                }
                Family.IDENTITY -> {
                    // HiQore emerald signature triad (1x + 1.25x major third + 1.5x fifth)
                    phase2 += 2.0 * PI * (freq * 1.25) / rate
                    phase3 += 2.0 * PI * (freq * 1.5) / rate
                    (sin(phase1) * 0.54 + sin(phase2) * 0.28 + sin(phase3) * 0.24).toFloat()
                }
            }
            val decay = when (preset.family) {
                Family.CHILL -> 2.4
                Family.LATIN -> 5.2
                else -> 3.6
            }
            val env = min(1f, localP * 20f) * exp(-localP * decay).toFloat() * (1f - 0.20f * p)
            val noise = if (preset.family == Family.CHILL) lp * 1.4f else bright
            out[i] = (tone * (1f - preset.noiseMix) + noise * preset.noiseMix) * env * 0.48f
        }
        // Offline active-window RMS normalization (P02-A01): ensures every preset starts at a
        // consistent calibrated loudness (~0.20 active RMS, peak <= 0.58) without per-frame work.
        val activeRms = CrossmixMasterBalance.activeWindowRms(out, threshold = 0.01f)
        if (activeRms > 0.005f) {
            var maxAbs = 0f
            for (s in out) maxAbs = maxOf(maxAbs, kotlin.math.abs(s))
            val targetScale = (0.20f / activeRms).coerceAtMost(if (maxAbs > 0f) 0.58f / maxAbs else 1f)
            for (i in out.indices) out[i] = (out[i] * targetScale).coerceIn(-0.59f, 0.59f)
        }
        return out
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
