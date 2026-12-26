package org.skepsun.kototoro.main.ui.navigation3

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

@Serializable
sealed interface MainNavKey : NavKey

@Serializable
sealed interface TopLevelNavKey : MainNavKey

@Serializable
data class ContentListNavKey(
    val sourceName: String,
) : MainNavKey

@Serializable
data class DetailsNavKey(
    /** Local manga the page shows; `null` for tracking-site details, which have none. */
    val mangaId: Long? = null,
) : MainNavKey

@Serializable
data class SearchNavKey(
    val query: String = "",
    val kind: String = "",
    val sourceTypes: String = "",
    val contentKinds: String = "",
    val advancedTitle: String = "",
    val advancedTags: String = "",
    val advancedAuthor: String = "",
    val pinnedOnly: Boolean = false,
    val hideEmpty: Boolean = false,
) : MainNavKey

@Serializable
data object HomeNavKey : TopLevelNavKey

@Serializable
data object HistoryNavKey : TopLevelNavKey

@Serializable
data object FavoritesNavKey : TopLevelNavKey

@Serializable
data object ExploreNavKey : TopLevelNavKey

@Serializable
data object DiscoverNavKey : TopLevelNavKey

@Serializable
data object FeedNavKey : TopLevelNavKey

@Serializable
data object LocalNavKey : TopLevelNavKey

@Serializable
data object SuggestionsNavKey : TopLevelNavKey

@Serializable
data object BookmarksNavKey : TopLevelNavKey

@Serializable
data object UpdatedNavKey : TopLevelNavKey

@Serializable
data object RecordsNavKey : TopLevelNavKey

@Serializable
data object SettingsNavKey : TopLevelNavKey

val allTopLevelNavKeys: List<TopLevelNavKey> = listOf(
    HomeNavKey,
    HistoryNavKey,
    FavoritesNavKey,
    ExploreNavKey,
    DiscoverNavKey,
    FeedNavKey,
    LocalNavKey,
    SuggestionsNavKey,
    BookmarksNavKey,
    UpdatedNavKey,
    RecordsNavKey,
    SettingsNavKey,
)
