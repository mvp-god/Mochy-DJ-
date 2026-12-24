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
import java.net.HttpURLConnection
import java.net.URL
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
) : Closeable {
    private val lock = ReentrantLock()
    private val dataAvailable = lock.newCondition()
    private val written = AtomicLong(0L)
    private val finished = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private val failure = AtomicReference<Throwable?>(null)
    private val headBytes = ByteArray(16)
    @Volatile private var headLength = 0
    @Volatile private var activeConn: HttpURLConnection? = null
    private val ioScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var writerJob: Job? = null

    fun start() {
        writerJob = ioScope.launch {
            var conn: HttpURLConnection? = null
            try {
                val payload = JSONObject()
                    .put("text", message)
                    .put("reference_id", voice)
                    .put("format", "mp3")
                conn = (URL("https://api.fish.audio/v1/tts").openConnection() as HttpURLConnection).also {
                    activeConn = it
                }
                conn.instanceFollowRedirects = false
                conn.requestMethod = "POST"
                conn.connectTimeout = if (opening) 3500 else 5000
                conn.readTimeout = if (opening) 6500 else 12000
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.setRequestProperty("Accept", "audio/mpeg")
                conn.setRequestProperty("Authorization", "Bearer $secret")
                conn.setRequestProperty("model", model)
                conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                val status = conn.responseCode
                if (status !in 200..299) {
                    val retryAfter = conn.getHeaderField("Retry-After")
                    onHttpError(status, retryAfter, false)
                    throw IOException("Fish HTTP $status")
                }
                val expectedBytes = conn.contentLengthLong.takeIf {
                    conn.contentEncoding.isNullOrBlank() || conn.contentEncoding.equals("identity", true)
                }
                conn.inputStream.use { input ->
                    file.outputStream().use { out ->
                        val buffer = ByteArray(8192)
                        var total = 0L
                        val started = SystemClock.elapsedRealtime()
                        val deadlineMs = if (opening) 10_000L else 22_000L
                        while (!closed.get()) {
                            ensureActive()
                            if (SystemClock.elapsedRealtime() - started >= deadlineMs) {
                                throw IOException("Tiempo de descarga de voz")
                            }
                            val count = input.read(buffer)
                            if (count == -1) break
                            if (count == 0) continue
                            if (headLength < headBytes.size) {
                                val copy = minOf(count, headBytes.size - headLength)
                                System.arraycopy(buffer, 0, headBytes, headLength, copy)
                                headLength += copy
                            }
                            total += count
                            if (total > FishCachePolicy.MaxClip) {
                                throw IOException("Clip demasiado grande")
                            }
                            out.write(buffer, 0, count)
                            out.flush()
                            lock.withLock {
                                written.set(total)
                                dataAvailable.signalAll()
                            }
                        }
                        if (!closed.get() && expectedBytes != null && expectedBytes >= 0 && total != expectedBytes) {
                            throw IOException("Descarga de voz incompleta")
                        }
                    }
                }
                if (!closed.get()) {
                    if (!FishCachePolicy.valid(file)) {
                        throw IOException("Audio API no válido")
                    }
                    runCatching { onComplete(file) }
                }
            } catch (e: CancellationException) {
                failure.compareAndSet(null, e)
            } catch (e: Throwable) {
                if (e is java.net.SocketTimeoutException) {
                    onHttpError(0, null, true)
                }
                failure.compareAndSet(null, e)
            } finally {
                runCatching { conn?.disconnect() }
                activeConn = null
                lock.withLock {
                    finished.set(true)
                    dataAvailable.signalAll()
                }
            }
        }
    }

    /**
     * Suspends (blocking on IO dispatcher) until enough decodable MP3 bytes have
     * arrived to start ExoPlayer immediately, or until the stream finishes/fails.
     */
    fun awaitStartThreshold(timeoutMs: Long = if (opening) 7_500L else 14_000L) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        lock.withLock {
            while (!closed.get() && !finished.get() && written.get() < LyraProgressiveStreamPolicy.MinStartBytes) {
                val remaining = deadline - SystemClock.elapsedRealtime()
                if (remaining <= 0L) {
                    close()
                    throw java.net.SocketTimeoutException("Tiempo de espera de inicio progresivo")
                }
                dataAvailable.await(minOf(remaining, 100L), TimeUnit.MILLISECONDS)
            }
        }
        failure.get()?.let { err ->
            close()
            throw err
        }
        if (written.get() < 4L || !LyraProgressiveStreamPolicy.hasValidMp3Header(headBytes, headLength)) {
            close()
            throw IOException("Audio progresivo no válido")
        }
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    fun dataSourceFactory(): DataSource.Factory = DataSource.Factory { ProgressiveFishDataSource() }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { activeConn?.disconnect() }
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
