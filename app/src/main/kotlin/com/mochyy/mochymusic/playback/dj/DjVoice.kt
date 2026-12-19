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
import kotlinx.coroutines.withTimeoutOrNull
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
            retryAt = 0L
            return true
        }
        val sealed = SecretVault.seal(clear, Domain)
        if (!SecretVault.isSealed(sealed) || SecretVault.open(sealed, Domain) != clear) return false
        prefs(context).edit().putString("fish_sealed", sealed).apply()
        SecretGuard.register(Domain, clear)
        retryAt = 0L
        return true
    }
    fun musicGain(percent: Int): Float = com.mochyy.mochymusic.playback.audio.FmMusicGain.percentGain(percent)
    fun musicPercent(context: Context): Int = prefs(context).let {
        it.getInt("musicPercent", 100 - it.getInt("duck", 94)).coerceIn(0, com.mochyy.mochymusic.playback.audio.FmMusicGain.MaxPercent)
    }
    fun provider(context: Context): String {
        val pref = prefs(context)
        val saved = pref.getString("provider", null)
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
    private val staged = FmCachedStage()
    @Volatile private var retryAt = 0L
    private var retryVoice = ""
    private var retryModel = ""
    private var indexedFishCache: FishVoiceCache? = null
    private var indexedFishDir: File? = null
    private fun cache(context: Context): FishVoiceCache {
        val dir = File(context.noBackupFilesDir, "dj-fish")
        dir.mkdirs()
        val existing = indexedFishCache?.takeIf { indexedFishDir == dir }
        if (existing != null) {
            val bytes = LyraCachePolicy.budget(prefs(context).getInt("lyraCacheMiB", 200), existing.stats().second, dir.usableSpace)
            existing.updateLimits(bytes, (bytes / LyraCachePolicy.MiB * 16).coerceIn(1L, 16384L).toInt())
            return existing
        }
        val old = File(context.cacheDir, "dj-fish")
        old.listFiles().orEmpty().filter { it.name.matches(Regex("[0-9a-f]{64}\\.mp3")) }.forEach { file ->
            val target = File(dir, file.name)
            if (target.exists()) file.delete()
            else if (FishCachePolicy.valid(file)) runCatching {
                if (!file.renameTo(target)) { file.copyTo(target); file.delete() }
            }
        }
        val store = FishVoiceCache(dir)
        val bytes = LyraCachePolicy.budget(prefs(context).getInt("lyraCacheMiB", 200), store.stats().second, dir.usableSpace)
        store.updateLimits(bytes, (bytes / LyraCachePolicy.MiB * 16).coerceIn(1L, 16384L).toInt())
        indexedFishCache = store
        indexedFishDir = dir
        return store
    }
    private fun connected(context: Context): Boolean {
        if (OfflineMode.isOn) return false
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        }.getOrDefault(false)
    }
    private fun model(pref: android.content.SharedPreferences) =
        FmVoiceModelPolicy.cloudModel(pref.getString("fish_model", "s3-pro-free"))

    suspend fun cacheStats(context: Context): Pair<Int, Long> = withContext(Dispatchers.IO) {
        fishMutex.withLock { cache(context).rescan(); cache(context).prune(); cache(context).stats() }
    }
    suspend fun clearFishCache(context: Context) = withContext(Dispatchers.IO) {
        fishMutex.withLock { staged.clear(); cache(context).clear() }
    }
    private class FishHttp(val status: Int, val retryAfter: String?) : Exception("Fish HTTP $status")
    private class FishUnavailable(val diagnostic: String) : Exception(diagnostic)
    internal class SpeechOutputFailure(val diagnostic: String, val corruptClip: Boolean = false) : IllegalStateException(diagnostic)
    private fun diagnostic(context: Context, value: String) {
        prefs(context).edit().putString("fmVoiceDiagnostic", value.take(160)).apply()
    }
    suspend fun invalidateSilentCache(context: Context, speech: PreparedDjSpeech) = withContext(Dispatchers.IO) {
        fishMutex.withLock { staged.clear(); speech.cacheKeys.forEach { cache(context).invalidate(it) } }
    }

    /** Cache-only preparation of an upcoming candidate; no request, no credit usage. */
    suspend fun stageCached(context: Context, message: String, personality: FmPersonality) = withContext(Dispatchers.IO) {
        fishMutex.withLock {
            val pref=prefs(context)
            if (!LyraCachePolicy.reuse(LyraCachePolicy.mode(pref.getString("lyraCacheMode", "auto")), connected(context))) return@withLock
            val m=model(pref) ?: return@withLock
            val id=pref.getString("fish_voice","").orEmpty().trim().takeIf { it.isNotBlank() } ?: return@withLock
            val spoken=FmExpressiveVoice.fishText(m,personality,message,pref.getBoolean("fmExpressiveFish",true),false)
            val key=FishCachePolicy.key(m,id,spoken)
            staged.clear()
            cache(context).readForStage(key)?.let { staged.put(key,it,SystemClock.elapsedRealtime()) }
        }
    }

    /** Cache first. Same Fish model/voice for all parts; at most two requests per song.
     * Never speak a partial announcement or mix voices. A miss during cooldown uses local TTS.
     */
    suspend fun prepare(context: Context, provider: String, message: String, prefix: String? = null, detail: String? = null, personality: FmPersonality? = null, news: Boolean = false, alternatives: List<String> = emptyList(), opening: Boolean = false, ignoreCache: Boolean = false): PreparedDjSpeech {
        if (provider != "fish") {
            diagnostic(context, "Android TTS · proveedor seleccionado")
            return PreparedDjSpeech(listOf(local(context, message)), "Android TTS")
        }
        val clips = mutableListOf<File>()
        val usedKeys = linkedSetOf<String>()
        var delivered = false
        try {
            val source = withContext(Dispatchers.IO) {
                fishMutex.withLock {
                    val pref = prefs(context)
                    val id = pref.getString("fish_voice", "").orEmpty().trim()
                    if (id.isBlank()) throw FishUnavailable("falta el ID de voz")
                    val model = model(pref) ?: throw FishUnavailable("modelo Fish no compatible")
                    if (retryModel != model || retryVoice != id) { retryModel = model; retryVoice = id; retryAt = 0L }
                    val store = cache(context)
                    val mode = LyraCachePolicy.mode(pref.getString("lyraCacheMode", "auto"))
                    val online = connected(context)
                    val reuseCache = !ignoreCache && LyraCachePolicy.reuse(mode, online)
                    val expressive = pref.getBoolean("fmExpressiveFish", true)
                    fun spoken(text: String) = FmExpressiveVoice.fishText(model, personality, text, expressive, news)
                    val fishMessage = spoken(message)
                    val fullKey = FishCachePolicy.key(model, id, fishMessage)
                    val stagedBytes=if (reuseCache) staged.take(fullKey,SystemClock.elapsedRealtime()) else null
                    val stagedFile=stagedBytes?.let { bytes ->
                        val file=File.createTempFile("dj-api-", ".mp3",context.cacheDir)
                        try { file.writeBytes(bytes); file } catch(e: Exception) { file.delete(); null }
                    }
                    val fullHit = stagedFile ?: if (reuseCache) store.hit(fullKey, context.cacheDir) else null
                    if (fullHit != null) {
                        clips += fullHit
                        usedKeys += fullKey
                        return@withLock if(stagedFile!=null) "Fish · caché anticipada" else "Fish · caché"
                    }
                    if (reuseCache) {
                        for (alternative in alternatives.asSequence().distinct().take(100)) {
                            val alt = store.hit(FishCachePolicy.key(model,id,spoken(alternative)), context.cacheDir) ?: continue
                            clips += alt
                            usedKeys += FishCachePolicy.key(model,id,spoken(alternative))
                            return@withLock "Fish · caché contextual"
                        }
                    }
                    var requested = false
                    val parts = FishCachePolicy.parts(message, prefix, detail)
                    // Prefer one full request when neither fragment is cached; no speculative requests.
                    val candidates = parts.map { spoken(it) }
                    // Prefer one intact utterance for prosody. Reuse split clips only if every part is cached.
                    val reuse = reuseCache && FmVoiceModelPolicy.reuseFragments(candidates.size,candidates.all { store.contains(FishCachePolicy.key(model,id,it)) })
                    for (part in if (reuse) candidates else listOf(fishMessage)) {
                        currentCoroutineContext().ensureActive()
                        val hash = FishCachePolicy.key(model, id, part)
                        val hit = if (reuseCache) store.hit(hash, context.cacheDir) else null
                        if (hit != null) { clips += hit; usedKeys += hash; continue }
                        if (!LyraCachePolicy.cloud(mode, online)) throw FishUnavailable(if (mode == "offline") "modo sin conexión: voz no guardada" else "sin conexión disponible")
                        if (!FishCachePolicy.cloudAllowed(OfflineMode.isOn, SystemClock.elapsedRealtime(), retryAt))
                            throw FishUnavailable("espera de reintento del proveedor")
                        val secret = key(context, "fish")
                        if (secret.isBlank()) throw FishUnavailable("falta la clave API")
                        val file = try {
                            requestFish(context, model, id, part, secret, opening)
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) {
                            val http = e as? FishHttp
                            retryAt = SystemClock.elapsedRealtime() + FmLyraReliability.retryMs(http?.status ?: 0, http?.retryAfter,
                                 System.currentTimeMillis(), opening, e is java.net.SocketTimeoutException)
                            throw e
                        }
                        clips += file
                        usedKeys += hash
                        currentCoroutineContext().ensureActive()
                        runCatching { store.put(hash, file) }
                        requested = true
                    }
                    if (requested) "Fish Audio" else "Fish · caché"
                }
            }
            delivered = true
            diagnostic(context, "$source · preparado")
            return PreparedDjSpeech(clips.toList(), source, usedKeys.toSet())
        } catch (e: CancellationException) { throw e }
        catch (error: Exception) {
            // Report only sanitized categories, never request payloads, URLs or credentials.
            val reason = when (error) {
                is FishHttp -> "HTTP ${error.status}"
                is FishUnavailable -> error.diagnostic
                is java.net.SocketTimeoutException -> "tiempo de espera agotado"
                else -> error.javaClass.simpleName
            }
            diagnostic(context, "Fish Audio · $reason · respaldo Android")
            return PreparedDjSpeech(listOf(local(context, message)), "Android TTS · respaldo ($reason)")
        } finally {
            if (!delivered) clips.forEach { removeTemporary(context, it) }
        }
    }

    /** Only official HTTPS endpoint; no credential redirects, automatic retries or pre-generation. */
    private suspend fun requestFish(context: Context, model: String, voice: String, message: String, secret: String, opening: Boolean): File {
        val payload = JSONObject().put("text", message).put("reference_id", voice).put("format", "mp3")
        val output = File.createTempFile("dj-api-", ".mp3", context.cacheDir)
        val conn = URL("https://api.fish.audio/v1/tts").openConnection() as HttpURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.requestMethod = "POST"
            conn.connectTimeout = if (opening) 3500 else 5000
            conn.readTimeout = if (opening) 6500 else 12000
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
                    val job = currentCoroutineContext()
                    val expectedBytes = conn.contentLengthLong.takeIf { conn.contentEncoding.isNullOrBlank() || conn.contentEncoding.equals("identity", true) }
                    while (true) {
                        job.ensureActive()
                        check(SystemClock.elapsedRealtime() - started < (if (opening) 8_000L else 20_000L)) { "Tiempo de descarga de voz" }
                        val count = input.read(buffer)
                        if (count == -1) break
                        total += count
                        check(total <= FishCachePolicy.MaxClip) { "Clip demasiado grande" }
                        out.write(buffer, 0, count)
                    }
                    check(expectedBytes == null || expectedBytes < 0 || total == expectedBytes) { "Descarga de voz incompleta" }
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

    /** One local speech deck per announcement, including cached prefix/detail fragments. */
    @androidx.media3.common.util.UnstableApi
    suspend fun playAll(context: Context, files: List<File>, beforeStart: suspend () -> Unit = {},
                        onStart: () -> Unit = {}, preferredDevice: AudioDeviceInfo? = null,
                        masterGain: () -> Float = { 1f }, timeOpening: Boolean = false,
                         onReady: (Long?) -> Unit = {}) =
        withContext(Dispatchers.Main) {
            require(files.isNotEmpty() && files.all { it.isFile && it.length() > 0 })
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
                    .setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_SPEECH).build(), false)
                player.setPreferredAudioDevice(preferredDevice)
                player.volume = com.mochyy.mochymusic.playback.audio.FmMusicGain.master(masterGain())
                player.playbackParameters = androidx.media3.common.PlaybackParameters(speed(context), 1f)
                player.setMediaItems(files.map { androidx.media3.common.MediaItem.fromUri(android.net.Uri.fromFile(it)) })
                player.prepare()
                // Never attenuate music while synthesis or decoder preparation is pending.
                val ready = withTimeoutOrNull(6000L) {
                    while (player.playbackState != androidx.media3.common.Player.STATE_READY) {
                        player.playerError?.let { throw it }
                        check(player.playbackState != androidx.media3.common.Player.STATE_ENDED) { "Audio de voz vacío" }
                        kotlinx.coroutines.delay(50L)
                    }
                    true
                } ?: false
                if (!ready) throw SpeechOutputFailure("decodificador de voz sin respuesta")
                if (timeOpening && files.size == 1) {
                    val rate = LyraEditorial.playbackRate(player.duration, speed(context))
                    player.playbackParameters = androidx.media3.common.PlaybackParameters(rate, 1f)
                }
                // Reuse the decoder timeline instead of opening a second native metadata retriever.
                val timeline = player.currentTimeline
                val window = androidx.media3.common.Timeline.Window()
                var known = timeline.windowCount > 0
                var total = 0L
                for (i in 0 until timeline.windowCount) {
                    val ms = timeline.getWindow(i, window).durationMs
                    if (ms !in 1L..45_000L) { known = false; break }
                    total += kotlin.math.ceil(ms.toDouble() / player.playbackParameters.speed).toLong() + 200L
                }
                onReady(total.takeIf { known && it in 1L..60_000L })
                beforeStart()
                player.playerError?.let { throw it }
                player.volume = com.mochyy.mochymusic.playback.audio.FmMusicGain.master(masterGain())
                player.play()
                val startedAt = SystemClock.elapsedRealtime()
                val monitor = FmSpeechProgress(startedAt)
                var announced = false
                withTimeout(90_000L) {
                    while (true) {
                        player.playerError?.let { throw it }
                        val voiceVolume = com.mochyy.mochymusic.playback.audio.FmMusicGain.master(masterGain())
                        if (player.volume != voiceVolume) player.volume = voiceVolume
                        if (player.playbackState == androidx.media3.common.Player.STATE_ENDED) {
                            if (!announced) throw SpeechOutputFailure("locución sin señal audible", corruptClip = !limiter.hasSignal)
                            break
                        }
                        val advancing = monitor.observe(SystemClock.elapsedRealtime(), player.currentMediaItemIndex,
                            player.currentPosition, player.isPlaying)
                        if (FmLyraReliability.voiceStarted(advancing, limiter.hasSignal, voiceVolume) && !announced) {
                            announced = true
                            onStart()
                        }
                        val now = SystemClock.elapsedRealtime()
                        if (!announced && advancing && now - startedAt >= FmLyraReliability.SignalDeadlineMs)
                            throw SpeechOutputFailure("locución sin señal audible", corruptClip = !limiter.hasSignal)
                        if (monitor.stalled(now)) throw SpeechOutputFailure("locución sin progreso")
                        kotlinx.coroutines.delay(50L)
                    }
                }
            } finally { player.release() }
        }

    suspend fun play(context: Context, file: File, beforeStart: suspend () -> Unit = {},
                     onStart: () -> Unit = {}, preferredDevice: AudioDeviceInfo? = null) =
        playAll(context, listOf(file), beforeStart, onStart, preferredDevice)

    suspend fun sample(context: Context, provider: String) {
        val message = "Bienvenidos a Mochy DJ. Disfruta de tu música favorita."
        val prepared = prepare(context, provider, message)
        try { playAll(context, prepared.files) } finally { prepared.files.forEach { removeTemporary(context, it) } }
    }
}
