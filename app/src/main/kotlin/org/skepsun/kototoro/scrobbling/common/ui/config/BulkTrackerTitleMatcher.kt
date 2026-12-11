package org.skepsun.kototoro.scrobbling.common.ui.config

import java.text.Normalizer
import java.util.Locale

internal enum class TrackerTitleKind { MANGA, ANIME }

internal data class LibraryMatchTitle<T>(
    val key: T,
    val title: String,
    val kind: TrackerTitleKind,
)

private val titleWhitespace = Regex("[\\s\\p{Z}]+")

private fun String.matchTitle(): String = Normalizer.normalize(this, Normalizer.Form.NFKC)
    .replace(titleWhitespace, " ")
    .trim()
    .lowercase(Locale.ROOT)

internal fun <Local, Remote> matchTrackerTitles(
    favourites: List<LibraryMatchTitle<Local>>,
    tracker: List<LibraryMatchTitle<Remote>>,
): List<Pair<LibraryMatchTitle<Local>, LibraryMatchTitle<Remote>>> {
    val localByTitle = favourites.groupBy { it.kind to it.title.matchTitle() }
    val remoteByTitle = tracker.groupBy { it.kind to it.title.matchTitle() }
    return localByTitle.mapNotNull { (key, local) ->
        if (key.second.isBlank()) return@mapNotNull null
        val left = local.singleOrNull() ?: return@mapNotNull null
        val right = remoteByTitle[key]?.singleOrNull() ?: return@mapNotNull null
        left to right
    }
}
