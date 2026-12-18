package com.mochyy.mochymusic.playback.dj

import android.content.Context
import android.os.SystemClock
import com.mochyy.mochymusic.db.MusicDatabase
import com.mochyy.mochymusic.models.MediaMetadata
import com.mochyy.mochymusic.playback.queues.PlaybackWorkBudget
import com.mochyy.mochymusic.utils.MusicKnowledge
import com.mochyy.mochymusic.utils.OfflineMode
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Locale

internal object FmArtistPolicy {
    fun eligible(plays: Int, distinct: Int) = plays >= 1 && distinct >= 1
    fun maySpeak(plays: Int, distinct: Int) = eligible(plays, distinct)
    fun verifiedArtist(first: Set<String>, second: Set<String>?): String? =
        if (second == null) first.singleOrNull() else commonArtist(first, second)
    fun qualified(heard: Long, duration: Int) =
        heard >= if (duration in 1..59) minOf(30_000L, duration * 500L) else 30_000L
    fun normalized(text: String) = Normalizer.normalize(text,Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"),"").lowercase(Locale.ROOT).trim()
        .replace(Regex("\\s+")," ")
    fun commonArtist(first: Set<String>, second: Set<String>): String? =
        first.intersect(second).singleOrNull()
    fun fact(name: String, type: String, area: String?, date: String?): List<Pair<String,String>> {
        val n=MusicKnowledge.clean(name,100) ?: return emptyList()
        val location=MusicKnowledge.clean(area,100)
        val whenText=MusicKnowledge.date(date)
        val year=date?.take(4)?.takeIf { it.length==4 && it.toIntOrNull() in 1000..2099 }
        return when(type) {
            "Person" -> listOfNotNull(location?.let { "birth-place" to "Según MusicBrainz, $n nació en $it." },
                whenText?.let { "birth-date" to "La ficha de MusicBrainz registra el nacimiento de $n en $it." })
            "Group", "Orchestra", "Choir" -> listOfNotNull(location?.let { "formation-place" to "MusicBrainz sitúa la formación de $n en $it." },
                year?.let { "formation-year" to "Según MusicBrainz, $n se formó en $it." })
            else -> emptyList()
        }
    }
}

/** Artist facts only, independent of the replaceable recording catalog. All storage
 * operations occur on IO. No raw listening events or private biography are copied. */
internal class FmArtistKnowledge(private val app: Context, private val database: MusicDatabase,
                                private val historyAllowed: () -> Boolean) {
    private val prefs = app.getSharedPreferences("mochi_fm_artist_knowledge",Context.MODE_PRIVATE)
    private data class Stored(val canonical: String, val artistName: String, val updated: Long,
                              val facts: List<Pair<String,String>>, val wiki: String? = null,
                              val wikidata: String? = null, val wikiChecked: Long = 0L)
    private data class Ready(val localId: String, val plays: Int, val distinct: Int, val data: Stored?)
    private var ready: Ready? = null
    private var lastKey: String? = null
    private var lastCheck = -60_000L
    private var retryAt = 0L
    private var lastRequest = -2000L
    private val uuid = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
    private val month = 30L*24*60*60*1000
    private val spoken = mutableSetOf<String>()

    fun needsRefresh(song: MediaMetadata): Boolean {
        if (!historyAllowed()) return false
        val key=song.artists.singleOrNull()?.id ?: return false
        val now=SystemClock.elapsedRealtime()
        return key != lastKey || now-lastCheck >= 60_000L
    }
    fun stop() { ready=null; lastKey=null; lastCheck=-60_000L }
    private fun key(id: String) = "artist_"+id
    private fun read(id: String): Stored? = runCatching {
        val j=JSONObject(prefs.getString(key(id),null) ?: return null)
        val a=j.getJSONArray("facts")
        val rows=(0 until minOf(a.length(),12)).mapNotNull { i ->
            val f=a.optJSONObject(i) ?: return@mapNotNull null
            val kind=f.optString("kind")
            val text=MusicKnowledge.clean(f.optString("text"),300) ?: return@mapNotNull null
            if (kind !in setOf("birth-place","birth-date","formation-place","formation-year") &&
                !FmArtistMilestones.validKind(kind)) null else kind to text
        }
        Stored(j.getString("canonical"),j.getString("name"),j.getLong("updated"),rows,
            j.optString("wiki").takeIf { it.startsWith("https://es.wikipedia.org/wiki/") },
            j.optString("wikidata").takeIf(FmArtistMilestones::validId),j.optLong("wikiChecked",0L))
    }.getOrNull()?.takeIf { uuid.matches(it.canonical) && (it.facts.isNotEmpty() || it.wikidata!=null) }

    private fun write(id: String, data: Stored) {
        val a=JSONArray()
        data.facts.take(12).forEach { (kind,text) -> a.put(JSONObject().put("kind",kind).put("text",text)) }
        val j=JSONObject().put("canonical",data.canonical).put("name",data.artistName).put("updated",data.updated)
            .put("facts",a).put("wiki",data.wiki.orEmpty())
            .put("wikidata",data.wikidata.orEmpty()).put("wikiChecked",data.wikiChecked)
        val edit=prefs.edit().putString(key(id),j.toString())
        val saved=prefs.all.filterKeys { it.startsWith("artist_") && it != key(id) }
        if(saved.size>=128) saved.keys.sortedBy { k ->
            runCatching { JSONObject(saved[k] as String).getLong("updated") }.getOrDefault(0L)
        }.take(saved.size-127).forEach { edit.remove(it) }
        edit.apply()
    }

    suspend fun refresh(song: MediaMetadata) {
        val artist=song.artists.singleOrNull() ?: run { stop(); return }
        val id=artist.id?.takeIf { it.isNotBlank() && it.length<=180 } ?: run { stop(); return }
        if(!historyAllowed()) { stop(); return }
        if(!needsRefresh(song)) return
        lastKey=id; lastCheck=SystemClock.elapsedRealtime(); ready=ready?.takeIf { it.localId==id }
        val result=withContext(Dispatchers.IO) {
            val recent=database.recentEvents(160).first()
            if(recent.isEmpty()) { prefs.edit().clear().apply(); return@withContext null }
            val eligible=recent.distinctBy { it.event.id }.filter { e ->
                e.song.artists.singleOrNull()?.id == id &&
                    FmArtistPolicy.qualified(e.event.playTime,e.song.song.duration)
            }
            val tracks=eligible.distinctBy { FmArtistPolicy.normalized(it.song.song.title) }
            val recordings=(listOf(song.title to song.duration)+tracks.map { it.song.song.title to it.song.song.duration })
                .filter { it.first.isNotBlank() && it.second>0 }.distinctBy { FmArtistPolicy.normalized(it.first) }
            val plays=maxOf(eligible.size, if(recordings.isNotEmpty()) 1 else 0)
            if(!FmArtistPolicy.eligible(plays,recordings.size)) return@withContext Ready(id,plays,recordings.size,null)
            val cached=read(id)?.takeIf { FmArtistPolicy.normalized(it.artistName)==FmArtistPolicy.normalized(artist.name) }
            var data=cached
            val age=System.currentTimeMillis()-(cached?.updated ?: 0)
            if((cached==null || age !in 0L..(6*month)) && !OfflineMode.isOn &&
                PlaybackWorkBudget.current(app).metadataReserve && SystemClock.elapsedRealtime()>=retryAt && historyAllowed()) {
                retryAt=SystemClock.elapsedRealtime()+120_000L
                try {
                    val fresh=withTimeoutOrNull(20_000L) {
                        val first=recordings[0]
                        val second=recordings.getOrNull(1)
                        val a=recordingArtists(first.first,artist.name,first.second,strict=second==null)
                        val b=second?.let { recordingArtists(it.first,artist.name,it.second) }
                        val mbid=FmArtistPolicy.verifiedArtist(a,b) ?: return@withTimeoutOrNull null
                        val j=get("/ws/2/artist/$mbid?inc=url-rels&fmt=json")
                        if(j.optString("id")!=mbid || FmArtistPolicy.normalized(j.optString("name"))!=FmArtistPolicy.normalized(artist.name))
                            return@withTimeoutOrNull null
                        val facts=FmArtistPolicy.fact(artist.name,j.optString("type"),
                            j.optJSONObject("begin-area")?.optString("name"),j.optJSONObject("life-span")?.optString("begin"))
                        val relations=j.optJSONArray("relations") ?: JSONArray()
                        val wiki=(0 until relations.length()).mapNotNull { i ->
                            val relation=relations.optJSONObject(i)
                            relation?.optJSONObject("url")?.optString("resource")
                                ?.takeIf { it.startsWith("https://es.wikipedia.org/wiki/") }
                        }.firstOrNull()
                        val wdId=(0 until relations.length()).mapNotNull { i ->
                            val relation=relations.optJSONObject(i)?.takeIf { it.optString("type")=="wikidata" && !it.optBoolean("ended",false) }
                            FmArtistMilestones.linkedId(relation?.optJSONObject("url")?.optString("resource"))
                        }.distinct().singleOrNull()
                        if(facts.isEmpty() && wdId==null) return@withTimeoutOrNull null
                        Stored(mbid,artist.name,System.currentTimeMillis(),facts,wiki,wdId)
                    }
                    ensureActive()
                    if(fresh!=null && historyAllowed()) { write(id,fresh); data=fresh }
                } catch(e: CancellationException) { throw e } catch(_: Exception) { /* fall back to cached facts */ }
            }
            // Make verified base facts available without waiting for optional Wikidata enrichment.
            val initial = data?.takeIf { System.currentTimeMillis()-it.updated in 0L..(12*month) }
            if (initial != null) withContext(Dispatchers.Main.immediate) {
                if (historyAllowed() && lastKey == id) ready = Ready(id,plays,recordings.size,initial)
            }
            val base=data
            val qid=base?.wikidata
            if(base!=null && qid!=null && !OfflineMode.isOn && historyAllowed() &&
                PlaybackWorkBudget.current(app).metadataReserve &&
                (base.wikiChecked==0L || SystemClock.elapsedRealtime()>=retryAt) &&
                System.currentTimeMillis()-base.wikiChecked >= 24*60*60*1000L) {
                // Preserve MusicBrainz facts even if Wikimedia is unavailable.
                val now=System.currentTimeMillis()
                val checked=try {
                    val extra=withTimeoutOrNull(18_000L) {
                        FmArtistMilestones.load(base.artistName,qid,base.canonical) { path ->
                            get(path,"https://www.wikidata.org")
                        }
                    }
                    if(extra!=null && extra.isNotEmpty())
                        base.copy(facts=(base.facts.filterNot { it.first.startsWith("wd:") }+extra).distinctBy { it.first }.take(12),wikiChecked=now)
                    else base.copy(wikiChecked=now)
                } catch(e: CancellationException) { throw e } catch(_: Exception) { base.copy(wikiChecked=now) }
                ensureActive()
                if(historyAllowed()) { write(id,checked); data=checked }
            }
            Ready(id,plays,recordings.size,data?.takeIf { System.currentTimeMillis()-it.updated in 0L..(12*month) })
        }
        if(historyAllowed() && lastKey==id) ready=result
    }

    fun select(song: MediaMetadata): FmContextFact? {
        if(!historyAllowed()) return null
        val id=song.artists.singleOrNull()?.id ?: return null
        val r=ready?.takeIf { it.localId==id && FmArtistPolicy.maySpeak(it.plays,it.distinct) } ?: return null
        val d=r.data ?: return null
        return selectStored(d)
    }

    suspend fun cachedOpening(song: MediaMetadata): FmContextFact? {
        if (!historyAllowed()) return null
        val artist = song.artists.singleOrNull() ?: return null
        val id = artist.id?.takeIf { it.isNotBlank() && it.length <= 180 } ?: return null
        val data = withContext(Dispatchers.IO) { read(id) } ?: return null
        if (!historyAllowed() || System.currentTimeMillis() - data.updated !in 0L..(12 * month) ||
            FmArtistPolicy.normalized(data.artistName) != FmArtistPolicy.normalized(artist.name)) return null
        return selectStored(data, preferMilestones = true)
    }

    private fun selectStored(d: Stored, preferMilestones: Boolean = false): FmContextFact? {
        val rows = if (preferMilestones) d.facts.sortedBy { if (it.first.startsWith("wd:")) 0 else 1 } else d.facts
        for((kind,text) in rows) {
            val factKey="artistbio:"+d.canonical+":"+kind
            val at=prefs.getLong("spoken_"+factKey,0)
            if(factKey !in spoken && (at==0L || System.currentTimeMillis()-at>=month)) {
                return FmContextFact(FmContextKind.ARTIST,factKey,text,
                    if(kind.startsWith("wd:")) "Wikidata · "+d.wikidata.orEmpty() else "MusicBrainz")
            }
        }
        return null
    }
    fun consume(fact: FmContextFact) {
        if(!historyAllowed() || !fact.key.startsWith("artistbio:")) return
        spoken.add(fact.key)
        if(spoken.size>256) spoken.remove(spoken.first())
        val edit=prefs.edit().putLong("spoken_"+fact.key,System.currentTimeMillis())
        val all=prefs.all.filterKeys { it.startsWith("spoken_") }
        if(all.size>=512) all.entries.sortedBy { it.value as? Long ?: 0L }.take(all.size-511).forEach { edit.remove(it.key) }
        edit.apply()
    }

    private suspend fun recordingArtists(title: String, artist: String, duration: Int, strict: Boolean = false): Set<String> {
        fun quoted(v: String)=v.replace("\\","\\\\").replace("\"","\\\"")
        val q="recording:\""+quoted(title.take(180))+"\" AND artist:\""+quoted(artist.take(100))+"\""
        val j=get("/ws/2/recording?query="+URLEncoder.encode(q,"UTF-8")+"&fmt=json&limit=20")
        val rows=j.optJSONArray("recordings") ?: return emptySet()
        val ids=mutableSetOf<String>()
        for(i in 0 until rows.length()) {
            val row=rows.optJSONObject(i) ?: continue
            if(FmArtistPolicy.normalized(row.optString("title"))!=FmArtistPolicy.normalized(title)) continue
            val len=row.optLong("length",0)
            if(strict && (duration<=0 || len<=0 || kotlin.math.abs(len-duration*1000L)>4000L)) continue
            if(duration>0 && len>0 && kotlin.math.abs(len-duration*1000L)>8000L) continue
            val credits=row.optJSONArray("artist-credit") ?: continue
            if(credits.length()!=1) continue
            val a=credits.optJSONObject(0)?.optJSONObject("artist") ?: continue
            if(FmArtistPolicy.normalized(a.optString("name"))!=FmArtistPolicy.normalized(artist)) continue
            a.optString("id").takeIf { uuid.matches(it) }?.let { ids.add(it) }
        }
        return ids
    }
    private suspend fun get(path: String, host: String = "https://musicbrainz.org"): JSONObject {
        require(host in setOf("https://musicbrainz.org","https://www.wikidata.org"))
        check(!OfflineMode.isOn && historyAllowed() && PlaybackWorkBudget.current(app).metadataReserve)
        delay((1100L-(SystemClock.elapsedRealtime()-lastRequest)).coerceAtLeast(0))
        currentCoroutineContext().ensureActive()
        lastRequest=SystemClock.elapsedRealtime()
        val conn=URL(host+path).openConnection() as HttpURLConnection
        try {
            conn.instanceFollowRedirects=false
            conn.connectTimeout=4000; conn.readTimeout=5000
            conn.setRequestProperty("User-Agent","MochiDJ/2.5 (https://github.com/mvp-god/Mochy-DJ-/issues)")
            conn.setRequestProperty("Accept","application/json")
            val status=conn.responseCode
            if(status==429 || status==503) {
                retryAt=SystemClock.elapsedRealtime()+FishCachePolicy.retryMs(status,conn.getHeaderField("Retry-After"),System.currentTimeMillis())
            }
            check(status==200)
            val deadline=SystemClock.elapsedRealtime()+8000L
            val bytes=java.io.ByteArrayOutputStream()
            conn.inputStream.use { stream ->
                val buffer=ByteArray(8192)
                while(true) {
                    currentCoroutineContext().ensureActive()
                    check(SystemClock.elapsedRealtime()<=deadline)
                    val n=stream.read(buffer)
                    if(n<0) break
                    check(bytes.size()+n<=512*1024)
                    bytes.write(buffer,0,n)
                }
            }
            return JSONObject(bytes.toString("UTF-8"))
        } finally { conn.disconnect() }
    }
}
