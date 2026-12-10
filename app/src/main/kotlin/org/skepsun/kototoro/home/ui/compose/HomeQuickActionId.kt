package org.skepsun.kototoro.home.ui.compose

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import org.skepsun.kototoro.R

/**
 * The shortcuts of the Home quick access grid, in display order. [key] is what is stored when the user hides one, so it
 * must not change.
 */
internal enum class HomeQuickActionId(
    val key: String,
    @StringRes val labelRes: Int,
    @DrawableRes val iconRes: Int,
) {
    WIZARD("wizard", R.string.home_quick_action_wizard, R.drawable.ic_welcome),
    FAVOURITES("favourites", R.string.favourites, R.drawable.ic_heart),
    BOOKMARKS("bookmarks", R.string.bookmarks, R.drawable.ic_bookmark),
    LOCAL_STORAGE("local_storage", R.string.local_storage, R.drawable.ic_storage),
    DOWNLOADS("downloads", R.string.downloads, R.drawable.ic_download),
    RANDOM("random", R.string.random, R.drawable.ic_dice),
    EXTENSIONS("extensions", R.string.home_quick_action_extensions, R.drawable.ic_extension),
    TRANSLATION("translation", R.string.translation_settings, R.drawable.ic_language),
    READER_SETTINGS("reader_settings", R.string.reader_settings, R.drawable.ic_read),
    SETTINGS("settings", R.string.settings, R.drawable.ic_settings),
}

/** The shortcuts to show: every one except those whose key is in [hidden]. */
internal fun visibleHomeQuickActions(hidden: Set<String>): List<HomeQuickActionId> =
    HomeQuickActionId.entries.filter { it.key !in hidden }

/** [hidden] after turning [action] on or off; the other keys, including unknown ones, are kept. */
internal fun toggleHomeQuickAction(hidden: Set<String>, action: HomeQuickActionId, visible: Boolean): Set<String> =
    if (visible) hidden - action.key else hidden + action.key
