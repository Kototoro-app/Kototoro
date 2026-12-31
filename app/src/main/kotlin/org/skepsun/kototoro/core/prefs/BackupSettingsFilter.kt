package org.skepsun.kototoro.core.prefs

import org.skepsun.kototoro.list.ui.ListDisplaySection
import org.skepsun.kototoro.tracking.discovery.domain.AndroidTrackerTitles

/** Keys that never leave the device in a backup; restore keeps their local values instead of wiping them. */
object BackupSettingsFilter {

    private const val KEY_PURE_SEED_COLOR = "pure_seed_color"
    private const val KEY_PURE_COVER_ADAPTIVE_TINT = "pure_cover_adaptive_tint"

    private val EXCLUDED_KEYS = setOf(
        AppSettings.KEY_APP_PASSWORD,
        AppSettings.KEY_PROXY_PASSWORD,
        AppSettings.KEY_PROXY_LOGIN,
        AppSettings.KEY_INCOGNITO_MODE,
        // A webhook URL is a secret: anyone holding it can post to the user's channel. It never
        // leaves the device in a backup, and a restore keeps the local value instead of taking one.
        AppSettings.KEY_TRACKER_WEBHOOK_URL,
        AppSettings.KEY_TRACKER_WEBHOOK_LAST_SENT,
    )

    // JSON has no Int/Long distinction. These restorable settings must keep Long storage
    // even when their value is 0, a sentinel, or a small database ID.
    internal val longKeys: Set<String> = setOf(
        AppSettings.KEY_DEFAULT_FAVOURITE_CATEGORY,
        AppSettings.KEY_ACTIVE_SOURCE_PRESET_ID,
        AppSettings.KEY_SEARCH_SCOPE_LANGUAGE_PRESET_ID,
        AppSettings.KEY_SUGGESTIONS_ROTATION_SEED,
        AppSettings.KEY_SUGGESTIONS_GENERATED_AT,
        AppSettings.KEY_BACKUP_WEBDAV_LAST_SEEN_LEGACY_CREATED_AT,
    )

    /**
     * Allowlist of user-editable preferences that Kototoro Pure permits on backup restore.
     * Locked appearance, glass, navigation, spaces, AI/OCR, super-resolution, community,
     * video/novel, proxy/DoH, and tap-grid keys are intentionally excluded so restoring a
     * Standard backup cannot poison Pure's locked configuration; a restore leaves their local values
     * alone, see [AppSettings.upsertAll]. A movie-poster layout that comes
     * along is mapped when it is read, see [ListModePolicy.normalize].
     *
     * [AppSettings.KEY_CHAPTERS_CLEAR_AUTO] is editable in Pure but stays with the device: it deletes
     * downloaded read chapters on start, so a backup of another device (the automatic restore asks
     * nothing) could remove downloads that were kept here on purpose.
     */
    private val PURE_RESTORABLE_KEYS = setOf(
        // Appearance (editable in Pure)
        AppSettings.KEY_THEME,
        AppSettings.KEY_THEME_AMOLED,
        KEY_PURE_SEED_COLOR,
        KEY_PURE_COVER_ADAPTIVE_TINT,
        AppSettings.KEY_PURE_BROWSE_HOME_CHOICE,
        AppSettings.KEY_MAIN_FAB,
        // Display options of each page: layout, grid size and extra card info
        AppSettings.KEY_GRID_SIZE,
        *ListDisplaySection.entries.map(AppSettings::listModeKeyOf).toTypedArray(),
        *ListDisplaySection.entries.map(AppSettings::gridSizeKeyOf).toTypedArray(),
        AppSettings.KEY_SHOW_EXTRA_INFO_ON_CARDS,
        *ListDisplaySection.entries.map(AppSettings::extraInfoKeyOf).toTypedArray(),
        AppSettings.KEY_SOURCE_HEALTH_BANNER,
        AppSettings.KEY_EXPLORE_SOURCE_ROWS,
        // Locale & language filters
        AppSettings.KEY_APP_LOCALE,
        AppSettings.KEY_CONTENT_LANGUAGES,
        AppSettings.KEY_EXTENSION_LANGUAGES,
        AppSettings.KEY_STRICT_EXTENSION_LANGUAGE_FILTER,
        // Manga reader preferences (direction, mode, controls, preloading)
        AppSettings.KEY_READER_MODE,
        AppSettings.KEY_READER_CONTINUOUS_HORIZONTAL_REVERSED,
        AppSettings.KEY_READER_CONTROL_LTR,
        AppSettings.KEY_READER_NAVIGATION_INVERTED,
        AppSettings.KEY_READER_SCREEN_ON,
        AppSettings.KEY_READER_VOLUME_BUTTONS,
        AppSettings.KEY_READER_ORIENTATION,
        AppSettings.KEY_READER_DOUBLE_PAGES,
        AppSettings.KEY_READER_DOUBLE_FOLDABLE,
        AppSettings.KEY_READER_DOUBLE_COVER_PAGE,
        AppSettings.KEY_READER_SMART_ZOOM,
        AppSettings.KEY_READER_SPLIT_PAGES,
        AppSettings.KEY_READER_CROP,
        AppSettings.KEY_ZOOM_MODE,
        AppSettings.KEY_READER_PAN_BEFORE_TURN,
        AppSettings.KEY_READER_FULLSCREEN,
        AppSettings.KEY_READER_ANIMATION,
        AppSettings.KEY_PAGES_PRELOAD,
        AppSettings.KEY_READER_PREFETCH_LIMIT,
        AppSettings.KEY_PREFETCH_CONTENT,
        AppSettings.KEY_WEBTOON_GAPS,
        AppSettings.KEY_WEBTOON_ZOOM,
        AppSettings.KEY_WEBTOON_ZOOM_OUT,
        AppSettings.KEY_WEBTOON_LOCK_MIN_ZOOM,
        AppSettings.KEY_WEBTOON_PULL_GESTURE,
        AppSettings.KEY_WEBTOON_VOLUME_KEY_SCROLL_DISTANCE,
        AppSettings.KEY_AUTO_MARK_COMPLETED,
        AppSettings.KEY_READER_CHAPTER_TOAST,
        AppSettings.KEY_READER_CHAPTER_BREAK,
        AppSettings.KEY_READER_OPTIMIZE,
        AppSettings.KEY_READER_REDUCE_PRELOAD,
        AppSettings.KEY_READING_TIME,
        AppSettings.KEY_STATS_ENABLED,
        // Downloads & local manga directories
        AppSettings.KEY_DOWNLOADS_METERED_NETWORK,
        AppSettings.KEY_DOWNLOADS_FORMAT,
        AppSettings.KEY_DOWNLOADS_THREADS,
        AppSettings.KEY_DOWNLOADS_MAX_ACTIVE_SERIES,
        AppSettings.KEY_DOWNLOADS_REQUEST_DELAY,
        AppSettings.KEY_DOWNLOADS_RETRY_COUNT,
        AppSettings.KEY_DOWNLOADS_RETRY_DELAY,
        AppSettings.KEY_LOCAL_STORAGE,
        AppSettings.KEY_LOCAL_STORAGE_URI,
        AppSettings.KEY_LOCAL_MANGA_DIRS,
        AppSettings.KEY_LOCAL_MANGA_DIR_URIS,
        AppSettings.KEY_PAGES_SAVE_DIR,
        AppSettings.KEY_PAGES_SAVE_ASK,
        AppSettings.KEY_PAGES_SAVE_PER_MANGA_FOLDER,
        AppSettings.KEY_PAGES_SAVE_MANGA_TITLE_LENGTH,
        // Library update tracker & manga tracking accounts
        AppSettings.KEY_TRACKER_ENABLED,
        AppSettings.KEY_TRACKER_WIFI_ONLY,
        AppSettings.KEY_TRACKER_FREQUENCY,
        AppSettings.KEY_TRACK_SOURCES,
        AppSettings.KEY_TRACKER_NOTIFICATIONS,
        AppSettings.KEY_TRACKER_NO_NSFW,
        AppSettings.KEY_TRACKER_SKIP_COMPLETED,
        AppSettings.KEY_TRACKER_SKIP_NOT_STARTED,
        AppSettings.KEY_TRACKER_SKIP_UNREAD,
        AppSettings.KEY_TRACKER_MARK_DUPLICATES_READ,
        AppSettings.KEY_TRACKER_DOWNLOAD,
        AppSettings.KEY_TRACKER_TWO_WAY_PROGRESS,
        AppSettings.KEY_AUTO_TRACKING_SUGGESTIONS,
        AppSettings.KEY_AUTO_TRACKING_IMAGE_COLLECTIONS,
        AppSettings.KEY_ENABLED_TRACKING_SOURCES,
        AppSettings.KEY_HIDDEN_TRACKING_SOURCES,
        AppSettings.KEY_PREFERRED_TRACKING_SITE,
        AndroidTrackerTitles.KEY_TITLE_LANGUAGE,
        AppSettings.KEY_NOTIFICATIONS_SOUND,
        AppSettings.KEY_NOTIFICATIONS_VIBRATE,
        AppSettings.KEY_NOTIFICATIONS_LIGHT,
        // NSFW / adult & tag filtering
        AppSettings.KEY_DISABLE_NSFW,
        AppSettings.KEY_INCOGNITO_NSFW,
        AppSettings.KEY_HISTORY_EXCLUDE_NSFW,
        AppSettings.KEY_FAVOURITES_EXCLUDE_NSFW,
        AppSettings.KEY_FEED_EXCLUDE_NSFW,
        AppSettings.KEY_BOOKMARKS_EXCLUDE_NSFW,
        AppSettings.KEY_SOURCE_NSFW_OVERRIDES,
        AppSettings.KEY_SOURCE_SFW_OVERRIDES,
        AppSettings.KEY_GLOBAL_TAG_BLACKLIST,
        // Privacy & security (app_password itself stays excluded as device-local)
        AppSettings.KEY_APP_PASSWORD_NUMERIC,
        AppSettings.KEY_PROTECT_APP_BIOMETRIC,
        AppSettings.KEY_SCREENSHOTS_POLICY,
        // Library, history, chapters & JAR/Mihon source preferences
        AppSettings.KEY_HISTORY_GROUPING,
        AppSettings.KEY_UPDATED_GROUPING,
        AppSettings.KEY_HISTORY_ORDER,
        AppSettings.KEY_FAVORITES_ORDER,
        AppSettings.KEY_LOCAL_LIST_ORDER,
        AppSettings.KEY_ALL_FAVOURITES_VISIBLE,
        AppSettings.KEY_DEFAULT_FAVOURITE_CATEGORY,
        AppSettings.KEY_REVERSE_CHAPTERS,
        AppSettings.KEY_HIDE_READ_CHAPTERS,
        AppSettings.KEY_KEEP_READ_CHAPTERS_DIMMED,
        AppSettings.KEY_MERGE_REPEATED_CHAPTERS,
        AppSettings.KEY_GRID_VIEW_CHAPTERS,
        AppSettings.KEY_CHAPTER_DOWNLOAD_BUTTON,
        AppSettings.KEY_CHAPTER_THUMBNAILS,
        // Details page: grid sizes, page thumbnails and the tab opened last
        AppSettings.KEY_GRID_SIZE_CHAPTERS,
        AppSettings.KEY_GRID_SIZE_PAGES,
        AppSettings.KEY_PAGE_THUMBNAIL_ASPECT_RATIO,
        AppSettings.KEY_PAGE_THUMBNAILS_FIT_PREVIEW,
        AppSettings.KEY_DETAILS_LAST_TAB,
        AppSettings.KEY_SOURCES_ORDER,
        AppSettings.KEY_SOURCES_ENABLED_ALL,
        AppSettings.KEY_EXTENSION_INSTALL_POLICIES,
        AppSettings.KEY_SIDELOAD_SYSTEM_APK_UPDATES,
        AppSettings.KEY_JAR_PRIORITY_ORDER,
        // Periodic backup settings
        AppSettings.KEY_BACKUP_PERIODICAL_FREQUENCY,
        AppSettings.KEY_BACKUP_PERIODICAL_TRIM,
        AppSettings.KEY_BACKUP_PERIODICAL_COUNT,
        AppSettings.KEY_BACKUP_PERIODICAL_OUTPUT,
        // App updates
        AppSettings.KEY_UPDATES_UNSTABLE,
    )

    fun isBackupableKey(key: String): Boolean =
        key !in EXCLUDED_KEYS && key !in AppSettings.DEVICE_LOCAL_KEYS

    fun isRestorableKey(key: String, isPure: Boolean): Boolean {
        if (!isBackupableKey(key)) return false
        if (!isPure) return true
        return key in PURE_RESTORABLE_KEYS
    }
}
