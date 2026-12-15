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
        if(!validKind(kind) || listOf(n,l).any { it.contains('[') || it.contains(']') }) return null
        return when {
            kind=="wd:career-start" -> "Según Wikidata, el inicio de la actividad profesional de $n se sitúa en $l."
            kind.startsWith("wd:award:") -> "Entre los reconocimientos de $n, Wikidata registra $l."
            else -> "Entre las obras destacadas de $n, Wikidata incluye $l."
        }
    }

    data class AwardDetail(val year: Int?, val work: String?)
    // Never join conflicting award episodes.
    fun unambiguousAward(details: List<AwardDetail>): AwardDetail =
        details.distinct().singleOrNull() ?: AwardDetail(null,null)

    fun awardText(name: String, award: String, year: Int?, work: String?): String? {
        val n=MusicKnowledge.clean(name,100) ?: return null
        val a=MusicKnowledge.clean(award,120) ?: return null
        val w=MusicKnowledge.clean(work,120)
        val y=year?.takeIf { it in 1000..java.util.Calendar.getInstance().get(java.util.Calendar.YEAR) }
        if(listOfNotNull(n,a,w).any { it.contains('[') || it.contains(']') }) return null
        val time=y?.let { "En $it, " } ?: ""
        val workText=w?.let { " por la obra $it" }.orEmpty()
        return if(y!=null || w!=null) "${time}$n recibió $a$workText, según Wikidata."
        else "Entre los reconocimientos de $n, Wikidata registra $a."
    }

    private fun qualifierValues(statement: JSONObject, property: String): List<Any> =
        rows(statement.optJSONObject("qualifiers")?.optJSONArray(property)).mapNotNull { q ->
            q.takeIf { it.optString("snaktype")=="value" }?.optJSONObject("datavalue")?.opt("value")
        }
    private fun awardDetail(statement: JSONObject, currentYear: Int): AwardDetail {
        val years=qualifierValues(statement,"P585").mapNotNull { v ->
            (v as? JSONObject)?.let { year(it.optString("time"),it.optInt("precision"),currentYear) }
        }.toSet()
        val works=qualifierValues(statement,"P1686").mapNotNull { v ->
            (v as? JSONObject)?.optString("id")?.takeIf(::validId)
        }.toSet()
        if(years.size>1 || works.size>1) return AwardDetail(null,null)
        return AwardDetail(years.singleOrNull(),works.singleOrNull())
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
        val awardStatements=rows(claims.optJSONArray("P166")).filter(::usable)
        val currentYear=java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
        val awardDetails=subjects.filter { it.first=="award" }.associate { (_,target) ->
            target to unambiguousAward(awardStatements.filter { s ->
                (value(s) as? JSONObject)?.optString("id")==target
            }.map { awardDetail(it,currentYear) })
        }
        val ids=(subjects.map { it.second }+awardDetails.values.mapNotNull { it.work })
            .distinct().take(12).joinToString("%7C")
        val labels=get("/w/api.php?action=wbgetentities&ids=$ids&props=labels&languages=es%7Cen&format=json")
            .optJSONObject("entities") ?: return facts
        fun label(target: String): String? {
            val l=labels.optJSONObject(target)?.optJSONObject("labels") ?: return null
            return l.optJSONObject("es")?.optString("value")?.takeIf { it.isNotBlank() }
                ?: l.optJSONObject("en")?.optString("value")
        }
        for((kind,target) in subjects) {
            val nameLabel=label(target) ?: continue
            val key="wd:$kind:$target"
            val detail=awardDetails[target]
            val spoken=if(kind=="award") awardText(name,nameLabel,detail?.year,detail?.work?.let(::label))
                else text(name,key,nameLabel)
            spoken?.let { facts.add(key to it) }
        }
        return facts.distinctBy { it.first }.take(9)
    }
}
