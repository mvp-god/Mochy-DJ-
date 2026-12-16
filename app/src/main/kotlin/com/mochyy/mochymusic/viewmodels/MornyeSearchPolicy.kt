package com.mochyy.mochymusic.viewmodels

// Kotlin adaptation of bounded typo matching principles in Mornye,
// Copyright 2026 zarzet, LGPL-3.0-only; upstream a5ee06b1ab1a385b0fb62167c609be3309a2a5a4,
// lib/services/library_search_typos.dart. This adaptation is distributed under GPL-3.0
// (see third_party/mornye/NOTICE and license files).
internal object MornyeSearchPolicy {
    fun budget(length: Int): Int = when { length < 4 -> 0; length < 8 -> 1; else -> 2 }

    // Bounded optimal-string-alignment distance. Unicode code points; tiny query words only.
    fun distance(a: String, b: String): Int? {
        val x = a.codePoints().toArray()
        val y = b.codePoints().toArray()
        if (x.size > 64 || y.size > 64) return null
        val cap = budget(x.size)
        if (kotlin.math.abs(x.size-y.size)>cap) return null
        val d = Array(x.size+1) { IntArray(y.size+1) }
        for (i in 0..x.size) d[i][0]=i
        for (j in 0..y.size) d[0][j]=j
        for (i in 1..x.size) for (j in 1..y.size) {
            d[i][j]=minOf(d[i-1][j]+1,d[i][j-1]+1,d[i-1][j-1]+if(x[i-1]==y[j-1]) 0 else 1)
            if(i>1 && j>1 && x[i-1]==y[j-2] && x[i-2]==y[j-1])
                d[i][j]=minOf(d[i][j],d[i-2][j-2]+1)
        }
        return d[x.size][y.size].takeIf { it<=cap }
    }

    // Repair only a whole title paired with a literal whole artist credit.
    // A title-only search must not guess its artist.
    fun repair(query: String, title: String, artists: List<String>): String? {
        if (SearchQuality.alternate(title,query)) return null
        val typed=SearchQuality.words(query)
        val expected=SearchQuality.words(title)
        if (typed.size !in 2..10 || expected.isEmpty()) return null
        val hints=mutableSetOf<String>()
        for (artist in artists) {
            val credit=SearchQuality.words(artist)
            if(credit.isEmpty() || typed.size!=expected.size+credit.size) continue
            val song=when {
                typed.take(credit.size)==credit -> typed.drop(credit.size)
                typed.takeLast(credit.size)==credit -> typed.dropLast(credit.size)
                else -> continue
            }
            val edits=song.zip(expected).map { (a,b)->distance(a,b) ?: 3 }.sum()
            if(edits in 1..2) hints.add((expected+credit).joinToString(" "))
        }
        return hints.singleOrNull()
    }
}
