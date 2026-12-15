package com.mochyy.mochymusic.catalog

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import kotlin.coroutines.coroutineContext

/** Fixed project-owned catalog release, never an arbitrary third-party URL. */
internal object CatalogPackageDownload {
    private const val BASE = "https://github.com/mvp-god/Mochy-DJ-/releases/download/catalog-20261203/"
    private const val MAX_COMPRESSED = 512L * 1024 * 1024
    private const val RESERVE = 256L * 1024 * 1024
    private val allowedHosts = setOf("github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com")
    private fun connect(name: String): HttpURLConnection {
        require(name == "manifest.json" || name == "mochi-catalog.tsv.gz")
        var url = URL(BASE + name)
        repeat(6) {
            require(url.protocol == "https" && url.host.lowercase(Locale.ROOT) in allowedHosts && url.userInfo == null)
            val c = url.openConnection() as HttpURLConnection
            try {
                c.instanceFollowRedirects = false
                c.connectTimeout = 15_000
                c.readTimeout = 20_000
                c.setRequestProperty("Accept-Encoding", "identity")
                val status = c.responseCode
                if (status == 200) return c
                if (status in listOf(301,302,303,307,308)) {
                    url = URL(url, c.getHeaderField("Location") ?: error("Invalid redirect"))
                } else error("Catalog HTTP $status")
            } catch (e: Exception) {
                c.disconnect()
                throw e
            }
            c.disconnect()
        }
        error("Too many redirects")
    }

    suspend fun install(context: Context, onDownload: (Long, Long) -> Unit = { _, _ -> }, onIndex: (Int) -> Unit = {}): Int = withContext(Dispatchers.IO) {
        val manifestConnection = connect("manifest.json")
        val manifest = try {
            manifestConnection.inputStream.use { input ->
                val result = ByteArrayOutputStream()
                val buffer = ByteArray(4096)
                while (true) {
                    coroutineContext.ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    require(result.size() + n <= 16384) { "Manifest too large" }
                    result.write(buffer, 0, n)
                }
                JSONObject(result.toString("UTF-8"))
            }
        } finally { manifestConnection.disconnect() }
        require(manifest.getInt("schema") == 2 && manifest.getString("file") == "mochi-catalog.tsv.gz")
        require(manifest.getString("source") == "MusicBrainz canonical metadata" && manifest.getString("license") == "CC0-1.0")
        val expected = manifest.getString("sha256")
        val bytes = manifest.getLong("bytes")
        require(expected.matches(Regex("[0-9a-f]{64}")) && bytes in 1..MAX_COMPRESSED)
        require(CatalogSnapshot.matches(bytes, expected, manifest.getString("snapshot"), manifest.getInt("rows"))) {
            "Catalog manifest differs from reviewed snapshot"
        }
        require(context.filesDir.usableSpace > bytes + RESERVE)
        val staged = File.createTempFile("catalog-download-", ".gz", context.filesDir)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            val connection = connect("mochi-catalog.tsv.gz")
            try {
                connection.inputStream.use { input ->
                    staged.outputStream().buffered().use { output ->
                        val buffer = ByteArray(65536)
                        var received = 0L
                        var reported = 0L
                        while (true) {
                            coroutineContext.ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            received += count
                            require(received <= bytes && context.filesDir.usableSpace > RESERVE)
                            digest.update(buffer, 0, count)
                            output.write(buffer, 0, count)
                            if (received - reported >= 524288 || received == bytes) {
                                onDownload(received, bytes)
                                reported = received
                            }
                        }
                        require(received == bytes) { "Incomplete catalog download" }
                    }
                }
            } finally { connection.disconnect() }
            val actual = digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 255) }
            require(actual == expected) { "Catalog checksum mismatch" }
            coroutineContext.ensureActive()
            LocalMetadataCatalog.install(context, Uri.fromFile(staged), onIndex)
        } finally { staged.delete() }
    }
}
