package com.mochyy.mochymusic.modules.security

import java.net.URI

/** Display only the endpoint origin; never include account credentials, paths or query tokens. */
internal object ModuleEndpointDisplay {
    fun host(raw: String): String? {
        val uri = runCatching { URI(raw.trim()) }.getOrNull() ?: return null
        if (uri.scheme?.lowercase() !in setOf("http", "https")) return null
        val host = uri.host?.takeIf { it.isNotBlank() } ?: return null
        if (uri.port !in -1..65535 || uri.port == 0) return null
        return if (uri.port == -1) host else "$host:${uri.port}"
    }
}
