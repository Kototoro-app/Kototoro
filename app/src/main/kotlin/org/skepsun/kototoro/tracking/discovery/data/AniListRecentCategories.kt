package org.skepsun.kototoro.tracking.discovery.data

internal fun isAniListRecentlyReleasedCategory(category: String): Boolean =
    category == "al_anime_recent" || category == "al_manga_recent"
