package org.skepsun.kototoro.settings

import android.content.Context
import androidx.annotation.StringRes
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.settings.search.SettingsItem

/** The groups of the Pure settings page, in display order. */
internal enum class PureSettingsGroup(@StringRes val titleRes: Int) {
    SOURCES(R.string.pure_settings_group_sources),
    APPEARANCE(R.string.pure_settings_group_appearance),
    READING(R.string.pure_settings_group_reading_downloads),
    DATA(R.string.pure_settings_group_data_tracking),
    PRIVACY(R.string.pure_settings_group_privacy_about),
}

/**
 * The rows of the Pure settings page, shared by the page and the settings search so that neither misses one.
 *
 * A row edited on the page itself is found under [SettingsDestination.Root]; one that only opens a page leads there.
 */
internal enum class PureSettingsRow(
    /** Identifies the row for the search; a preference key where the row edits just that one. */
    val key: String,
    @StringRes val titleRes: Int,
    val group: PureSettingsGroup,
    val destination: SettingsDestination = SettingsDestination.Root,
    /** What the full app calls the setting, where the wording differs. */
    @StringRes val aliasRes: Int? = null,
) {
    EXTENSIONS(
        "pure_extensions",
        R.string.pure_settings_extensions_title,
        PureSettingsGroup.SOURCES,
        SettingsDestination.UnifiedSources(),
    ),
    SHOW_NSFW(AppSettings.KEY_DISABLE_NSFW, R.string.pure_settings_show_nsfw_title, PureSettingsGroup.SOURCES),
    THEME(
        AppSettings.KEY_THEME,
        R.string.pure_settings_theme_mode_title,
        PureSettingsGroup.APPEARANCE,
        aliasRes = R.string.appearance_mode,
    ),
    PALETTE(AppSettings.KEY_PURE_SEED_COLOR, R.string.pure_settings_color_palette_title, PureSettingsGroup.APPEARANCE),
    AMOLED(
        AppSettings.KEY_THEME_AMOLED,
        R.string.pure_settings_amoled_title,
        PureSettingsGroup.APPEARANCE,
        aliasRes = R.string.black_dark_theme,
    ),
    COVER_TINT(
        AppSettings.KEY_PURE_COVER_ADAPTIVE_TINT,
        R.string.pure_settings_cover_tint_title,
        PureSettingsGroup.APPEARANCE,
    ),
    CONTINUE_BUTTON(AppSettings.KEY_MAIN_FAB, R.string.main_screen_fab, PureSettingsGroup.APPEARANCE),
    LANGUAGE(AppSettings.KEY_APP_LOCALE, R.string.language, PureSettingsGroup.APPEARANCE),
    READING_MODE(
        AppSettings.KEY_READER_MODE,
        R.string.pure_settings_reading_mode_title,
        PureSettingsGroup.READING,
        aliasRes = R.string.default_mode,
    ),
    DOUBLE_PAGE(
        AppSettings.KEY_READER_DOUBLE_PAGES,
        R.string.pure_settings_double_page_title,
        PureSettingsGroup.READING,
    ),
    SMART_ZOOM(AppSettings.KEY_READER_SMART_ZOOM, R.string.reader_smart_zoom, PureSettingsGroup.READING),
    KEEP_SCREEN_ON(AppSettings.KEY_READER_SCREEN_ON, R.string.keep_screen_on, PureSettingsGroup.READING),
    VOLUME_BUTTONS(
        AppSettings.KEY_READER_VOLUME_BUTTONS,
        R.string.switch_pages_volume_buttons,
        PureSettingsGroup.READING,
    ),
    BACKGROUND_UPDATES(
        AppSettings.KEY_TRACKER_ENABLED,
        R.string.pure_settings_background_updates_title,
        PureSettingsGroup.READING,
        aliasRes = R.string.check_new_chapters_title,
    ),
    WIFI_ONLY_DOWNLOADS(
        "pure_wifi_only_downloads",
        R.string.pure_settings_wifi_only_download_title,
        PureSettingsGroup.READING,
    ),
    DOWNLOADS(
        "pure_downloads",
        R.string.pure_settings_download_location_title,
        PureSettingsGroup.READING,
        SettingsDestination.DownloadsSettings,
    ),
    LOCAL_BACKUP(
        "pure_local_backup",
        R.string.pure_settings_local_backup_title,
        PureSettingsGroup.DATA,
        SettingsDestination.BackupsSettings,
    ),
    CLOUD_SYNC(
        "pure_cloud_sync",
        R.string.pure_settings_cloud_sync_title,
        PureSettingsGroup.DATA,
        SettingsDestination.SyncSettings,
    ),
    TRACKING_ACCOUNTS(
        "pure_tracking_accounts",
        R.string.pure_settings_tracking_accounts_title,
        PureSettingsGroup.DATA,
        SettingsDestination.UsersSettings,
    ),
    CLEAR_CACHE(
        "pure_clear_cache",
        R.string.pure_settings_clear_cache_title,
        PureSettingsGroup.DATA,
        SettingsDestination.DataCleanupSettings,
    ),
    APP_LOCK("pure_app_lock", R.string.protect_application, PureSettingsGroup.PRIVACY),
    SCREENSHOTS(AppSettings.KEY_SCREENSHOTS_POLICY, R.string.screenshots_policy, PureSettingsGroup.PRIVACY),
    ABOUT(
        "pure_about",
        R.string.pure_settings_about_title,
        PureSettingsGroup.PRIVACY,
        SettingsDestination.AboutSettings,
    ),
    ;

    companion object {

        fun searchItems(context: Context): List<SettingsItem> = entries.map { row ->
            SettingsItem(
                key = row.key,
                title = context.getString(row.titleRes),
                breadcrumbs = listOf(context.getString(row.group.titleRes)),
                destination = row.destination,
                aliases = listOfNotNull(row.aliasRes?.let(context::getString)),
                // The keys of rows that open another page mean nothing there.
                locatesRow = row.destination == SettingsDestination.Root,
            )
        }
    }
}
