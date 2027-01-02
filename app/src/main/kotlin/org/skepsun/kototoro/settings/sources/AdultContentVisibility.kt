package org.skepsun.kototoro.settings.sources

import androidx.annotation.StringRes
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.settings.compose.AdultContentFilterTarget

/**
 * One answer for the switches that hide adult works in a single place each ([AdultContentFilterTarget]). It is not
 * stored: the switches stay what the app reads, so any combination set before shows up as [CUSTOM] and keeps working.
 */
enum class AdultContentVisibility(
    @StringRes val titleRes: Int,
    @StringRes val summaryRes: Int,
    /** Where adult works are hidden; null when the user decides for every place. */
    val hiddenFrom: Set<AdultContentFilterTarget>?,
) {
    SHOWN(R.string.adult_content_shown, R.string.adult_content_shown_summary, emptySet()),
    BROWSE_ONLY(
        R.string.adult_content_browse_only,
        R.string.adult_content_browse_only_summary,
        AdultContentFilterTarget.entries.toSet() - AdultContentFilterTarget.SOURCES_AND_BROWSE,
    ),
    HIDDEN(
        R.string.adult_content_hidden,
        R.string.adult_content_hidden_summary,
        AdultContentFilterTarget.entries.toSet(),
    ),
    CUSTOM(R.string.custom, R.string.adult_content_custom_summary, null),
    ;

    companion object {

        fun of(hiddenFrom: Set<AdultContentFilterTarget>): AdultContentVisibility =
            entries.firstOrNull { it.hiddenFrom == hiddenFrom } ?: CUSTOM
    }
}

/** Writes only the switches that change, and returns whether the suggestions have to be rebuilt. */
fun AppSettings.hideAdultContentFrom(targets: Set<AdultContentFilterTarget>): Boolean {
    var isSuggestionsAffected = false
    AdultContentFilterTarget.entries.forEach { target ->
        val isHidden = target in targets
        if (isAdultContentHiddenFrom(target) == isHidden) return@forEach
        when (target) {
            AdultContentFilterTarget.SOURCES_AND_BROWSE -> isNsfwContentDisabled = isHidden
            AdultContentFilterTarget.HISTORY -> isHistoryExcludeNsfw = isHidden
            AdultContentFilterTarget.FAVOURITES -> isFavouritesExcludeNsfw = isHidden
            AdultContentFilterTarget.FEED -> isFeedExcludeNsfw = isHidden
            AdultContentFilterTarget.UPDATES -> isTrackerNsfwDisabled = isHidden
            AdultContentFilterTarget.SUGGESTIONS -> isSuggestionsExcludeNsfw = isHidden
            AdultContentFilterTarget.BOOKMARKS -> isBookmarksExcludeNsfw = isHidden
        }
        // Both decide which works the suggestions worker keeps.
        if (target == AdultContentFilterTarget.SUGGESTIONS || target == AdultContentFilterTarget.SOURCES_AND_BROWSE) {
            isSuggestionsAffected = true
        }
    }
    return isSuggestionsAffected
}

fun AppSettings.isAdultContentHiddenFrom(target: AdultContentFilterTarget): Boolean = when (target) {
    AdultContentFilterTarget.SOURCES_AND_BROWSE -> isNsfwContentDisabled
    AdultContentFilterTarget.HISTORY -> isHistoryExcludeNsfw
    AdultContentFilterTarget.FAVOURITES -> isFavouritesExcludeNsfw
    AdultContentFilterTarget.FEED -> isFeedExcludeNsfw
    AdultContentFilterTarget.UPDATES -> isTrackerNsfwDisabled
    AdultContentFilterTarget.SUGGESTIONS -> isSuggestionsExcludeNsfw
    AdultContentFilterTarget.BOOKMARKS -> isBookmarksExcludeNsfw
}
