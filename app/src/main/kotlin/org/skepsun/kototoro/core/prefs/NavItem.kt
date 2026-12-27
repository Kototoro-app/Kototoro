package org.skepsun.kototoro.core.prefs

import androidx.annotation.DrawableRes
import androidx.annotation.IdRes
import androidx.annotation.Keep
import androidx.annotation.StringRes
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.edition.EditionProfile

/** Mirrors the shared [MainNavigationRules.MAX_ITEMS]; the rail and the bottom bar must agree on the cap. */
const val MAX_MAIN_NAV_ITEM_COUNT = MainNavigationRules.MAX_ITEMS

/**
 * Default main navigation buttons: Home, History, Favourites, Browse and
 * Subscriptions (主页、历史、收藏、浏览、订阅).
 */
val defaultMainNavItems = listOf(
    NavItem.HOME,
    NavItem.HISTORY,
    NavItem.FAVORITES,
    NavItem.EXPLORE,
    NavItem.FEED,
)

/**
 * The three-destination set 2.0.1 forced onto everyone who still had the
 * legacy five-destination default ("HOME,HISTORY,FAVORITES,EXPLORE,FEED"). It
 * is re-expanded to [defaultMainNavItems].
 */
internal val migratedLegacyThreeNavItems = listOf(
    NavItem.HOME,
    NavItem.FAVORITES,
    NavItem.EXPLORE,
)

internal fun Iterable<NavItem>.limitMainNavigationItems(): List<NavItem> = MainNavigationRules.limit(this)

@Keep
enum class NavItem(
    @IdRes val id: Int,
    @StringRes val title: Int,
    @DrawableRes val icon: Int,
) {

    HOME(R.id.nav_home, R.string.home, R.drawable.ic_home_selector),
    HISTORY(R.id.nav_history, R.string.history, R.drawable.ic_history_selector),
    FAVORITES(R.id.nav_favorites, R.string.favourites, R.drawable.ic_favourites_selector),
    LOCAL(R.id.nav_local, R.string.on_device, R.drawable.ic_storage_selector),
    EXPLORE(R.id.nav_explore, R.string.explore, R.drawable.ic_explore_selector),
    DISCOVER(R.id.nav_discover, R.string.discover, R.drawable.ic_discover_selector),
    SUGGESTIONS(R.id.nav_suggestions, R.string.suggestions, R.drawable.ic_suggestion_selector),
    FEED(R.id.nav_feed, R.string.feed, R.drawable.ic_feed_selector),
    UPDATED(R.id.nav_updated, R.string.updated, R.drawable.ic_updated_selector),
    BOOKMARKS(R.id.nav_bookmarks, R.string.notes, R.drawable.ic_bookmark_selector),
    RECORDS(R.id.nav_records, R.string.pure_nav_records, R.drawable.ic_history_selector),
    SETTINGS(R.id.nav_settings, R.string.settings, R.drawable.ic_settings),
    ;

    fun isAvailable(settings: AppSettings): Boolean = when (this) {
        SUGGESTIONS -> settings.isSuggestionsEnabled
        UPDATED, FEED -> settings.isTrackerEnabled
        RECORDS, SETTINGS -> EditionProfile.isPure
        else -> true
    }
}

/** Fixed four-destination top-level navigation used exclusively by Kototoro Pure. */
val pureMainNavItems: List<NavItem> = listOf(
    NavItem.EXPLORE,
    NavItem.FAVORITES,
    NavItem.RECORDS,
    NavItem.SETTINGS,
)

/** Navigation entries reserved for Kototoro Pure and excluded from Standard user configuration. */
val pureOnlyNavItems: List<NavItem> = listOf(
    NavItem.RECORDS,
    NavItem.SETTINGS,
)

/** Navigation entries that Standard edition exposes in user navigation customization. */
val standardConfigurableNavItems: List<NavItem> = NavItem.entries.filterNot {
    it == NavItem.DISCOVER || it in pureOnlyNavItems
}
