package com.mochyy.mochymusic.module.openaudio

import com.mochyy.mochymusic.module.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class OpenAudioModuleTest {
    private class Host(val reply: (HttpRequest) -> HttpResponse) : ModuleHost {
        val requests = mutableListOf<HttpRequest>()
        override val storage: ModuleStorage = object : ModuleStorage {
            override fun get(key: String): String? = null
            override fun set(key: String, value: String?) {}
        }
        override val folder = File(".")
        override fun log(message: String) {}
        override fun http(request: HttpRequest): HttpResponse {
            requests += request
            return reply(request)
        }
    }
    private fun response(body: String, code: Int = 200) = HttpResponse(code, body.toByteArray())
    private fun query(id: String?) = TrackQuery("Similar Title", listOf("Different artist"), videoId = id)
    private fun jamendoHost(body: String): Pair<JamendoModule, Host> {
        val host = Host { response(body) }
        val module = JamendoModule().apply { attach(host); onFields(mapOf(JamendoModule.ClientIdField to "fixture-client")) }
        return module to host
    }
    private fun audiusHost(body: String): Pair<AudiusModule, Host> {
        val host = Host { response(body) }
        return AudiusModule().apply { attach(host) } to host
    }
    private fun jamendoRow(
        id: String = "123", url: String = "https://prod-1.storage.jamendo.com/?trackid=123&format=flac&from=app-devsite",
        license: String = "http://creativecommons.org/licenses/by-nc-nd/3.0/",
    ) = """{"id":"$id","name":"Fixture Song","artist_name":"Fixture Artist","duration":180,"album_name":"","license_ccurl":"$license","audio":"$url","audiodownload":"https://prod-1.storage.jamendo.com/download/track/123/flac/","image":"https://usercontent.jamendo.com/?id=123"}"""
    private fun jamendoBody(vararg rows: String) = """{"headers":{"status":"success","code":0},"results":[${rows.joinToString(",")}]}"""
    private fun audiusRow(id: String = "mWB22") = """{
        "id":"$id","title":"Fixture Song","user":{"name":"Fixture Artist"},
        "duration":180,"is_available":true,"is_streamable":true,"is_stream_gated":false,
        "is_unlisted":false,"is_delete":false,"access":{"stream":true,"download":false},
        "allowed_api_keys":null,"access_authorities":null,"stream_conditions":null,
        "permalink":"/fixture/fixture-song","artwork":{"480x480":"https://images.audius.co/art.png"}
    }""".trimIndent()
    private fun trackBody(row: String) = """{"data":$row}"""
    private fun searchBody(vararg rows: String) = """{"data":[${rows.joinToString(",")}]}"""

    @Test fun capabilitiesOnlySearchAndPlayback() {
        listOf<SourceModule>(JamendoModule(), AudiusModule()).forEach {
            assertEquals(setOf(ModuleFeature.AudioSource, ModuleFeature.Integration), it.adds)
            assertEquals(setOf(IntegrationCapability.Search, IntegrationCapability.Playback), (it as ServiceIntegrationModule).integrationCapabilities)
        }
    }
    @Test fun jamendoRequiresClientIdWithoutNetwork() = runBlocking {
        val host = Host { error("must not call network") }
        val module = JamendoModule().apply { attach(host) }
        assertTrue(module.accountState() is AccountState.SignedOut)
        assertTrue(module.search("fixture").tracks.isEmpty())
        assertTrue(module.resolve(query("svc:jamendo:123"), emptyMap()) is ResolveResult.Unavailable)
        module.onFields(mapOf(JamendoModule.ClientIdField to "bad&id=123"))
        assertTrue(module.accountState() is AccountState.SignedOut)
        assertEquals(0, host.requests.size)
    }
    @Test fun jamendoDirectOnlyNoNetworkForOrdinaryOrWrongIds() = runBlocking {
        val (mod, host) = jamendoHost(jamendoBody(jamendoRow()))
        listOf(null, "youtubeId", "svc:audius:123", "svc:jamendo:123&foo=1", "svc:jamendo:0", "svc:jamendo:123/456").forEach {
            assertTrue(mod.resolve(query(it), emptyMap()) is ResolveResult.NotFound)
        }
        assertEquals(0, host.requests.size)
    }
    @Test fun jamendoSearchEncodesQueryAndReturnsAttribution() = runBlocking {
        val (mod, host) = jamendoHost(jamendoBody(jamendoRow(), jamendoRow()))
        val item = mod.search("a&b Perú", 500).tracks.single()
        assertEquals("123", item.id)
        assertEquals("jamendo", item.sourceId)
        assertEquals("Fixture Artist", item.artist)
        assertEquals("https://www.jamendo.com/track/123", item.shareUrl)
        assertEquals(180000L, item.durationMs)
        assertEquals(null, item.album)
        val url = host.requests.single().url
        assertTrue(url.startsWith("https://api.jamendo.com/v3.0/tracks/?"))
        assertTrue(url.contains("search=a%26b+Per%C3%BA"))
        assertTrue(url.contains("limit=50"))
        assertTrue(url.contains("audioformat=flac"))
    }
    @Test fun jamendoResolvesExactIdStreamingFieldOnlyWithoutMeasuredClaim() = runBlocking {
        val (mod, host) = jamendoHost(jamendoBody(jamendoRow()))
        val found = mod.resolve(query("svc:jamendo:123"), emptyMap()) as ResolveResult.Found
        assertEquals("123", found.stream.matched.id)
        assertEquals("Fixture Artist", found.stream.matched.artist)
        assertTrue(found.stream.url.contains("trackid=123&format=flac"))
        assertFalse(found.stream.url.contains("download"))
        assertNull(found.stream.codec)
        assertNull(found.stream.sampleRateHz)
        assertTrue(host.requests.single().url.contains("&id=123&"))
    }
    @Test fun jamendoMismatchedIdNeverSubstitutes() = runBlocking {
        val (mod, _) = jamendoHost(jamendoBody(jamendoRow(id = "124")))
        assertTrue(mod.resolve(query("svc:jamendo:123"), emptyMap()) is ResolveResult.NotFound)
    }
    @Test fun jamendoRejectsUntrustedOrDownloadUrls() = runBlocking {
        listOf("http://prod-1.storage.jamendo.com/?trackid=123&format=flac",
            "https://prod-1.storage.jamendo.com.evil.test/?trackid=123&format=flac",
            "https://evil.test@prod-1.storage.jamendo.com/?trackid=123&format=flac",
            "https://prod-1.storage.jamendo.com:8443/?trackid=123&format=flac",
            "https://prod-1.storage.jamendo.com/download/track/123/flac/",
            "https://prod-1.storage.jamendo.com/?trackid=124&format=flac",
            "https://prod-1.storage.jamendo.com/?trackid=123&trackid=124&format=flac",
            "https://prod-1.storage.jamendo.com/?trackid=123&format=flac#x",
            "").forEach { url ->
            val (mod, _) = jamendoHost(jamendoBody(jamendoRow(url = url)))
            assertTrue("should reject $url", mod.resolve(query("svc:jamendo:123"), emptyMap()) is ResolveResult.NotFound)
            assertTrue(mod.search("fixture").tracks.isEmpty())
        }
    }
    @Test fun jamendoRequiresKnownCreativeCommonsLicense() = runBlocking {
        listOf("", "https://example.org/licenses/by-nc/3.0/", "https://creativecommons.org/licenses/unknown/3.0/").forEach {
            val (mod, _) = jamendoHost(jamendoBody(jamendoRow(license = it)))
            assertTrue(mod.resolve(query("svc:jamendo:123"), emptyMap()) is ResolveResult.NotFound)
        }
    }
    @Test fun jamendoApiErrorsDoNotFallBackOrExposeClientId() = runBlocking {
        val (mod, host) = jamendoHost("""{"headers":{"status":"failed","code":11,"error_message":"fixture-client"},"results":[${jamendoRow()}]}""")
        val result = mod.resolve(query("svc:jamendo:123"), emptyMap()) as ResolveResult.Unavailable
        assertFalse(result.reason.contains("fixture-client"))
        assertEquals(1, host.requests.size)
    }
    @Test fun audiusDirectOnlyWithoutNetwork() = runBlocking {
        val (mod, host) = audiusHost(trackBody(audiusRow()))
        listOf(null, "youtubeId", "svc:jamendo:123", "svc:audius:x/stream", "svc:audius:mWB22?user_id=x").forEach {
            assertTrue(mod.resolve(query(it), emptyMap()) is ResolveResult.NotFound)
        }
        assertEquals(0, host.requests.size)
    }
    @Test fun audiusSearchPublicAccessOnlyAndExactAttribution() = runBlocking {
        val (mod, host) = audiusHost(searchBody(audiusRow(), audiusRow("abc").replace("\"is_stream_gated\":false", "\"is_stream_gated\":true")))
        val result = mod.search("a&b", 2).tracks.single()
        assertEquals("mWB22", result.id)
        assertEquals("audius", result.sourceId)
        assertEquals("https://audius.co/fixture/fixture-song", result.shareUrl)
        assertTrue(host.requests.single().url.endsWith("query=a%26b&limit=2&app_name=HiQoreMusic"))
        assertFalse(host.requests.single().headers.containsKey("Authorization"))
    }
    @Test fun audiusRechecksMetadataAndUsesOfficialStreamEndpoint() = runBlocking {
        val (mod, host) = audiusHost(trackBody(audiusRow()))
        val result = mod.resolve(query("svc:audius:mWB22"), emptyMap()) as ResolveResult.Found
        assertEquals("https://api.audius.co/v1/tracks/mWB22/stream?app_name=HiQoreMusic", result.stream.url)
        assertEquals("https://api.audius.co/v1/tracks/mWB22?app_name=HiQoreMusic", host.requests.single().url)
        assertEquals("mWB22", result.stream.matched.id)
        assertNull(result.stream.sampleRateHz)
    }
    @Test fun audiusRestrictedAndUnknownFlagsFailClosed() = runBlocking {
        val row = audiusRow()
        val exceptions = listOf(
            "\"is_available\":true" to "\"is_available\":false",
            "\"is_streamable\":true" to "\"is_streamable\":false",
            "\"is_stream_gated\":false" to "\"is_stream_gated\":true",
            "\"is_stream_gated\":false" to "\"is_stream_gated\":null",
            "\"is_unlisted\":false" to "\"is_unlisted\":true",
            "\"is_delete\":false" to "\"is_delete\":true",
            "\"stream\":true" to "\"stream\":false",
            "\"allowed_api_keys\":null" to "\"allowed_api_keys\":[\"key\"]",
            "\"access_authorities\":null" to "\"access_authorities\":[\"authority\"]",
            "\"stream_conditions\":null" to "\"stream_conditions\":{}",
            "\"is_streamable\":true" to "\"unknown\":true"
        )
        exceptions.forEach { (old, new) ->
            val (mod, _) = audiusHost(trackBody(row.replace(old, new)))
            assertTrue("must reject $new", mod.resolve(query("svc:audius:mWB22"), emptyMap()) is ResolveResult.NotFound)
        }
    }
    @Test fun audiusMismatchedTrackAndHttpErrorNeverSubstitute() = runBlocking {
        val (mod, _) = audiusHost(trackBody(audiusRow("wrong")))
        assertTrue(mod.resolve(query("svc:audius:mWB22"), emptyMap()) is ResolveResult.NotFound)
        val host = Host { response(trackBody(audiusRow()), 429) }
        val rateLimited = AudiusModule().apply { attach(host) }
        assertTrue(rateLimited.resolve(query("svc:audius:mWB22"), emptyMap()) is ResolveResult.Unavailable)
        assertEquals(1, host.requests.size)
    }
}
