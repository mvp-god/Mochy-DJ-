package com.mochyy.mochymusic.playback.dj

import android.net.Uri
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Pure policy for Lyra Voice Engine progressive Fish Audio playback.
 * Allows ExoPlayer to start decoding as soon as [MinStartBytes] of valid MP3
 * audio have arrived, without waiting for the entire network response to finish.
 */
internal object LyraProgressiveStreamPolicy {
    const val MinStartBytes = 16 * 1024L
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

/** Exact official endpoint; existing OkHttp dependency; no redirects or silent POST retries. */
internal class FishVoiceHttpFailure(val status: Int, val retryAfter: String?) : IOException("Fish HTTP $status")
internal object FishVoiceTransport {
    private class DispatchCallback(val sent: () -> Unit)
    private val client = OkHttpClient.Builder()
        .eventListenerFactory {
            object : okhttp3.EventListener() {
                override fun requestBodyEnd(call: Call, byteCount: Long) {
                    call.request().tag(DispatchCallback::class.java)?.sent?.invoke()
                }
            }
        }.followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).connectTimeout(5, TimeUnit.SECONDS).build()
    private val explicit = client.newBuilder().readTimeout(36, TimeUnit.SECONDS).callTimeout(50, TimeUnit.SECONDS).build()
    private val normal = client.newBuilder()
        .readTimeout(FmSessionSyncPolicy.FishNormalReadTimeoutSec, TimeUnit.SECONDS)
        .callTimeout(FmSessionSyncPolicy.FishNormalCallTimeoutSec, TimeUnit.SECONDS).build()
    private val optional = client.newBuilder()
        .readTimeout(FmSessionSyncPolicy.FishOptionalReadTimeoutSec, TimeUnit.SECONDS)
        .callTimeout(FmSessionSyncPolicy.FishOptionalCallTimeoutSec, TimeUnit.SECONDS).build()
    fun call(model: String, voice: String, text: String, secret: String, opening: Boolean, speculative: Boolean = false, onDispatched: () -> Unit = {}): Call {
        val payload = JSONObject().put("text", text).put("reference_id", voice).put("format", "mp3")
            .put("latency", LyraProgressiveStreamPolicy.latency(model))
        val request = Request.Builder().tag(DispatchCallback::class.java, DispatchCallback(onDispatched)).url("https://api.fish.audio/v1/tts")
            .header("Authorization", "Bearer $secret").header("Accept", "audio/mpeg")
            .header("model", model).post(payload.toString().toRequestBody("application/json".toMediaType())).build()
        return (if (speculative) optional else if (opening) explicit else normal).newCall(request)
    }
    fun validate(response: Response) {
        if (!response.isSuccessful) throw FishVoiceHttpFailure(response.code, response.header("Retry-After"))
        val type = response.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase()
        if (type != null && type !in setOf("audio/mpeg", "audio/mp3", "application/octet-stream"))
            throw IOException("Respuesta Fish no es audio")
        if (response.body == null) throw IOException("Respuesta Fish vacía")
    }
}

/**
 * Streams a Fish Audio MP3 response into a growing temporary file while exposing
 * a Media3 [DataSource.Factory] so ExoPlayer can begin playback once
 * [LyraProgressiveStreamPolicy.MinStartBytes] have arrived.
 * When the download finishes cleanly, [onComplete] persists the clip to cache.
 */
internal class ProgressiveFishStream(
    val file: File,
    private val model: String,
    private val voice: String,
    private val message: String,
    private val secret: String,
    private val opening: Boolean,
    private val onComplete: (File) -> Unit,
    private val onHttpError: (status: Int, retryAfter: String?, timeout: Boolean) -> Unit,
    private val onDispatched: () -> Unit = {},
) : Closeable {
    private val lock = ReentrantLock()
    private val dataAvailable = lock.newCondition()
    private val written = AtomicLong(0L)
    private val finished = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private val failure = AtomicReference<Throwable?>(null)
    private val headBytes = ByteArray(16)
    @Volatile private var headLength = 0
    @Volatile private var call: Call? = null
    private val ioScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var writerJob: Job? = null
    @Volatile var requestedAt = -1L
        private set
    @Volatile var firstByteMs = -1L
        private set
    @Volatile var completionMs = -1L
        private set
    @Volatile var httpStatus = -1
        private set
    val active: Boolean get() = !closed.get()
    fun error(): Throwable? = failure.get()
    fun successful(): Boolean = completionMs >= 0L && failure.get() == null
    fun commitComplete() { if (successful() && !closed.get()) onComplete(file) }

    fun start() {
        writerJob = ioScope.launch {
            try {
                val network = FishVoiceTransport.call(model, voice, message, secret, opening, onDispatched = onDispatched)
                call = network
                if (closed.get()) network.cancel()
                ensureActive()
                if (closed.get()) return@launch
                requestedAt = SystemClock.elapsedRealtime()
                network.execute().use { response ->
                    httpStatus = response.code
                    FishVoiceTransport.validate(response)
                    val body = checkNotNull(response.body)
                    val expectedBytes = body.contentLength()
                    if (expectedBytes > FishCachePolicy.MaxClip) throw IOException("Clip demasiado grande")
                    body.byteStream().use { input ->
                        file.outputStream().use { out ->
                            val buffer = ByteArray(8192)
                            var total = 0L
                            while (!closed.get()) {
                                ensureActive()
                                val count = input.read(buffer)
                                if (count == -1) break
                                if (count == 0) continue
                                if (firstByteMs < 0L) firstByteMs = SystemClock.elapsedRealtime() - requestedAt
                                if (headLength < headBytes.size) {
                                    val copy = minOf(count, headBytes.size - headLength)
                                    System.arraycopy(buffer, 0, headBytes, headLength, copy)
                                    headLength += copy
                                }
                                total += count
                                if (total > FishCachePolicy.MaxClip) throw IOException("Clip demasiado grande")
                                out.write(buffer, 0, count)
                                lock.withLock {
                                    written.set(total)
                                    dataAvailable.signalAll()
                                }
                            }
                            if (!closed.get() && expectedBytes >= 0 && total != expectedBytes)
                                throw IOException("Descarga de voz incompleta")
                        }
                    }
                    if (!closed.get()) {
                        if (!FishCachePolicy.valid(file)) throw IOException("Audio API no válido")
                        completionMs = SystemClock.elapsedRealtime() - requestedAt
                    }
                }
            } catch (e: CancellationException) {
                if (!closed.get()) failure.compareAndSet(null, e)
            } catch (e: Throwable) {
                if (!closed.get()) {
                    val http = e as? FishVoiceHttpFailure
                    onHttpError(http?.status ?: 0, http?.retryAfter, e is java.net.SocketTimeoutException)
                    failure.compareAndSet(null, e)
                }
            } finally {
                call?.cancel()
                call = null
                if (closed.get()) file.delete()
                lock.withLock {
                    finished.set(true)
                    dataAvailable.signalAll()
                }
            }
        }
    }

    /** Wait cancellably; a transport skip must never block on Condition.await in preparation. */
    suspend fun awaitStartThreshold(timeoutMs: Long = LyraProgressiveStreamPolicy.startTimeout(opening)) {
        val ready = withTimeoutOrNull(timeoutMs) {
            while (!closed.get() && !finished.get() && written.get() < LyraProgressiveStreamPolicy.MinStartBytes) delay(25)
            true
        } ?: false
        if (!ready) {
            close()
            throw java.net.SocketTimeoutException("Tiempo de espera de inicio progresivo")
        }
        failure.get()?.let { err -> close(); throw err }
        if (closed.get() || written.get() < 4L || !LyraProgressiveStreamPolicy.hasValidMp3Header(headBytes, headLength)) {
            close()
            throw IOException("Audio progresivo no válido")
        }
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    fun dataSourceFactory(): DataSource.Factory = DataSource.Factory { ProgressiveFishDataSource() }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        call?.cancel()
        writerJob?.cancel()
        ioScope.cancel()
        lock.withLock {
            finished.set(true)
            dataAvailable.signalAll()
        }
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    private inner class ProgressiveFishDataSource : BaseDataSource(/* isNetwork= */ true) {
        private var raf: RandomAccessFile? = null
        private var currentUri: Uri? = null
        private var position = 0L

        override fun open(dataSpec: DataSpec): Long {
            transferInitializing(dataSpec)
            currentUri = dataSpec.uri
            position = dataSpec.position.coerceAtLeast(0L)
            raf = RandomAccessFile(file, "r").apply { seek(position) }
            transferStarted(dataSpec)
            return C.LENGTH_UNSET.toLong()
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            val reader = raf ?: return C.RESULT_END_OF_INPUT
            while (true) {
                val available = written.get() - position
                if (available > 0L) {
                    val toRead = minOf(length.toLong(), available).toInt()
                    val read = reader.read(buffer, offset, toRead)
                    if (read > 0) {
                        position += read
                        bytesTransferred(read)
                        return read
                    }
                }
                lock.withLock {
                    if (written.get() > position) return@withLock
                    failure.get()?.let { err ->
                        if (err !is CancellationException) throw IOException("Error de streaming Fish", err)
                    }
                    if (finished.get() || closed.get()) return C.RESULT_END_OF_INPUT
                    try {
                        dataAvailable.await(100L, TimeUnit.MILLISECONDS)
                    } catch (e: InterruptedException) {
                        Thread.currentThread().interrupt()
                        return C.RESULT_END_OF_INPUT
                    }
                }
            }
        }

        override fun getUri(): Uri? = currentUri

        override fun close() {
            val hadOpen = raf != null
            runCatching { raf?.close() }
            raf = null
            currentUri = null
            if (hadOpen) transferEnded()
        }
    }
}
