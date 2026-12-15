package com.mochyy.mochymusic.catalog

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/** Metadata identity only: this does not prove studio audio or streaming availability. */
internal data class RecordingIdentity(
    val title: String, val artists: List<String>, val seconds: Int?,
    val isrc: String? = null, val album: String? = null,
)

internal object MusicIdentity {
    private val marks = Regex("\\p{M}+")
    private val noise = Regex("[^\\p{L}\\p{N}]+")
    private val feature = Regex("(?i)\\s*[\\[(](?:feat\\.?|ft\\.?|featuring|con|with)\\s+[^\\])]+[\\])]\\s*$")
    private val video = Regex("(?i)\\s*[\\[(](?:official (?:music )?video|video oficial)[\\])]\\s*$")
    private val isrcPattern = Regex("[A-Z]{2}[A-Z0-9]{3}[0-9]{7}")
    private val livePattern = Regex("\\b(live|concert|en vivo|en directo|unplugged)\\b")
    fun key(s: String) = noise.replace(marks.replace(Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD), ""), " ").trim()
    private fun title(s: String) = key(feature.replace(video.replace(s, ""), ""))
    private fun code(s: String?) = s?.uppercase(Locale.ROOT)?.replace("-", "")?.takeIf { it.matches(isrcPattern) }
    private fun liveAlbum(s: String?) = s?.let { livePattern.containsMatchIn(key(it)) } ?: false
    fun same(a: RecordingIdentity, b: RecordingIdentity): Boolean {
        val x = title(a.title); val y = title(b.title)
        if (x.isBlank() || x != y || liveAlbum(a.album) != liveAlbum(b.album)) return false
        val aa = a.artists.map(::key).filter { it.isNotBlank() }.toSet()
        val ba = b.artists.map(::key).filter { it.isNotBlank() }.toSet()
        if (aa.isEmpty() || ba.isEmpty() || aa.intersect(ba).isEmpty()) return false
        val ac = code(a.isrc); val bc = code(b.isrc)
        if (ac != null && bc != null && ac != bc) return false
        val aSeconds = a.seconds ?: return false
        val bSeconds = b.seconds ?: return false
        if (aSeconds <= 0 || bSeconds <= 0) return false
        val difference = abs(aSeconds.toLong() - bSeconds)
        return if (ac != null && ac == bc) difference <= 8 else aa == ba && difference <= 3
    }
}
