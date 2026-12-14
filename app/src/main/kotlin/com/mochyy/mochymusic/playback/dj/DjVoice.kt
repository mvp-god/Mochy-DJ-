package com.mochyy.mochymusic.playback.dj

import android.content.Context
import android.media.AudioDeviceInfo
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.mochyy.mochymusic.utils.SecretVault
import com.mochyy.mochymusic.modules.security.SecretGuard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.File
import java.net.URL
import java.net.HttpURLConnection
import android.os.SystemClock
import com.mochyy.mochymusic.utils.OfflineMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal object DjVoice {
    val providers = listOf("android", "fish")
    internal fun supportedProvider(saved: String?, fishConfigured: Boolean): String =
        if (saved in providers) saved!! else if (fishConfigured) "fish" else "android"
    fun prefs(context: Context) = context.getSharedPreferences("radio_dj", Context.MODE_PRIVATE)
    private const val Domain = "mochy_dj_fish"
    fun key(context: Context, provider: String): String {
        if (provider != "fish") return ""
        val stored = prefs(context).getString("fish_sealed", "").orEmpty()
        val key = if (SecretVault.isSealed(stored)) SecretVault.open(stored, Domain).orEmpty() else ""
        SecretGuard.register(Domain, key)
        return key
    }
    fun setKey(context: Context, provider: String, key: String?): Boolean {
        if (provider != "fish") return false
        val clear = key?.trim().orEmpty()
        if (clear.isEmpty()) {
            prefs(context).edit().remove("fish_sealed").apply()
            SecretGuard.clear(Domain)
            return true
        }
        val sealed = SecretVault.seal(clear, Domain)
        if (!SecretVault.isSealed(sealed) || SecretVault.open(sealed, Domain) != clear) return false
        prefs(context).edit().putString("fish_sealed", sealed).apply()
        SecretGuard.register(Domain, clear)
        return true
    }
    fun musicGain(percent: Int): Float = com.mochyy.mochymusic.playback.audio.FmMusicGain.percentGain(percent)
    fun musicPercent(context: Context): Int = prefs(context).let {
        it.getInt("musicPercent", 100 - it.getInt("duck", 94)).coerceIn(0, com.mochyy.mochymusic.playback.audio.FmMusicGain.MaxPercent)
    }
    fun provider(context: Context): String {
        val pref = prefs(context)
        val saved = pref.getString("provider", "android")
        val selected = if (saved in providers) saved!! else supportedProvider(saved,
            !pref.getString("fish_voice", "").isNullOrBlank() && key(context, "fish").isNotBlank())
        if (saved != selected) pref.edit().putString("provider", selected).apply()
        return selected
    }
    fun speed(context: Context): Float = prefs(context).getFloat("speed", 1f).coerceIn(0.7f, 1.4f)
    fun gain(context: Context): Int = prefs(context).getInt("gainDb", 0).coerceIn(-12, 12)
    fun attack(context: Context): Int = prefs(context).getInt("attackMs", 400).coerceIn(100, 1500)
    fun release(context: Context): Int = prefs(context).getInt("releaseMs", 800).coerceIn(100, 2000)
    fun hourInterval(context: Context): Int = prefs(context).getInt("hourInterval", 30).takeIf { it in HourSchedule.intervals } ?: 30

    /** Generate an independent file, so music is not ducked while waiting on synthesis. */
    suspend fun local(context: Context, message: String): File = withContext(Dispatchers.Main) {
        val file = File.createTempFile("dj-local-", ".wav", context.cacheDir)
        var engine: TextToSpeech? = null
        val handler = Handler(Looper.getMainLooper())
        try {
            withTimeout(20_000L) {
                suspendCancellableCoroutine<Unit> { continuation ->
                    engine = TextToSpeech(context.applicationContext) { status ->
                        handler.post {
                            if (!continuation.isActive) return@post
                            val tts = engine
                            if (status != TextToSpeech.SUCCESS || tts == null) {
                                continuation.resumeWithException(IllegalStateException("Motor Android no disponible"))
                                return@post
                            }
                            val voices = tts.voices.orEmpty().filter { !it.isNetworkConnectionRequired && it.locale.language == "es" }
                            val name = prefs(context).getString("voice", "")
                            val chosen = voices.firstOrNull { it.name == name }
                                ?: voices.firstOrNull { it.locale.country == "PE" } ?: voices.firstOrNull()
                            if (chosen == null) {
                                continuation.resumeWithException(IllegalStateException("Instala una voz española sin conexión"))
                                return@post
                            }
                            tts.voice = chosen
                            // Speed is set on the clip player for all providers.
                            tts.setSpeechRate(1f)
                            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                                override fun onStart(utteranceId: String?) {}
                                override fun onDone(utteranceId: String?) {
                                    handler.post { if (continuation.isActive) continuation.resume(Unit) }
                                }
                                @Deprecated("Deprecated in Android SDK")
                                override fun onError(utteranceId: String?) {
                                    handler.post { if (continuation.isActive) continuation.resumeWithException(IllegalStateException("No se pudo generar la voz")) }
                                }
                            })
                            if (tts.synthesizeToFile(message, null, file, UUID.randomUUID().toString()) != TextToSpeech.SUCCESS && continuation.isActive)
                                continuation.resumeWithException(IllegalStateException("No se pudo iniciar la síntesis"))
                        }
                    }
                }
            }
            check(file.length() > 44) { "Audio local vacío" }
            file
        } catch (e: Throwable) {
            file.delete()
            throw e
        } finally {
            engine?.stop()
            engine?.shutdown()
        }
    }

    private val fishMutex = Mutex()
    private var retryAt = 0L
    private fun cache(context: Context) = FishVoiceCache(File(context.cacheDir, "dj-fish"))
    private fun model(pref: android.content.SharedPreferences) =
        pref.getString("fish_model", "s3-pro-free").orEmpty().ifBlank { "s3-pro-free" }

    suspend fun cacheStats(context: Context): Pair<Int, Long> = withContext(Dispatchers.IO) {
        fishMutex.withLock { cache(context).prune(); cache(context).stats() }
    }
    suspend fun clearFishCache(context: Context) = withContext(Dispatchers.IO) {
        fishMutex.withLock { cache(context).clear() }
    }
    private class FishHttp(val status: Int, val retryAfter: String?) : Exception("Fish HTTP $status")

    /** Cache first. Same Fish model/voice for all parts; at most two requests per song.
     * Never speak a partial announcement or mix voices. A miss during cooldown uses local TTS.
     */
    suspend fun prepare(context: Context, provider: String, message: String, prefix: String? = null, detail: String? = null, personality: FmPersonality? = null, news: Boolean = false): PreparedDjSpeech {
        if (provider != "fish") return PreparedDjSpeech(listOf(local(context, message)), "Android TTS")
        val clips = mutableListOf<File>()
        var delivered = false
        try {
            val source = withContext(Dispatchers.IO) {
                fishMutex.withLock {
                    val pref = prefs(context)
                    val id = pref.getString("fish_voice", "").orEmpty().trim()
                    require(id.isNotBlank()) { "Falta el ID de voz" }
                    val model = model(pref)
                    val store = cache(context)
                    val expressive = pref.getBoolean("fmExpressiveFish", true)
                    fun spoken(text: String) = FmExpressiveVoice.fishText(model, personality, text, expressive, news)
                    val fishMessage = spoken(message)
                    val fullKey = FishCachePolicy.key(model, id, fishMessage)
                    val fullHit = store.hit(fullKey, context.cacheDir)
                    if (fullHit != null) {
                        clips += fullHit
                        return@withLock "Fish · caché"
                    }
                    var requested = false
                    val parts = FishCachePolicy.parts(message, prefix, detail)
                    // Prefer one full request when neither fragment is cached; no speculative requests.
                    val candidates = parts.map { spoken(it) }
                    val reuse = if (candidates.size > 1) candidates.any { store.contains(FishCachePolicy.key(model, id, it)) } else false
                    for (part in if (reuse) candidates else listOf(fishMessage)) {
                        currentCoroutineContext().ensureActive()
                        val hash = FishCachePolicy.key(model, id, part)
                        val hit = store.hit(hash, context.cacheDir)
                        if (hit != null) { clips += hit; continue }
                        if (!FishCachePolicy.cloudAllowed(OfflineMode.isOn, SystemClock.elapsedRealtime(), retryAt))
                            throw IllegalStateException("Fish sin conexión o en espera")
                        val secret = key(context, "fish")
                        require(secret.isNotBlank()) { "Falta la clave API" }
                        val file = try {
                            requestFish(context, model, id, part, secret)
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) {
                            val http = e as? FishHttp
                            retryAt = SystemClock.elapsedRealtime() + FishCachePolicy.retryMs(http?.status ?: 0, http?.retryAfter, System.currentTimeMillis())
                            throw e
                        }
                        clips += file
                        currentCoroutineContext().ensureActive()
                        runCatching { store.put(hash, file) }
                        requested = true
                    }
                    if (requested) "Fish Audio" else "Fish · caché"
                }
            }
            delivered = true
            return PreparedDjSpeech(clips.toList(), source)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) {
            // Rebuild the entire announcement with one local voice, never a half-Fish/half-TTS sentence.
            return PreparedDjSpeech(listOf(local(context, message)), "Android TTS · respaldo")
        } finally {
            if (!delivered) clips.forEach { removeTemporary(context, it) }
        }
    }

    /** Only official HTTPS endpoint; no credential redirects, automatic retries or pre-generation. */
    private fun requestFish(context: Context, model: String, voice: String, message: String, secret: String): File {
        val payload = JSONObject().put("text", message).put("reference_id", voice).put("format", "mp3")
        val output = File.createTempFile("dj-api-", ".mp3", context.cacheDir)
        val conn = URL("https://api.fish.audio/v1/tts").openConnection() as HttpURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.requestMethod = "POST"
            conn.connectTimeout = 5000
            conn.readTimeout = 8000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Accept", "audio/mpeg")
            conn.setRequestProperty("Authorization", "Bearer " + secret)
            conn.setRequestProperty("model", model)
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val status = conn.responseCode
            if (status !in 200..299) throw FishHttp(status, conn.getHeaderField("Retry-After"))
            conn.inputStream.use { input ->
                output.outputStream().use { out ->
                    val buffer = ByteArray(8192)
                    var total = 0L
                    val started = SystemClock.elapsedRealtime()
                    while (true) {
                        check(SystemClock.elapsedRealtime() - started < 20_000L) { "Tiempo de descarga de voz" }
                        val count = input.read(buffer)
                        if (count == -1) break
                        total += count
                        check(total <= FishCachePolicy.MaxClip) { "Clip demasiado grande" }
                        out.write(buffer, 0, count)
                    }
                }
            }
            check(FishCachePolicy.valid(output)) { "Audio API no válido" }
            return output
        } catch (e: Throwable) {
            output.delete()
            throw e
        } finally { conn.disconnect() }
    }

    fun removeTemporary(context: Context, file: File) {
        if (file.parentFile == context.cacheDir) file.delete()
    }

    /** A separate PCM speech deck with its own gain and peak limiter. No audio focus request. */
    @androidx.media3.common.util.UnstableApi
    suspend fun play(context: Context, file: File, beforeStart: suspend () -> Unit = {}, onStart: () -> Unit = {}, preferredDevice: AudioDeviceInfo? = null) =
        withContext(Dispatchers.Main) {
            val limiter = SpeechAudioProcessor(gain(context))
            val renderers = object : androidx.media3.exoplayer.DefaultRenderersFactory(context) {
                override fun buildAudioSink(context: Context, enableFloatOutput: Boolean,
                    enableAudioTrackPlaybackParams: Boolean): androidx.media3.exoplayer.audio.AudioSink =
                    androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                        .setEnableFloatOutput(false)
                        .setEnableAudioTrackPlaybackParams(true)
                        .setAudioProcessors(arrayOf(limiter)).build()
            }
            val player = androidx.media3.exoplayer.ExoPlayer.Builder(context, renderers).build()
            try {
                player.setAudioAttributes(androidx.media3.common.AudioAttributes.Builder()
                    .setUsage(androidx.media3.common.C.USAGE_MEDIA)
                    .setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MUSIC).build(), false)
                // Match the multimedia output without opening direct USB or changing hardware volume.
                player.setPreferredAudioDevice(preferredDevice)
                player.playbackParameters = androidx.media3.common.PlaybackParameters(speed(context), 1f)
                withTimeout(45_000L) {
                    suspendCancellableCoroutine<Unit> { cont ->
                        val listener = object : androidx.media3.common.Player.Listener {
                            override fun onPlaybackStateChanged(state: Int) {
                                if (state == androidx.media3.common.Player.STATE_READY && cont.isActive) {
                                    player.removeListener(this)
                                    cont.resume(Unit)
                                }
                            }
                            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                                player.removeListener(this)
                                if (cont.isActive) cont.resumeWithException(error)
                            }
                        }
                        player.addListener(listener)
                        player.setMediaItem(androidx.media3.common.MediaItem.fromUri(android.net.Uri.fromFile(file)))
                        player.prepare()
                    }
                    beforeStart()
                    suspendCancellableCoroutine<Unit> { cont ->
                        var announced = false
                        val listener = object : androidx.media3.common.Player.Listener {
                            override fun onIsPlayingChanged(isPlaying: Boolean) {
                                if (isPlaying && !announced && cont.isActive) {
                                    announced = true
                                    onStart()
                                }
                            }
                            override fun onPlaybackStateChanged(state: Int) {
                                if (state == androidx.media3.common.Player.STATE_ENDED && cont.isActive) cont.resume(Unit)
                            }
                            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                                if (cont.isActive) cont.resumeWithException(error)
                            }
                        }
                        player.addListener(listener)
                        player.play()
                    }
                }
            } finally { player.release() }
        }

    suspend fun sample(context: Context, provider: String) {
        val message = "Bienvenidos a Mochy DJ. Disfruta de tu música favorita."
        val prepared = prepare(context, provider, message)
        try { prepared.files.forEach { play(context, it) } } finally { prepared.files.forEach { removeTemporary(context, it) } }
    }
}
