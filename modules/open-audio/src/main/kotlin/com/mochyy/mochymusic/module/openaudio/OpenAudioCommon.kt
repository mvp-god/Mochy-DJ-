package com.mochyy.mochymusic.module.openaudio

import com.mochyy.mochymusic.module.HttpRequest
import com.mochyy.mochymusic.module.ModuleHost
import kotlinx.serialization.json.*
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.CancellationException

internal fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

internal fun safeHttps(url: String?, host: (String) -> Boolean): String? {
    if (url.isNullOrBlank() || url.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return null
    val uri = try { URI(url) } catch (_: Exception) { return null }
    return url.takeIf {
        uri.scheme.equals("https", ignoreCase = true) &&
            uri.host?.lowercase()?.let(host) == true &&
            uri.rawUserInfo == null && uri.rawFragment == null &&
            (uri.port == -1 || uri.port == 443)
    }
}

internal fun domain(host: String, base: String): Boolean =
    host == base || host.endsWith(".$base")

internal fun JsonObject.string(name: String): String? =
    (get(name) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotBlank)

internal fun JsonObject.obj(name: String): JsonObject? = get(name) as? JsonObject
internal fun JsonObject.array(name: String): JsonArray? = get(name) as? JsonArray
internal fun JsonObject.bool(name: String): Boolean? =
    (get(name) as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

internal fun JsonObject.durationMs(): Long? =
    string("duration")?.toLongOrNull()?.takeIf { it in 1..Long.MAX_VALUE / 1000 }?.times(1000)

internal fun ModuleHost.readJson(url: String): JsonObject? = try {
    val response = http(HttpRequest(url, headers = mapOf("Accept" to "application/json")))
    if (response.ok) Json.parseToJsonElement(response.text) as? JsonObject else null
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    // No raw response or URLs in logs (they may contain a client identifier).
    null
}

internal fun directId(videoId: String?, service: String, valid: Regex): String? {
    val prefix = "svc:$service:"
    return videoId?.takeIf { it.startsWith(prefix) }?.substring(prefix.length)?.takeIf(valid::matches)
}

internal fun JsonObject.emptyRestriction(key: String): Boolean =
    when (val value = get(key)) {
        null, JsonNull -> true
        is JsonArray -> value.isEmpty()
        // Unknown restriction structures fail closed.
        else -> false
    }
