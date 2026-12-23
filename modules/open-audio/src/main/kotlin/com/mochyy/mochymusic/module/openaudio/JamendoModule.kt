package com.mochyy.mochymusic.module.openaudio

import com.mochyy.mochymusic.module.*
import kotlinx.serialization.json.*
import java.net.URI

/** Public catalog, stream only, with the user's own registered Jamendo client ID.
 * See https://developer.jamendo.com/v3.0/tracks and /authentication. */
class JamendoModule : SourceModule, ServiceIntegrationModule, ModuleFields {
    companion object {
        const val Id = "jamendo"
        const val ClientIdField = "client_id"
        private val TrackId = Regex("[1-9][0-9]{0,18}")
        private val ClientId = Regex("[A-Za-z0-9_-]{1,128}")
        private val License = Regex("/licenses/(by|by-sa|by-nd|by-nc|by-nc-sa|by-nc-nd)/[0-9]+\\.[0-9]+/?")
    }

    override val info = ModuleInfo(
        id = Id, name = "Jamendo", version = "1.0",
        description = "Experimental independent music source for personal streaming. Requires your registered Jamendo Developer Client ID. Credits: track artist and original Jamendo track page (Creative Commons). Requests FLAC when available; actual format depends on the provider.",
    )
    override val adds = setOf(ModuleFeature.AudioSource, ModuleFeature.Integration)
    override val integrationCapabilities = setOf(IntegrationCapability.Search, IntegrationCapability.Playback)
    override val fields = listOf(ModuleField(
        id = ClientIdField, label = "Jamendo Client ID", kind = FieldKind.Text,
        hint = "Registered developer Client ID",
        description = "Create your own registered app at https://devportal.jamendo.com/ and follow its API terms and limits. For personal, non-commercial streaming only; no client secret or account password.",
    ))

    private lateinit var host: ModuleHost
    @Volatile private var clientId: String? = null

    override fun attach(host: ModuleHost) { this.host = host }
    override fun onFields(values: Map<String, String>) {
        clientId = values[ClientIdField]?.trim()?.takeIf(ClientId::matches)
    }

    override fun accountState(): AccountState =
        if (clientId == null) AccountState.SignedOut else AccountState.SignedIn("Jamendo Client ID configured")

    private fun fetch(key: String, vararg params: Pair<String, String>): List<JsonObject>? {
        val query = (listOf("client_id" to key, "format" to "json", "type" to "single albumtrack") + params)
            .joinToString("&") { (name, value) -> "$name=${encode(value)}" }
        val root = host.readJson("https://api.jamendo.com/v3.0/tracks/?$query") ?: return null
        val headers = root.obj("headers") ?: return null
        if (headers.string("status") != "success" || headers.string("code") != "0") return null
        return root.array("results")?.mapNotNull { it as? JsonObject }
    }

    /** Only Creative Commons tracks with a documented license; never infer commercial/derivative rights. */
    private fun hasLicense(row: JsonObject): Boolean {
        val uri = try { URI(row.string("license_ccurl") ?: return false) } catch (_: Exception) { return false }
        return uri.scheme in setOf("http", "https") && uri.host == "creativecommons.org" &&
            uri.rawUserInfo == null && uri.port == -1 && uri.rawQuery == null && uri.rawFragment == null &&
            License.matches(uri.rawPath.orEmpty())
    }

    private fun metadata(row: JsonObject): IntegrationTrack? {
        val id = row.string("id")?.takeIf(TrackId::matches) ?: return null
        if (!hasLicense(row)) return null
        return IntegrationTrack(
            id = id, sourceId = Id,
            title = row.string("name") ?: return null,
            artist = row.string("artist_name") ?: return null,
            album = row.string("album_name"), durationMs = row.durationMs(),
            artworkUrl = safeHttps(row.string("image") ?: row.string("album_image")) { domain(it, "jamendo.com") },
            shareUrl = "https://www.jamendo.com/track/$id",
        )
    }

    private fun streamUrl(row: JsonObject, id: String): String? {
        // API v3 track audio field is a stream on the official storage host, not a download URL.
        val url = safeHttps(row.string("audio")) { domain(it, "storage.jamendo.com") } ?: return null
        val uri = URI(url)
        if (uri.rawPath !in setOf("", "/")) return null
        val query = uri.rawQuery?.split('&') ?: return null
        val pairs = query.map { it.substringBefore('=') to it.substringAfter('=', "") }
        if (pairs.filter { it.first == "trackid" }.map { it.second } != listOf(id)) return null
        if (pairs.filter { it.first == "format" }.map { it.second }.singleOrNull() !in setOf("flac", "mp32", "mp31", "ogg")) return null
        return url
    }

    override suspend fun search(query: String, limit: Int): IntegrationSearchResult {
        val key = clientId ?: return IntegrationSearchResult()
        val term = query.trim().take(200)
        if (term.isEmpty() || limit <= 0) return IntegrationSearchResult()
        val count = limit.coerceAtMost(50)
        val rows = fetch(key, "search" to term, "limit" to count.toString(), "audioformat" to "flac").orEmpty()
        return IntegrationSearchResult(tracks = rows.mapNotNull { row ->
            metadata(row)?.takeIf { streamUrl(row, it.id!!) != null }
        }.distinctBy { it.id }.take(count))
    }

    override suspend fun resolve(track: TrackQuery, picks: Map<String, String>): ResolveResult {
        val id = directId(track.videoId, Id, TrackId) ?: return ResolveResult.NotFound("Select a Jamendo track directly")
        val key = clientId ?: return ResolveResult.Unavailable("Jamendo Client ID required")
        val row = fetch(key, "id" to id, "limit" to "1", "audioformat" to "flac")
            ?.singleOrNull() ?: return ResolveResult.Unavailable("Jamendo track unavailable")
        val item = metadata(row)?.takeIf { it.id == id } ?: return ResolveResult.NotFound("Jamendo track or license unavailable")
        val url = streamUrl(row, id) ?: return ResolveResult.NotFound("No permitted Jamendo stream")
        // Request format isn't a measured property of the delivered stream; leave codec/sample rate unknown.
        return ResolveResult.Found(SourceStream(
            url = url, format = StreamFormat.Progressive, sourceLabel = "Jamendo",
            qualityLabel = "FLAC requested · provider format",
            matched = MatchedTrack(id, item.title, item.artist, item.album, item.durationMs, 1f),
        ))
    }

    override suspend fun diagnose(track: TrackQuery, picks: Map<String, String>, report: (DiagnosticStep) -> Unit): ResolveResult {
        val result = resolve(track, picks)
        report(DiagnosticStep("Jamendo direct stream", result is ResolveResult.Found, when (result) {
            is ResolveResult.Found -> "Official track stream returned; actual audio format not measured"
            is ResolveResult.NotFound -> result.reason
            is ResolveResult.Unavailable -> result.reason
        }))
        return result
    }
}
