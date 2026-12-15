package com.mochyy.mochymusic.catalog

/** Pin the independently published snapshot. A future data update requires a reviewed pin. */
internal object CatalogSnapshot {
    const val BYTES = 27984749L
    const val SHA256 = "d9b2bd131f844195ba3910df0c068f0254e58b528c140bbd5155f02cbb7f497b"
    const val DATE = "2026-12-03"
    const val ROWS = 754985
    fun matches(bytes: Long, digest: String, snapshot: String, rows: Int): Boolean =
        bytes == BYTES && digest == SHA256 && snapshot == DATE && rows == ROWS
}
