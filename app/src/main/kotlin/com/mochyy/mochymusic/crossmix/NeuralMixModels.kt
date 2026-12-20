package com.mochyy.mochymusic.crossmix

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import com.mochyy.mochymusic.utils.OfflineMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Optional, pinned analysis-only models. No stem reconstruction, audio effect or
 * executable download. Assets are fetched directly from their published release.
 * Beat This! (CPJKU) and Open-Unmix (Inria/SigSep); see THIRD_PARTY_NEURAL.md.
 */
internal object NeuralMixModels {
    data class Asset(val file: String, val bytes: Long, val sha256: String)
    val beat = Asset("beat_this_final0_q8.onnx", 23_138_816L,
        "7801f9c1adfd5ff193f37ececa3320bf1fda1ddee2bf7de341cea4c25ffd0acd")
    val vocal = Asset("vocals_umxhq_int8.onnx", 9_054_206L,
        "a2be987b55a29bc149d3a6ae99b08175d81f85ee292a8ea21f96c3a473bc94cb")
    private val assets = listOf(beat, vocal)
    const val TotalBytes = 32_193_022L
    private const val Release = "https://github.com/kushagrasinghx/BitChord/releases/download/v1.10.1/model_"
    private val mutex = Mutex()

    data class State(val installed: Boolean = false, val downloading: Boolean = false,
                     val progress: Float = 0f, val failed: Boolean = false, val enabled: Boolean = false,
                     val profile: Int = 3, val safetyStopped: Boolean = false)
    private val mutable = MutableStateFlow(State())
    val state = mutable.asStateFlow()
    private fun prefs(context: Context) = context.getSharedPreferences("mochi_neural_mix_v1", Context.MODE_PRIVATE)
    private fun directory(context: Context) = File(context.filesDir, "neural-mix-v1")
    private fun file(context: Context, asset: Asset) = File(directory(context), asset.file)
    // Private app storage; only the verified atomic publication path below sets the marker.
    private fun present(context: Context, asset: Asset) =
        file(context, asset).length() == asset.bytes && prefs(context).getString(asset.file, null) == asset.sha256
    fun installed(context: Context) = assets.all { present(context, it) }
    @Synchronized private fun migrateSafety(context: Context) {
        val p = prefs(context)
        if (p.getInt("stability_generation", 0) < 1) {
            val hadModels = installed(context)
            p.edit().putInt("stability_generation", 1).putBoolean("enabled", false)
                .putInt("profile", 3).putBoolean("safety_stopped", hadModels).commit()
        }
    }
    fun enabled(context: Context): Boolean {
        migrateSafety(context)
        return prefs(context).getBoolean("enabled", false) && installed(context)
    }
    fun profile(context: Context): Int {
        migrateSafety(context)
        return prefs(context).getInt("profile", 3).coerceIn(0, 3)
    }
    fun refresh(context: Context) {
        mutable.value = mutable.value.copy(installed = installed(context), enabled = enabled(context), profile = profile(context),
            safetyStopped = prefs(context).getBoolean("safety_stopped", false))
    }
    fun setEnabled(context: Context, value: Boolean) {
        migrateSafety(context)
        prefs(context).edit().putBoolean("enabled", value && installed(context)).putBoolean("safety_stopped", false).apply()
        refresh(context)
    }
    fun setProfile(context: Context, value: Int) {
        migrateSafety(context)
        prefs(context).edit().putInt("profile", value.coerceIn(0, 3)).apply()
        refresh(context)
    }
    fun model(context: Context, asset: Asset): File? = file(context, asset).takeIf { present(context, asset) }

    /** Called only in playback process; explicitly fail closed when the worker dies or times out. */
    fun suspendAfterWorkerFailure(context: Context) {
        prefs(context).edit().putBoolean("enabled", false).putBoolean("safety_stopped", true).apply()
        refresh(context)
    }
    @Volatile private var speechBusy = false
    @Volatile private var settingsOpen = false
    fun setSpeechBusy(value: Boolean) { speechBusy = value }
    fun setSettingsOpen(value: Boolean) { settingsOpen = value }
    // The worker uses the main process's verified files and an explicit IPC budget, not a stale preference snapshot.
    fun workerModel(context: Context, asset: Asset): File? = file(context, asset).takeIf { it.isFile && it.length() == asset.bytes }

    /** Sample system pressure at most once per second in each process. */
    private var thermalSampleAt = -1000L
    private var thermalSample = 0
    private var saverSample = false
    private var memorySafe = false
    private val recoveryGate = NeuralRecoveryGate()
    private var resourcesRecovered = false
    @Synchronized private fun sampleResources(context: Context) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now < thermalSampleAt || now - thermalSampleAt >= 1000L) {
            val pm = context.getSystemService(PowerManager::class.java)
            thermalSample = if (Build.VERSION.SDK_INT >= 29) pm?.currentThermalStatus ?: 0 else 0
            saverSample = pm?.isPowerSaveMode == true
            memorySafe = runCatching {
                val am = context.getSystemService(ActivityManager::class.java) ?: return@runCatching false
                val info = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
                NeuralThermalPolicy.memoryAllows(info.availMem, info.threshold, info.lowMemory, am.isLowRamDevice)
            }.getOrDefault(false)
            resourcesRecovered = recoveryGate.allows(now, thermalSample, saverSample, memorySafe)
            thermalSampleAt = now
        }
    }
    @Synchronized fun budget(context: Context): NeuralThermalPolicy.Budget {
        sampleResources(context)
        return NeuralThermalPolicy.evaluate(thermalSample, saverSample, profile(context), memorySafe && resourcesRecovered, speechBusy, settingsOpen)
    }
    @Synchronized fun workerResourcesAllowed(context: Context, request: NeuralThermalPolicy.Budget): Boolean {
        sampleResources(context)
        // The request sets the ceiling; a warmer worker can only reduce it, never enlarge it.
        return NeuralThermalPolicy.evaluate(thermalSample, saverSample, 2, memorySafe && resourcesRecovered).covers(request)
    }

    suspend fun download(context: Context) = withContext(Dispatchers.IO) {
        mutex.withLock {
            migrateSafety(context)
            if (OfflineMode.isOn) {
                mutable.value = mutable.value.copy(failed = true, downloading = false)
                return@withLock
            }
            var done = 0L
            mutable.value = mutable.value.copy(downloading = true, failed = false, progress = 0f)
            try {
                directory(context).mkdirs()
                for (asset in assets) {
                    currentCoroutineContext().ensureActive()
                    if (!present(context, asset)) fetch(context, asset) { bytes ->
                        mutable.value = mutable.value.copy(progress = ((done + bytes).toDouble() / TotalBytes).toFloat().coerceIn(0f, 1f))
                    }
                    done += asset.bytes
                }
                prefs(context).edit().putBoolean("enabled", false).putBoolean("safety_stopped", false).apply()
                mutable.value = State(installed = true, progress = 1f, enabled = false, profile = profile(context))
            } catch (cancel: CancellationException) {
                mutable.value = mutable.value.copy(downloading = false)
                refresh(context)
                throw cancel
            } catch (error: Exception) {
                mutable.value = mutable.value.copy(downloading = false, failed = true)
                refresh(context)
            }
        }
    }

    suspend fun remove(context: Context) = withContext(Dispatchers.IO) {
        mutex.withLock {
            setEnabled(context, false)
            for (asset in assets) {
                file(context, asset).delete()
                File(directory(context), asset.file + ".part").delete()
                prefs(context).edit().remove(asset.file).apply()
            }
            mutable.value = State(profile = profile(context))
        }
    }

    private suspend fun fetch(context: Context, asset: Asset, progress: (Long) -> Unit) {
        val final = file(context, asset)
        val part = File(directory(context), asset.file + ".part")
        prefs(context).edit().remove(asset.file).apply()
        var address = URL(Release + asset.file)
        var connection: HttpURLConnection? = null
        try {
            // Permit HTTPS redirects from GitHub release storage only. Pin model bytes by digest.
            for (attempt in 0..5) {
                require(address.protocol == "https")
                val next = address.openConnection() as HttpURLConnection
                connection = next
                next.instanceFollowRedirects = false
                next.connectTimeout = 15_000
                next.readTimeout = 25_000
                val response = next.responseCode
                if (response in 300..399) {
                    address = URL(address, next.getHeaderField("Location") ?: error("Missing redirect"))
                    next.disconnect()
                    connection = null
                    continue
                }
                require(response == HttpURLConnection.HTTP_OK)
                break
            }
            val active = connection ?: error("Too many redirects")
            val digest = MessageDigest.getInstance("SHA-256")
            var readTotal = 0L
            active.inputStream.use { input ->
                part.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        readTotal += count
                        require(readTotal <= asset.bytes)
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                        progress(readTotal)
                    }
                }
            }
            val hex = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
            require(readTotal == asset.bytes && hex == asset.sha256)
            if (final.exists()) final.delete()
            require(part.renameTo(final))
            prefs(context).edit().putString(asset.file, asset.sha256).apply()
        } finally {
            connection?.disconnect()
            part.delete()
        }
    }
}
