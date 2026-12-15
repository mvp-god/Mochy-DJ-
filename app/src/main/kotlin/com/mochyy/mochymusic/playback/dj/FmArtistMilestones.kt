package com.mochyy.mochymusic.playback.dj

import com.mochyy.mochymusic.utils.MusicKnowledge
import org.json.JSONArray
import org.json.JSONObject

internal object FmArtistMilestones {
    private val qid=Regex("Q[1-9][0-9]{0,12}")
    private val uri=Regex("https?://(?:www\\.)?wikidata\\.org/(?:wiki|entity)/(Q[1-9][0-9]{0,12})")
    fun linkedId(url: String?) = url?.let { uri.matchEntire(it)?.groupValues?.get(1) }
    fun validId(id: String?) = id != null && qid.matches(id)
    fun validKind(kind: String) = kind == "wd:career-start" ||
        Regex("wd:(award|work):Q[1-9][0-9]{0,12}").matches(kind)
    fun year(time: String?, precision: Int, currentYear: Int): Int? {
        if (precision < 9) return null
        return Regex("^\\+([0-9]{4})-.*$").matchEntire(time.orEmpty())?.groupValues?.get(1)
            ?.toIntOrNull()?.takeIf { it in 1000..currentYear }
    }
    fun text(name: String, kind: String, label: String): String? {
        val n=MusicKnowledge.clean(name,100) ?: return null
        val l=MusicKnowledge.clean(label,120) ?: return null
        if(!validKind(kind)) return null
        return when {
            kind=="wd:career-start" -> "Según Wikidata, el inicio de la actividad profesional de $n se sitúa en $l."
            kind.startsWith("wd:award:") -> "Entre los reconocimientos de $n, Wikidata registra $l."
            else -> "Entre las obras destacadas de $n, Wikidata incluye $l."
        }
    }

    private fun rows(a: JSONArray?): List<JSONObject> =
        if (a==null) emptyList() else (0 until minOf(a.length(),200)).mapNotNull(a::optJSONObject)
    private fun value(s: JSONObject): Any? =
        s.optJSONObject("mainsnak")?.takeIf { it.optString("snaktype")=="value" }
            ?.optJSONObject("datavalue")?.opt("value")
    private fun usable(s: JSONObject) = s.optString("rank") in setOf("normal","preferred") &&
        rows(s.optJSONArray("references")).any { ref ->
            val snaks=ref.optJSONObject("snaks")
            (snaks?.optJSONArray("P248")?.length() ?: 0)>0 ||
                (snaks?.optJSONArray("P854")?.length() ?: 0)>0
        }

    // Resolve only an already-linked item, with the exact MusicBrainz artist ID as a reverse check.
    suspend fun load(name: String, id: String, mbid: String, get: suspend (String)->JSONObject): List<Pair<String,String>> {
        if(!validId(id)) return emptyList()
        val item=get("/w/api.php?action=wbgetentities&ids=$id&props=claims&format=json")
            .optJSONObject("entities")?.optJSONObject(id) ?: return emptyList()
        val claims=item.optJSONObject("claims") ?: return emptyList()
        val reverse=rows(claims.optJSONArray("P434")).filter { it.optString("rank")!="deprecated" }
            .mapNotNull { value(it) as? String }.toSet()
        if(reverse != setOf(mbid)) return emptyList()
        val years=rows(claims.optJSONArray("P2031")).filter(::usable).mapNotNull { s ->
            val v=value(s) as? JSONObject ?: return@mapNotNull null
            year(v.optString("time"),v.optInt("precision"),java.util.Calendar.getInstance().get(java.util.Calendar.YEAR))
        }.toSet()
        val facts=mutableListOf<Pair<String,String>>()
        years.singleOrNull()?.let { y -> text(name,"wd:career-start",y.toString())?.let { facts.add("wd:career-start" to it) } }
        val subjects=listOf("P166" to "award","P800" to "work").flatMap { (property,kind) ->
            rows(claims.optJSONArray(property)).filter(::usable).mapNotNull { s ->
                val target=(value(s) as? JSONObject)?.optString("id")
                target?.takeIf(::validId)?.let { kind to it }
            }.distinct().take(4)
        }
        if(subjects.isEmpty()) return facts
        val ids=subjects.map { it.second }.distinct().joinToString("%7C")
        val labels=get("/w/api.php?action=wbgetentities&ids=$ids&props=labels&languages=es%7Cen&format=json")
            .optJSONObject("entities") ?: return facts
        for((kind,target) in subjects) {
            val l=labels.optJSONObject(target)?.optJSONObject("labels") ?: continue
            val label=l.optJSONObject("es")?.optString("value")?.takeIf { it.isNotBlank() }
                ?: l.optJSONObject("en")?.optString("value") ?: continue
            val key="wd:$kind:$target"
            text(name,key,label)?.let { facts.add(key to it) }
        }
        return facts.distinctBy { it.first }.take(9)
    }
}
