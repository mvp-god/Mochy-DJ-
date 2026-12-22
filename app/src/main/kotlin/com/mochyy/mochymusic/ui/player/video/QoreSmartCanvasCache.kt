package com.mochyy.mochymusic.ui.player.video

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * Caché visual dedicada de Qore Smart Canvas.
 *
 * Garantías de aislamiento:
 * - Directorio propio [CACHE_DIR_NAME] = "qore_smart_canvas_cache" (nunca colisiona con
 *   "canvas_video" de CanvasArtworkPlayer, ni con @PlayerCache, @DownloadCache o Lyra).
 * - Un único [SimpleCache] sincronizado por proceso sobre ese directorio.
 * - Limpieza segura que nunca toca descargas de música ni caché de voz de Lyra.
 */
@UnstableApi
object QoreSmartCanvasCache {
    const val CACHE_DIR_NAME = "qore_smart_canvas_cache"
    const val LEGACY_CANVAS_DIR_NAME = "canvas_video"
    private const val BytesPerMiB = 1024L * 1024L

    private val lock = Any()
    @Volatile
    private var instance: SimpleCache? = null
    @Volatile
    private var configuredLimitMiB: Int = QoreSmartCanvasPreferences.DefaultCacheLimitMiB

    private val hits = AtomicLong(0L)
    private val misses = AtomicLong(0L)

    fun directory(context: Context): File = File(context.applicationContext.cacheDir, CACHE_DIR_NAME)

    fun acquire(context: Context, limitMiB: Int = QoreSmartCanvasPreferences.DefaultCacheLimitMiB): SimpleCache {
        val safeLimit = QoreSmartCanvasPolicy.sanitizeCacheLimitMiB(limitMiB)
        synchronized(lock) {
            val current = instance
            if (current != null && configuredLimitMiB == safeLimit) {
                return current
            }
            if (current != null && configuredLimitMiB != safeLimit) {
                runCatching { current.release() }
                instance = null
            }
            val dir = directory(context)
            if (!dir.exists()) dir.mkdirs()
            val evictor = LeastRecentlyUsedCacheEvictor(safeLimit.toLong() * BytesPerMiB)
            val created = SimpleCache(dir, evictor, StandaloneDatabaseProvider(context.applicationContext))
            configuredLimitMiB = safeLimit
            instance = created
            return created
        }
    }

    fun recordHit() {
        hits.incrementAndGet()
        VisualPlaybackDiagnostics.cacheHit()
    }

    fun recordMiss() {
        misses.incrementAndGet()
        VisualPlaybackDiagnostics.cacheMiss()
    }

    fun hitCount(): Long = hits.get()
    fun missCount(): Long = misses.get()

    /** Medición real en bytes del directorio dedicado de caché visual. */
    fun currentBytes(context: Context): Long {
        val active = synchronized(lock) { instance }
        if (active != null) {
            val cacheSpace = runCatching { active.cacheSpace }.getOrDefault(-1L)
            if (cacheSpace >= 0L) return cacheSpace
        }
        return directoryBytes(directory(context))
    }

    fun directoryBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    /**
     * Limpia únicamente [CACHE_DIR_NAME] sin afectar descargas de audio, @PlayerCache ni Lyra.
     */
    fun clear(context: Context): Long {
        synchronized(lock) {
            val active = instance
            if (active != null) {
                runCatching { active.release() }
                instance = null
            }
            val dir = directory(context)
            val freed = directoryBytes(dir)
            if (dir.exists()) {
                dir.deleteRecursively()
                dir.mkdirs()
            }
            VisualPlaybackDiagnostics.updateCacheBytes(0L)
            return freed
        }
    }

    fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe >= BytesPerMiB -> String.format("%.1f MiB", safe.toDouble() / BytesPerMiB.toDouble())
            safe >= 1024L -> String.format("%.0f KiB", safe.toDouble() / 1024.0)
            else -> "$safe B"
        }
    }
}
