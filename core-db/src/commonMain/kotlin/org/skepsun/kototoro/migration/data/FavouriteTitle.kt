package org.skepsun.kototoro.migration.data

/** Lightweight lookup for details screens; no chapter counts, history or tracker data. */
data class FavouriteTitle(
    val id: Long,
    val source: String,
    val contentType: String?,
    val title: String,
    val altTitles: String?,
)
