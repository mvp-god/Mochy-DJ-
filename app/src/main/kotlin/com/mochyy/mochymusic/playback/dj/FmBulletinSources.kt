package com.mochyy.mochymusic.playback.dj
import android.util.Xml
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.URL
import java.net.URLEncoder
import javax.net.ssl.HttpsURLConnection

internal data class WeatherPlace(val label: String, val lat: Double, val lon: Double)
internal object FmBulletinSources {
    // Public RSS reader endpoints; personal listening only, no article bodies or redistribution.
    val feeds = listOf(
        NewsFeed("https://elcomercio.pe/arc/outboundfeeds/rss/?outputType=xml", setOf("elcomercio.pe","www.elcomercio.pe"), "El Comercio", false),
        NewsFeed("https://feeds.weblogssl.com/xataka2", setOf("www.xataka.com","xataka.com"), "Xataka", true)
    )
    private fun get(url: String, hosts: Set<String>, limit: Int = 1_000_000): ByteArray {
        var current = url
        repeat(3) {
            require(FmBulletinRules.trusted(current, hosts))
            val c = URL(current).openConnection() as HttpsURLConnection
            c.instanceFollowRedirects = false; c.connectTimeout = 5000; c.readTimeout = 5000
            c.useCaches = false
            c.setRequestProperty("User-Agent", "MochyDJ/1.6 personal RSS reader")
            try {
                val status = c.responseCode
                if (status in 300..399) {
                    current = URL(URL(current), c.getHeaderField("Location") ?: error("Redirect")).toString()
                } else {
                    require(status in 200..299)
                    val out = ByteArrayOutputStream()
                    c.inputStream.use { stream ->
                        val buffer = ByteArray(8192)
                        while (true) {
                            val count = stream.read(buffer)
                            if (count < 0) break
                            require(out.size() + count <= limit)
                            out.write(buffer, 0, count)
                        }
                    }
                    return out.toByteArray()
                }
            } finally { c.disconnect() }
        }
        error("Too many redirects")
    }
    private fun json(url: String, host: String) = JSONObject(get(url,setOf(host)).toString(Charsets.UTF_8))
    fun geocode(city: String): WeatherPlace? {
        val clean = FmBulletinRules.safe(city,100) ?: return null
        val parts = clean.split(',').map { it.trim() }.filter { it.isNotBlank() }
        if (parts.isEmpty()) return null
        val host = "geocoding-api.open-meteo.com"
        val query = URLEncoder.encode(parts.first(),"UTF-8")
        val items = json("https://$host/v1/search?name=$query&count=10&language=es&format=json&countryCode=PE",host).optJSONArray("results") ?: return null
        val matches = (0 until items.length()).mapNotNull { items.optJSONObject(it) }.filter {
            FmBulletinRules.normalize(it.optString("name")) == FmBulletinRules.normalize(parts.first()) &&
                it.optString("country_code") == "PE" &&
                (parts.size < 2 || FmBulletinRules.normalize(it.optString("admin1")) == FmBulletinRules.normalize(parts[1]))
        }
        if (parts.size == 1 && matches.map { it.optString("admin1") }.distinct().size > 1) return null
        val item = matches.firstOrNull() ?: return null
        val lat = item.optDouble("latitude"); val lon = item.optDouble("longitude")
        if (!lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return WeatherPlace(listOf(item.optString("name"),item.optString("admin1")).filter { it.isNotBlank() }.distinct().joinToString(", "),lat,lon)
    }
    fun weather(place: WeatherPlace): FmWeather? {
        val host = "api.open-meteo.com"
        val data = json("https://$host/v1/forecast?latitude=${place.lat}&longitude=${place.lon}&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,wind_speed_10m&hourly=precipitation_probability&forecast_days=2&timeformat=unixtime&timezone=GMT",host)
        val c = data.optJSONObject("current") ?: return null
        val at = c.optLong("time") * 1000L; val temp = c.optDouble("temperature_2m")
        if (at <= 0 || !temp.isFinite() || temp !in -80.0..60.0) return null
        val hourly = data.optJSONObject("hourly")
        val times = hourly?.optJSONArray("time"); val rain = hourly?.optJSONArray("precipitation_probability")
        val hour = at / 3_600_000L * 3600L
        val chance = if (times != null && rain != null) (0 until times.length()).firstOrNull { times.optLong(it) == hour }?.let { rain.optInt(it,-1).takeIf { x -> x in 0..100 } } else null
        return FmWeather(place.label,at,System.currentTimeMillis(),temp,c.optDouble("apparent_temperature").takeIf { it.isFinite() },
            c.optInt("relative_humidity_2m",-1).takeIf { it in 0..100 },c.optDouble("wind_speed_10m").takeIf { it.isFinite() },
            c.optInt("weather_code",-1).takeIf { it >= 0 },chance)
    }
    fun news(feed: NewsFeed): List<FmNews> {
        val bytes = get(feed.url,feed.hosts + setOf("feeds.weblogssl.com"))
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL,false)
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES,true)
        parser.setInput(ByteArrayInputStream(bytes),null)
        var depth = -1; var title = ""; var link = ""; var date = ""
        var count = 0; val result = mutableListOf<FmNews>()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT && count < 20) {
            if (event == XmlPullParser.DOCDECL) return emptyList()
            if (event == XmlPullParser.START_TAG) {
                if (parser.name == "item" && depth == -1) { depth = parser.depth; title = ""; link = ""; date = "" }
                else if (depth > 0 && parser.depth == depth + 1) when (parser.name) {
                    "title" -> title = parser.nextText()
                    "link" -> link = parser.nextText().trim()
                    "pubDate","date" -> date = parser.nextText()
                }
            } else if (event == XmlPullParser.END_TAG && parser.name == "item" && parser.depth == depth) {
                val t = FmBulletinRules.safe(title,180); val d = FmBulletinRules.date(date)
                if (t != null && d != null && FmBulletinRules.trusted(link,feed.hosts)) result += FmNews(t,link,d,feed)
                count++; depth = -1
            }
            event = parser.next()
        }
        return result
    }
}
