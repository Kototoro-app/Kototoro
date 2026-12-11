package org.skepsun.kototoro.scrobbling.common.ui.config

import org.skepsun.kototoro.tracking.domain.TitleKeys
import java.text.Normalizer

/**
 * What a tracker list holds. Tracker "manga" lists also carry light novels (AniList, MAL, Kitsu,
 * Bangumi books, MangaUpdates, MangaBaka), so local comics and novels both look for [READ] entries.
 */
internal enum class TrackerTitleKind { READ, WATCH }

/** One side of a match: [titles] are every known name of the work (main title first, then aliases). */
internal data class LibraryMatchTitle<T>(
    val key: T,
    val titles: Collection<String>,
    val kind: TrackerTitleKind,
) {
    constructor(key: T, title: String, kind: TrackerTitleKind) : this(key, listOf(title), kind)
}

/** Width/case/punctuation-insensitive title key, shared with the tracking-site matcher. */
internal fun trackerTitleKey(value: String): String =
    TitleKeys.normalize(Normalizer.normalize(value, Normalizer.Form.NFKC))

/**
 * Pairs a local work with a tracker entry only when the pairing is unambiguous both ways: the work's
 * names (title or any alias) point at exactly one entry of the same kind, and that entry is claimed
 * by no other work. Anything else is left for the user to link by hand.
 */
internal fun <Local, Remote> matchTrackerTitles(
    favourites: List<LibraryMatchTitle<Local>>,
    tracker: List<LibraryMatchTitle<Remote>>,
): List<Pair<LibraryMatchTitle<Local>, LibraryMatchTitle<Remote>>> {
    val remoteIndex = HashMap<Pair<TrackerTitleKind, String>, MutableSet<Int>>()
    tracker.forEachIndexed { index, item ->
        item.titleKeys().forEach { key -> remoteIndex.getOrPut(item.kind to key) { LinkedHashSet() } += index }
    }
    val candidates = favourites.map { item ->
        item.titleKeys().flatMapTo(LinkedHashSet()) { key -> remoteIndex[item.kind to key].orEmpty() }
    }
    val claims = HashMap<Int, Int>()
    candidates.forEach { remotes -> remotes.forEach { claims[it] = (claims[it] ?: 0) + 1 } }
    return favourites.indices.mapNotNull { index ->
        val remote = candidates[index].singleOrNull() ?: return@mapNotNull null
        if (claims[remote] != 1) return@mapNotNull null
        favourites[index] to tracker[remote]
    }
}

private fun LibraryMatchTitle<*>.titleKeys(): Set<String> =
    titles.mapNotNullTo(LinkedHashSet()) { title -> trackerTitleKey(title).takeIf(String::isNotBlank) }
