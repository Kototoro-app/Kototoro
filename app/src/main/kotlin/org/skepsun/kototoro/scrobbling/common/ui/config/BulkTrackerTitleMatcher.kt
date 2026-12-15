package org.skepsun.kototoro.scrobbling.common.ui.config

import org.skepsun.kototoro.tracking.domain.TitleKeys
import java.text.Normalizer

internal typealias TrackerTitleKind = org.skepsun.kototoro.core.library.TrackerTitleKind
internal typealias LibraryMatchTitle<T> = org.skepsun.kototoro.core.library.LibraryMatchTitle<T>

internal fun trackerTitleKey(value: String): String =
    TitleKeys.normalize(Normalizer.normalize(value, Normalizer.Form.NFKC))

internal fun <Local, Remote> matchTrackerTitles(
    favourites: List<LibraryMatchTitle<Local>>,
    tracker: List<LibraryMatchTitle<Remote>>,
): List<Pair<LibraryMatchTitle<Local>, LibraryMatchTitle<Remote>>> =
    org.skepsun.kototoro.core.library.matchTrackerTitles(favourites, tracker, ::trackerTitleKey)
