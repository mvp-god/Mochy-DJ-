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
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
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
    // Old versions wrote "android" automatically when the key was absent. Only a
    // deliberate selection recorded by this version authorizes local synthesis.
    internal fun supportedProvider(saved: String?, explicitlySelectedAndroid: Boolean): String =
        if (saved == "android" && explicitlySelectedAndroid) "android" else "fish"
    fun selectProvider(context: Context, provider: String) {
        require(provider in providers)
        prefs(context).edit().putString("provider", provider)
            .putBoolean("androidExplicitlySelected", provider == "android").apply()
    }
    fun androidSelected(context: Context): Boolean =
        supportedProvider(prefs(context).getString("provider", null),
            prefs(context).getBoolean("androidExplicitlySelected", false)) == "android"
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
        val selected = supportedProvider(saved, pref.getBoolean("androidExplicitlySelected", false))
        if (saved != selected) pref.edit().putString("provider", selected).apply()
        return selected
    }
    fun preparedAllowed(context: Context, source: String, selected: String): Boolean {
        if (provider(context) != selected) return false
        if (!source.startsWith("Android TTS")) return selected == "fish"
        return selected == "android" && androidSelected(context)
    }
    fun speed(context: Context): Float = prefs(context).getFloat("speed", 1f).coerceIn(0.7f, 1.4f)
    fun gain(context: Context): Int = prefs(context).getInt("gainDb", 0).coerceIn(-12, 12)
    fun attack(context: Context): Int = prefs(context).getInt("attackMs", 400).coerceIn(100, 1500)
    fun release(context: Context): Int = prefs(context).getInt("releaseMs", 800).coerceIn(100, 2000)
    fun hourInterval(context: Context): Int = prefs(context).getInt("hourInterval", 30).takeIf { it in HourSchedule.intervals } ?: 30

    /** Generate an independent file, so music is not ducked while waiting on synthesis. */
    private suspend fun local(context: Context, message: String): File = withContext(Dispatchers.Main) {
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
    private val playbackMutex = Mutex()
    private val foregroundWaiters = AtomicInteger()
    @Volatile private var foregroundStream: ProgressiveFishStream? = null
    private val staged = FmCachedStage(keepUntilCleared = true)
    private val clockStaged = FmCachedStage()
    private val recentFirstBytes = ArrayDeque<Long>(8)
    @Synchronized internal fun recordFishFirstByte(ms: Long) {
        if (ms !in 100L..60_000L) return
        if (recentFirstBytes.size >= 8) recentFirstBytes.removeFirst()
        recentFirstBytes.addLast(ms)
    }
    @Synchronized internal fun recentFishLatencies(): List<Long> = recentFirstBytes.toList()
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
        fishMutex.withLock { clearStage(includeClock = true); cache(context).clear() }
        prefs(context).edit().remove("lyraLibraryHits").remove("lyraLibraryCloud").remove("lyraLibraryFallback").remove("lyraLibraryMiss").apply()
    }
    private class StageClipTooLarge : Exception("Límite de voz anticipada")
    private class FishUnavailable(val diagnostic: String, val deferredUntil: Long? = null) : Exception(diagnostic)
    internal class SpeechOutputFailure(val diagnostic: String, val corruptClip: Boolean = false, val retryAtElapsed: Long? = null, val attempted: Boolean = true) : IllegalStateException(diagnostic)
    private fun diagnostic(context: Context, value: String) {
        prefs(context).edit().putString("fmVoiceDiagnostic", value.take(160)).apply()
    }
    fun recordAudibleProvider(context: Context, source: String) {
        val provider = when {
            source.startsWith("Fish Audio") -> "fish-cloud"
            source.startsWith("Fish") -> "fish-cache"
            source.startsWith("Android TTS") -> "android-explicit"
            else -> "unknown"
        }
        val pref = prefs(context)
        val event = "${System.currentTimeMillis()}:$provider"
        val old = pref.getString("fmAudibleProviders", "").orEmpty().split(';').filter { it.matches(Regex("[0-9]+:(fish-cloud|fish-cache|android-explicit|unknown)")) }
        pref.edit().putString("fmAudibleProviders", (old + event).takeLast(32).joinToString(";"))
            .putString("fmVoiceSource", source.take(120)).apply()
    }
    suspend fun invalidateSilentCache(context: Context, speech: PreparedDjSpeech) = withContext(Dispatchers.IO) {
        fishMutex.withLock {
            staged.invalidate(speech.cacheKeys)
            clockStaged.invalidate(speech.cacheKeys)
            speech.cacheKeys.forEach { cache(context).invalidate(it) }
        }
    }

    /** Check the exact cache before requesting one confirmed future event.
     * Staged bytes stay in memory until the corresponding voice event owns them. */
    private val stagedTokens = LinkedHashMap<String, Long>()
    private val clockStagedTokens = LinkedHashMap<String, Long>()
    private var songStageEpoch = -1L
    private var clockStageEpoch = -1L
    @Synchronized private fun rememberStagedToken(isClock: Boolean, key: String, token: Long) {
        if (token <= 0L) return
        val map = if (isClock) clockStagedTokens else stagedTokens
        map.put(key, token)?.let { LyraFishDispatchPolicy.ledger.recordAborted(it) }
        while (map.size > 16) {
            val first = map.keys.firstOrNull() ?: break
            map.remove(first)?.let { LyraFishDispatchPolicy.ledger.recordAborted(it) }
        }
    }
    @Synchronized private fun abortStagedTokens(isClock: Boolean) {
        val map = if (isClock) clockStagedTokens else stagedTokens
        map.values.forEach { LyraFishDispatchPolicy.ledger.recordAborted(it) }
        map.clear()
    }

    @Synchronized private fun beginStage(isClock: Boolean): Long {
        abortStagedTokens(isClock)
        return if (isClock) clockStaged.begin().also { clockStageEpoch = it }
            else staged.begin().also { songStageEpoch = it }
    }

    @Synchronized private fun publishStage(isClock: Boolean, epoch: Long, key: String, bytes: ByteArray,
                                           cloudToken: Long = 0L): Boolean {
        if (epoch != (if (isClock) clockStageEpoch else songStageEpoch) ||
            bytes.size !in 4..FmCachedStage.MaxBytes) return false
        val stage = if (isClock) clockStaged else staged
        stage.put(key, bytes, SystemClock.elapsedRealtime(), cloud = cloudToken > 0L, token = epoch)
        if (cloudToken > 0L) rememberStagedToken(isClock, key, cloudToken)
        return true
    }

    @Synchronized private fun takeStage(key: String, now: Long): Pair<FmCachedStage.Clip, Long>? {
        val clockClip = clockStaged.takeClip(key, now)
        if (clockClip != null) return clockClip to (clockStagedTokens.remove(key) ?: 0L)
        val songClip = staged.takeClip(key, now)
        if (songClip != null) return songClip to (stagedTokens.remove(key) ?: 0L)
        // A missing exact clip may have expired or been invalidated; do not leave
        // an orphan READY reservation blocking a legitimate foreground request.
        clockStagedTokens.remove(key)?.let(LyraFishDispatchPolicy.ledger::recordAborted)
        stagedTokens.remove(key)?.let(LyraFishDispatchPolicy.ledger::recordAborted)
        return null
    }

    @Synchronized fun clearStage(includeClock: Boolean = false) {
        abortStagedTokens(isClock = false)
        songStageEpoch = -1L
        staged.clear()
        if (includeClock) clearClockStage()
    }
    @Synchronized fun clearClockStage() {
        abortStagedTokens(isClock = true)
        clockStageEpoch = -1L
        clockStaged.clear()
    }

    data class StagePreferences(val model: String?, val voice: String, val expressive: Boolean, val cacheMode: String)

    fun stagePreferences(context: Context): StagePreferences {
        val pref = prefs(context)
        return StagePreferences(model(pref), pref.getString("fish_voice", "").orEmpty().trim(),
            pref.getBoolean("fmExpressiveFish", true), LyraCachePolicy.mode(pref.getString("lyraCacheMode", "auto")))
    }

    enum class StageResult { READY, CACHE_HIT, BUSY, CACHE_MISS, REQUEST_FAILED }

    suspend fun stageUpcoming(
        context: Context, message: String, personality: FmPersonality,
        expected: StagePreferences, allowCloud: Boolean, timeoutMs: Long, isClock: Boolean = false,
        editorialDirection: String? = null, freshEditorial: Boolean = false,
        eventDispatchKey: String? = null, onNetworkDispatched: () -> Unit = {},
    ): StageResult {
        return withContext(Dispatchers.IO) {
            if (foregroundWaiters.get() > 0 || foregroundStream?.active == true || !fishMutex.tryLock())
                return@withContext StageResult.BUSY
            val token = beginStage(isClock)
            try {
                val pref = prefs(context)
                fun matches() = provider(context) == "fish" && pref.getBoolean("enabled", false) &&
                    stagePreferences(context) == expected
                if (!matches()) return@withContext StageResult.CACHE_MISS
                val online = connected(context)
                if (!LyraCachePolicy.reuse(expected.cacheMode, online)) return@withContext StageResult.CACHE_MISS
                val model = expected.model ?: return@withContext StageResult.CACHE_MISS
                val voice = expected.voice.takeIf(String::isNotBlank) ?: return@withContext StageResult.CACHE_MISS
                val spoken = FmExpressiveVoice.fishText(model, personality, message, expected.expressive, false, editorialDirection)
                val cacheKey = FishCachePolicy.key(model, voice, spoken)
                val store = cache(context)
                // 3.5.9 A4: Auto mode reuses exact-identity persistent cache (model + voice + final text/emotion)
                // whenever editorially eligible; editorial rotation already gated eligibility upstream.
                if (LyraFishDispatchPolicy.mayReuseExactIdentityCache(expected.cacheMode, online, ignoreCache = false)) {
                    store.readForStage(cacheKey)?.let {
                        return@withContext if (publishStage(isClock, token, cacheKey, it)) StageResult.READY else StageResult.CACHE_MISS
                    }
                    if (store.contains(cacheKey)) return@withContext StageResult.CACHE_HIT
                }
                if (foregroundStream?.active == true) return@withContext StageResult.BUSY
                val priorityBudget = com.mochyy.mochymusic.playback.queues.PlaybackWorkBudget.priorityVoiceStageAllowed(context)
                val dataSaver = com.mochyy.mochymusic.utils.DataSaver.isActive(context)
                if (!allowCloud || !FmSessionSyncPolicy.mayStageCloudVoice(expected.cacheMode, online, priorityBudget, dataSaver) ||
                    message.length !in 1..500 || timeoutMs <= 0L) return@withContext StageResult.CACHE_MISS
                if (retryModel != model || retryVoice != voice) { retryModel = model; retryVoice = voice; retryAt = 0L }
                if (!FishCachePolicy.cloudAllowed(OfflineMode.isOn, SystemClock.elapsedRealtime(), retryAt))
                    return@withContext StageResult.CACHE_MISS
                val secret = key(context, "fish")
                if (secret.isBlank()) return@withContext StageResult.CACHE_MISS
                val dispatchToken = LyraFishDispatchPolicy.ledger.reserve(eventDispatchKey, cacheKey)
                    ?: return@withContext StageResult.REQUEST_FAILED
                var file: File? = null
                try {
                    withTimeout(timeoutMs) {
                        file = requestFish(context, model, voice, spoken, secret, opening = true, speculative = true,
                            diagnosticsPrefix = if (isClock) "fmClockStage" else "fmSongStage",
                            onDispatched = {
                                LyraFishDispatchPolicy.ledger.recordDispatched(dispatchToken, spoken)
                                onNetworkDispatched()
                            })
                        val clip = checkNotNull(file)
                        currentCoroutineContext().ensureActive()
                        if (!matches() || clip.length() !in 4L..FmCachedStage.MaxBytes.toLong() || !containsMp3Frame(clip)) {
                            LyraFishDispatchPolicy.ledger.recordAborted(dispatchToken)
                            return@withTimeout StageResult.REQUEST_FAILED
                        }
                        LyraFishDispatchPolicy.ledger.recordReady(dispatchToken)
                        if (publishStage(isClock, token, cacheKey, clip.readBytes(), dispatchToken)) StageResult.READY
                        else {
                            LyraFishDispatchPolicy.ledger.recordAborted(dispatchToken)
                            StageResult.REQUEST_FAILED
                        }
                    }
                } catch (_: TimeoutCancellationException) {
                    LyraFishDispatchPolicy.ledger.recordAborted(dispatchToken)
                    StageResult.REQUEST_FAILED
                } catch (error: CancellationException) {
                    LyraFishDispatchPolicy.ledger.recordAborted(dispatchToken)
                    throw error
                } catch (error: Exception) {
                    LyraFishDispatchPolicy.ledger.recordAborted(dispatchToken)
                    val http = error as? FishVoiceHttpFailure
                    if (http != null && LyraProgressiveStreamPolicy.speculativeBackoff(http.status, http.retryAfter))
                        retryAt = maxOf(retryAt, SystemClock.elapsedRealtime() + FmLyraReliability.retryMs(
                            http.status, http.retryAfter, System.currentTimeMillis(), true, false))
                    StageResult.REQUEST_FAILED
                } finally {
                    file?.let { removeTemporary(context, it) }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                StageResult.CACHE_MISS
            } finally {
                fishMutex.unlock()
            }
        }
    }

    private fun containsMp3Frame(file: File): Boolean {
        val extractor = android.media.MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(android.media.MediaFormat.KEY_MIME) == "audio/mpeg"
            } ?: return false
            extractor.selectTrack(track)
            extractor.readSampleData(java.nio.ByteBuffer.allocate(4096), 0) > 0
        } catch (_: Exception) {
            false
        } finally {
            extractor.release()
        }
    }

    /** Cache first. Same Fish model/voice for all parts; at most two requests per song.
     * Never speak a partial announcement or mix voices. A miss during cooldown defers until the next provider attempt; Android requires explicit permission.
     */
    suspend fun prepare(context: Context, provider: String, message: String, prefix: String? = null, detail: String? = null, personality: FmPersonality? = null, news: Boolean = false, alternatives: List<String> = emptyList(), opening: Boolean = false, ignoreCache: Boolean = false,
        subject: String? = null, genericAlternatives: List<String> = emptyList(),
        fallbackAlternatives: List<String> = emptyList(), dynamic: Boolean = false,
        libraryDetail: String? = null, greetingFragment: String? = null,
        cacheEligible: (String) -> Boolean = { true },
        cacheCompatible: (String) -> Boolean = { true },
        cacheRank: (String) -> Int = { 0 }, exactPresentation: Boolean = false, cacheOnly: Boolean = false,
        editorialDirection: String? = null, freshEditorial: Boolean = false,
        eventDispatchKey: String? = null): PreparedDjSpeech {
        resetVoiceMetrics(context)
        if (provider != "fish") {
            if (provider != "android" || !androidSelected(context)) throw SpeechOutputFailure("Android TTS no autorizado")
            diagnostic(context, "Android TTS · proveedor seleccionado")
            return PreparedDjSpeech(listOf(local(context, message)), "Android TTS")
        }
        val clips = mutableListOf<File>()
        val usedKeys = linkedSetOf<String>()
        var activeStream: ProgressiveFishStream? = null
        val dispatchTokens = linkedMapOf<File, Long>()
        val reservedTokens = mutableSetOf<Long>()
        var delivered = false
        var actualText = message
        fun count(name: String) {
            val prefs = prefs(context)
            prefs.edit().putInt(name, (prefs.getInt(name,0).coerceIn(0,Int.MAX_VALUE-1)+1)).apply()
        }
        // A verified exact in-memory clip does not wait behind an unrelated
        // Fish request. Files from the persistent library still use its lock.
        if (!ignoreCache) {
            val pref = prefs(context)
            val identity = stagePreferences(context)
            val model = identity.model
            if (model != null && identity.voice.isNotBlank() &&
                LyraCachePolicy.reuse(identity.cacheMode, connected(context))) {
                val spoken = FmExpressiveVoice.fishText(model, personality, message, identity.expressive, news, editorialDirection)
                val key = FishCachePolicy.key(model, identity.voice, spoken)
                val stagedResult = takeStage(key, SystemClock.elapsedRealtime())
                if (stagedResult != null) {
                    val (anticipated, stagedToken) = stagedResult
                    var created: File? = null
                    val file = try {
                        withContext(Dispatchers.IO) {
                            val clip = File.createTempFile("dj-api-", ".mp3", context.cacheDir)
                            created = clip
                            clip.writeBytes(anticipated.bytes)
                            currentCoroutineContext().ensureActive()
                            if (anticipated.cloud && fishMutex.tryLock()) {
                                try {
                                    runCatching {
                                        val store = cache(context)
                                        store.put(key, clip)
                                        store.rememberVoice(key, subject?.let { LyraVoiceLibrary.scope(model, identity.voice, personality?.id, it) }, message)
                                        store.rememberIdentity(key, model, identity.voice)
                                    }
                                } finally {
                                    fishMutex.unlock()
                                }
                            }
                            clip
                        }
                    } catch (error: Throwable) {
                        created?.delete()
                        LyraFishDispatchPolicy.ledger.recordAborted(stagedToken)
                        throw error
                    }
                    if (stagePreferences(context) != identity || provider(context) != "fish" ||
                        !pref.getBoolean("enabled", false)) {
                        removeTemporary(context, file)
                        LyraFishDispatchPolicy.ledger.recordAborted(stagedToken)
                        throw SpeechOutputFailure("Configuración de voz modificada")
                    }
                    val source = if (anticipated.cloud) "Fish Audio · anticipada" else "Fish · caché anticipada"
                    count(if (anticipated.cloud) "lyraLibraryCloud" else "lyraLibraryHits")
                    diagnostic(context, "$source · preparado")
                    return PreparedDjSpeech(listOf(file), source, setOf(key), message, dispatchToken = stagedToken, dispatchTokens = if (stagedToken > 0L) mapOf(file to stagedToken) else emptyMap())
                }
            }
        }
        foregroundWaiters.incrementAndGet()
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
                    val reuseStage = LyraFishDispatchPolicy.mayReuseExactIdentityCache(mode, online, ignoreCache)
                    // 3.5.9 A4: Auto mode reuses exact-identity persistent cache (model + voice + final text/emotion)
                    // whenever editorially eligible; non-exact alternatives remain gated by exactPresentation below.
                    val reuseCache = reuseStage
                    val expressive = pref.getBoolean("fmExpressiveFish", true)
                    fun spoken(text: String) = FmExpressiveVoice.fishText(model, personality, text, expressive, news, editorialDirection)
                    val scopeKey = subject?.let { LyraVoiceLibrary.scope(model,id,personality?.id,it) }
                    val fishMessage = spoken(message)
                    val cloudReady = LyraCachePolicy.cloud(mode,online) &&
                        FishCachePolicy.cloudAllowed(OfflineMode.isOn,SystemClock.elapsedRealtime(),retryAt)
                    fun cached(raw: String, scope: String? = null): Boolean {
                        val hash = FishCachePolicy.key(model,id,spoken(raw))
                        val file = store.hit(hash,context.cacheDir) ?: return false
                        clips += file; usedKeys += hash; actualText = raw
                        store.rememberVoice(hash,scope,raw); store.rememberIdentity(hash,model,id)
                        return true
                    }
                    fun cachedSequence(raw: String): Boolean {
                        val greeting = greetingFragment
                        if (greeting == null) return cached(raw,if (raw == libraryDetail) scopeKey else null)
                        val texts = listOf(greeting,raw)
                        val keys = texts.map { FishCachePolicy.key(model,id,spoken(it)) }
                        if (!keys.all { store.contains(it) }) return false
                        val found = mutableListOf<File>()
                        var complete = false
                        try {
                            for (key in keys) { val clip = store.hit(key,context.cacheDir) ?: return false; found += clip }
                            clips += found; usedKeys += keys; actualText = texts.joinToString(" "); keys.forEach { store.rememberIdentity(it,model,id) }
                            complete = true
                            return true
                        } finally { if (!complete) found.forEach { removeTemporary(context,it) } }
                    }
                    val fullKey = FishCachePolicy.key(model, id, fishMessage)
                    val nowElapsed = SystemClock.elapsedRealtime()
                    val stagedResult = if (reuseStage) takeStage(fullKey, nowElapsed) else null
                    val anticipated = stagedResult?.first
                    val stagedToken = stagedResult?.second ?: 0L
                    if (stagedToken > 0L) reservedTokens += stagedToken
                    val stagedFile=anticipated?.bytes?.let { bytes ->
                        val file=File.createTempFile("dj-api-", ".mp3",context.cacheDir)
                        try { file.writeBytes(bytes); file } catch(e: Exception) { file.delete(); null }
                    }
                    val fullHit = stagedFile ?: if (reuseCache) store.hit(fullKey, context.cacheDir) else null
                    if (fullHit != null) {
                        if (stagedFile == null && stagedToken > 0L) LyraFishDispatchPolicy.ledger.recordAborted(stagedToken)
                        clips += fullHit
                        usedKeys += fullKey
                        if (stagedFile != null && stagedToken > 0L) dispatchTokens[fullHit] = stagedToken
                        val prefetchedCloud = stagedFile != null && anticipated?.cloud == true
                        if (prefetchedCloud) runCatching { store.put(fullKey, fullHit) }
                        store.rememberVoice(fullKey, scopeKey, message); store.rememberIdentity(fullKey,model,id)
                        return@withLock if (prefetchedCloud) "Fish Audio · anticipada" else if(stagedFile!=null) "Fish · caché anticipada" else "Fish · caché"
                    }
                    if (stagedToken > 0L) LyraFishDispatchPolicy.ledger.recordAborted(stagedToken)
                    if (reuseCache && !exactPresentation) {
                        // Choose an unused compatible alternative before older audio.
                        // A known wrong time-band or unsafe scope is never eligible.
                        fun allowed(raw: String, allowRepeated: Boolean): Boolean =
                            cacheCompatible(raw) && (allowRepeated || (cacheEligible(raw) && (!cloudReady || cacheRank(raw) <= cacheRank(message))))
                        fun alternativesHit(allowRepeated: Boolean): String? {
                            for (alternative in LyraVoiceLibrary.candidates(message,alternatives).drop(1).sortedBy(cacheRank)) {
                                if (allowed(alternative, allowRepeated) && cached(alternative))
                                    return "Fish · biblioteca contextual"
                            }
                            if (scopeKey != null) {
                                for (entry in store.compatible(scopeKey).sortedBy { cacheRank(it.text) }) {
                                    if (!allowed(entry.text, allowRepeated)) continue
                                    val hit = store.hit(entry.key,context.cacheDir) ?: continue
                                    clips += hit; usedKeys += entry.key; actualText = entry.text
                                    return "Fish · biblioteca de la canción"
                                }
                            }
                            if (!cloudReady && subject != null) {
                                for (other in FmPersonality.values().filter { it != personality }) {
                                    val otherScope = LyraVoiceLibrary.scope(model,id,other.id,subject)
                                    for (entry in store.compatible(otherScope).sortedBy { cacheRank(it.text) }) {
                                        if (!allowed(entry.text, allowRepeated)) continue
                                        val hit = store.hit(entry.key,context.cacheDir) ?: continue
                                        clips += hit; usedKeys += entry.key; actualText = entry.text
                                        return "Fish · biblioteca de la canción"
                                    }
                                }
                            }
                            if (!cloudReady) {
                                for (alternative in fallbackAlternatives.distinct().take(40).sortedBy(cacheRank)) {
                                    if (allowed(alternative, allowRepeated) && cached(alternative))
                                        return "Fish · biblioteca contextual"
                                }
                            }
                            return null
                        }
                        alternativesHit(false)?.let { return@withLock it }
                        if (!cloudReady) {
                            // Detail-only playback avoids repeating a long expression.
                            if (libraryDetail != null && cachedSequence(libraryDetail))
                                return@withLock "Fish · canción guardada"
                            for (generic in genericAlternatives.distinct().take(8).sortedBy(cacheRank)) {
                                if (cacheEligible(generic) && cachedSequence(generic))
                                    return@withLock "Fish · expresión reutilizada"
                            }
                            // If nothing fresh is available offline, preserve configured
                            // Fish playback instead of introducing a loss of announcements.
                            alternativesHit(true)?.let { return@withLock it }
                            for (generic in genericAlternatives.distinct().take(8).sortedBy(cacheRank)) {
                                if (cachedSequence(generic)) return@withLock "Fish · expresión reutilizada"
                            }
                        }
                    }
                    if (cacheOnly) throw FishUnavailable("caché exacta no disponible")
                    var requested = false
                    val parts = FishCachePolicy.parts(message, prefix, detail)
                    val candidates = parts.map { spoken(it) }
                    val reuse = reuseCache && FmVoiceModelPolicy.reuseFragments(candidates.size,candidates.all { store.contains(FishCachePolicy.key(model,id,it)) })
                    // Collect creates at most two useful clips for this actual intervention, never a mass download.
                    val general = greetingFragment ?: genericAlternatives.filter { cacheEligible(it) && cacheRank(it) <= cacheRank(message) }.takeIf { it.isNotEmpty() }?.let {
                        it[(message.hashCode() and Int.MAX_VALUE) % it.size]
                    }
                    val reusablePrefix = general != null && store.contains(FishCachePolicy.key(model,id,spoken(general)))
                    val collectParts = !ignoreCache && libraryDetail != null && general != null && cloudReady &&
                        (mode == "collect" || (reuseCache && reusablePrefix))
                    val rawParts = when {
                        exactPresentation || freshEditorial -> listOf(message)
                        collectParts -> listOf(general!!,libraryDetail!!)
                        reuse -> parts
                        else -> listOf(message)
                    }
                    actualText = rawParts.joinToString(" ")
                    for ((partIndex, rawPart) in rawParts.withIndex()) {
                        val part = spoken(rawPart)
                        currentCoroutineContext().ensureActive()
                        val hash = FishCachePolicy.key(model, id, part)
                        val partScope = if (rawParts.size == 1 || rawPart == libraryDetail) scopeKey else null
                        val hit = if (reuseCache || collectParts) store.hit(hash, context.cacheDir) else null
                        if (hit != null) { clips += hit; usedKeys += hash; store.rememberVoice(hash,partScope,rawPart); store.rememberIdentity(hash,model,id); continue }
                        if (!LyraCachePolicy.cloud(LyraCachePolicy.mode(pref.getString("lyraCacheMode","auto")), online))
                            throw FishUnavailable(if (mode == "offline") "modo sin conexión: voz no guardada" else "sin conexión disponible",
                                SystemClock.elapsedRealtime() + if (mode == "offline") 60_000L else 5_000L)
                        if (OfflineMode.isOn) throw FishUnavailable("modo sin conexión: voz no guardada", SystemClock.elapsedRealtime() + 60_000L)
                        if (!FishCachePolicy.cloudAllowed(false, SystemClock.elapsedRealtime(), retryAt))
                            throw FishUnavailable("espera de reintento del proveedor", retryAt)
                        val secret = key(context, "fish")
                        if (secret.isBlank()) throw FishUnavailable("falta la clave API")
                        if (foregroundStream?.active == true) throw FishUnavailable("otra locución de Fish en curso")
                        val dispatchToken = LyraFishDispatchPolicy.ledger.reserve(eventDispatchKey, hash, partIndex)
                            ?: throw FishUnavailable("solicitud duplicada o límite de reintento del evento")
                        reservedTokens += dispatchToken
                        val dispatched = { LyraFishDispatchPolicy.ledger.recordDispatched(dispatchToken, part) }
                        if (LyraProgressiveStreamPolicy.shouldUseProgressive("fish", rawParts.size == 1, hasCacheHit = false, hasStagedHit = false)) {
                            resetVoiceMetrics(context)
                            val streamFile = File.createTempFile("dj-stream-", ".mp3", context.cacheDir)
                            val stream = ProgressiveFishStream(
                                file = streamFile,
                                model = model,
                                voice = id,
                                message = part,
                                secret = secret,
                                opening = opening,
                                onDispatched = dispatched,
                                onComplete = { completed ->
                                    runCatching {
                                        if (DjVoice.model(pref) == model && pref.getString("fish_voice", "").orEmpty().trim() == id) {
                                            store.put(hash, completed)
                                            store.rememberVoice(hash, partScope, rawPart)
                                            store.rememberIdentity(hash, model, id)
                                        }
                                    }
                                },
                                onHttpError = { status, retryAfter, timeout ->
                                    retryAt = SystemClock.elapsedRealtime() + FmLyraReliability.retryMs(
                                        status, retryAfter, System.currentTimeMillis(), opening, timeout,
                                    )
                                },
                            )
                            try {
                                activeStream = stream
                                foregroundStream = stream
                                stream.start()
                                stream.awaitStartThreshold()
                                LyraFishDispatchPolicy.ledger.recordReady(dispatchToken)
                                recordStreamMetrics(context, stream)
                            } catch (e: Throwable) {
                                LyraFishDispatchPolicy.ledger.recordAborted(dispatchToken)
                                recordStreamMetrics(context, stream)
                                if (e is java.net.SocketTimeoutException)
                                    retryAt = maxOf(retryAt, SystemClock.elapsedRealtime() + FmLyraReliability.retryMs(
                                        0, null, System.currentTimeMillis(), opening, true))
                                stream.close()
                                streamFile.delete()
                                throw e
                            }
                            clips += streamFile
                            dispatchTokens[streamFile] = dispatchToken
                            usedKeys += hash
                            requested = true
                            continue
                        }
                        val file = try {
                            requestFish(context, model, id, part, secret, opening, onDispatched = dispatched).also {
                                LyraFishDispatchPolicy.ledger.recordReady(dispatchToken)
                            }
                        } catch (e: CancellationException) {
                            LyraFishDispatchPolicy.ledger.recordAborted(dispatchToken)
                            throw e
                        }
                        catch (e: Exception) {
                            LyraFishDispatchPolicy.ledger.recordAborted(dispatchToken)
                            val http = e as? FishVoiceHttpFailure
                            retryAt = SystemClock.elapsedRealtime() + FmLyraReliability.retryMs(http?.status ?: 0, http?.retryAfter,
                                 System.currentTimeMillis(), opening, e is java.net.SocketTimeoutException)
                            throw e
                        }
                        clips += file
                        dispatchTokens[file] = dispatchToken
                        usedKeys += hash
                        currentCoroutineContext().ensureActive()
                        runCatching { store.put(hash, file); store.rememberVoice(hash,partScope,rawPart); store.rememberIdentity(hash,model,id) }
                        requested = true
                    }
                    if (activeStream != null) "Fish Audio · progresiva" else if (requested) "Fish Audio" else "Fish · caché"
                }
            }
            delivered = true
            count(if (source.startsWith("Fish Audio")) "lyraLibraryCloud" else "lyraLibraryHits")
            diagnostic(context, "$source · preparado")
            return PreparedDjSpeech(clips.toList(), source, usedKeys.toSet(), actualText, activeStream, dispatchTokens.values.firstOrNull() ?: 0L, dispatchTokens.toMap())
        } catch (e: CancellationException) {
            throw e
        }
        catch (error: Exception) {
            // Report only sanitized categories, never request payloads, URLs or credentials.
            val reason = when (error) {
                is FishVoiceHttpFailure -> "HTTP ${error.status}"
                is FishUnavailable -> error.diagnostic
                is java.net.SocketTimeoutException -> "tiempo de espera agotado"
                else -> error.javaClass.simpleName
            }
            count("lyraLibraryMiss")
            diagnostic(context, "Fish Audio · $reason · respaldo Android desactivado")
            val deferred = (error as? FishUnavailable)?.deferredUntil
            val actualRetry = retryAt.takeIf { it > SystemClock.elapsedRealtime() && error !is FishUnavailable }
            throw SpeechOutputFailure("Fish Audio · $reason · respaldo Android desactivado",
                retryAtElapsed = deferred ?: actualRetry, attempted = deferred == null)
        } finally {
            foregroundWaiters.decrementAndGet()
            if (!delivered) {
                reservedTokens.forEach(LyraFishDispatchPolicy.ledger::recordAborted)
                runCatching { activeStream?.close() }
                clips.forEach { removeTemporary(context, it) }
            }
        }
    }

    /** Only official HTTPS endpoint; no credential redirects or automatic retries. */
    private suspend fun requestFish(context: Context, model: String, voice: String, message: String, secret: String,
        opening: Boolean, speculative: Boolean = false, diagnosticsPrefix: String? = null, onDispatched: () -> Unit = {}): File {
        val output = File.createTempFile("dj-api-", ".mp3", context.cacheDir)
        val call = FishVoiceTransport.call(model, voice, message, secret, opening, speculative, onDispatched)
        if (!speculative) resetVoiceMetrics(context)
        try {
            coroutineScope {
                val watcher = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
                    try { awaitCancellation() } finally { call.cancel() }
                }
                try {
                    val started = SystemClock.elapsedRealtime()
                    if (!speculative) prefs(context).edit().putLong("fmVoiceRequestAtElapsed", started).apply()
                    diagnosticsPrefix?.let { prefs(context).edit().putLong("${it}RequestedAt", started)
                        .remove("${it}FirstByteMs").remove("${it}CompleteMs").apply() }
                    currentCoroutineContext().ensureActive()
                    call.execute().use { response ->
                        if (!speculative) prefs(context).edit().putInt("fmVoiceHttpStatus", response.code).apply()
                        FishVoiceTransport.validate(response)
                        val body = checkNotNull(response.body)
                        val expected = body.contentLength()
                        if (speculative && expected > FmCachedStage.MaxBytes) throw StageClipTooLarge()
                        check(expected <= FishCachePolicy.MaxClip)
                        body.byteStream().use { input ->
                            output.outputStream().use { out ->
                                val buffer = ByteArray(8192)
                                var total = 0L
                                val job = currentCoroutineContext()
                                while (true) {
                                    job.ensureActive()
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    if (count > 0 && total == 0L) {
                                        val firstByteMs = SystemClock.elapsedRealtime() - started
                                        recordFishFirstByte(firstByteMs)
                                        if (!speculative) prefs(context).edit().putLong("fmVoiceFirstByteMs", firstByteMs).apply()
                                        diagnosticsPrefix?.let { prefs(context).edit().putLong("${it}FirstByteMs", firstByteMs).apply() }
                                    }
                                    total += count
                                    if (speculative && total > FmCachedStage.MaxBytes) throw StageClipTooLarge()
                                    check(total <= FishCachePolicy.MaxClip)
                                    out.write(buffer, 0, count)
                                }
                                check(expected < 0 || expected == total)
                            }
                        }
                        check(FishCachePolicy.valid(output))
                        if (!speculative) prefs(context).edit().putLong("fmVoiceCompleteMs", SystemClock.elapsedRealtime() - started).apply()
                        diagnosticsPrefix?.let { prefs(context).edit().putLong("${it}CompleteMs", SystemClock.elapsedRealtime() - started).apply() }
                    }
                } finally { watcher.cancel(); call.cancel() }
            }
            currentCoroutineContext().ensureActive()
            return output
        } catch (e: Throwable) {
            output.delete()
            currentCoroutineContext().ensureActive()
            throw e
        }
    }

    private fun resetVoiceMetrics(context: Context) {
        prefs(context).edit().remove("fmVoiceHttpStatus").remove("fmVoiceFirstByteMs")
            .remove("fmVoiceCompleteMs").remove("fmVoiceOnsetMs").remove("fmVoicePlaybackMs")
            .remove("fmVoiceRequestAtElapsed").apply()
    }

    private fun recordStreamMetrics(context: Context, stream: ProgressiveFishStream) {
        val editor = prefs(context).edit()
        if (stream.httpStatus > 0) editor.putInt("fmVoiceHttpStatus", stream.httpStatus)
        if (stream.firstByteMs >= 0L) {
            recordFishFirstByte(stream.firstByteMs)
            editor.putLong("fmVoiceFirstByteMs", stream.firstByteMs)
        }
        if (stream.completionMs >= 0L) editor.putLong("fmVoiceCompleteMs", stream.completionMs)
        editor.apply()
    }

    fun removeTemporary(context: Context, file: File) {
        if (file.parentFile == context.cacheDir) file.delete()
    }

    /** One local speech deck per announcement, including cached prefix/detail fragments or progressive Fish stream. */
    @androidx.media3.common.util.UnstableApi
    suspend fun playAll(context: Context, files: List<File>, beforeStart: suspend () -> Unit = {},
                        onStart: suspend (Long?) -> Unit = {}, preferredDevice: AudioDeviceInfo? = null,
                        masterGain: () -> Float = { 1f }, timeOpening: Boolean = false,
                        onReady: (Long?) -> Unit = {}, confirmSignalPosition: Boolean = false,
                        progressiveStream: ProgressiveFishStream? = null, preview: Boolean = false,
                        bindOutput: (androidx.media3.exoplayer.ExoPlayer?) -> Unit = {},
                        dispatchTokens: Map<File, Long> = emptyMap()) =
        withContext(Dispatchers.Main) {
            if (preview) {
                if (!playbackMutex.tryLock()) throw SpeechOutputFailure("Lyra está reproduciendo otra locución")
            } else playbackMutex.lock()
            try {
            require(files.isNotEmpty() && files.all { it.isFile && it.length() > 0 })
            val limiter = SpeechAudioProcessor(gain(context),
                SpeechMasteringProfile.from(prefs(context).getString("speechMasteringProfile", null)),
                positionMeterEnabled = files.size == 1)
            val renderers = object : androidx.media3.exoplayer.DefaultRenderersFactory(context) {
                override fun buildAudioSink(context: Context, enableFloatOutput: Boolean,
                    enableAudioTrackPlaybackParams: Boolean): androidx.media3.exoplayer.audio.AudioSink =
                    androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                        .setEnableFloatOutput(false)
                        .setEnableAudioTrackPlaybackParams(true)
                        .setAudioProcessors(arrayOf(limiter)).build()
            }
            val player = androidx.media3.exoplayer.ExoPlayer.Builder(context, renderers).build()
            var visualToken: Long? = null
            try {
                bindOutput(player)
                player.setAudioAttributes(androidx.media3.common.AudioAttributes.Builder()
                    .setUsage(androidx.media3.common.C.USAGE_MEDIA)
                    .setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_SPEECH).build(), false)
                player.setPreferredAudioDevice(preferredDevice)
                player.volume = com.mochyy.mochymusic.playback.audio.FmMusicGain.master(masterGain())
                player.playbackParameters = androidx.media3.common.PlaybackParameters(speed(context), 1f)
                if (progressiveStream != null && files.size == 1) {
                    val item = androidx.media3.common.MediaItem.fromUri(android.net.Uri.fromFile(files.first()))
                    val source = androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(progressiveStream.dataSourceFactory())
                        .createMediaSource(item)
                    player.setMediaSource(source)
                } else {
                    player.setMediaItems(files.map { androidx.media3.common.MediaItem.fromUri(android.net.Uri.fromFile(it)) })
                }
                player.prepare()
                // Never attenuate music while synthesis or decoder preparation is pending.
                val ready = withTimeoutOrNull(if (progressiveStream != null) FmSessionSyncPolicy.FishProgressiveReadyTimeoutMs else 6_000L) {
                    while (player.playbackState != androidx.media3.common.Player.STATE_READY) {
                        player.playerError?.let { throw it }
                        check(player.playbackState != androidx.media3.common.Player.STATE_ENDED) { "Audio de voz vacío" }
                        kotlinx.coroutines.delay(50L)
                    }
                    true
                } ?: false
                if (!ready) throw SpeechOutputFailure("decodificador de voz sin respuesta")
                // Preserve the user-selected speech rate; editorial duration never accelerates audio.
                // Reuse the decoder timeline instead of opening a second native metadata retriever.
                val timeline = player.currentTimeline
                val window = androidx.media3.common.Timeline.Window()
                val clipDurations = LongArray(timeline.windowCount) { -1L }
                var known = timeline.windowCount > 0
                var total = 0L
                for (i in 0 until timeline.windowCount) {
                    val ms = timeline.getWindow(i, window).durationMs
                    if (ms !in 1L..45_000L) { known = false; break }
                    clipDurations[i] = ms
                    total += kotlin.math.ceil(ms.toDouble() / player.playbackParameters.speed).toLong() + 200L
                }
                var speechTimeline = LyraSpeechTimeline(clipDurations)
                var observedTimeline = timeline
                onReady(total.takeIf { known && it in 1L..60_000L })
                beforeStart()
                player.playerError?.let { throw it }
                player.volume = com.mochyy.mochymusic.playback.audio.FmMusicGain.master(masterGain())
                player.play()
                val startedAt = SystemClock.elapsedRealtime()
                val monitor = FmSpeechProgress(startedAt, if (progressiveStream != null) FmSessionSyncPolicy.FishProgressiveReadyTimeoutMs else 3_000L)
                var audibleAt = -1L
                var announced = false
                withTimeout(90_000L) {
                    while (true) {
                        player.playerError?.let { throw it }
                        val voiceVolume = com.mochyy.mochymusic.playback.audio.FmMusicGain.master(masterGain())
                        if (player.volume != voiceVolume) player.volume = voiceVolume
                        if (player.playbackState == androidx.media3.common.Player.STATE_ENDED) {
                            if (!announced) throw SpeechOutputFailure("locución sin señal audible", corruptClip = !limiter.hasSignal)
                            if (progressiveStream != null && !progressiveStream.successful())
                                throw SpeechOutputFailure("Fish Audio · descarga de voz incompleta")
                            prefs(context).edit().putLong("fmVoicePlaybackMs", SystemClock.elapsedRealtime() - audibleAt).apply()
                            break
                        }
                        val advancing = monitor.observe(SystemClock.elapsedRealtime(), player.currentMediaItemIndex,
                            player.currentPosition, player.isPlaying)
                        val signalReached = !confirmSignalPosition || files.size != 1 ||
                            FmLyraReliability.signalReached(limiter.firstSignalPositionMs, player.currentPosition)
                        val now = SystemClock.elapsedRealtime()
                        if (advancing && signalReached && voiceVolume > 0.001f &&
                            (limiter.positionedLevel(player.currentPosition) ?: limiter.recentLevel(now))?.let { it > 0.001f } == true) {
                            files.getOrNull(player.currentMediaItemIndex)?.let { dispatchTokens[it] }
                                ?.let(LyraFishDispatchPolicy.ledger::recordAudible)
                        }
                        if (!announced && signalReached && FmLyraReliability.voiceStarted(advancing, limiter.hasSignal, voiceVolume)) {
                            if (files.size == 1) dispatchTokens[files.first()]?.let(LyraFishDispatchPolicy.ledger::recordAudible)
                            announced = true
                            audibleAt = SystemClock.elapsedRealtime()
                            val origin = progressiveStream?.requestedAt?.takeIf { it >= 0L }
                                ?: prefs(context).getLong("fmVoiceRequestAtElapsed", -1L).takeIf { it in (startedAt - 60_000L)..startedAt }
                                ?: startedAt
                            prefs(context).edit().putLong("fmVoiceOnsetMs", audibleAt - origin).apply()
                            visualToken = LyraSpeechMeter.begin()
                            val remaining = if (files.size == 1 && player.duration > 0L) {
                                kotlin.math.ceil((player.duration - player.currentPosition).coerceAtLeast(0L) /
                                    player.playbackParameters.speed.toDouble()).toLong()
                            } else null
                            onStart(remaining)
                        }
                        visualToken?.let { token ->
                            // Lazy playlist windows can acquire their durations after initial preparation.
                            val latestTimeline = player.currentTimeline
                            if (latestTimeline !== observedTimeline) {
                                observedTimeline = latestTimeline
                                speechTimeline = LyraSpeechTimeline(LongArray(latestTimeline.windowCount) {
                                    latestTimeline.getWindow(it, window).durationMs
                                })
                            }
                            val measured = if (player.isPlaying) {
                                // A single clip can use its actual decoded PCM at the media
                                // position; read-ahead no longer makes the indicator stale.
                                (limiter.positionedLevel(player.currentPosition)
                                    ?: limiter.recentLevel(now))?.times(voiceVolume)
                            } else null
                            LyraSpeechMeter.update(token, measured,
                                speechTimeline.fraction(player.currentMediaItemIndex, player.currentPosition))
                        }
                        if (!announced && advancing && now - startedAt >= FmLyraReliability.SignalDeadlineMs)
                            throw SpeechOutputFailure("locución sin señal audible", corruptClip = !limiter.hasSignal)
                        if (monitor.stalled(now)) throw SpeechOutputFailure("locución sin progreso")
                        kotlinx.coroutines.delay(50L)
                    }
                }
                if (progressiveStream != null) withContext(Dispatchers.IO) {
                    fishMutex.withLock { runCatching { progressiveStream.commitComplete() } }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val error = progressiveStream?.error() ?: throw e
                val reason = when (error) {
                    is FishVoiceHttpFailure -> "HTTP ${error.status}"
                    is java.net.SocketTimeoutException -> "tiempo de espera agotado"
                    else -> "flujo de voz interrumpido"
                }
                diagnostic(context, "Fish Audio · $reason")
                throw SpeechOutputFailure("Fish Audio · $reason", retryAtElapsed = retryAt.takeIf { it > SystemClock.elapsedRealtime() })
            } finally {
                visualToken?.let(LyraSpeechMeter::end)
                progressiveStream?.let { recordStreamMetrics(context, it); it.close() }
                bindOutput(null)
                player.release()
            }
            } finally {
                progressiveStream?.close()
                dispatchTokens.values.forEach(LyraFishDispatchPolicy.ledger::recordAborted)
                playbackMutex.unlock()
            }
        }

    suspend fun play(context: Context, file: File, beforeStart: suspend () -> Unit = {},
                     onStart: () -> Unit = {}, preferredDevice: AudioDeviceInfo? = null) =
        playAll(context, listOf(file), beforeStart, { onStart() }, preferredDevice)

    /** Intentional preview of a previously saved clip, with no synthesis or provider call. */
    suspend fun sampleDownloaded(context: Context) {
        if (playbackMutex.isLocked || foregroundWaiters.get() > 0 || foregroundStream?.active == true)
            throw SpeechOutputFailure("Lyra está preparando o reproduciendo otra locución")
        resetVoiceMetrics(context)
        val keys = withContext(Dispatchers.IO) { fishMutex.withLock {
            val pref = prefs(context)
            val model = model(pref) ?: return@withLock emptyList()
            val voice = pref.getString("fish_voice", "").orEmpty().trim()
            if (voice.isBlank()) emptyList() else cache(context).previewKeys(model, voice)
        } }
        for (key in keys) {
            val clip = withContext(Dispatchers.IO) { fishMutex.withLock { cache(context).hit(key,context.cacheDir) } } ?: continue
            try {
                playAll(context,listOf(clip),onStart = { diagnostic(context,"Fish · muestra real de biblioteca local"); recordAudibleProvider(context, "Fish · caché") }, preview = true)
                return
            } catch (e: CancellationException) { throw e }
            catch (e: SpeechOutputFailure) {
                if (e.corruptClip) withContext(Dispatchers.IO) { fishMutex.withLock { cache(context).invalidate(key) } }
                else throw e
            } finally { removeTemporary(context,clip) }
        }
        throw SpeechOutputFailure("no hay audios locales válidos para la prueba")
    }
    suspend fun sample(context: Context, provider: String) {
        val message = "Bienvenidos a HiQore Music con Lyra. Disfruta de tu música favorita."
        if (playbackMutex.isLocked || foregroundWaiters.get() > 0 || foregroundStream?.active == true)
            throw SpeechOutputFailure("Lyra está preparando o reproduciendo otra locución")
        resetVoiceMetrics(context)
        val prepared = prepare(context, provider, message, opening = true, ignoreCache = true, exactPresentation = true)
        try {
            playAll(context, prepared.files, onStart = { recordAudibleProvider(context, prepared.source) }, progressiveStream = prepared.progressiveStream, preview = true, dispatchTokens = prepared.dispatchTokens)
        } finally {
            prepared.dispatchTokens.values.forEach(LyraFishDispatchPolicy.ledger::recordAborted)
            runCatching { prepared.progressiveStream?.close() }
            prepared.files.forEach { removeTemporary(context, it) }
        }
    }
}


