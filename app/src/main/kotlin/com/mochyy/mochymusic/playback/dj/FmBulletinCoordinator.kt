package com.mochyy.mochymusic.playback.dj
import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import com.mochyy.mochymusic.utils.OfflineMode
import kotlinx.coroutines.*

/** One external fetch job, sequential sources, immutable in-memory snapshots, independent timers. */
internal class FmBulletinCoordinator(private val app: Context, private val prefs: SharedPreferences, private val scope: CoroutineScope) {
    private val ws = HourSchedule(600_000L); private val ns = HourSchedule(600_000L); private val arbiter = BulletinArbiter()
    private var weather: FmWeather? = null; private var news = emptyList<FmNews>()
    private var weatherKey = ""; private var newsKey = ""; private var newsFetched = 0L
    private val weatherRefresh = FmRefreshSchedule(); private val newsRefresh = FmRefreshSchedule()
    private var job: Job? = null
    private val spoken = LinkedHashSet<String>()
    private fun city() = prefs.getString("fmWeatherCity",FmBulletinRules.Region).orEmpty()
    private fun region() = prefs.getString("fmNewsRegion",FmBulletinRules.Region).orEmpty()
    private fun cats() = NewsCategory.values().filter { prefs.getBoolean("fmNews_"+it.name,true) }.toSet()
    private fun fields() = WeatherFields(prefs.getBoolean("fmWeatherTemp",true),prefs.getBoolean("fmWeatherRain",true),prefs.getBoolean("fmWeatherHumidity",false),prefs.getBoolean("fmWeatherWind",false))
    private fun place(): WeatherPlace? {
        if (!prefs.getBoolean("fmWeatherAuto",false) || app.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return null
        if (!FmBulletinRules.fresh(prefs.getLong("fmWeatherLocationAt",0),System.currentTimeMillis(),24*60*60_000L)) return null
        val lat = prefs.getFloat("fmWeatherLat",Float.NaN).toDouble(); val lon = prefs.getFloat("fmWeatherLon",Float.NaN).toDouble()
        if (!lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return WeatherPlace("tu zona aproximada",FmBulletinRules.roundCoord(lat),FmBulletinRules.roundCoord(lon))
    }
    private fun enabled(kind: BulletinKind) = prefs.getBoolean("enabled",false) &&
        prefs.getBoolean(if (kind == BulletinKind.WEATHER) "fmWeather" else "fmNews",false)
    fun tick(now: Long, wall: Long, playing: Boolean, master: Boolean) {
        val we = master && enabled(BulletinKind.WEATHER); val ne = master && enabled(BulletinKind.NEWS)
        ws.tick(now,wall,playing,we,prefs.getInt("fmWeatherInterval",30),false)
        ns.tick(now,wall,playing,ne,prefs.getInt("fmNewsInterval",30),false)
        val loc = if (we) place() else null
        val wc = if (we) loc?.toString() ?: city() else ""
        val selected = if (ne) cats() else emptySet()
        val nc = if (ne) region()+"|"+selected.joinToString(",") else ""
        if (wc != weatherKey || nc != newsKey) {
            job?.cancel(); job = null
            if (wc != weatherKey) { weatherKey = wc; weather = null; weatherRefresh.reset() }
            if (nc != newsKey) { newsKey = nc; news = emptyList(); newsFetched = 0; newsRefresh.reset() }
        }
        if (!master || OfflineMode.isOn) { job?.cancel(); job = null; return }
        if (!playing || job?.isCompleted == false) return
        val getW = we && weatherRefresh.due(now); val getN = ne && selected.isNotEmpty() && newsRefresh.due(now)
        if (!getW && !getN) return
        val manual = city()
        job = scope.launch {
            if (getW) {
                weatherRefresh.started(android.os.SystemClock.elapsedRealtime())
                val value = withContext(Dispatchers.IO) {
                    try { (loc ?: FmBulletinSources.geocode(manual))?.let(FmBulletinSources::weather) }
                    catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                }
                ensureActive()
                if (wc == weatherKey && !OfflineMode.isOn) {
                    if (value != null) weather = value
                    weatherRefresh.completed(android.os.SystemClock.elapsedRealtime(), value != null)
                }
            }
            if (getN) {
                newsRefresh.started(android.os.SystemClock.elapsedRealtime())
                val values = withContext(Dispatchers.IO) {
                    val out = mutableListOf<FmNews>()
                    for (feed in FmBulletinSources.feeds) {
                        ensureActive()
                        if (feed.tech && selected.none { it in setOf(NewsCategory.TECH,NewsCategory.AI,NewsCategory.SCIENCE) }) continue
                        try { out += FmBulletinSources.news(feed) }
                        catch (e: CancellationException) { throw e } catch (_: Exception) { }
                    }
                    out
                }
                ensureActive()
                if (nc == newsKey && !OfflineMode.isOn) {
                    if (values.isNotEmpty()) {
                        news = values.sortedByDescending { it.date }.distinctBy(FmBulletinRules::key).take(40)
                        newsFetched = System.currentTimeMillis()
                    }
                    newsRefresh.completed(android.os.SystemClock.elapsedRealtime(), values.isNotEmpty())
                }
            }
        }
    }
    fun candidates(now: Long,wall: Long): List<Bulletin> {
        val w = if (enabled(BulletinKind.WEATHER) && ws.pending(now)) weather?.let { v ->
            val selectedFields = fields()
            FmBulletinRules.weather(v,selectedFields,wall)?.let {
                val evidence = buildSet {
                    add("clima_verificado")
                    if (selectedFields.temp && v.temp.isFinite() && v.temp in -80.0..60.0) add("temperatura_disponible")
                    if (selectedFields.wind && v.wind?.let { n -> n.isFinite() && n in 0.0..200.0 } == true) add("viento_reportado")
                    if (selectedFields.rain && (v.code?.let { it in setOf(51,53,55,56,57,61,63,65,66,67,80,81,82) } == true ||
                            v.rain?.let { it in 1..100 } == true)) add("lluvia_reportada")
                    // Weather condition codes are not official alerts.
                }
                Bulletin(BulletinKind.WEATHER,it,"Open-Meteo",
                    minOf(v.time+FmBulletinRules.WeatherAge,v.fetched+FmBulletinRules.CacheAge),weatherKey, evidence = evidence)
            }
        } else null
        val n = if (enabled(BulletinKind.NEWS) && ns.pending(now) && FmBulletinRules.fresh(newsFetched,wall,FmBulletinRules.CacheAge)) {
            val selected = cats()
            val selectedRegion = region()
            news.firstOrNull { FmBulletinRules.key(it) !in spoken && FmBulletinRules.eligible(it,selected,selectedRegion,wall) }?.let {
                Bulletin(BulletinKind.NEWS,FmBulletinRules.message(it),it.feed.name,
                    minOf(it.date+FmBulletinRules.NewsAge,newsFetched+FmBulletinRules.CacheAge),FmBulletinRules.key(it),it.link)
            }
        } else null
        return listOfNotNull(w,n)
    }
    fun select(now: Long,wall: Long): Bulletin? {
        val candidates = candidates(now,wall)
        return arbiter.select(candidates.firstOrNull { it.kind == BulletinKind.WEATHER }, candidates.firstOrNull { it.kind == BulletinKind.NEWS })
    }
    fun diagnostic(now: Long, wall: Long): String {
        val ready = candidates(now,wall)
        fun state(kind: BulletinKind, pending: Boolean, available: Boolean): String = when {
            !enabled(kind) -> "desactivado"
            ready.any { it.kind == kind } -> "pendiente"
            pending && !available -> "sin datos vigentes"
            pending -> "sin contenido elegible"
            !available -> "sin datos vigentes"
            else -> "esperando intervalo"
        }
        return "Clima: " + state(BulletinKind.WEATHER, ws.pending(now), weather?.let { FmBulletinRules.weather(it,fields(),wall) != null } == true) +
            " · Noticias: " + state(BulletinKind.NEWS, ns.pending(now), FmBulletinRules.fresh(newsFetched,wall,FmBulletinRules.CacheAge))
    }
    fun valid(b: Bulletin,now: Long,wall: Long): Boolean {
        if (!enabled(b.kind) || wall > b.expires) return false
        return if (b.kind == BulletinKind.WEATHER) ws.pending(now) &&
            b.key == (place()?.toString() ?: city()) && weather?.let { FmBulletinRules.weather(it,fields(),wall) == b.text } == true
        else {
            val selected = cats()
            val selectedRegion = region()
            ns.pending(now) && b.key !in spoken && news.any { FmBulletinRules.key(it) == b.key && FmBulletinRules.eligible(it,selected,selectedRegion,wall) }
        }
    }
    fun consume(b: Bulletin) {
        arbiter.consume(b.kind)
        if (b.kind == BulletinKind.WEATHER) ws.consumed()
        else { ns.consumed(); spoken += b.key; while (spoken.size > 128) spoken.remove(spoken.first())
            prefs.edit().putString("fmLastNewsLink",b.link).putString("fmLastNewsSource",b.source).apply() }
    }
    fun failed(b: Bulletin,now: Long) { if (b.kind == BulletinKind.WEATHER) ws.failed(now) else ns.failed(now) }
    fun close() { job?.cancel(); weather = null; news = emptyList(); spoken.clear() }
}
