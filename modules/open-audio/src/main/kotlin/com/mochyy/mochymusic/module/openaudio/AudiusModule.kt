package com.mochyy.mochymusic.module.openaudio

import com.mochyy.mochymusic.module.*
import kotlinx.serialization.json.*

/** Public read-only API. Gated/private tracks never enter this source's playback route.
 * See https://docs.audius.co/api/ and the Audius release-access guide. */
class AudiusModule : SourceModule, ServiceIntegrationModule {
    companion object {
        const val Id = "audius"
        private const val Api = "https://api.audius.co/v1/tracks"
        private const val AppName = "app_name=HiQoreMusic"
        private val TrackId = Regex("[A-Za-z0-9]{1,32}")
    }

    override val info = ModuleInfo(
        id = Id, name = "Audius", version = "1.0",
        description = "Experimental public independent music streaming. Only accessible, public full tracks, through the official Audius stream API. No downloads or gated content.",
    )
    override val adds = setOf(ModuleFeature.AudioSource, ModuleFeature.Integration)
    override val integrationCapabilities = setOf(IntegrationCapability.Search, IntegrationCapability.Playback)

    private lateinit var host: ModuleHost
    override fun attach(host: ModuleHost) { this.host = host }

    private fun accessible(row: JsonObject): Boolean =
        row.bool("is_available") == true &&
            row.bool("is_streamable") == true &&
            row.bool("is_stream_gated") == false &&
            row.bool("is_unlisted") == false &&
            row.bool("is_delete") == false &&
            row.obj("access")?.bool("stream") == true &&
            row.emptyRestriction("allowed_api_keys") &&
            row.emptyRestriction("access_authorities") &&
            row.emptyRestriction("stream_conditions")

    private fun metadata(row: JsonObject): IntegrationTrack? {
        if (!accessible(row)) return null
        val id = row.string("id")?.takeIf(TrackId::matches) ?: return null
        val artwork = row.obj("artwork")
        return IntegrationTrack(
            id = id, sourceId = Id,
            title = row.string("title") ?: return null,
            artist = row.obj("user")?.string("name") ?: return null,
            album = row.obj("album_backlink")?.string("playlist_name"),
            durationMs = row.durationMs(),
            artworkUrl = safeHttps(artwork?.string("480x480") ?: artwork?.string("150x150")) { domain(it, "audius.co") || domain(it, "audius.org") },
            shareUrl = row.string("permalink")?.takeIf { it.startsWith("/") && !it.startsWith("//") }
                ?.let { safeHttps("https://audius.co$it") { h -> h == "audius.co" } },
        )
    }

    override suspend fun search(query: String, limit: Int): IntegrationSearchResult {
        val term = query.trim().take(200)
        if (term.isEmpty() || limit <= 0) return IntegrationSearchResult()
        val count = limit.coerceAtMost(50)
        val root = host.readJson("$Api/search?query=${encode(term)}&limit=$count&$AppName")
        return IntegrationSearchResult(tracks = root?.array("data").orEmpty().mapNotNull {
            (it as? JsonObject)?.let(::metadata)
        }.distinctBy { it.id }.take(count))
    }

    override suspend fun resolve(track: TrackQuery, picks: Map<String, String>): ResolveResult {
        val id = directId(track.videoId, Id, TrackId) ?: return ResolveResult.NotFound("Select an Audius track directly")
        val row = host.readJson("$Api/$id?$AppName")?.obj("data")
            ?: return ResolveResult.Unavailable("Audius track unavailable")
        val item = metadata(row)?.takeIf { it.id == id }
            ?: return ResolveResult.NotFound("Audius track is restricted or unavailable")
        // Rechecked immediately before playback; no direct mirrors, previews, media CIDs or cached signed URL.
        return ResolveResult.Found(SourceStream(
            url = "$Api/$id/stream?$AppName", format = StreamFormat.Progressive, sourceLabel = "Audius",
            qualityLabel = "Up to 320 kbps · provider stream",
            matched = MatchedTrack(id, item.title, item.artist, item.album, item.durationMs, 1f),
        ))
    }

    override suspend fun diagnose(track: TrackQuery, picks: Map<String, String>, report: (DiagnosticStep) -> Unit): ResolveResult {
        val result = resolve(track, picks)
        report(DiagnosticStep("Audius direct stream", result is ResolveResult.Found, when (result) {
            is ResolveResult.Found -> "Public full track permitted; actual audio quality not measured"
            is ResolveResult.NotFound -> result.reason
            is ResolveResult.Unavailable -> result.reason
        }))
        return result
    }
}
