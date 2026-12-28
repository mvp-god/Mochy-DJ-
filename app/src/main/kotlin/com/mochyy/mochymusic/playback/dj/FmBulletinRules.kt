package com.mochyy.mochymusic.playback.dj
import java.net.URI
import java.text.Normalizer
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

internal enum class NewsCategory(val label: String) {
    LOCAL("Noticias locales"), NATIONAL("Noticias nacionales"), TECH("Tecnología"),
    AI("Inteligencia artificial"), SCIENCE("Ciencia e innovación"), MUSIC("Actualidad musical")
}
internal enum class BulletinKind { WEATHER, NEWS }
internal data class FmWeather(val city: String, val time: Long, val fetched: Long, val temp: Double,
    val feels: Double?, val humidity: Int?, val wind: Double?, val code: Int?, val rain: Int?)
internal data class WeatherFields(val temp: Boolean = true, val rain: Boolean = true, val humidity: Boolean = false, val wind: Boolean = false)
internal data class NewsFeed(val url: String, val hosts: Set<String>, val name: String, val tech: Boolean)
internal data class FmNews(val title: String, val link: String, val date: Long, val feed: NewsFeed)
internal data class Bulletin(val kind: BulletinKind, val text: String, val source: String, val expires: Long, val key: String,
                             val link: String? = null, val evidence: Set<String> = emptySet())

internal object FmBulletinRules {
    const val Region = "Huaraz, Áncash"
    const val WeatherAge = 90 * 60_000L
    const val CacheAge = 60 * 60_000L
    const val NewsAge = 48 * 60 * 60_000L
    fun normalize(s: String) = Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").replace(Regex("[^a-z0-9]+"), " ").trim()
    fun safe(s: String, max: Int): String? = s.trim().replace(Regex("\\s+"), " ").takeIf {
        it.isNotBlank() && it.length <= max && it.none { c -> c.isISOControl() } &&
            '<' !in it && '>' !in it && !it.contains("://")
    }
    fun fresh(at: Long, now: Long, age: Long) = at > 0 && now >= at && now - at <= age
    fun trusted(url: String, hosts: Set<String>): Boolean = try {
        val u = URI(url)
        u.scheme == "https" && u.host?.lowercase(Locale.ROOT) in hosts && u.userInfo == null &&
            (u.port == -1 || u.port == 443) && !u.path.isNullOrBlank()
    } catch (_: Exception) { false }
    fun date(s: String): Long? = try { Instant.parse(s.trim()).toEpochMilli() } catch (_: Exception) {
        try { ZonedDateTime.parse(s.trim(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }
        catch (_: Exception) { null }
    }
    fun roundCoord(v: Double) = kotlin.math.round(v * 10) / 10
    fun weather(w: FmWeather, f: WeatherFields, now: Long): String? {
        if (!fresh(w.time, now, WeatherAge) || !fresh(w.fetched, now, CacheAge)) return null
        val city = safe(w.city, 100) ?: return null
        val parts = mutableListOf<String>()
        if (f.temp && w.temp.isFinite() && w.temp in -80.0..60.0) {
            parts += "temperatura de ${w.temp.roundToInt()} grados Celsius"
            w.feels?.takeIf { it.isFinite() && it in -100.0..80.0 }?.let { parts += "sensación térmica de ${it.roundToInt()} grados" }
        }
        if (f.rain) {
            val condition = when (w.code) {
                0 -> "cielo despejado"; 1,2,3 -> "nubosidad variable"; 45,48 -> "niebla"
                51,53,55,56,57 -> "llovizna"; 61,63,65,66,67,80,81,82 -> "lluvia"
                71,73,75,77,85,86 -> "nieve"; 95,96,99 -> "tormentas en la zona"; else -> null
            }
            condition?.let { parts += it }
            w.rain?.takeIf { it in 0..100 }?.let { parts += "probabilidad de precipitación del $it por ciento para esta hora" }
        }
        if (f.humidity) w.humidity?.takeIf { it in 0..100 }?.let { parts += "humedad del $it por ciento" }
        if (f.wind) w.wind?.takeIf { it.isFinite() && it in 0.0..200.0 }?.let { parts += "viento de ${it.roundToInt()} kilómetros por hora" }
        return if (parts.isEmpty()) null else "Según Open Meteo, en $city tenemos " + parts.joinToString(", ") + "."
    }
    private val blocked = Regex("\\b(asesinat\\w*|muert\\w*|suicid\\w*|autolesion\\w*|violaci\\w*|porn\\w*|sexual\\w*|abus\\w*|masacre\\w*|tirote\\w*|armas?|bomba\\w*|drog\\w*|alcohol\\w*|apuestas?|guerra\\w*|violencia|terror\\w*|ataque\\w*|crimen\\w*|homicid\\w*|electoral\\w*|eleccion\\w*|president\\w*|congres\\w*|politic\\w*|partido\\w*)\\b")
    private val ai = Regex("\\b(inteligencia artificial|ia|chatgpt|modelos? de lenguaje|aprendizaje automatico)\\b")
    private val science = Regex("\\b(ciencia\\w*|cientific\\w*|investigacion|innovacion|espacio|astronomia|robot\\w*|energia)\\b")
    private val music = Regex("\\b(musica|musical\\w*|conciert\\w*|album\\w*|cantante\\w*|orquesta\\w*|festival\\w*)\\b")
    private val tech = Regex("\\b(tecnologia|software|hardware|android|windows|movil\\w*|smartphone\\w*|procesador\\w*|computador\\w*|chip\\w*|internet)\\b")
    fun category(n: FmNews, region: String): NewsCategory? {
        val s = normalize(n.title)
        if (blocked.containsMatchIn(s)) return null
        if (!n.feed.tech && region.split(',').map(::normalize).filter { it.length >= 3 }.any { (" $s ").contains(" $it ") }) return NewsCategory.LOCAL
        if (ai.containsMatchIn(s)) return NewsCategory.AI
        if (music.containsMatchIn(s)) return NewsCategory.MUSIC
        if (science.containsMatchIn(s)) return NewsCategory.SCIENCE
        if (n.feed.tech || tech.containsMatchIn(s)) return NewsCategory.TECH
        // National scope conservatively limited to explicit Peru/region words.
        if (Regex("\\b(peru|peruano\\w*|lima|ancash|cusco|arequipa|piura|trujillo)\\b").containsMatchIn(s)) return NewsCategory.NATIONAL
        return null
    }
    fun eligible(n: FmNews, cats: Set<NewsCategory>, region: String, now: Long) =
        safe(n.title, 180) != null && trusted(n.link, n.feed.hosts) && fresh(n.date, now, NewsAge) && category(n, region) in cats
    fun key(n: FmNews) = normalize(n.title)
    fun message(n: FmNews) = "En nuestro boletín, según ${n.feed.name}: ${n.title.trim().trimEnd('.')}."
}
internal class BulletinArbiter {
    private var next = BulletinKind.WEATHER
    fun select(w: Bulletin?, n: Bulletin?) = if (w != null && n != null) { if (next == BulletinKind.WEATHER) w else n } else w ?: n
    fun consume(kind: BulletinKind) { next = if (kind == BulletinKind.WEATHER) BulletinKind.NEWS else BulletinKind.WEATHER }
}
