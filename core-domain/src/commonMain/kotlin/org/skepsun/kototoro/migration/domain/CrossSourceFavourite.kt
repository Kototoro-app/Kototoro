package org.skepsun.kototoro.migration.domain

import org.skepsun.kototoro.migration.data.FavouriteTitle

/** A suggestion only. Never follow transitive or fuzzy links or report an already-saved selection. */
object CrossSourceFavourite {
    /** APK keys may also appear in restored display-name fields; never present one as the site name. */
    fun sourceTitle(key: String, installed: String?, restored: String?): String {
        val fallback = ecosystem(key)
        fun readable(title: String?) = title?.trim()?.takeIf {
            it.isNotEmpty() && (fallback == null || !it.contains(key, ignoreCase = true))
        }
        return readable(installed) ?: readable(restored) ?: fallback ?: key
    }

    private fun ecosystem(key: String): String? = when (key.substringBefore('_', "").uppercase()) {
        "MIHON" -> "Mihon"
        "ANIYOMI" -> "Aniyomi"
        "IREADER" -> "IReader"
        "TSUNDOKU" -> "Tsundoku"
        "CLOUDSTREAM" -> "Cloudstream"
        else -> null
    }

    fun find(
        candidates: List<FavouriteTitle>,
        favourites: List<FavouriteTitle>,
        keysOf: (String, List<String>) -> Set<String>,
        familyOf: (String) -> String?,
    ): FavouriteTitle? {
        if (favourites.isEmpty()) return null
        val saved = favourites.mapTo(HashSet()) { it.id }
        val sourcesByKey = mutableMapOf<Pair<String, String>, MutableSet<String>>()
        for (candidate in candidates) {
            if (candidate.id in saved) continue
            val family = candidate.contentType?.let(familyOf) ?: continue
            for (key in candidate.keys(keysOf)) {
                if (key.isNotBlank()) sourcesByKey.getOrPut(family to key) { mutableSetOf() }.add(candidate.source)
            }
        }
        if (sourcesByKey.isEmpty()) return null
        val families = sourcesByKey.keys.mapTo(HashSet()) { it.first }
        return favourites.firstOrNull { row ->
            val family = row.contentType?.let(familyOf) ?: return@firstOrNull false
            family in families && row.keys(keysOf).any { key ->
                sourcesByKey[family to key]?.any { it != row.source } == true
            }
        }
    }

    private fun FavouriteTitle.keys(keysOf: (String, List<String>) -> Set<String>) =
        keysOf(title, altTitles?.split('\n').orEmpty())
}
