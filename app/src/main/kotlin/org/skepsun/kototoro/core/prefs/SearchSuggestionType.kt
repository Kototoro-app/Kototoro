package org.skepsun.kototoro.core.prefs

import androidx.annotation.Keep
import androidx.annotation.StringRes
import org.skepsun.kototoro.R

@Keep
enum class SearchSuggestionType(
    @StringRes val titleResId: Int,
) {

    GENRES(R.string.genres),
    QUERIES_RECENT(R.string.recent_queries),
    QUERIES_SUGGEST(R.string.suggested_queries),
    // Keep the stored enum name; this option enables local results across all media.
    MANGA(R.string.search_local_suggestions),
    SOURCES(R.string.remote_sources),
    RECENT_SOURCES(R.string.recent_sources),
    AUTHORS(R.string.authors),
}
