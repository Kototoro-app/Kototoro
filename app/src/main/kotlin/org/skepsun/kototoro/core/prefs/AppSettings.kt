package org.skepsun.kototoro.core.prefs

import android.content.Context
import android.content.SharedPreferences
import android.app.ActivityManager
import android.content.pm.ActivityInfo
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.annotation.FloatRange
import androidx.appcompat.app.AppCompatDelegate
import androidx.collection.ArraySet
import androidx.core.content.edit
import org.skepsun.kototoro.list.domain.VIDEO_WATCHED_THRESHOLD_DEFAULT
import org.skepsun.kototoro.list.domain.VIDEO_WATCHED_THRESHOLD_RANGE
import org.skepsun.kototoro.core.download.DownloadPolicy
import androidx.core.os.LocaleListCompat
import androidx.documentfile.provider.DocumentFile
import androidx.preference.PreferenceManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.serialization.json.Json
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.ui.theme.PureSeedPalette
import org.skepsun.kototoro.reader.translate.data.OfflineTranslationModel
import org.skepsun.kototoro.reader.translate.data.OnnxModelSource
import org.skepsun.kototoro.core.image.AvifAnimationDeviceProfile
import org.skepsun.kototoro.core.image.AvifAnimationPolicy
import org.skepsun.kototoro.core.extensions.DEFAULT_JAR_PRIORITY_ORDER_VALUE
import org.skepsun.kototoro.core.extensions.SourceNsfwOverrideSet
import org.skepsun.kototoro.core.github.AppUpdateSource
import org.skepsun.kototoro.core.model.SourceNsfwOverrides
import org.skepsun.kototoro.core.ui.preview.TabletPreviewCardStyle
import org.skepsun.kototoro.reader.core.ZoomMode
import org.skepsun.kototoro.reader.translate.domain.GeminiModels
import org.skepsun.kototoro.reader.translate.domain.ReaderOcrLanguageGroup
import org.skepsun.kototoro.reader.translate.domain.RemoteTranslationConsentPolicy
import org.skepsun.kototoro.core.network.DoHProvider
import org.skepsun.kototoro.core.ui.glass.GlassTuning
import org.skepsun.kototoro.core.ui.glass.GlassTuningScope
import org.skepsun.kototoro.explore.data.SourcesSortOrder
import org.skepsun.kototoro.sourcescore.SourceScoreKeyStore
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreUploadKeyState
import org.skepsun.kototoro.sourcescore.domain.SourceScoreDays
import org.skepsun.kototoro.sourcescore.domain.SourceScoreRegion
import org.skepsun.kototoro.sourcescore.domain.SourceScoreUploadState
import org.skepsun.kototoro.list.domain.ListSortOrder
import org.skepsun.kototoro.list.ui.ListDisplaySection
import org.skepsun.kototoro.core.prefs.VideoSuperResolutionMode
import org.skepsun.kototoro.explore.ui.model.BrowseGroupTab
import org.skepsun.kototoro.explore.ui.model.SourceTag
import org.skepsun.kototoro.extensions.install.ExtensionInstallPolicy
import org.skepsun.kototoro.extensions.install.decodeExtensionInstallPolicies
import org.skepsun.kototoro.extensions.install.encodeExtensionInstallPolicies
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.SortOrder
import org.skepsun.kototoro.parsers.util.find
import org.skepsun.kototoro.parsers.util.mapNotNullToSet
import org.skepsun.kototoro.parsers.util.mapToSet
import org.skepsun.kototoro.parsers.util.nullIfEmpty
import org.skepsun.kototoro.core.util.ext.connectivityManager
import org.skepsun.kototoro.core.util.ext.activityManager
import org.skepsun.kototoro.core.util.ext.getEnumValue
import org.skepsun.kototoro.core.util.ext.getSafeFloat
import org.skepsun.kototoro.core.util.ext.getSafeLong
import org.skepsun.kototoro.core.util.ext.getSafeInt
import org.skepsun.kototoro.core.util.ext.observeChanges
import org.skepsun.kototoro.core.util.ext.putAll
import org.skepsun.kototoro.core.util.ext.putEnumValue
import org.skepsun.kototoro.core.util.ext.takeIfReadable
import org.skepsun.kototoro.core.util.ext.toUriOrNull
import org.skepsun.kototoro.reader.domain.ReaderColorFilter
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import java.io.File
import java.net.Proxy
import java.util.EnumSet
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import org.skepsun.kototoro.list.ui.compose.GridSizeRange
import org.skepsun.kototoro.core.ui.chapters.ChapterGridSizeRange

private const val PAGE_THUMBNAIL_ASPECT_RATIO_DEFAULT = 0.7f
private const val PAGE_THUMBNAIL_ASPECT_RATIO_MIN = 0.35f
private const val PAGE_THUMBNAIL_ASPECT_RATIO_MAX = 1f

enum class AppFontPreset {
    SYSTEM,
    ROBOTO,
    ROBOTO_FLEX,
    GOOGLE_SANS,
    NOTO_SANS,
    INTER,
    ALIMAMA_FANG_YUAN_TI_VF,
    SARASA_GOTHIC,
    LXGW_WENKAI,
    NOTO_SANS_CJK_SC,
    SOURCE_HAN_SERIF_SC,
    GEN_RYU_MIN_TW_S2T,
    KAI_GEN_GOTHIC_TW_S2T,
}

enum class SpaceSwitcherPosition {
    TOP_LEFT,
    TOP_RIGHT,
    CENTER_LEFT,
    CENTER_RIGHT,
}

enum class HomeHeroStyle {
    AUTO,
    CLASSIC,
    CINEMATIC,
    EDITORIAL,
    GALLERY,
    TEXT_QUOTE,
    MINIMAL,
    POSTER_FOCUS,
    MIXED,
}

enum class HomeHeroMode {
    AUTO,
    FIXED,
    MIXED,
}

enum class HomeHeroBackground {
    BLURRED_ARTWORK,
    TONAL,
    IMMERSIVE_ARTWORK,
    COVER_SPLIT,
    PLAIN,
}

enum class HomeHeroContentLayout {
    STANDARD,
    EDITORIAL,
    TEXT_QUOTE,
    MINIMAL_PROGRESS,
    DETAILS,
}

/**
 * Which scene motion the details destination uses when it is pushed over a
 * content list. HERO_EXPAND is the nav3 motion-system default (cover hero +
 * backdrop + Z/depth); LEGACY_SLIDE keeps the pre-motion-system full-width
 * horizontal page turn (the cover hero still rides along).
 */
enum class ListToDetailsTransition {
    HERO_EXPAND,
    LEGACY_SLIDE,
}

private fun HomeHeroStyle.legacyMode(): HomeHeroMode = when (this) {
    HomeHeroStyle.AUTO -> HomeHeroMode.AUTO
    HomeHeroStyle.MIXED -> HomeHeroMode.MIXED
    else -> HomeHeroMode.FIXED
}

private fun HomeHeroStyle.legacyBackground(): HomeHeroBackground = when (this) {
    HomeHeroStyle.CLASSIC -> HomeHeroBackground.BLURRED_ARTWORK
    HomeHeroStyle.GALLERY -> HomeHeroBackground.IMMERSIVE_ARTWORK
    HomeHeroStyle.POSTER_FOCUS -> HomeHeroBackground.COVER_SPLIT
    HomeHeroStyle.EDITORIAL,
    HomeHeroStyle.TEXT_QUOTE,
    HomeHeroStyle.MINIMAL -> HomeHeroBackground.PLAIN
    HomeHeroStyle.AUTO,
    HomeHeroStyle.CINEMATIC,
    HomeHeroStyle.MIXED -> HomeHeroBackground.TONAL
}

private fun HomeHeroStyle.legacyLayout(): HomeHeroContentLayout = when (this) {
    HomeHeroStyle.EDITORIAL -> HomeHeroContentLayout.EDITORIAL
    HomeHeroStyle.TEXT_QUOTE -> HomeHeroContentLayout.TEXT_QUOTE
    HomeHeroStyle.MINIMAL -> HomeHeroContentLayout.MINIMAL_PROGRESS
    HomeHeroStyle.POSTER_FOCUS -> HomeHeroContentLayout.DETAILS
    HomeHeroStyle.AUTO,
    HomeHeroStyle.CLASSIC,
    HomeHeroStyle.CINEMATIC,
    HomeHeroStyle.GALLERY,
    HomeHeroStyle.MIXED -> HomeHeroContentLayout.STANDARD
}

@Singleton
class AppSettings @Inject constructor(@ApplicationContext private val context: Context) {

    val prefs = PreferenceManager.getDefaultSharedPreferences(context)

    private val localKeyChanges = MutableSharedFlow<String?>(extraBufferCapacity = 64)
    private val localListeners =
        java.util.concurrent.CopyOnWriteArraySet<SharedPreferences.OnSharedPreferenceChangeListener>()
    private var uploadLocalChangeListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var sourceScoreLocalChangeListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    /**
     * Upload consent, start day and withdrawal state never leave this device. Keeping them in their own file lets
     * Android's full/cloud/device-transfer backup rules exclude them explicitly, like the sealed key file.
     */
    private val uploadPrefs by lazy {
        context.getSharedPreferences(PREFS_SOURCE_SCORE_UPLOAD_LOCAL, Context.MODE_PRIVATE).also { localPrefs ->
            val listener = localChangeForwarder(localPrefs, UPLOAD_LOCAL_KEYS)
            uploadLocalChangeListener = listener
            localPrefs.registerOnSharedPreferenceChangeListener(listener)
        }
    }

    /**
     * Score download/adult consent, region and sync state belong to this device only. Keeping them in their own
     * file lets Android's full/cloud/device-transfer backup rules exclude them explicitly, like [uploadPrefs].
     */
    private val sourceScoreLocalPrefs by lazy {
        context.getSharedPreferences(PREFS_SOURCE_SCORE_LOCAL, Context.MODE_PRIVATE).also { localPrefs ->
            val listener = localChangeForwarder(localPrefs, SOURCE_SCORE_LOCAL_KEYS)
            sourceScoreLocalChangeListener = listener
            localPrefs.registerOnSharedPreferenceChangeListener(listener)
        }
    }

    private fun localChangeForwarder(
        source: SharedPreferences,
        allowedKeys: Set<String>,
    ): SharedPreferences.OnSharedPreferenceChangeListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key != null && key in allowedKeys) {
                localKeyChanges.tryEmit(key)
                localListeners.forEach { listener -> listener.onSharedPreferenceChanged(source, key) }
            }
        }

    /**
     * Per-source sort order stored in the same file as [SourceSettings]. Repositories that are not
     * backed by a JAR parser keep `defaultSortOrder` in memory only, so the filter UI persists it here.
     */
    fun getSourceSortOrder(source: ContentSource): SortOrder? =
        SourceSettings(context, source).defaultSortOrder

    fun setSourceSortOrder(source: ContentSource, order: SortOrder) {
        SourceSettings(context, source).defaultSortOrder = order
    }
    private val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val mangaListBadgesDefault = ArraySet(context.resources.getStringArray(R.array.values_list_badges))

    init {
        org.skepsun.kototoro.tracking.discovery.domain.AndroidTrackerTitles.initialize(prefs)
        clearDeprecatedAllSourcesEnabledFlag()
        migrateLegacyAppearancePreferences()
        migrateRetiredGeminiModels()
        migrateLegacySourceScoreUploadPrefs()
        SourceNsfwOverrides.update(sourceNsfwOverrides, sourceSfwOverrides)
    }

    private fun migrateLegacyAppearancePreferences() {
        val legacyStyle = prefs.getEnumValue(KEY_BACKGROUND_STYLE, BackgroundStyle.DEFAULT)
        val shouldMigrateLayeredSurface = legacyStyle.usesLayeredNavigationSurface &&
            !prefs.contains(KEY_NAV_LAYERED_SURFACE)
        if (legacyStyle == legacyStyle.normalized() && !shouldMigrateLayeredSurface) return
        prefs.edit {
            putEnumValue(KEY_BACKGROUND_STYLE, legacyStyle.normalized())
            if (shouldMigrateLayeredSurface) {
                putBoolean(KEY_NAV_LAYERED_SURFACE, true)
            }
        }
    }

    /** Selecting the Gemini preset stores its model name, so a new default alone would not reach existing users. */
    private fun migrateRetiredGeminiModels() {
        val replacement = prefs.getString(KEY_READER_TRANSLATION_API_MODEL, null)?.let(GeminiModels::replacementFor) ?: return
        if (readerTranslationApiProviderPreset == "GEMINI" ||
            GeminiModels.isOfficialEndpoint(readerTranslationApiEndpoint)
        ) {
            prefs.edit { putString(KEY_READER_TRANSLATION_API_MODEL, replacement) }
        }
    }

    /**
     * One-time migration of the pre-2.1 navigation indicator flags.
     *
     * 2.0.0 shipped the expressive pill on by default for the iOS/expressive
     * styles; 2.0.1 introduced the full-width capsule indicator (on by default
     * for iOS) but kept reading the old pill flag, so users who had the pill
     * carried over ended up with both enabled at once even though they are
     * mutually exclusive. We fold them into a single [NavIndicatorStyle] plus
     * an independent full-width toggle, preserving whatever was effectively on
     * screen:
     *
     *  - full-width enabled explicitly, or via the 2.0.1 iOS default that the
     *    carried-over pill flag collided with -> LABELS_BELOW + full width on
     *  - pill only (no full-width default) -> LABELS_RIGHT
     *  - neither stored -> LABELS_BELOW, full width off (what existing users saw)
     *
     * Fresh installs never reach this migration: [applyFreshInstallDefaults]
     * stores the style and full width on before the first read.
     */
    private fun migrateLegacyNavIndicatorStyle() {
        val storedPill = prefs.getBoolean(KEY_NAV_EXPRESSIVE_PILL, false)
        val hasPill = prefs.contains(KEY_NAV_EXPRESSIVE_PILL)
        val storedFullWidth = prefs.getBoolean(KEY_NAV_INDICATOR_FULL_WIDTH, false)
        // 2.0.1 defaulted the full-width indicator on for the iOS style even
        // when the key was absent; a persisted pill plus an absent full-width
        // key is exactly the carry-over that produced the both-on conflict.
        val pillCarryOverCollision = hasPill && storedPill &&
            !prefs.contains(KEY_NAV_INDICATOR_FULL_WIDTH) &&
            interfaceStyle == InterfaceStyle.IOS
        val effectiveFullWidth = storedFullWidth || pillCarryOverCollision
        prefs.edit {
            putEnumValue(
                KEY_NAV_INDICATOR_STYLE,
                when {
                    effectiveFullWidth -> NavIndicatorStyle.LABELS_BELOW
                    storedPill -> NavIndicatorStyle.LABELS_RIGHT
                    else -> NavIndicatorStyle.LABELS_BELOW
                },
            )
            putBoolean(KEY_NAV_FULL_WIDTH, effectiveFullWidth)
        }
    }

    var hasSeenPluginWelcome: Boolean
        get() = prefs.getBoolean("has_seen_plugin_welcome", false)
        set(value) = prefs.edit { putBoolean("has_seen_plugin_welcome", value) }

    var listMode: ListMode
        get() = listModeOf(null)
        set(value) = prefs.edit { putEnumValue(KEY_LIST_MODE, value) }

    var browseListMode: ListMode
        get() = listModeOf(ListDisplaySection.BROWSE)
        set(value) = prefs.edit { putEnumValue(KEY_LIST_MODE_BROWSE, value) }

    var homeListMode: ListMode
        get() = prefs.getEnumValue(KEY_LIST_MODE_HOME, ListMode.DETAILED_LIST)
        set(value) = prefs.edit { putEnumValue(KEY_LIST_MODE_HOME, value) }

    // Per-section display styles for the home rails. Defaults mirror the
    // reference home design: compact grid for history, list for updates and
    // grid for recommendations. Until the user overrides a section's grid size
    // it follows the global grid size.
    var homeSectionListModeHistory: ListMode
        get() = prefs.getEnumValue(KEY_HOME_SECTION_LIST_MODE_HISTORY, ListMode.COMPACT_GRID)
        set(value) = prefs.edit { putEnumValue(KEY_HOME_SECTION_LIST_MODE_HISTORY, value) }

    var homeSectionListModeUpdates: ListMode
        get() = prefs.getEnumValue(KEY_HOME_SECTION_LIST_MODE_UPDATES, ListMode.LIST)
        set(value) = prefs.edit { putEnumValue(KEY_HOME_SECTION_LIST_MODE_UPDATES, value) }

    var homeSectionListModeRecommendations: ListMode
        get() = prefs.getEnumValue(KEY_HOME_SECTION_LIST_MODE_RECOMMENDATIONS, ListMode.GRID)
        set(value) = prefs.edit { putEnumValue(KEY_HOME_SECTION_LIST_MODE_RECOMMENDATIONS, value) }

    var homeSectionGridSizeHistory: Int
        get() = prefs.getSafeInt(KEY_HOME_SECTION_GRID_SIZE_HISTORY, gridSize).coerceIn(GridSizeRange)
        set(value) = prefs.edit { putInt(KEY_HOME_SECTION_GRID_SIZE_HISTORY, value.coerceIn(GridSizeRange)) }

    var homeSectionGridSizeUpdates: Int
        get() = prefs.getSafeInt(KEY_HOME_SECTION_GRID_SIZE_UPDATES, gridSize).coerceIn(GridSizeRange)
        set(value) = prefs.edit { putInt(KEY_HOME_SECTION_GRID_SIZE_UPDATES, value.coerceIn(GridSizeRange)) }

    var homeSectionGridSizeRecommendations: Int
        get() = prefs.getSafeInt(KEY_HOME_SECTION_GRID_SIZE_RECOMMENDATIONS, gridSize).coerceIn(GridSizeRange)
        set(value) = prefs.edit { putInt(KEY_HOME_SECTION_GRID_SIZE_RECOMMENDATIONS, value.coerceIn(GridSizeRange)) }

    /**
     * Keys of the Home quick access shortcuts the user hid (`HomeQuickActionId.key`). Empty by default, so every
     * shortcut shows; an unknown key is ignored.
     */
    var homeShowRecentSearches: Boolean
        get() = prefs.getBoolean(KEY_HOME_SHOW_RECENT_SEARCHES, true)
        set(value) = prefs.edit { putBoolean(KEY_HOME_SHOW_RECENT_SEARCHES, value) }

    var homeHiddenQuickActions: Set<String>
        get() = prefs.getStringSet(KEY_HOME_HIDDEN_QUICK_ACTIONS, emptySet()).orEmpty().toSet()
        set(value) = prefs.edit { putStringSet(KEY_HOME_HIDDEN_QUICK_ACTIONS, value) }

    /** Rows per list-mode rail page (1..3); only meaningful for LIST modes. */
    var homeSectionRailRowsHistory: Int
        get() = prefs.getSafeInt(KEY_HOME_SECTION_RAIL_ROWS_HISTORY, 2).coerceIn(1, 3)
        set(value) = prefs.edit { putInt(KEY_HOME_SECTION_RAIL_ROWS_HISTORY, value.coerceIn(1, 3)) }

    var homeSectionRailRowsUpdates: Int
        get() = prefs.getSafeInt(KEY_HOME_SECTION_RAIL_ROWS_UPDATES, 2).coerceIn(1, 3)
        set(value) = prefs.edit { putInt(KEY_HOME_SECTION_RAIL_ROWS_UPDATES, value.coerceIn(1, 3)) }

    var homeSectionRailRowsRecommendations: Int
        get() = prefs.getSafeInt(KEY_HOME_SECTION_RAIL_ROWS_RECOMMENDATIONS, 2).coerceIn(1, 3)
        set(value) = prefs.edit { putInt(KEY_HOME_SECTION_RAIL_ROWS_RECOMMENDATIONS, value.coerceIn(1, 3)) }

    var homeHeroStyle: HomeHeroStyle
        get() = prefs.getEnumValue(KEY_HOME_HERO_STYLE, HomeHeroStyle.CLASSIC)
        set(value) = prefs.edit { putEnumValue(KEY_HOME_HERO_STYLE, value) }

    var homeHeroMode: HomeHeroMode
        get() = prefs.getEnumValue(KEY_HOME_HERO_MODE, homeHeroStyle.legacyMode())
        set(value) = prefs.edit { putEnumValue(KEY_HOME_HERO_MODE, value) }

    var homeHeroBackground: HomeHeroBackground
        get() = prefs.getEnumValue(KEY_HOME_HERO_BACKGROUND, homeHeroStyle.legacyBackground())
        set(value) = prefs.edit { putEnumValue(KEY_HOME_HERO_BACKGROUND, value) }

    var homeHeroContentLayout: HomeHeroContentLayout
        get() = prefs.getEnumValue(KEY_HOME_HERO_CONTENT_LAYOUT, homeHeroStyle.legacyLayout())
        set(value) = prefs.edit { putEnumValue(KEY_HOME_HERO_CONTENT_LAYOUT, value) }

    var theme: Int
        get() = prefs.getString(KEY_THEME, null)?.toIntOrNull()
            ?: AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        set(value) = prefs.edit { putString(KEY_THEME, value.toString()) }

    var colorScheme: ColorScheme
        get() = prefs.getEnumValue(
            KEY_COLOR_THEME,
            if (interfaceStyle == InterfaceStyle.IOS) ColorScheme.IOS else ColorScheme.default,
        )
        set(value) = prefs.edit { putEnumValue(KEY_COLOR_THEME, value) }

    var isAmoledTheme: Boolean
        get() = prefs.getBoolean(KEY_THEME_AMOLED, false)
        set(value) = prefs.edit { putBoolean(KEY_THEME_AMOLED, value) }

    var pureSeedColorKey: String
        get() = prefs.getString(KEY_PURE_SEED_COLOR, null)
            ?.takeIf { it.isNotBlank() }
            ?: PureSeedPalette.Default.key
        set(value) = prefs.edit { putString(KEY_PURE_SEED_COLOR, value) }

    var isPureCoverAdaptiveTintEnabled: Boolean
        get() = prefs.getBoolean(KEY_PURE_COVER_ADAPTIVE_TINT, true)
        set(value) = prefs.edit { putBoolean(KEY_PURE_COVER_ADAPTIVE_TINT, value) }

    var pureBrowseHomeChoice: String
        get() = prefs.getString(KEY_PURE_BROWSE_HOME_CHOICE, "").orEmpty()
        set(value) = prefs.edit { putString(KEY_PURE_BROWSE_HOME_CHOICE, value) }

    var backgroundStyle: BackgroundStyle
        get() = if (EditionProfile.isPure) {
            BackgroundStyle.DEFAULT
        } else {
            prefs.getEnumValue(KEY_BACKGROUND_STYLE, BackgroundStyle.DEFAULT)
        }
        set(value) = prefs.edit { putEnumValue(KEY_BACKGROUND_STYLE, value) }

    var backgroundArtworkOpacity: Int
        get() = prefs.getSafeInt(KEY_BACKGROUND_ARTWORK_OPACITY, 100).coerceIn(0, 100)
        set(value) = prefs.edit { putInt(KEY_BACKGROUND_ARTWORK_OPACITY, value.coerceIn(0, 100)) }

    var backgroundArtworkOverlayStrength: Int
        get() = prefs.getSafeInt(KEY_BACKGROUND_ARTWORK_OVERLAY_STRENGTH, 100).coerceIn(0, 100)
        set(value) = prefs.edit { putInt(KEY_BACKGROUND_ARTWORK_OVERLAY_STRENGTH, value.coerceIn(0, 100)) }

    var backgroundArtworkBlur: Int
        get() = prefs.getSafeInt(KEY_BACKGROUND_ARTWORK_BLUR, 35).coerceIn(0, 100)
        set(value) = prefs.edit { putInt(KEY_BACKGROUND_ARTWORK_BLUR, value.coerceIn(0, 100)) }

    var backgroundArtworkSource: BackgroundArtworkSource
        get() = prefs.getEnumValue(KEY_BACKGROUND_ARTWORK_SOURCE, BackgroundArtworkSource.LAST_READ)
        set(value) = prefs.edit { putEnumValue(KEY_BACKGROUND_ARTWORK_SOURCE, value) }

    var backgroundArtworkUri: Uri?
        get() = prefs.getString(KEY_BACKGROUND_ARTWORK_URI, null)?.let(Uri::parse)
        set(value) = prefs.edit {
            if (value == null) {
                remove(KEY_BACKGROUND_ARTWORK_URI)
            } else {
                putString(KEY_BACKGROUND_ARTWORK_URI, value.toString())
            }
        }

    var tabletUiMode: TabletUiMode
        get() = prefs.getEnumValue(KEY_TABLET_UI_MODE, TabletUiMode.RELAXED)
        set(value) = prefs.edit { putEnumValue(KEY_TABLET_UI_MODE, value) }

    var uiPresentationMode: UiPresentationMode
        get() = prefs.getEnumValue(KEY_UI_PRESENTATION_MODE, UiPresentationMode.AUTO)
        set(value) = prefs.edit { putEnumValue(KEY_UI_PRESENTATION_MODE, value) }

    /** Short alias for callers that work with the presentation preference directly. */
    var presentationMode: UiPresentationMode
        get() = uiPresentationMode
        set(value) {
            uiPresentationMode = value
        }

    var mainNavItems: List<NavItem>
        get() {
            if (EditionProfile.isPure) {
                return pureMainNavItems
            }
            val rawStr = prefs.getString(KEY_NAV_MAIN, null)
            val legacyThreeItemDefault = MainNavigationRules.format(migratedLegacyThreeNavItems) { it.name }
            val isLegacyThreeItemMigrationPending = !prefs.getBoolean(
                KEY_NAV_MAIN_LEGACY_THREE_MIGRATED,
                false,
            )
            val items = when (rawStr) {
                null -> defaultMainNavItems
                legacyThreeItemDefault -> if (isLegacyThreeItemMigrationPending) {
                    defaultMainNavItems
                } else {
                    migratedLegacyThreeNavItems
                }
                else -> MainNavigationRules.parse(
                    raw = rawStr,
                    // 2.0.1 stored the local library tab as DOWNLOADS; DISCOVER and Pure-only tabs stay out of Standard.
                    resolve = { key -> if (key == "DOWNLOADS") NavItem.LOCAL else NavItem.entries.find(key) },
                    fallback = defaultMainNavItems,
                    excluded = listOf(NavItem.DISCOVER) + pureOnlyNavItems,
                )
            }
            return MainNavigationRules.limit(items).also { limitedItems ->
                val shouldPersistItems = limitedItems.size != items.size ||
                    rawStr == legacyThreeItemDefault && isLegacyThreeItemMigrationPending
                if (shouldPersistItems || isLegacyThreeItemMigrationPending) {
                    prefs.edit {
                        if (shouldPersistItems) {
                            putString(KEY_NAV_MAIN, MainNavigationRules.format(limitedItems) { it.name })
                        }
                        if (isLegacyThreeItemMigrationPending) {
                            putBoolean(KEY_NAV_MAIN_LEGACY_THREE_MIGRATED, true)
                        }
                    }
                }
            }
        }
        set(value) {
            prefs.edit {
                putString(KEY_NAV_MAIN, MainNavigationRules.format(MainNavigationRules.limit(value)) { it.name })
                putBoolean(KEY_NAV_MAIN_LEGACY_THREE_MIGRATED, true)
            }
        }

    var isNavLabelsVisible: Boolean
        get() = prefs.getBoolean(KEY_NAV_LABELS, true)
        set(value) = prefs.edit { putBoolean(KEY_NAV_LABELS, value) }

    /**
     * Keep the label of every navigation item visible (not only the selected
     * one). Only applies to the labels-below indicator arrangement; the
     * labels-right (pill) arrangement shows the label on the selected item.
     */
    var isNavLabelsAlwaysVisible: Boolean
        get() = prefs.getBoolean(KEY_NAV_LABELS_ALWAYS_VISIBLE, true)
        set(value) = prefs.edit { putBoolean(KEY_NAV_LABELS_ALWAYS_VISIBLE, value) }

    /**
     * Put the tablet's vertical navigation bar on the left edge. The bar follows the hardware edge like
     * iPhone Duo's, so it stays on the chosen physical side in right-to-left languages too.
     */
    var isTabletNavBarOnLeft: Boolean
        get() = prefs.getBoolean(KEY_TABLET_NAV_BAR_LEFT, false)
        set(value) = prefs.edit { putBoolean(KEY_TABLET_NAV_BAR_LEFT, value) }

    /** Show labels under the destinations of the tablet's vertical bar (symbol-only by default). */
    var isTabletNavLabelsVisible: Boolean
        get() = prefs.getBoolean(KEY_TABLET_NAV_LABELS, false)
        set(value) = prefs.edit { putBoolean(KEY_TABLET_NAV_LABELS, value) }

    var isNavBarPinned: Boolean
        get() = prefs.getBoolean(KEY_NAV_PINNED, true)
        set(value) = prefs.edit { putBoolean(KEY_NAV_PINNED, value) }

    var isNavFloating: Boolean
        get() = prefs.getBoolean(KEY_NAV_FLOATING, true)
        set(value) = prefs.edit { putBoolean(KEY_NAV_FLOATING, value) }

    var isNavLayeredSurface: Boolean
        get() = if (EditionProfile.isPure) false else prefs.getBoolean(KEY_NAV_LAYERED_SURFACE, false)
        set(value) = prefs.edit { putBoolean(KEY_NAV_LAYERED_SURFACE, value) }

    var isMainFabEnabled: Boolean
        get() = prefs.getBoolean(KEY_MAIN_FAB, true)
        set(value) = prefs.edit { putBoolean(KEY_MAIN_FAB, value) }

    /** [STARTUP_PAGE_RESTORE] reopens the last page; otherwise the [NavItem] name of the page to start on. */
    var startupPage: String
        get() = prefs.getString(KEY_STARTUP_PAGE, null)?.takeIf { it.isNotEmpty() } ?: STARTUP_PAGE_RESTORE
        set(value) = prefs.edit { putString(KEY_STARTUP_PAGE, value) }

    /**
     * How the selected item is highlighted in the floating navigation bar. This
     * is the single source of truth folded out of the two mutually exclusive
     * legacy booleans (the expressive pill and the full-width capsule
     * indicator): see [NavIndicatorStyle].
     */
    var navIndicatorStyle: NavIndicatorStyle
        get() {
            if (!prefs.contains(KEY_NAV_INDICATOR_STYLE)) {
                migrateLegacyNavIndicatorStyle()
            }
            return prefs.getEnumValue(KEY_NAV_INDICATOR_STYLE, NavIndicatorStyle.LABELS_BELOW)
        }
        set(value) = prefs.edit { putEnumValue(KEY_NAV_INDICATOR_STYLE, value) }

    /**
     * Whether the floating navigation bar stretches across the full screen
     * width (even with a single item). The legacy full-width capsule indicator
     * always implied this; it is now an independent toggle that combines with
     * either [NavIndicatorStyle]. Fresh installs start with it on
     * ([applyFreshInstallDefaults]); existing users keep their stored value.
     */
    var isNavFullWidth: Boolean
        get() {
            if (!prefs.contains(KEY_NAV_INDICATOR_STYLE)) {
                migrateLegacyNavIndicatorStyle()
            }
            return prefs.getBoolean(KEY_NAV_FULL_WIDTH, false)
        }
        set(value) = prefs.edit { putBoolean(KEY_NAV_FULL_WIDTH, value) }

    /**
     * Whether the selected floating navigation item is wrapped by a capsule/pill
     * background. When off, selection is communicated only through the accent
     * content color (icon/label) without any capsule.
     */
    var isNavCapsuleEnabled: Boolean
        get() = prefs.getBoolean(KEY_NAV_CAPSULE, true)
        set(value) = prefs.edit { putBoolean(KEY_NAV_CAPSULE, value) }

    /** Tint selected nav content with the sample's accent blue instead of the theme accent. */
    var isSampleBlueNavAccentEnabled: Boolean
        get() = prefs.getBoolean(KEY_NAV_ACCENT_SAMPLE_BLUE, false)
        set(value) = prefs.edit { putBoolean(KEY_NAV_ACCENT_SAMPLE_BLUE, value) }

    var interfaceStyle: InterfaceStyle
        get() = if (EditionProfile.isPure) {
            InterfaceStyle.MATERIAL_3_EXPRESSIVE
        } else {
            prefs.getEnumValue(
                KEY_INTERFACE_STYLE,
                InterfaceStyle.IOS,
            ).normalized()
        }
        set(value) {
            val normalizedValue = value.normalized()
            prefs.edit {
                putEnumValue(KEY_INTERFACE_STYLE, normalizedValue)
                putBoolean(
                    KEY_MATERIAL_EXPRESSIVE_COMPONENTS,
                    normalizedValue == InterfaceStyle.MATERIAL_3_EXPRESSIVE,
                )
                if (normalizedValue == InterfaceStyle.IOS && !prefs.contains(KEY_COLOR_THEME)) {
                    putEnumValue(KEY_COLOR_THEME, ColorScheme.IOS)
                } else if (normalizedValue == InterfaceStyle.MATERIAL_3_EXPRESSIVE &&
                    prefs.getString(KEY_COLOR_THEME, null) == ColorScheme.IOS.name
                ) {
                    putEnumValue(KEY_COLOR_THEME, ColorScheme.default)
                }
            }
        }

    var appFontPreset: AppFontPreset
        get() = if (EditionProfile.isPure) {
            AppFontPreset.SYSTEM
        } else {
            prefs.getEnumValue(KEY_APP_FONT_PRESET, AppFontPreset.INTER)
        }
        set(value) = prefs.edit { putEnumValue(KEY_APP_FONT_PRESET, value) }

    var expressiveAppFontPreset: AppFontPreset
        get() = if (EditionProfile.isPure) {
            AppFontPreset.SYSTEM
        } else {
            prefs.getEnumValue(KEY_EXPRESSIVE_APP_FONT_PRESET, AppFontPreset.INTER)
        }
        set(value) = prefs.edit { putEnumValue(KEY_EXPRESSIVE_APP_FONT_PRESET, value) }

    var navHeight: Int
        get() = prefs.getSafeInt(KEY_NAV_HEIGHT, 80).coerceIn(48, 88)
        set(value) = prefs.edit { putInt(KEY_NAV_HEIGHT, value.coerceIn(48, 88)) }

    var navFloatingHeight: Int
        get() = prefs.getSafeInt(KEY_NAV_FLOATING_HEIGHT, 52).coerceIn(48, 84)
        set(value) = prefs.edit { putInt(KEY_NAV_FLOATING_HEIGHT, value.coerceIn(48, 84)) }

    var gridSize: Int
        get() = prefs.getSafeInt(KEY_GRID_SIZE, 100).coerceIn(GridSizeRange)
        set(value) = prefs.edit { putInt(KEY_GRID_SIZE, value.coerceIn(GridSizeRange)) }

    var gridSizePages: Int
        get() = prefs.getSafeInt(KEY_GRID_SIZE_PAGES, 100).coerceIn(50, 150)
        set(value) = prefs.edit { putInt(KEY_GRID_SIZE_PAGES, value.coerceIn(50, 150)) }

    /** The chapter grid's own size; until first changed it follows the page grid it used to share. */
    var gridSizeChapters: Int
        get() = prefs.getSafeInt(KEY_GRID_SIZE_CHAPTERS, gridSizePages).coerceIn(ChapterGridSizeRange)
        set(value) = prefs.edit { putInt(KEY_GRID_SIZE_CHAPTERS, value.coerceIn(ChapterGridSizeRange)) }

    var pageThumbnailAspectRatio: Float
        get() = prefs.getSafeFloat(KEY_PAGE_THUMBNAIL_ASPECT_RATIO, PAGE_THUMBNAIL_ASPECT_RATIO_DEFAULT)
            .coerceIn(PAGE_THUMBNAIL_ASPECT_RATIO_MIN, PAGE_THUMBNAIL_ASPECT_RATIO_MAX)
        set(value) = prefs.edit {
            putFloat(
                KEY_PAGE_THUMBNAIL_ASPECT_RATIO,
                value.coerceIn(PAGE_THUMBNAIL_ASPECT_RATIO_MIN, PAGE_THUMBNAIL_ASPECT_RATIO_MAX),
            )
        }

    var isPageThumbnailsFitPreview: Boolean
        get() = prefs.getBoolean(KEY_PAGE_THUMBNAILS_FIT_PREVIEW, false)
        set(value) = prefs.edit { putBoolean(KEY_PAGE_THUMBNAILS_FIT_PREVIEW, value) }

    var isQuickFilterEnabled: Boolean
        get() = prefs.getBoolean(KEY_QUICK_FILTER, true)
        set(value) = prefs.edit { putBoolean(KEY_QUICK_FILTER, value) }

    var tabletListPreviewMode: TabletListPreviewMode
        get() {
            if (!prefs.contains(KEY_TABLET_LIST_PREVIEW_MODE)) {
                val legacyEnabled = prefs.getBoolean(KEY_TABLET_LIST_PREVIEW, true)
                val migratedMode = if (legacyEnabled) {
                    TabletListPreviewMode.SIDE_PANE
                } else {
                    TabletListPreviewMode.OFF
                }
                prefs.edit { putEnumValue(KEY_TABLET_LIST_PREVIEW_MODE, migratedMode) }
                return migratedMode
            }
            return prefs.getEnumValue(KEY_TABLET_LIST_PREVIEW_MODE, TabletListPreviewMode.SIDE_PANE)
        }
        set(value) = prefs.edit { putEnumValue(KEY_TABLET_LIST_PREVIEW_MODE, value) }

    var isTabletListPreviewEnabled: Boolean
        get() = tabletListPreviewMode != TabletListPreviewMode.OFF
        set(value) {
            tabletListPreviewMode = if (value) {
                TabletListPreviewMode.SIDE_PANE
            } else {
                TabletListPreviewMode.OFF
            }
        }

    var isTabletListFilterPanelDefaultOpen: Boolean
        get() = prefs.getBoolean(KEY_TABLET_LIST_FILTER_PANEL_DEFAULT, false)
        set(value) = prefs.edit { putBoolean(KEY_TABLET_LIST_FILTER_PANEL_DEFAULT, value) }

    var tabletPreviewCardStyle: TabletPreviewCardStyle
        get() = prefs.getEnumValue(KEY_TABLET_PREVIEW_CARD_STYLE, DEFAULT_TABLET_PREVIEW_CARD_STYLE)
        set(value) = prefs.edit { putEnumValue(KEY_TABLET_PREVIEW_CARD_STYLE, value) }

    var isShowLanguagePresetFilter: Boolean
        get() = prefs.getBoolean(KEY_SHOW_LANGUAGE_PRESET_FILTER, true)
        set(value) = prefs.edit { putBoolean(KEY_SHOW_LANGUAGE_PRESET_FILTER, value) }

    var hiddenLanguagePreset: String?
        get() = prefs.getString(KEY_HIDDEN_LANGUAGE_PRESET, null)
        set(value) = prefs.edit { putString(KEY_HIDDEN_LANGUAGE_PRESET, value) }

    var isShowContentTypeFilter: Boolean
        get() = prefs.getBoolean(KEY_SHOW_CONTENT_TYPE_FILTER, true)
        set(value) = prefs.edit { putBoolean(KEY_SHOW_CONTENT_TYPE_FILTER, value) }

    var hiddenContentType: String?
        get() = prefs.getString(KEY_HIDDEN_CONTENT_TYPE, null)
        set(value) = prefs.edit { putString(KEY_HIDDEN_CONTENT_TYPE, value) }

    var isShowSourceTagFilter: Boolean
        get() = prefs.getBoolean(KEY_SHOW_SOURCE_TAG_FILTER, true)
        set(value) = prefs.edit { putBoolean(KEY_SHOW_SOURCE_TAG_FILTER, value) }

    var hiddenSourceTag: String?
        get() = prefs.getString(KEY_HIDDEN_SOURCE_TAG, null)
        set(value) = prefs.edit { putString(KEY_HIDDEN_SOURCE_TAG, value) }

    var activeSourcePresetId: Long
        get() = prefs.getSafeLong(KEY_ACTIVE_SOURCE_PRESET_ID, -1L)
        set(value) = prefs.edit { putLong(KEY_ACTIVE_SOURCE_PRESET_ID, value) }

    var isDescriptionExpanded: Boolean
        get() = !prefs.getBoolean(KEY_COLLAPSE_DESCRIPTION, true)
        set(value) = prefs.edit { putBoolean(KEY_COLLAPSE_DESCRIPTION, !value) }

    var isDetailsSummaryCardsEnabled: Boolean
        get() = if (EditionProfile.isPure) true else prefs.getBoolean(KEY_DETAILS_SUMMARY_CARDS, false)
        set(value) = prefs.edit { putBoolean(KEY_DETAILS_SUMMARY_CARDS, value) }

    var isPanoramaCoverEnabled: Boolean
        get() = if (EditionProfile.isPure) true else prefs.getBoolean(KEY_PANORAMA_ENABLED, true)
        set(value) = prefs.edit { putBoolean(KEY_PANORAMA_ENABLED, value) }

    var panoramaCoverBlur: Int
        get() = prefs.getSafeInt(KEY_PANORAMA_BLUR, 35).coerceIn(0, 100)
        set(value) = prefs.edit { putInt(KEY_PANORAMA_BLUR, value.coerceIn(0, 100)) }

    var panoramaTransitionRange: Int
        get() = prefs.getSafeInt(KEY_PANORAMA_TRANSITION_INTENSITY, 100).coerceIn(0, 100)
        set(value) = prefs.edit { putInt(KEY_PANORAMA_TRANSITION_INTENSITY, value.coerceIn(0, 100)) }

    var panoramaTopOpacity: Int
        get() = prefs.getSafeInt(KEY_PANORAMA_TOP_OPACITY, 90).coerceIn(0, 100)
        set(value) = prefs.edit { putInt(KEY_PANORAMA_TOP_OPACITY, value.coerceIn(0, 100)) }

    var isPanoramaCoverAnimationEnabled: Boolean
        get() = if (EditionProfile.isPure) false else prefs.getBoolean(KEY_PANORAMA_ANIMATION_ENABLED, true)
        set(value) = prefs.edit { putBoolean(KEY_PANORAMA_ANIMATION_ENABLED, value) }

    var isDetailsPanoramaLimitedToInfoCardMidpoint: Boolean
        get() = if (EditionProfile.isPure) {
            true
        } else {
            prefs.getBoolean(KEY_DETAILS_PANORAMA_LIMIT_TO_INFO_CARD_MIDPOINT, false)
        }
        set(value) = prefs.edit { putBoolean(KEY_DETAILS_PANORAMA_LIMIT_TO_INFO_CARD_MIDPOINT, value) }

    var isDetailsPanoramaScrollLinkedEnabled: Boolean
        get() = prefs.getBoolean(KEY_DETAILS_PANORAMA_SCROLL_LINKED, true)
        set(value) = prefs.edit { putBoolean(KEY_DETAILS_PANORAMA_SCROLL_LINKED, value) }



    var historyListMode: ListMode
        get() = listModeOf(ListDisplaySection.HISTORY)
        set(value) = prefs.edit { putEnumValue(KEY_LIST_MODE_HISTORY, value) }

    var suggestionsListMode: ListMode
        get() = listModeOf(ListDisplaySection.SUGGESTIONS)
        set(value) = prefs.edit { putEnumValue(KEY_LIST_MODE_SUGGESTIONS, value) }

    var favoritesListMode: ListMode
        get() = listModeOf(ListDisplaySection.FAVORITES)
        set(value) = prefs.edit { putEnumValue(KEY_LIST_MODE_FAVORITES, value) }

    var updatedListMode: ListMode
        get() = listModeOf(ListDisplaySection.UPDATED)
        set(value) = prefs.edit { putEnumValue(KEY_LIST_MODE_UPDATED, value) }

    /** List layout of one page; [section] null is the general value. */
    fun listModeOf(section: ListDisplaySection?): ListMode = ListModePolicy.current.resolve(
        section = section,
        own = section?.let { storedListMode(listModeKeyOf(it)) },
        general = storedListMode(KEY_LIST_MODE),
    )

    /** The layout chosen for [section] itself, or null while the page still uses its default. */
    fun chosenListModeOf(section: ListDisplaySection): ListMode? =
        storedListMode(listModeKeyOf(section))?.let(ListModePolicy.current::normalize)

    fun setListModeOf(section: ListDisplaySection?, value: ListMode) {
        prefs.edit { putEnumValue(section?.let(::listModeKeyOf) ?: KEY_LIST_MODE, value) }
    }

    private fun storedListMode(key: String): ListMode? {
        val raw = prefs.getString(key, null) ?: return null
        return ListMode.entries.firstOrNull { it.name == raw }
    }

    /** Grid size of one page; follows the general size until the page's own is set. */
    fun gridSizeOf(section: ListDisplaySection?): Int =
        if (section == null) gridSize else prefs.getSafeInt(gridSizeKeyOf(section), gridSize).coerceIn(GridSizeRange)

    fun setGridSizeOf(section: ListDisplaySection?, value: Int) {
        if (section == null) gridSize = value else prefs.edit { putInt(gridSizeKeyOf(section), value.coerceIn(GridSizeRange)) }
    }

    /** Extra info on cards of one page; follows the general switch until the page's own is set. */
    fun showExtraInfoOf(section: ListDisplaySection?): Boolean =
        if (section == null) showExtraInfoOnCards else prefs.getBoolean(extraInfoKeyOf(section), showExtraInfoOnCards)

    fun setShowExtraInfoOf(section: ListDisplaySection?, value: Boolean) {
        if (section == null) showExtraInfoOnCards = value else prefs.edit { putBoolean(extraInfoKeyOf(section), value) }
    }

    var isTagsWarningsEnabled: Boolean
        get() = prefs.getBoolean(KEY_TAGS_WARNINGS, true)
        set(value) = prefs.edit { putBoolean(KEY_TAGS_WARNINGS, value) }

    var isNsfwContentDisabled: Boolean
        get() = prefs.getBoolean(KEY_DISABLE_NSFW, false)
        set(value) = prefs.edit { putBoolean(KEY_DISABLE_NSFW, value) }

    /**
     * Source names that are forced NSFW by the user, regardless of their extension metadata.
     */
    val sourceNsfwOverrides: Set<String>
        get() = prefs.getStringSet(KEY_SOURCE_NSFW_OVERRIDES, emptySet()).orEmpty()

    /**
     * Source names that are forced non-NSFW by the user, regardless of their extension metadata.
     */
    val sourceSfwOverrides: Set<String>
        get() = prefs.getStringSet(KEY_SOURCE_SFW_OVERRIDES, emptySet()).orEmpty()

    /**
     * Overrides the NSFW flag for the given source names.
     *
     * @param isNsfw `true` forces the sources to NSFW, `false` forces them to non-NSFW,
     * and `null` restores the default behavior (metadata based).
     */
    fun setSourceNsfwOverride(sourceNames: Collection<String>, isNsfw: Boolean?) {
        val names = sourceNames.filterTo(LinkedHashSet(), String::isNotBlank)
        if (names.isEmpty()) {
            return
        }
        val updated = SourceNsfwOverrideSet(sourceNsfwOverrides, sourceSfwOverrides).withOverride(names, isNsfw)
        prefs.edit {
            putStringSet(KEY_SOURCE_NSFW_OVERRIDES, updated.nsfw)
            putStringSet(KEY_SOURCE_SFW_OVERRIDES, updated.sfw)
        }
        SourceNsfwOverrides.update(updated.nsfw, updated.sfw)
    }

    var globalTagBlacklist: Set<String>
        get() = prefs.getStringSet(KEY_GLOBAL_TAG_BLACKLIST, emptySet())
            .orEmpty()
            .mapToSet(String::trim)
            .filterTo(LinkedHashSet(), String::isNotEmpty)
        set(value) = prefs.edit {
            putStringSet(
                KEY_GLOBAL_TAG_BLACKLIST,
                value.map(String::trim).filter(String::isNotEmpty).toSet(),
            )
        }

    var isHistoryExcludeNsfw: Boolean
        get() = prefs.getBoolean(KEY_HISTORY_EXCLUDE_NSFW, false)
        set(value) = prefs.edit { putBoolean(KEY_HISTORY_EXCLUDE_NSFW, value) }

    var isFavouritesExcludeNsfw: Boolean
        get() = prefs.getBoolean(KEY_FAVOURITES_EXCLUDE_NSFW, false)
        set(value) = prefs.edit { putBoolean(KEY_FAVOURITES_EXCLUDE_NSFW, value) }

    var isFeedExcludeNsfw: Boolean
        get() = prefs.getBoolean(KEY_FEED_EXCLUDE_NSFW, false)
        set(value) = prefs.edit { putBoolean(KEY_FEED_EXCLUDE_NSFW, value) }

    var isBookmarksExcludeNsfw: Boolean
        get() = prefs.getBoolean(KEY_BOOKMARKS_EXCLUDE_NSFW, false)
        set(value) = prefs.edit { putBoolean(KEY_BOOKMARKS_EXCLUDE_NSFW, value) }

    var appLocales: LocaleListCompat
        get() {
            val raw = prefs.getString(KEY_APP_LOCALE, null)
            return LocaleListCompat.forLanguageTags(raw)
        }
        set(value) {
            prefs.edit {
                putString(KEY_APP_LOCALE, value.toLanguageTags())
            }
        }

    var contentLanguages: Set<String>
        get() = prefs.getStringSet(KEY_CONTENT_LANGUAGES, null) ?: setOf("zh", "en", "ja", "")
        set(value) = prefs.edit { putStringSet(KEY_CONTENT_LANGUAGES, value) }

    enum class GitHubMirror(val value: String) {
        NATIVE("native"),
        KKGITHUB("kkgithub"),
        GHPROXY("ghproxy"),
        GHPROXY_NET("ghproxy_net"),
        GHFAST_TOP("ghfast_top"),
        GH_PROXY_COM("gh_proxy_com"),
        MOEYY("moeyy"),
        JSDMIRROR("jsdmirror");
        companion object {
            fun fromValue(value: String?): GitHubMirror =
                entries.find { it.value == value } ?: NATIVE
        }
    }

    var gitHubMirror: GitHubMirror
        get() = GitHubMirror.fromValue(gitHubMirrorId)
        set(value) = prefs.edit { putString(KEY_GITHUB_MIRROR, value.value) }

    /**
     * The currently selected GitHub mirror as a free-form id string (defaults
     * to the built-in `native`). Remote manifests can introduce ids that are
     * not enum members, so selection is stored as a string while
     * [gitHubMirror] remains a backward-compatible built-in view.
     */
    var gitHubMirrorId: String
        get() = prefs.getString(KEY_GITHUB_MIRROR, GitHubMirror.NATIVE.value)
            .orEmpty()
            .ifBlank { GitHubMirror.NATIVE.value }
        set(value) = prefs.edit { putString(KEY_GITHUB_MIRROR, value) }

    /**
     * The GitHub mirror used only for the in-app update download. Kept apart from
     * [gitHubMirrorId]: picking a mirror to fetch one APK must not reroute the
     * extension repository refresh, where a dead mirror surfaces as a 403 on every row.
     */
    var appUpdateMirrorId: String
        // Until chosen separately, updates keep using the shared mirror picked before this setting existed.
        get() = prefs.getString(KEY_APP_UPDATE_MIRROR, null)?.takeIf(String::isNotBlank) ?: gitHubMirrorId
        set(value) = prefs.edit { putString(KEY_APP_UPDATE_MIRROR, value) }

    /** Optional remote mirror-manifest URL; falls back to the built-in default when null/blank. */
    var githubMirrorSyncUrl: String?
        get() = prefs.getString(KEY_GITHUB_MIRROR_SYNC_URL, null)?.takeIf(String::isNotBlank)
        set(value) = if (value.isNullOrBlank()) {
            prefs.edit { remove(KEY_GITHUB_MIRROR_SYNC_URL) }
        } else {
            prefs.edit { putString(KEY_GITHUB_MIRROR_SYNC_URL, value) }
        }

    var appUpdateSource: AppUpdateSource?
        get() = AppUpdateSource.fromValue(prefs.getString(KEY_APP_UPDATE_SOURCE, null))
        set(value) = prefs.edit { putString(KEY_APP_UPDATE_SOURCE, value?.value) }

    enum class HuggingFaceMirror(val value: String) {
        NATIVE("native"),
        HF_MIRROR("hf_mirror");
        companion object {
            fun fromValue(value: String?): HuggingFaceMirror =
                entries.find { it.value == value } ?: NATIVE
        }
    }

    /** The source chosen last on a model card; downloads that start on their own use it too. */
    var onnxModelSource: OnnxModelSource
        get() = prefs.getEnumValue(KEY_ONNX_MODEL_SOURCE, OnnxModelSource.HUGGING_FACE)
        set(value) = prefs.edit { putEnumValue(KEY_ONNX_MODEL_SOURCE, value) }

    var huggingFaceMirror: HuggingFaceMirror
        get() = HuggingFaceMirror.fromValue(prefs.getString(KEY_HUGGINGFACE_MIRROR, HuggingFaceMirror.NATIVE.value))
        set(value) = prefs.edit { putString(KEY_HUGGINGFACE_MIRROR, value.value) }

    enum class BangumiMirror(val value: String) {
        NATIVE("native"),
        // Stored key kept as "bangumi_lol" for compatibility; the mirror now points to bangumi.pro.
        BANGUMI_LOL("bangumi_lol"),
        CUSTOM("custom");

        companion object {
            fun fromValue(value: String?): BangumiMirror = when (value) {
                "bangumi_one", "bgmmi_anibt" -> BANGUMI_LOL
                else -> entries.find { it.value == value } ?: NATIVE
            }
        }
    }

    var bangumiMirror: BangumiMirror
        get() = BangumiMirror.fromValue(prefs.getString(KEY_BANGUMI_MIRROR, BangumiMirror.NATIVE.value))
        set(value) = prefs.edit { putString(KEY_BANGUMI_MIRROR, value.value) }

    var bangumiMirrorCustomBase: String?
        get() = prefs.getString(KEY_BANGUMI_MIRROR_CUSTOM_BASE, null)
        set(value) = prefs.edit { putString(KEY_BANGUMI_MIRROR_CUSTOM_BASE, value?.trim()?.takeIf { it.isNotBlank() }) }

    /**
     * Optional custom Bangumi mirror API base URL. When blank, the API host is inferred
     * from [bangumiMirrorCustomBase] (e.g. `api.<host>`).
     */
    var bangumiMirrorCustomApiBase: String?
        get() = prefs.getString(KEY_BANGUMI_MIRROR_CUSTOM_API_BASE, null)
        set(value) = prefs.edit { putString(KEY_BANGUMI_MIRROR_CUSTOM_API_BASE, value?.trim()?.takeIf { it.isNotBlank() }) }

    var extensionLanguages: Set<String>
        get() = prefs.getStringSet(KEY_EXTENSION_LANGUAGES, null) ?: emptySet()
        set(value) = prefs.edit { putStringSet(KEY_EXTENSION_LANGUAGES, value) }

    var isStrictExtensionLanguageFilter: Boolean
        get() = prefs.getBoolean(KEY_STRICT_EXTENSION_LANGUAGE_FILTER, false)
        set(value) = prefs.edit { putBoolean(KEY_STRICT_EXTENSION_LANGUAGE_FILTER, value) }

    var extensionInstallPolicies: Map<String, ExtensionInstallPolicy>
        get() = decodeExtensionInstallPolicies(prefs.getStringSet(KEY_EXTENSION_INSTALL_POLICIES, null))
        set(value) = prefs.edit {
            putStringSet(
                KEY_EXTENSION_INSTALL_POLICIES,
                encodeExtensionInstallPolicies(value),
            )
        }

    fun getExtensionInstallPolicy(type: String): ExtensionInstallPolicy {
        return extensionInstallPolicies[type]
            ?: ExtensionInstallPolicy.ASK_EVERY_TIME
    }

    fun setExtensionInstallPolicy(
        type: String,
        policy: ExtensionInstallPolicy,
    ) {
        extensionInstallPolicies = extensionInstallPolicies.toMutableMap().apply {
            if (policy == ExtensionInstallPolicy.ASK_EVERY_TIME) {
                remove(type)
            } else {
                put(type, policy)
            }
        }
    }

    fun setAllExtensionInstallPolicies(
        types: Collection<String>,
        policy: ExtensionInstallPolicy,
    ) {
        val updated = extensionInstallPolicies.toMutableMap()
        for (type in types) {
            if (policy == ExtensionInstallPolicy.ASK_EVERY_TIME) {
                updated.remove(type)
            } else {
                updated[type] = policy
            }
        }
        extensionInstallPolicies = updated
    }

    /**
     * Updates of system-installed APK extensions use the app-managed local APK flow instead of the system installer.
     * Only updates of already-installed APK extensions are affected; the system copy is kept and validated.
     */
    var isSideloadSystemApkUpdatesEnabled: Boolean
        get() = prefs.getBoolean(KEY_SIDELOAD_SYSTEM_APK_UPDATES, false)
        set(value) = prefs.edit { putBoolean(KEY_SIDELOAD_SYSTEM_APK_UPDATES, value) }

    var lnReaderRepoUrls: Set<String>
        get() = prefs.getStringSet(KEY_LNREADER_REPOS, null) ?: emptySet()
        set(value) = prefs.edit { putStringSet(KEY_LNREADER_REPOS, value) }

    var legadoRepoUrls: Set<String>
        get() = prefs.getStringSet(KEY_LEGADO_REPOS, null) ?: emptySet()
        set(value) = prefs.edit { putStringSet(KEY_LEGADO_REPOS, value) }

    var tvBoxRepoUrls: Set<String>
        get() = prefs.getStringSet(KEY_TVBOX_REPOS, null) ?: emptySet()
        set(value) = prefs.edit { putStringSet(KEY_TVBOX_REPOS, value) }

    /**
     * User-given names of repositories that are persisted as a bare URL list (LNReader, Legado, TVBox),
     * keyed by the unified repository id. Without an entry the name is derived from the URL.
     */
    val repositoryCustomNames: Map<String, String>
        get() = prefs.getString(KEY_REPOSITORY_CUSTOM_NAMES, null)
            ?.let { runCatching { Json.decodeFromString<Map<String, String>>(it) }.getOrNull() }
            .orEmpty()

    /** A blank or null [name] restores the derived one. */
    fun setRepositoryCustomName(repositoryId: String, name: String?) {
        val names = repositoryCustomNames.toMutableMap()
        if (name.isNullOrBlank()) names.remove(repositoryId) else names[repositoryId] = name.trim()
        prefs.edit { putString(KEY_REPOSITORY_CUSTOM_NAMES, Json.encodeToString<Map<String, String>>(names)) }
    }

    var isReaderAutoscrollPauseOnUi: Boolean
        get() = prefs.getBoolean(KEY_READER_AUTOSCROLL_PAUSE_ON_UI, true)
        set(value) = prefs.edit { putBoolean(KEY_READER_AUTOSCROLL_PAUSE_ON_UI, value) }

    var isReaderDoubleOnLandscape: Boolean
        get() = prefs.getBoolean(KEY_READER_DOUBLE_PAGES, false)
        set(value) = prefs.edit { putBoolean(KEY_READER_DOUBLE_PAGES, value) }

    var isReaderDoubleOnFoldable: Boolean
        get() = prefs.getBoolean(KEY_READER_DOUBLE_FOLDABLE, false)
        set(value) = prefs.edit { putBoolean(KEY_READER_DOUBLE_FOLDABLE, value) }

    var readerBubbleOcrLanguage: String
        get() = prefs.getString(KEY_READER_BUBBLE_OCR_LANGUAGE, null)
            ?: readerTranslationSourceLanguage.takeUnless { it == "auto" }
            ?: java.util.Locale.getDefault().language
        set(value) = prefs.edit { putString(KEY_READER_BUBBLE_OCR_LANGUAGE, value) }

    var isReaderBubbleDictionaryEnabled: Boolean
        get() = prefs.getBoolean(KEY_READER_BUBBLE_DICTIONARY, false)
        set(value) = prefs.edit { putBoolean(KEY_READER_BUBBLE_DICTIONARY, value) }

    var isReaderSmartZoomEnabled: Boolean
        get() = prefs.getBoolean(KEY_READER_SMART_ZOOM, false)
        set(value) = prefs.edit { putBoolean(KEY_READER_SMART_ZOOM, value) }

    var isReaderDoubleCoverPage: Boolean
        get() = prefs.getBoolean(KEY_READER_DOUBLE_COVER_PAGE, false)
        set(value) = prefs.edit { putBoolean(KEY_READER_DOUBLE_COVER_PAGE, value) }

    var isReaderSplitPagesEnabled: Boolean
        get() = prefs.getBoolean(KEY_READER_SPLIT_PAGES, false)
        set(value) = prefs.edit { putBoolean(KEY_READER_SPLIT_PAGES, value) }

    val readerScreenOrientation: Int
        get() = prefs.getString(KEY_READER_ORIENTATION, null)?.toIntOrNull()
            ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

    val isReaderVolumeButtonsEnabled: Boolean
        get() = prefs.getBoolean(KEY_READER_VOLUME_BUTTONS, false)

    val isReaderZoomButtonsEnabled: Boolean
        get() = prefs.getBoolean(KEY_READER_ZOOM_BUTTONS, false)

    val isReaderControlLabelsEnabled: Boolean
        get() = prefs.getBoolean(KEY_READER_CONTROL_LABELS, false)

    val isReaderControlAlwaysLTR: Boolean
        get() = prefs.getBoolean(KEY_READER_CONTROL_LTR, false)

    val isReaderNavigationInverted: Boolean
        get() = prefs.getBoolean(KEY_READER_NAVIGATION_INVERTED, false)

    var isReaderFullscreenEnabled: Boolean
        get() = prefs.getBoolean(KEY_READER_FULLSCREEN, true)
        set(value) = prefs.edit { putBoolean(KEY_READER_FULLSCREEN, value) }

    var isReaderOptimizationEnabled: Boolean
        get() = prefs.getBoolean(KEY_READER_OPTIMIZE, false)
        set(value) = prefs.edit { putBoolean(KEY_READER_OPTIMIZE, value) }

    var isReaderPreloadReductionEnabled: Boolean
        get() = prefs.getBoolean(KEY_READER_REDUCE_PRELOAD, false)
        set(value) = prefs.edit { putBoolean(KEY_READER_REDUCE_PRELOAD, value) }

    val avifAnimationDeviceProfile: AvifAnimationDeviceProfile by lazy {
        val manager = context.activityManager
        val memoryInfo = ActivityManager.MemoryInfo().also { manager?.getMemoryInfo(it) }
        val heapLimit = Runtime.getRuntime().maxMemory()
        AvifAnimationDeviceProfile(
            totalMemoryBytes = memoryInfo.totalMem.takeIf { it > 0 } ?: heapLimit,
            heapLimitBytes = heapLimit,
            isLowRam = manager?.isLowRamDevice == true,
        )
    }

    /** Zero keeps the budget device-adaptive, including after a settings restore. */
    var avifAnimationMemoryLimitMb: Int
        get() = prefs.getSafeInt(KEY_AVIF_ANIMATION_MEMORY_LIMIT, 0).let {
            if (it <= 0) 0 else it.coerceIn(16, avifAnimationDeviceProfile.maxMemoryLimitMb)
        }
        set(value) = prefs.edit {
            val limit = if (value <= 0) 0 else value.coerceIn(16, avifAnimationDeviceProfile.maxMemoryLimitMb)
            putInt(KEY_AVIF_ANIMATION_MEMORY_LIMIT, limit)
        }

    var isAvifAnimationDownsamplingAllowed: Boolean
        get() = prefs.getBoolean(KEY_AVIF_ANIMATION_DOWNSAMPLING, false)
        set(value) = prefs.edit { putBoolean(KEY_AVIF_ANIMATION_DOWNSAMPLING, value) }

    val avifAnimationPolicy: AvifAnimationPolicy
        get() = avifAnimationDeviceProfile.resolvePolicy(
            avifAnimationMemoryLimitMb,
            isAvifAnimationDownsamplingAllowed,
        )

    fun resetAvifAnimationPolicy() = prefs.edit {
        remove(KEY_AVIF_ANIMATION_MEMORY_LIMIT)
        remove(KEY_AVIF_ANIMATION_DOWNSAMPLING)
    }

    var isExperimentalSceneReaderEnabled: Boolean
        get() = prefs.getBoolean(KEY_READER_EXPERIMENTAL_SCENE_ENGINE, false)
        set(value) = prefs.edit { putBoolean(KEY_READER_EXPERIMENTAL_SCENE_ENGINE, value) }

    var isExperimentalPagedSceneReaderEnabled: Boolean
        get() = prefs.getBoolean(KEY_READER_EXPERIMENTAL_PAGED_SCENE_ENGINE, false)
        set(value) = prefs.edit { putBoolean(KEY_READER_EXPERIMENTAL_PAGED_SCENE_ENGINE, value) }

    val readerControls: Set<ReaderControl>
        get() {
            val base = prefs.getStringSet(KEY_READER_CONTROLS, null)
                ?.mapNotNullTo(EnumSet.noneOf(ReaderControl::class.java)) { value ->
                    ReaderControl.entries.find { it.name == value }
                }
                ?.let(ReaderControl::limitFloatingControls)
                ?: ReaderControl.FLOATING_DEFAULT
            return if (EditionProfile.isPure) {
                base.filterTo(EnumSet.noneOf(ReaderControl::class.java)) { it != ReaderControl.TRANSLATE }
            } else {
                base
            }
        }

    val novelReaderControls: Set<ReaderControl>
        get() = prefs.getStringSet(KEY_NOVEL_READER_CONTROLS, null)
            ?.mapNotNullTo(EnumSet.noneOf(ReaderControl::class.java)) { value ->
                ReaderControl.entries.find { it.name == value }
            }
            ?.let(ReaderControl::limitNovelFloatingControls)
            ?: ReaderControl.NOVEL_FLOATING.filterTo(EnumSet.noneOf(ReaderControl::class.java)) {
                it in readerControls
            }

    var isOfflineCheckDisabled: Boolean
        get() = prefs.getBoolean(KEY_OFFLINE_DISABLED, false)
        set(value) = prefs.edit { putBoolean(KEY_OFFLINE_DISABLED, value) }

    var isAllFavouritesVisible: Boolean
        get() = prefs.getBoolean(KEY_ALL_FAVOURITES_VISIBLE, true)
        set(value) = prefs.edit { putBoolean(KEY_ALL_FAVOURITES_VISIBLE, value) }

    var isTrackerEnabled: Boolean
        get() = prefs.getBoolean(KEY_TRACKER_ENABLED, true)
        set(value) = prefs.edit { putBoolean(KEY_TRACKER_ENABLED, value) }

    var isTrackerWifiOnly: Boolean
        get() = prefs.getBoolean(KEY_TRACKER_WIFI_ONLY, false)
        set(value) = prefs.edit { putBoolean(KEY_TRACKER_WIFI_ONLY, value) }

    var trackerFrequencyFactor: Float
        get() = prefs.getString(KEY_TRACKER_FREQUENCY, null)?.toFloatOrNull() ?: 1f
        set(value) = prefs.edit { putString(KEY_TRACKER_FREQUENCY, value.toString()) }

    var isTrackerNotificationsEnabled: Boolean
        get() = prefs.getBoolean(KEY_TRACKER_NOTIFICATIONS, true)
        set(value) = prefs.edit { putBoolean(KEY_TRACKER_NOTIFICATIONS, value) }

    /**
     * Optional webhook push of the works a check found new chapters for. Independent of the
     * notification switch and permission: it is a network request, not a notification.
     * Never exported to a backup, see [BackupSettingsFilter].
     */
    var isTrackerWebhookEnabled: Boolean
        get() = prefs.getBoolean(KEY_TRACKER_WEBHOOK_ENABLED, false)
        set(value) = prefs.edit { putBoolean(KEY_TRACKER_WEBHOOK_ENABLED, value) }

    /** Webhook endpoint; only `https://` is accepted, see `TrackerWebhookUrl` for validation. */
    var trackerWebhookUrl: String
        get() = prefs.getString(KEY_TRACKER_WEBHOOK_URL, null).orEmpty()
        set(value) = prefs.edit { putString(KEY_TRACKER_WEBHOOK_URL, value.trim()) }

    /** Moment of the last accepted webhook request, the base of the 60 s minimum interval. */
    var trackerWebhookLastSentAt: Long
        get() = prefs.getSafeLong(KEY_TRACKER_WEBHOOK_LAST_SENT, 0L)
        set(value) = prefs.edit { putLong(KEY_TRACKER_WEBHOOK_LAST_SENT, value) }

    var trackerTwoWayProgressEnabled: Boolean
        get() = prefs.getBoolean(KEY_TRACKER_TWO_WAY_PROGRESS, false)
        set(value) = prefs.edit { putBoolean(KEY_TRACKER_TWO_WAY_PROGRESS, value) }

    var automaticTrackingSuggestions: Boolean
        get() = prefs.getBoolean(KEY_AUTO_TRACKING_SUGGESTIONS, true)
        set(value) = prefs.edit { putBoolean(KEY_AUTO_TRACKING_SUGGESTIONS, value) }

    var automaticTrackingSuggestionsForImageCollections: Boolean
        get() = prefs.getBoolean(KEY_AUTO_TRACKING_IMAGE_COLLECTIONS, false)
        set(value) = prefs.edit { putBoolean(KEY_AUTO_TRACKING_IMAGE_COLLECTIONS, value) }

    // Keys are exact extension/source identities. Existing opt-outs keep their serialized labels.
    @Synchronized
    internal fun trackingSuggestionSourcePolicies(): TrackingSuggestionSourcePolicies = TrackingSuggestionSourcePolicies(
        excluded = runCatching {
            val stored = org.json.JSONObject(prefs.getString(KEY_HIDDEN_TRACKING_SOURCES, "{}") ?: "{}")
            stored.keys().asSequence().associateWith { stored.getString(it) }
        }.getOrDefault(emptyMap()),
        included = prefs.getStringSet(KEY_ENABLED_TRACKING_SOURCES, emptySet()).orEmpty().toSet(),
    )

    @Synchronized
    fun setTrackingSuggestionSourcePolicies(sources: Map<String, String>, policy: TrackingSuggestionSourcePolicy) {
        if (sources.isEmpty()) return
        val policies = trackingSuggestionSourcePolicies().withSources(sources, policy)
        prefs.edit {
            putString(KEY_HIDDEN_TRACKING_SOURCES, org.json.JSONObject(policies.excluded).toString())
            putStringSet(KEY_ENABLED_TRACKING_SOURCES, policies.included)
        }
    }

    var preferredTrackingSite: ScrobblerService
        get() = prefs.getEnumValue(KEY_PREFERRED_TRACKING_SITE, ScrobblerService.BANGUMI)
        set(value) = prefs.edit { putEnumValue(KEY_PREFERRED_TRACKING_SITE, value) }

    /** Leaves titles their source marks as finished out of background and full new-chapter checks. */
    var isTrackerSkipCompleted: Boolean
        get() = prefs.getBoolean(KEY_TRACKER_SKIP_COMPLETED, false)
        set(value) = prefs.edit { putBoolean(KEY_TRACKER_SKIP_COMPLETED, value) }

    var isTrackerSkipNotStarted: Boolean
        get() = prefs.getBoolean(KEY_TRACKER_SKIP_NOT_STARTED, false)
        set(value) = prefs.edit { putBoolean(KEY_TRACKER_SKIP_NOT_STARTED, value) }

    var isTrackerSkipUnread: Boolean
        get() = prefs.getBoolean(KEY_TRACKER_SKIP_UNREAD, false)
        set(value) = prefs.edit { putBoolean(KEY_TRACKER_SKIP_UNREAD, value) }

    var isTrackerMarkDuplicatesRead: Boolean
        get() = prefs.getBoolean(KEY_TRACKER_MARK_DUPLICATES_READ, false)
        set(value) = prefs.edit { putBoolean(KEY_TRACKER_MARK_DUPLICATES_READ, value) }

    var isTrackerNsfwDisabled: Boolean
        get() = prefs.getBoolean(KEY_TRACKER_NO_NSFW, false)
        set(value) = prefs.edit { putBoolean(KEY_TRACKER_NO_NSFW, value) }

    var trackerDownloadStrategy: TrackerDownloadStrategy
        get() = prefs.getEnumValue(KEY_TRACKER_DOWNLOAD, TrackerDownloadStrategy.DISABLED)
        set(value) = prefs.edit { putEnumValue(KEY_TRACKER_DOWNLOAD, value) }

    var notificationSound: Uri
        get() = prefs.getString(KEY_NOTIFICATIONS_SOUND, null)?.toUriOrNull()
            ?: Settings.System.DEFAULT_NOTIFICATION_URI
        set(value) = prefs.edit { putString(KEY_NOTIFICATIONS_SOUND, value.toString()) }

    var notificationVibrate: Boolean
        get() = prefs.getBoolean(KEY_NOTIFICATIONS_VIBRATE, false)
        set(value) = prefs.edit { putBoolean(KEY_NOTIFICATIONS_VIBRATE, value) }

    var notificationLight: Boolean
        get() = prefs.getBoolean(KEY_NOTIFICATIONS_LIGHT, true)
        set(value) = prefs.edit { putBoolean(KEY_NOTIFICATIONS_LIGHT, value) }

    var readerAnimation: ReaderAnimation
        get() = prefs.getEnumValue(KEY_READER_ANIMATION, ReaderAnimation.DEFAULT)
        set(value) = prefs.edit { putEnumValue(KEY_READER_ANIMATION, value) }

    val isEInkModeEnabled: Boolean
        get() = prefs.getBoolean(KEY_EINK_MODE, false)

    val isEInkRefreshEnabled: Boolean
        get() = prefs.getBoolean(KEY_EINK_REFRESH, true)

    val eInkRefreshDurationMillis: Int
        get() = prefs.getSafeInt(KEY_EINK_REFRESH_DURATION, EINK_REFRESH_DURATION_DEFAULT)
            .coerceIn(EINK_REFRESH_DURATION_MIN, EINK_REFRESH_DURATION_MAX)

    val eInkRefreshEveryPages: Int
        get() = prefs.getSafeInt(KEY_EINK_REFRESH_EVERY, EINK_REFRESH_EVERY_DEFAULT)
            .coerceIn(EINK_REFRESH_EVERY_MIN, EINK_REFRESH_EVERY_MAX)

    val eInkRefreshColor: EInkRefreshColor
        get() = prefs.getEnumValue(KEY_EINK_REFRESH_COLOR, EInkRefreshColor.WHITE)

    var readerBackground: ReaderBackground
        get() = prefs.getEnumValue(KEY_READER_BACKGROUND, ReaderBackground.AUTO)
        set(value) = prefs.edit { putEnumValue(KEY_READER_BACKGROUND, value) }

    var videoDecoderMode: VideoDecoderMode
        get() = prefs.getEnumValue(KEY_VIDEO_DECODER_MODE, VideoDecoderMode.HARDWARE_PREFERRED)
        set(value) = prefs.edit { putEnumValue(KEY_VIDEO_DECODER_MODE, value) }

    var videoSuperResolutionMode: VideoSuperResolutionMode
        get() = prefs.getEnumValue(KEY_VIDEO_SUPER_RES_MODE, VideoSuperResolutionMode.BALANCED)
        set(value) = prefs.edit { putEnumValue(KEY_VIDEO_SUPER_RES_MODE, value) }

    var videoEnhancementAlgorithm: VideoEnhancementAlgorithm
        get() = prefs.getEnumValue(KEY_VIDEO_ENHANCEMENT_ALGORITHM, VideoEnhancementAlgorithm.ANIME4K)
        set(value) = prefs.edit { putEnumValue(KEY_VIDEO_ENHANCEMENT_ALGORITHM, value) }

    var videoAnime4KPreset: Anime4KPreset
        get() = prefs.getEnumValue(KEY_VIDEO_ANIME4K_PRESET, migrateAnime4KPreset())
        set(value) = prefs.edit { putEnumValue(KEY_VIDEO_ANIME4K_PRESET, value) }

    var videoFsrSharpness: Float
        get() = prefs.getSafeFloat(KEY_VIDEO_FSR_SHARPNESS, 0.9f).coerceIn(0f, 1f)
        set(value) = prefs.edit { putFloat(KEY_VIDEO_FSR_SHARPNESS, value.coerceIn(0f, 1f)) }

    var videoEnhancementRememberAcrossVideos: Boolean
        get() = prefs.getBoolean(KEY_VIDEO_ENHANCEMENT_REMEMBER, migrateEnhancementRemember())
        set(value) = prefs.edit { putBoolean(KEY_VIDEO_ENHANCEMENT_REMEMBER, value) }

    var videoEnhancementRememberedEnabled: Boolean
        get() = prefs.getBoolean(KEY_VIDEO_ENHANCEMENT_REMEMBERED_ENABLED, migrateEnhancementRemember())
        set(value) = prefs.edit { putBoolean(KEY_VIDEO_ENHANCEMENT_REMEMBERED_ENABLED, value) }

    private fun migrateAnime4KPreset(): Anime4KPreset = when (videoSuperResolutionMode) {
        VideoSuperResolutionMode.PERFORMANCE, VideoSuperResolutionMode.BALANCED -> Anime4KPreset.FAST
        VideoSuperResolutionMode.QUALITY, VideoSuperResolutionMode.ADVANCED -> Anime4KPreset.QUALITY
        VideoSuperResolutionMode.OFF -> Anime4KPreset.FAST
    }

    private fun migrateEnhancementRemember(): Boolean =
        prefs.contains(KEY_VIDEO_SUPER_RES_MODE) && videoSuperResolutionMode != VideoSuperResolutionMode.OFF

    var videoDanmakuEnabled: Boolean
        get() = prefs.getBoolean(KEY_VIDEO_DANMAKU_ENABLED, false)
        set(value) = prefs.edit { putBoolean(KEY_VIDEO_DANMAKU_ENABLED, value) }

    var videoDanmakuSizePercent: Int
        get() = prefs.getSafeInt(KEY_VIDEO_DANMAKU_SIZE, 100)
        set(value) = prefs.edit { putInt(KEY_VIDEO_DANMAKU_SIZE, value) }

    var videoDanmakuSpeedPercent: Int
        get() = prefs.getSafeInt(KEY_VIDEO_DANMAKU_SPEED, 100)
        set(value) = prefs.edit { putInt(KEY_VIDEO_DANMAKU_SPEED, value) }

    var videoDanmakuOpacityPercent: Int
        get() = prefs.getSafeInt(KEY_VIDEO_DANMAKU_OPACITY, 100)
        set(value) = prefs.edit { putInt(KEY_VIDEO_DANMAKU_OPACITY, value) }

    var videoDanmakuStrokePercent: Int
        get() = prefs.getSafeInt(KEY_VIDEO_DANMAKU_STROKE, 50)
        set(value) = prefs.edit { putInt(KEY_VIDEO_DANMAKU_STROKE, value) }

    var videoDanmakuShowScroll: Boolean
        get() = prefs.getBoolean(KEY_VIDEO_DANMAKU_SHOW_SCROLL, true)
        set(value) = prefs.edit { putBoolean(KEY_VIDEO_DANMAKU_SHOW_SCROLL, value) }

    var videoDanmakuShowTop: Boolean
        get() = prefs.getBoolean(KEY_VIDEO_DANMAKU_SHOW_TOP, true)
        set(value) = prefs.edit { putBoolean(KEY_VIDEO_DANMAKU_SHOW_TOP, value) }

    var videoDanmakuShowBottom: Boolean
        get() = prefs.getBoolean(KEY_VIDEO_DANMAKU_SHOW_BOTTOM, true)
        set(value) = prefs.edit { putBoolean(KEY_VIDEO_DANMAKU_SHOW_BOTTOM, value) }

    var videoDanmakuMaxScrollLines: Int
        get() = prefs.getSafeInt(KEY_VIDEO_DANMAKU_MAX_SCROLL_LINES, 0)
        set(value) = prefs.edit { putInt(KEY_VIDEO_DANMAKU_MAX_SCROLL_LINES, value) }

    var videoDanmakuMaxTopLines: Int
        get() = prefs.getSafeInt(KEY_VIDEO_DANMAKU_MAX_TOP_LINES, 0)
        set(value) = prefs.edit { putInt(KEY_VIDEO_DANMAKU_MAX_TOP_LINES, value) }

    var videoDanmakuMaxBottomLines: Int
        get() = prefs.getSafeInt(KEY_VIDEO_DANMAKU_MAX_BOTTOM_LINES, 0)
        set(value) = prefs.edit { putInt(KEY_VIDEO_DANMAKU_MAX_BOTTOM_LINES, value) }

    var videoDanmakuMaxScreenNum: Int
        get() = prefs.getSafeInt(KEY_VIDEO_DANMAKU_MAX_SCREEN_NUM, 0)
        set(value) = prefs.edit { putInt(KEY_VIDEO_DANMAKU_MAX_SCREEN_NUM, value) }

    var videoDanmakuSourceDanDan: Boolean
        get() = prefs.getBoolean(KEY_VIDEO_DANMAKU_SOURCE_DANDAN, true)
        set(value) = prefs.edit { putBoolean(KEY_VIDEO_DANMAKU_SOURCE_DANDAN, value) }

    var videoDanmakuSourceBilibili: Boolean
        get() = prefs.getBoolean(KEY_VIDEO_DANMAKU_SOURCE_BILIBILI, false)
        set(value) = prefs.edit { putBoolean(KEY_VIDEO_DANMAKU_SOURCE_BILIBILI, value) }

    var videoDanmakuSourceQq: Boolean
        get() = prefs.getBoolean(KEY_VIDEO_DANMAKU_SOURCE_QQ, false)
        set(value) = prefs.edit { putBoolean(KEY_VIDEO_DANMAKU_SOURCE_QQ, value) }

    var videoPlaybackSpeed: Float
        get() = prefs.getSafeInt(KEY_VIDEO_PLAYBACK_SPEED, 100) / 100f
        set(value) = prefs.edit { putInt(KEY_VIDEO_PLAYBACK_SPEED, (value * 100).toInt()) }

    var videoDefaultSpeed: Float
        get() = prefs.getSafeInt(KEY_VIDEO_DEFAULT_SPEED, 100) / 100f
        set(value) = prefs.edit { putInt(KEY_VIDEO_DEFAULT_SPEED, (value * 100).toInt()) }

    var videoSeekForwardMs: Int
        get() = prefs.getSafeInt(KEY_VIDEO_SEEK_FORWARD_MS, 10_000)
        set(value) = prefs.edit { putInt(KEY_VIDEO_SEEK_FORWARD_MS, value) }

    var videoSeekBackwardMs: Int
        get() = prefs.getSafeInt(KEY_VIDEO_SEEK_BACKWARD_MS, 10_000)
        set(value) = prefs.edit { putInt(KEY_VIDEO_SEEK_BACKWARD_MS, value) }

    var videoVolumeBoostEnabled: Boolean
        get() = prefs.getBoolean(KEY_VIDEO_VOLUME_BOOST, false)
        set(value) = prefs.edit { putBoolean(KEY_VIDEO_VOLUME_BOOST, value) }

    var videoAutoPictureInPicture: Boolean
        get() = prefs.getBoolean(KEY_VIDEO_AUTO_PICTURE_IN_PICTURE, false)
        set(value) = prefs.edit { putBoolean(KEY_VIDEO_AUTO_PICTURE_IN_PICTURE, value) }

    var videoAutoNextEnabled: Boolean
        get() = prefs.getBoolean(KEY_VIDEO_AUTO_NEXT, true)
        set(value) = prefs.edit { putBoolean(KEY_VIDEO_AUTO_NEXT, value) }

    var videoLandscapeSensorEnabled: Boolean
        get() = prefs.getBoolean(KEY_VIDEO_LANDSCAPE_SENSOR, false)
        set(value) = prefs.edit { putBoolean(KEY_VIDEO_LANDSCAPE_SENSOR, value) }

    var videoOrientation: VideoOrientation
        get() = prefs.getEnumValue(KEY_VIDEO_ORIENTATION, VideoOrientation.AUTO)
        set(value) = prefs.edit { putEnumValue(KEY_VIDEO_ORIENTATION, value) }

    /** The rotate button's last state, which [VideoOrientation.LAST_USED] reopens the player in. */
    var videoLastOrientationLandscape: Boolean
        get() = prefs.getBoolean(KEY_VIDEO_LAST_ORIENTATION_LANDSCAPE, true)
        set(value) = prefs.edit { putBoolean(KEY_VIDEO_LAST_ORIENTATION_LANDSCAPE, value) }

    var videoCacheSizeMb: Int
        get() = prefs.getSafeInt(KEY_VIDEO_CACHE_MB, 1024)
        set(value) = prefs.edit { putInt(KEY_VIDEO_CACHE_MB, value) }

    var thumbsCacheSizeMb: Int
        get() = prefs.getSafeInt(KEY_THUMBS_CACHE_MB, 256)
        set(value) = prefs.edit { putInt(KEY_THUMBS_CACHE_MB, value.coerceIn(32, 2048)) }

    var chapterThumbsCacheSizeMb: Int
        get() = prefs.getSafeInt(KEY_CHAPTER_THUMBS_CACHE_MB, 64)
        set(value) = prefs.edit { putInt(KEY_CHAPTER_THUMBS_CACHE_MB, value.coerceIn(16, 1024)) }

    var faviconCacheSizeMb: Int
        get() = prefs.getSafeInt(KEY_FAVICON_CACHE_MB, 8)
        set(value) = prefs.edit { putInt(KEY_FAVICON_CACHE_MB, value.coerceIn(4, 128)) }

    var pagesCacheSizeMb: Int
        get() = prefs.getSafeInt(KEY_PAGES_CACHE_MB, 200)
        set(value) = prefs.edit { putInt(KEY_PAGES_CACHE_MB, value.coerceIn(64, 4096)) }

    var novelCacheSizeMb: Int
        get() = prefs.getSafeInt(KEY_NOVEL_CACHE_MB, 100)
        set(value) = prefs.edit { putInt(KEY_NOVEL_CACHE_MB, value.coerceIn(32, 2048)) }

    var httpCacheSizeMb: Int
        get() = prefs.getSafeInt(KEY_HTTP_CACHE_MB_LIMIT, 250)
        set(value) = prefs.edit { putInt(KEY_HTTP_CACHE_MB_LIMIT, value.coerceIn(32, 2048)) }

    var videoProxyCacheSizeMb: Int
        get() = prefs.getSafeInt(KEY_VIDEO_PROXY_CACHE_MB, 1024)
        set(value) = prefs.edit { putInt(KEY_VIDEO_PROXY_CACHE_MB, value.coerceIn(128, 4096)) }

    var torrentCacheSizeMb: Int
        get() = prefs.getSafeInt(KEY_TORRENT_CACHE_MB, 4096)
        set(value) = prefs.edit { putInt(KEY_TORRENT_CACHE_MB, value.coerceIn(512, 16384)) }

    var videoDanmakuCacheSizeMb: Int
        get() = prefs.getSafeInt(KEY_VIDEO_DANMAKU_CACHE_MB, 64)
        set(value) = prefs.edit { putInt(KEY_VIDEO_DANMAKU_CACHE_MB, value.coerceIn(16, 1024)) }

    var ttsCacheSizeMb: Int
        get() = prefs.getSafeInt(KEY_TTS_CACHE_MB, 100)
        set(value) = prefs.edit { putInt(KEY_TTS_CACHE_MB, value.coerceIn(32, 2048)) }

    var videoAspectRatio: Int
        get() = prefs.getSafeInt(KEY_VIDEO_ASPECT_RATIO, 0)
        set(value) = prefs.edit { putInt(KEY_VIDEO_ASPECT_RATIO, value) }

    var videoDoubleTapSeekEnabled: Boolean
        get() = prefs.getBoolean(KEY_VIDEO_DOUBLE_TAP_SEEK_ENABLED, true)
        set(value) = prefs.edit { putBoolean(KEY_VIDEO_DOUBLE_TAP_SEEK_ENABLED, value) }

    /** Playback time one full-width horizontal swipe covers, in seconds; 0 means the whole video. */
    var videoSwipeSeekRangeSec: Int
        get() = prefs.getSafeInt(KEY_VIDEO_SWIPE_SEEK_RANGE_SEC, 0).coerceAtLeast(0)
        set(value) = prefs.edit { putInt(KEY_VIDEO_SWIPE_SEEK_RANGE_SEC, value.coerceAtLeast(0)) }

    var videoSubtitleFontSize: Float
        get() = prefs.getSafeFloat(KEY_VIDEO_SUBTITLE_FONT_SIZE, 18f)
        set(value) = prefs.edit { putFloat(KEY_VIDEO_SUBTITLE_FONT_SIZE, value) }

    var videoSubtitleBold: Boolean
        get() = prefs.getBoolean(KEY_VIDEO_SUBTITLE_BOLD, false)
        set(value) = prefs.edit { putBoolean(KEY_VIDEO_SUBTITLE_BOLD, value) }

    var videoSubtitleItalic: Boolean
        get() = prefs.getBoolean(KEY_VIDEO_SUBTITLE_ITALIC, false)
        set(value) = prefs.edit { putBoolean(KEY_VIDEO_SUBTITLE_ITALIC, value) }

    /** 0 = sans-serif, 1 = serif, 2 = monospace, 3 = imported font; maps to `SubtitleFontFamily`, unknown values use the default. */
    var videoSubtitleFontFamily: Int
        get() = prefs.getSafeInt(KEY_VIDEO_SUBTITLE_FONT_FAMILY, 0)
        set(value) = prefs.edit { putInt(KEY_VIDEO_SUBTITLE_FONT_FAMILY, value.coerceIn(0, 3)) }

    /** Maps to `SubtitleEdgeStyle`. */
    var videoSubtitleEdgeStyle: Int
        get() = prefs.getSafeInt(KEY_VIDEO_SUBTITLE_EDGE_STYLE, 0)
        set(value) = prefs.edit { putInt(KEY_VIDEO_SUBTITLE_EDGE_STYLE, value) }

    /** Stored file name of the imported subtitle font. */
    var videoSubtitleCustomFont: String?
        get() = prefs.getString(KEY_VIDEO_SUBTITLE_CUSTOM_FONT, null)
        set(value) = prefs.edit { putString(KEY_VIDEO_SUBTITLE_CUSTOM_FONT, value) }

    var videoSubtitleTextColor: Int
        get() = prefs.getSafeInt(KEY_VIDEO_SUBTITLE_TEXT_COLOR, android.graphics.Color.WHITE)
        set(value) = prefs.edit { putInt(KEY_VIDEO_SUBTITLE_TEXT_COLOR, value) }

    var videoSubtitleBorderColor: Int
        get() = prefs.getSafeInt(KEY_VIDEO_SUBTITLE_BORDER_COLOR, android.graphics.Color.BLACK)
        set(value) = prefs.edit { putInt(KEY_VIDEO_SUBTITLE_BORDER_COLOR, value) }

    var videoSubtitleBorderSize: Float
        get() = prefs.getSafeFloat(KEY_VIDEO_SUBTITLE_BORDER_SIZE, 8f)
        set(value) = prefs.edit { putFloat(KEY_VIDEO_SUBTITLE_BORDER_SIZE, value) }

    var videoSubtitleBgColor: Int
        get() = prefs.getSafeInt(KEY_VIDEO_SUBTITLE_BG_COLOR, 0x66000000)
        set(value) = prefs.edit { putInt(KEY_VIDEO_SUBTITLE_BG_COLOR, value) }

    /**
     * 0 = off, 1 = full-width bar, 2 = text block, 3 = per line; maps to `SubtitleBackgroundStyle`,
     * unknown values use the default style.
     */
    var videoSubtitleBackgroundStyle: Int
        get() = prefs.getSafeInt(KEY_VIDEO_SUBTITLE_BG_STYLE, 3)
        set(value) = prefs.edit { putInt(KEY_VIDEO_SUBTITLE_BG_STYLE, value.coerceIn(0, 3)) }

    var videoSubtitleBackgroundCornerRadius: Int
        get() = prefs.getSafeInt(KEY_VIDEO_SUBTITLE_BG_CORNER_RADIUS, 10).coerceIn(0, 32)
        set(value) = prefs.edit { putInt(KEY_VIDEO_SUBTITLE_BG_CORNER_RADIUS, value.coerceIn(0, 32)) }

    var videoSubtitleBackgroundPaddingHorizontal: Int
        get() = prefs.getSafeInt(KEY_VIDEO_SUBTITLE_BG_PADDING_H, 12).coerceIn(0, 32)
        set(value) = prefs.edit { putInt(KEY_VIDEO_SUBTITLE_BG_PADDING_H, value.coerceIn(0, 32)) }

    var videoSubtitleBackgroundPaddingVertical: Int
        get() = prefs.getSafeInt(KEY_VIDEO_SUBTITLE_BG_PADDING_V, 6).coerceIn(0, 24)
        set(value) = prefs.edit { putInt(KEY_VIDEO_SUBTITLE_BG_PADDING_V, value.coerceIn(0, 24)) }

    var videoSubtitleAlignX: Int
        get() = prefs.getSafeInt(KEY_VIDEO_SUBTITLE_ALIGN_X, 1) // 0=left, 1=center, 2=right
        set(value) = prefs.edit { putInt(KEY_VIDEO_SUBTITLE_ALIGN_X, value) }

    var videoSubtitlePosition: Int
        get() = prefs.getSafeInt(KEY_VIDEO_SUBTITLE_POSITION, 80)
        set(value) = prefs.edit { putInt(KEY_VIDEO_SUBTITLE_POSITION, value) }

    /**
     * Draws the video on a texture so the player's glass controls blur and refract it for real. Off by default: a
     * texture cannot show protected content, handles HDR worse and costs more power than the default surface.
     */
    var isVideoGlassControlsEnabled: Boolean
        get() = prefs.getBoolean(KEY_VIDEO_GLASS_CONTROLS, false)
        set(value) = prefs.edit { putBoolean(KEY_VIDEO_GLASS_CONTROLS, value) }

    /** Percent of an episode's duration from which history records it as watched. */
    var videoWatchedThreshold: Int
        get() = prefs.getSafeInt(KEY_VIDEO_WATCHED_THRESHOLD, VIDEO_WATCHED_THRESHOLD_DEFAULT)
            .coerceIn(VIDEO_WATCHED_THRESHOLD_RANGE)
        set(value) = prefs.edit { putInt(KEY_VIDEO_WATCHED_THRESHOLD, value.coerceIn(VIDEO_WATCHED_THRESHOLD_RANGE)) }

    /** Height the player starts streams at, or 0 to follow the source's default. */
    var videoStreamingQuality: Int
        get() = prefs.getSafeInt(KEY_VIDEO_STREAMING_QUALITY, 0)
        set(value) = prefs.edit { putInt(KEY_VIDEO_STREAMING_QUALITY, value) }

    /**
     * Quality preference used only when resolving background video downloads.
     * It intentionally has its own key so playback quality changes do not silently
     * increase the size of future offline downloads.
     */
    var preferredDownloadVideoQuality: String
        get() = prefs.getString(KEY_DOWNLOADS_VIDEO_QUALITY, "1080p, 720p, 480p") ?: "1080p, 720p, 480p"
        set(value) = prefs.edit { putString(KEY_DOWNLOADS_VIDEO_QUALITY, value) }

    /** Package that the "external app" download action opens; `null` asks every time. Built-in stays the default. */
    var externalDownloaderPackage: String?
        get() = prefs.getString(KEY_DOWNLOADS_EXTERNAL_APP, null)?.takeIf { it.isNotBlank() }
        set(value) = prefs.edit { putString(KEY_DOWNLOADS_EXTERNAL_APP, value) }

    var isDownloadNovelImagesEnabled: Boolean
        get() = prefs.getBoolean(KEY_DOWNLOADS_NOVEL_IMAGES, true)
        set(value) = prefs.edit { putBoolean(KEY_DOWNLOADS_NOVEL_IMAGES, value) }

    val defaultReaderMode: ReaderMode
        get() = prefs.getEnumValue(KEY_READER_MODE, ReaderMode.STANDARD)

    val isReaderModeDetectionEnabled: Boolean
        get() = if (EditionProfile.isPure) true else prefs.getBoolean(KEY_READER_MODE_DETECT, true)

    /**
     * Reading direction of the continuous-horizontal mode.
     *
     * A preference of its own rather than another [ReaderMode] value: the mode describes how pages
     * are laid out, the direction is what the scene engine consumes, and folding the two together
     * in the mode enum is exactly the legacy coupling the reader architecture moved away from.
     */
    var isContinuousHorizontalReversed: Boolean
        get() = prefs.getBoolean(KEY_READER_CONTINUOUS_HORIZONTAL_REVERSED, false)
        set(value) = prefs.edit { putBoolean(KEY_READER_CONTINUOUS_HORIZONTAL_REVERSED, value) }

    var isHistoryGroupingEnabled: Boolean
        get() = prefs.getBoolean(KEY_HISTORY_GROUPING, true)
        set(value) = prefs.edit { putBoolean(KEY_HISTORY_GROUPING, value) }

    var isUpdatedGroupingEnabled: Boolean
        get() = prefs.getBoolean(KEY_UPDATED_GROUPING, true)
        set(value) = prefs.edit { putBoolean(KEY_UPDATED_GROUPING, value) }

    var isFeedHeaderVisible: Boolean
        get() = prefs.getBoolean(KEY_FEED_HEADER, true)
        set(value) = prefs.edit { putBoolean(KEY_FEED_HEADER, value) }

    var feedLimit: Int
        get() = prefs.getSafeInt(KEY_FEED_LIMIT, 200)
        set(value) = prefs.edit { putInt(KEY_FEED_LIMIT, value) }

    var dismissedFeedEntries: Set<String>
        get() = prefs.getStringSet(KEY_DISMISSED_FEED_ENTRIES, emptySet()).orEmpty()
        set(value) = prefs.edit { putStringSet(KEY_DISMISSED_FEED_ENTRIES, value) }

    var progressIndicatorMode: ProgressIndicatorMode
        get() = prefs.getEnumValue(KEY_PROGRESS_INDICATORS, ProgressIndicatorMode.PERCENT_READ)
        set(value) = prefs.edit { putEnumValue(KEY_PROGRESS_INDICATORS, value) }

    enum class LoadingCircleStyle(val value: String) {
        THICK_STRAIGHT("thick_straight"),
        THICK_WAVY("thick_wavy"),
        THIN_STRAIGHT("thin_straight"),
        THIN_WAVY("thin_wavy");

        companion object {
            fun fromValue(value: String?): LoadingCircleStyle =
                entries.find { it.value == value } ?: THICK_WAVY
        }
    }

    var loadingCircleStyle: LoadingCircleStyle
        get() = LoadingCircleStyle.fromValue(prefs.getString(KEY_LOADING_CIRCLE_STYLE, LoadingCircleStyle.THICK_WAVY.value))
        set(value) = prefs.edit { putString(KEY_LOADING_CIRCLE_STYLE, value.value) }

    var railAnimationIntensityPercent: Int
        get() = prefs.getSafeInt(KEY_RAIL_ANIMATION_INTENSITY, 100).coerceIn(0, 300)
        set(value) = prefs.edit { putInt(KEY_RAIL_ANIMATION_INTENSITY, value.coerceIn(0, 300)) }

    var cornerRadius: Int
        get() = prefs.getString(KEY_POPUP_RADIUS, "-1")?.toIntOrNull()
            ?.takeIf { it in CORNER_RADIUS_ALLOWED_VALUES } ?: -1
        set(value) = prefs.edit { putString(KEY_POPUP_RADIUS, value.takeIf { it in CORNER_RADIUS_ALLOWED_VALUES }?.toString() ?: "-1") }

    /**
     * The badges a cover card shows. Only which ones: where each sits is fixed by its kind (see
     * ContentCardBadgeGroups). Until this is first saved it reads as everything the four former
     * per-corner settings held, each with its old default, so earlier choices carry over.
     */
    var cardBadges: Set<String>
        get() = prefs.getStringSet(KEY_CARD_BADGES, null) ?: legacyCornerBadges()
        set(value) = prefs.edit { putStringSet(KEY_CARD_BADGES, value) }

    private fun legacyCornerBadges(): Set<String> = buildSet {
        addAll(prefs.getStringSet(KEY_BADGES_TOP_LEFT, null) ?: setOf("tracker"))
        addAll(prefs.getStringSet(KEY_BADGES_TOP_RIGHT, null) ?: setOf("score", "pin"))
        addAll(prefs.getStringSet(KEY_BADGES_BOTTOM_LEFT, null) ?: setOf("favorite", "saved"))
        addAll(prefs.getStringSet(KEY_BADGES_BOTTOM_RIGHT, null) ?: setOf("nsfw"))
    }

    /** Whether the reading-status badge is selected. */
    val isReadingStatusBadgeEnabled: Boolean
        get() = "reading_status" in cardBadges

    var popupRadius: Int
        get() = cornerRadius
        set(value) { cornerRadius = value }


    var glassImmersiveStrengthPercent: Int
        get() = prefs.getSafeInt(
            KEY_GLASS_IMMERSIVE_STRENGTH,
            100,
        ).coerceIn(0, 100)
        set(value) = prefs.edit { putInt(KEY_GLASS_IMMERSIVE_STRENGTH, value.coerceIn(0, 100)) }

    /** Resolution of the backdrop that glass and edge blurs are computed from; lower is cheaper on the GPU. */
    var glassBlurQuality: GlassBlurQuality
        get() = prefs.getEnumValue(KEY_GLASS_BLUR_QUALITY, GlassBlurQuality.BALANCED)
        set(value) = prefs.edit { putEnumValue(KEY_GLASS_BLUR_QUALITY, value) }

    /** Whether the main shell draws its top immersive layer (tint and blur under the status bar and top bar). */
    var isGlassImmersiveTopEnabled: Boolean
        get() = if (EditionProfile.isPure) true else prefs.getBoolean(KEY_GLASS_IMMERSIVE_TOP, true)
        set(value) = prefs.edit { putBoolean(KEY_GLASS_IMMERSIVE_TOP, value) }

    /** Whether the main shell draws its bottom immersive layer; the floating glass bottom bar does not need it. */
    var isGlassImmersiveBottomEnabled: Boolean
        get() = if (EditionProfile.isPure) false else prefs.getBoolean(KEY_GLASS_IMMERSIVE_BOTTOM, false)
        set(value) = prefs.edit { putBoolean(KEY_GLASS_IMMERSIVE_BOTTOM, value) }

    /** Blur radius (dp) of the main shell's top/bottom immersive edges; 0 keeps the plain tint gradient. */
    var glassEdgeBlurRadiusDp: Int
        get() = if (EditionProfile.isPure) {
            0
        } else {
            prefs.getSafeInt(
                KEY_GLASS_EDGE_BLUR,
                GLASS_EDGE_BLUR_DEFAULT_DP,
            ).coerceIn(0, GLASS_EDGE_BLUR_MAX_DP)
        }
        set(value) = prefs.edit { putInt(KEY_GLASS_EDGE_BLUR, value.coerceIn(0, GLASS_EDGE_BLUR_MAX_DP)) }

    var isGlassEffectEnabled: Boolean
        get() = if (EditionProfile.isPure) false else prefs.getBoolean(KEY_GLASS_EFFECT_ENABLED, true)
        set(value) = prefs.edit { putBoolean(KEY_GLASS_EFFECT_ENABLED, value) }

    // --- Glass Finish Tuner (ADR 0001) ---
    // Six JSON scope configs (Global + 5 chrome roles), stored via kotlinx
    // serialization. Raw string accessors keep the encoding in GlassTuning.
    fun glassTuningRaw(scope: GlassTuningScope): String? = prefs.getString(scope.storageKey, null)

    fun setGlassTuningRaw(scope: GlassTuningScope, raw: String) {
        prefs.edit { putString(scope.storageKey, raw) }
    }

    fun removeGlassTuning(scope: GlassTuningScope) {
        prefs.edit { remove(scope.storageKey) }
    }

    // User-saved glass presets: one JSON list, encoded by GlassTuning.
    fun customGlassPresetsRaw(): String? = prefs.getString(KEY_CUSTOM_GLASS_PRESETS, null)

    fun setCustomGlassPresetsRaw(raw: String) {
        prefs.edit { putString(KEY_CUSTOM_GLASS_PRESETS, raw) }
    }

    fun removeCustomGlassPresets() {
        prefs.edit { remove(KEY_CUSTOM_GLASS_PRESETS) }
    }

    var incognitoModeForNsfw: TriStateOption
        get() = prefs.getEnumValue(KEY_INCOGNITO_NSFW, TriStateOption.ASK)
        set(value) = prefs.edit { putEnumValue(KEY_INCOGNITO_NSFW, value) }

    /** Whether the public source score snapshot may be downloaded; off until the reader opts in. */
    var isSourceScoreDownloadEnabled: Boolean
        get() = sourceScoreLocalPrefs.getBoolean(KEY_SOURCE_SCORE_DOWNLOAD, false)
        set(value) = sourceScoreLocalPrefs.edit { putBoolean(KEY_SOURCE_SCORE_DOWNLOAD, value) }

    /** Whether scores of adult sources may be used (the snapshot still holds only what it holds). */
    var isSourceScoreAdultEnabled: Boolean
        get() = sourceScoreLocalPrefs.getBoolean(KEY_SOURCE_SCORE_ADULT, false)
        set(value) = sourceScoreLocalPrefs.edit { putBoolean(KEY_SOURCE_SCORE_ADULT, value) }

    /** The region whose public snapshot is asked for; defaults to the system time zone's region. */
    var sourceScoreRegion: SourceScoreRegion
        get() = SourceScoreRegion.of(sourceScoreLocalPrefs.getString(KEY_SOURCE_SCORE_REGION, null))
            ?: SourceScoreRegion.ofTimeZone(java.util.TimeZone.getDefault().id)
        set(value) = sourceScoreLocalPrefs.edit { putString(KEY_SOURCE_SCORE_REGION, value.name) }

    /** Device-local state of the score downloader, encoded by `SourceScoreSyncState`. */
    var sourceScoreSyncState: String?
        get() = sourceScoreLocalPrefs.getString(KEY_SOURCE_SCORE_SYNC_STATE, null)
        set(value) {
            updateSourceScoreSyncState(value)
        }

    /** Whether the reader voluntarily uploads anonymous daily availability counts; off by default and never in Pure. */
    var isSourceScoreUploadEnabled: Boolean
        get() = if (EditionProfile.isPure) false else uploadPrefs.getBoolean(KEY_SOURCE_SCORE_UPLOAD, false)
        set(value) {
            updateSourceScoreUpload(value, sourceScoreUploadSince)
        }

    /** First UTC day (days since the epoch) whose counts may be uploaded; written when upload is turned on. */
    var sourceScoreUploadSince: Long
        get() = uploadPrefs.getLong(KEY_SOURCE_SCORE_UPLOAD_SINCE, 0L)
        set(value) {
            updateSourceScoreUpload(isSourceScoreUploadEnabled, value)
        }

    /** Device-local upload and withdrawal bookkeeping, encoded by `SourceScoreUploadState`. */
    var sourceScoreUploadState: String?
        get() = uploadPrefs.getString(KEY_SOURCE_SCORE_UPLOAD_STATE, null)
        set(value) {
            updateSourceScoreUploadState(value)
        }

    /** Commits the downloader's device-local state, restoring the old value in memory when the commit fails. */
    fun updateSourceScoreSyncState(value: String?): Boolean {
        val before = sourceScoreLocalPrefs.getString(KEY_SOURCE_SCORE_SYNC_STATE, null)
        val editor = sourceScoreLocalPrefs.edit()
        if (value == null) editor.remove(KEY_SOURCE_SCORE_SYNC_STATE) else editor.putString(KEY_SOURCE_SCORE_SYNC_STATE, value)
        val committed = editor.commit()
        if (!committed) {
            val restore = sourceScoreLocalPrefs.edit()
            if (before == null) restore.remove(KEY_SOURCE_SCORE_SYNC_STATE) else restore.putString(KEY_SOURCE_SCORE_SYNC_STATE, before)
            restore.commit()
        }
        return committed
    }

    /**
     * Atomically records the upload switch, its first full UTC day and upload/withdrawal bookkeeping in one
     * `commit()`. Returns false and restores the previous in-memory snapshot when the commit fails.
     */
    fun updateSourceScoreUpload(enabled: Boolean, since: Long, state: String?): Boolean =
        commitUploadPrefs { editor ->
            editor.putBoolean(KEY_SOURCE_SCORE_UPLOAD, enabled && !EditionProfile.isPure)
            editor.putLong(KEY_SOURCE_SCORE_UPLOAD_SINCE, if (enabled) since else 0L)
            if (state == null) {
                editor.remove(KEY_SOURCE_SCORE_UPLOAD_STATE)
            } else {
                editor.putString(KEY_SOURCE_SCORE_UPLOAD_STATE, state)
            }
        }

    fun updateSourceScoreUpload(enabled: Boolean, since: Long): Boolean =
        updateSourceScoreUpload(enabled, since, sourceScoreUploadState)

    /** Writes the upload state with `commit()` so withdrawal bookkeeping is durable before the UI reports success. */
    fun updateSourceScoreUploadState(value: String?): Boolean =
        commitUploadPrefs { editor ->
            if (value == null) {
                editor.remove(KEY_SOURCE_SCORE_UPLOAD_STATE)
            } else {
                editor.putString(KEY_SOURCE_SCORE_UPLOAD_STATE, value)
            }
        }

    private inline fun commitUploadPrefs(configure: (SharedPreferences.Editor) -> Unit): Boolean {
        val before = uploadPrefs.all
        val editor = uploadPrefs.edit()
        configure(editor)
        val committed = editor.commit()
        if (!committed) {
            val restore = uploadPrefs.edit()
            restore.clear()
            before.forEach { (key, value) -> restore.putSnapshotValue(key, value) }
            restore.commit()
        }
        return committed
    }

    private fun SharedPreferences.Editor.putSnapshotValue(key: String, value: Any?) {
        when (value) {
            null -> remove(key)
            is Boolean -> putBoolean(key, value)
            is Int -> putInt(key, value)
            is Long -> putLong(key, value)
            is Float -> putFloat(key, value)
            is String -> putString(key, value)
            is Set<*> -> putStringSet(key, value.filterIsInstance<String>().toSet())
            else -> Unit
        }
    }

    /**
     * Older builds kept the upload switch, start day and bookkeeping, as well as the score download/adult switches,
     * region and sync state, in the default preference file. They never leave this device and must not be backed up
     * or inherited: remove them once. For the upload keys, when a usable local key and recent upload/withdraw days
     * exist, conservatively carry the withdrawal queue into the local upload file first; the score download/adult
     * keys are only deleted so an old system backup cannot silently turn those switches on.
     *
     * Returns true only after the legacy keys are confirmed absent from the default preference file. On a failed
     * local migration or failed removal commit the original legacy records are kept for the next retry and false is
     * returned; the system backup gate relies on this.
     */
    fun migrateLegacySourceScoreUploadPrefs(): Boolean {
        val uploadLegacyKeys = listOf(KEY_SOURCE_SCORE_UPLOAD, KEY_SOURCE_SCORE_UPLOAD_SINCE, KEY_SOURCE_SCORE_UPLOAD_STATE)
        val localLegacyKeys = SOURCE_SCORE_LOCAL_KEYS.toList()
        val uploadKeysPresent = uploadLegacyKeys.filter { prefs.contains(it) }
        val localKeysPresent = localLegacyKeys.filter { prefs.contains(it) }
        if (uploadKeysPresent.isEmpty() && localKeysPresent.isEmpty()) return true
        if (uploadKeysPresent.isNotEmpty()) {
            val legacyState = runCatching {
                SourceScoreUploadState.decode(prefs.getString(KEY_SOURCE_SCORE_UPLOAD_STATE, null))
            }.getOrDefault(SourceScoreUploadState())
            val today = SourceScoreDays.today(System.currentTimeMillis())
            val range = (today - 7L)..(today - 1L)
            val legacyDays = LinkedHashSet<Long>().apply {
                addAll(legacyState.withdrawDays.filter { it in range })
                addAll(legacyState.uploadedDays.filter { it in range })
                addAll(legacyState.attemptedDays.filter { it in range })
            }
            if (legacyDays.isNotEmpty() && hasUsableLocalUploadKey()) {
                val existingState = SourceScoreUploadState.decode(uploadPrefs.getString(KEY_SOURCE_SCORE_UPLOAD_STATE, null))
                val existingEnabled = if (EditionProfile.isPure) false else uploadPrefs.getBoolean(KEY_SOURCE_SCORE_UPLOAD, false)
                val existingSince = uploadPrefs.getLong(KEY_SOURCE_SCORE_UPLOAD_SINCE, 0L)
                val merged = existingState.copy(
                    withdrawDays = LinkedHashSet<Long>().apply {
                        addAll(existingState.withdrawDays.filter { it in range })
                        addAll(legacyDays)
                    },
                    attemptedDays = LinkedHashSet<Long>().apply {
                        addAll(existingState.attemptedDays.filter { it in range })
                        addAll(legacyState.attemptedDays.filter { it in range })
                    },
                    lastSubmittedAt = maxOf(existingState.lastSubmittedAt, legacyState.lastSubmittedAt),
                    lastSubmittedDay = maxOf(existingState.lastSubmittedDay, legacyState.lastSubmittedDay),
                    nextAttemptAt = maxOf(existingState.nextAttemptAt, legacyState.nextAttemptAt),
                )
                val migrated = commitUploadPrefs { editor ->
                    editor.putBoolean(KEY_SOURCE_SCORE_UPLOAD, existingEnabled && !EditionProfile.isPure)
                    editor.putLong(KEY_SOURCE_SCORE_UPLOAD_SINCE, if (existingEnabled) existingSince else 0L)
                    editor.putString(KEY_SOURCE_SCORE_UPLOAD_STATE, merged.encode())
                }
                if (!migrated) return false
            }
        }
        val legacyKeys = uploadKeysPresent + localKeysPresent
        val before = legacyKeys.associateWith { key -> prefs.all[key] }
        val removed = prefs.edit().apply { legacyKeys.forEach(::remove) }.commit()
        if (!removed) {
            // AOSP's commit updates memory before the disk write; restore the legacy records in memory too so the
            // next process, startup migration or backup gate still sees them and can retry.
            val restore = prefs.edit()
            before.forEach { (key, value) ->
                if (value == null) restore.remove(key) else restore.putSnapshotValue(key, value)
            }
            restore.commit()
            return false
        }
        return legacyKeys.none { prefs.contains(it) }
    }

    private fun hasUsableLocalUploadKey(): Boolean {
        val keyPrefs = runCatching {
            context.getSharedPreferences(SourceScoreKeyStore.PREFS, Context.MODE_PRIVATE)
        }.getOrNull() ?: return false
        val sealed = keyPrefs.getString(SourceScoreKeyStore.KEY_SEALED, null)
        val iv = keyPrefs.getString(SourceScoreKeyStore.KEY_IV, null)
        if (sealed.isNullOrBlank() || iv.isNullOrBlank()) return false
        return runCatching {
            when (SourceScoreKeyStore(context).read()) {
                is SourceScoreUploadKeyState.Present -> true
                SourceScoreUploadKeyState.TransientUnavailable -> true
                SourceScoreUploadKeyState.NotFound,
                SourceScoreUploadKeyState.Corrupted -> false
            }
        }.getOrDefault(false)
    }

    var isIncognitoModeEnabled: Boolean
        get() = prefs.getBoolean(KEY_INCOGNITO_MODE, false)
        set(value) = prefs.edit { putBoolean(KEY_INCOGNITO_MODE, value) }

    val isReaderMultiTaskEnabled: Boolean
        get() = prefs.getBoolean(KEY_READER_MULTITASK, false)

    var isChaptersReverse: Boolean
        get() = prefs.getBoolean(KEY_REVERSE_CHAPTERS, false)
        set(value) = prefs.edit { putBoolean(KEY_REVERSE_CHAPTERS, value) }

    var isChaptersGridView: Boolean
        get() = prefs.getBoolean(KEY_GRID_VIEW_CHAPTERS, false)
        set(value) = prefs.edit { putBoolean(KEY_GRID_VIEW_CHAPTERS, value) }

    var isHideReadChapters: Boolean
        get() = prefs.getBoolean(KEY_HIDE_READ_CHAPTERS, false)
        set(value) = prefs.edit { putBoolean(KEY_HIDE_READ_CHAPTERS, value) }

    var keepReadChaptersDimmed: Boolean
        get() = prefs.getBoolean(KEY_KEEP_READ_CHAPTERS_DIMMED, true)
        set(value) = prefs.edit { putBoolean(KEY_KEEP_READ_CHAPTERS_DIMMED, value) }

    var isMergeRepeatedChapters: Boolean
        get() = prefs.getBoolean(KEY_MERGE_REPEATED_CHAPTERS, false)
        set(value) = prefs.edit { putBoolean(KEY_MERGE_REPEATED_CHAPTERS, value) }

    /** Per-chapter download button in the chapter directory; the panel more menu toggles it. */
    var isChapterDownloadButtonVisible: Boolean
        get() = prefs.getBoolean(KEY_CHAPTER_DOWNLOAD_BUTTON, true)
        set(value) = prefs.edit { putBoolean(KEY_CHAPTER_DOWNLOAD_BUTTON, value) }

    /** Per-chapter translate button in the chapter directory; the panel more menu toggles it. */
    var isChapterTranslateButtonVisible: Boolean
        get() = if (EditionProfile.isPure) false else prefs.getBoolean(KEY_CHAPTER_TRANSLATE_BUTTON, true)
        set(value) = prefs.edit { putBoolean(KEY_CHAPTER_TRANSLATE_BUTTON, value) }

    /**
     * First-page thumbnails for chapters of image sources whose chapters carry no artwork of their own. Off by
     * default: each visible chapter costs a page-list request. The panel more menu toggles it.
     */
    var isChapterThumbnailsEnabled: Boolean
        get() = prefs.getBoolean(KEY_CHAPTER_THUMBNAILS, false)
        set(value) = prefs.edit { putBoolean(KEY_CHAPTER_THUMBNAILS, value) }

    var zoomMode: ZoomMode
        get() = prefs.getEnumValue(KEY_ZOOM_MODE, ZoomMode.FIT_CENTER)
        set(value) = prefs.edit { putEnumValue(KEY_ZOOM_MODE, value) }

    var isReaderPanBeforePageTurnEnabled: Boolean
        get() = prefs.getBoolean(KEY_READER_PAN_BEFORE_TURN, true)
        set(value) = prefs.edit { putBoolean(KEY_READER_PAN_BEFORE_TURN, value) }

    var trackSources: Set<String>
        get() = prefs.getStringSet(KEY_TRACK_SOURCES, null) ?: setOf(TRACK_FAVOURITES)
        set(value) = prefs.edit { putStringSet(KEY_TRACK_SOURCES, value) }

    var appPassword: String?
        get() = prefs.getString(KEY_APP_PASSWORD, null)
        set(value) = prefs.edit {
            if (value != null) putString(KEY_APP_PASSWORD, value) else remove(KEY_APP_PASSWORD)
        }

    var isAppPasswordNumeric: Boolean
        get() = prefs.getBoolean(KEY_APP_PASSWORD_NUMERIC, false)
        set(value) = prefs.edit { putBoolean(KEY_APP_PASSWORD_NUMERIC, value) }

    var searchSuggestionTypes: Set<SearchSuggestionType>
        get() = prefs.getStringSet(KEY_SEARCH_SUGGESTION_TYPES, null)?.let { stringSet ->
            stringSet.mapNotNullTo(EnumSet.noneOf(SearchSuggestionType::class.java)) { x ->
                SearchSuggestionType.entries.firstOrNull { it.name == x }
            }.ifEmpty {
                if (stringSet.isEmpty()) emptySet() else EnumSet.allOf(SearchSuggestionType::class.java)
            }
        } ?: EnumSet.allOf(SearchSuggestionType::class.java)
        set(value) = prefs.edit { putStringSet(KEY_SEARCH_SUGGESTION_TYPES, value.mapToSet { it.name }) }

    var isBiometricProtectionEnabled: Boolean
        get() = prefs.getBoolean(KEY_PROTECT_APP_BIOMETRIC, true)
        set(value) = prefs.edit { putBoolean(KEY_PROTECT_APP_BIOMETRIC, value) }

    var isMirrorSwitchingEnabled: Boolean
        get() = prefs.getBoolean(KEY_MIRROR_SWITCHING, false)
        set(value) = prefs.edit { putBoolean(KEY_MIRROR_SWITCHING, value) }

    var isExitConfirmationEnabled: Boolean
        get() = prefs.getBoolean(KEY_EXIT_CONFIRM, false)
        set(value) = prefs.edit { putBoolean(KEY_EXIT_CONFIRM, value) }

    var isDynamicShortcutsEnabled: Boolean
        get() = prefs.getBoolean(KEY_SHORTCUTS, true)
        set(value) = prefs.edit { putBoolean(KEY_SHORTCUTS, value) }

    val isUnstableUpdatesAllowed: Boolean
        get() = prefs.getBoolean(KEY_UPDATES_UNSTABLE, false)

    var isPagesTabEnabled: Boolean
        get() = prefs.getBoolean(KEY_PAGES_TAB, true)
        set(value) = prefs.edit { putBoolean(KEY_PAGES_TAB, value) }

    var isDetailsTranslateButtonVisible: Boolean
        get() = if (EditionProfile.isPure) false else prefs.getBoolean(KEY_DETAILS_TRANSLATE_BUTTON, true)
        set(value) = prefs.edit { putBoolean(KEY_DETAILS_TRANSLATE_BUTTON, value) }

    var isModernDetailsDockEnabled: Boolean
        get() = prefs.getBoolean(KEY_MODERN_DETAILS_DOCK, true)
        set(value) = prefs.edit { putBoolean(KEY_MODERN_DETAILS_DOCK, value) }

    var defaultDetailsTab: Int
        get() = if (isPagesTabEnabled) {
            val raw = prefs.getString(KEY_DETAILS_TAB, null)?.toIntOrNull() ?: -1
            if (raw == -1) {
                lastDetailsTab
            } else {
                raw
            }.coerceIn(0, 2)
        } else {
            0
        }
        set(value) = prefs.edit { putString(KEY_DETAILS_TAB, value.toString()) }

    var lastDetailsTab: Int
        get() = prefs.getSafeInt(KEY_DETAILS_LAST_TAB, 0)
        set(value) = prefs.edit { putInt(KEY_DETAILS_LAST_TAB, value) }

    val isContentPrefetchEnabled: Boolean
        get() {
            if (isBackgroundNetworkRestricted()) {
                return false
            }
            val policy =
                NetworkPolicy.from(prefs.getString(KEY_PREFETCH_CONTENT, null), NetworkPolicy.NEVER)
            return policy.isNetworkAllowed(connectivityManager)
        }

    var contentPrefetchPolicy: NetworkPolicy
        get() = NetworkPolicy.from(prefs.getString(KEY_PREFETCH_CONTENT, null), NetworkPolicy.NEVER)
        set(value) = prefs.edit {
            putString(KEY_PREFETCH_CONTENT, when (value) {
                NetworkPolicy.ALWAYS -> "1"
                NetworkPolicy.NON_METERED -> "2"
                NetworkPolicy.NEVER -> "0"
            })
        }

    var sourcesSortOrder: SourcesSortOrder
        get() = prefs.getEnumValue(KEY_SOURCES_ORDER, SourcesSortOrder.MANUAL)
        set(value) = prefs.edit { putEnumValue(KEY_SOURCES_ORDER, value) }

    var isSourcesGroupedByLanguage: Boolean
        get() = prefs.getBoolean(KEY_SOURCES_GROUPED_BY_LANGUAGE, false)
        set(value) = prefs.edit { putBoolean(KEY_SOURCES_GROUPED_BY_LANGUAGE, value) }

    var exploreSourcePills: Boolean
        get() = prefs.getBoolean(KEY_EXPLORE_SOURCE_PILLS, true)
        set(value) = prefs.edit { putBoolean(KEY_EXPLORE_SOURCE_PILLS, value) }

    var exploreStackCategories: Boolean
        get() = prefs.getBoolean(KEY_EXPLORE_STACK_CATEGORIES, false)
        set(value) = prefs.edit { putBoolean(KEY_EXPLORE_STACK_CATEGORIES, value) }

    /** Rows of sources the Explore page shows before collapsing the rest into "+N"; [EXPLORE_SOURCE_ROWS_ALL] shows all. */
    var exploreSourceRows: Int
        get() = prefs.getSafeInt(KEY_EXPLORE_SOURCE_ROWS, EXPLORE_SOURCE_ROWS_DEFAULT)
            .let { if (it == EXPLORE_SOURCE_ROWS_ALL) it else it.coerceIn(1, 12) }
        set(value) = prefs.edit { putInt(KEY_EXPLORE_SOURCE_ROWS, value) }

    var isSourcesGridMode: Boolean
        get() = prefs.getBoolean(KEY_SOURCES_GRID, true)
        set(value) = prefs.edit { putBoolean(KEY_SOURCES_GRID, value) }

    var isEmptySourcesHiddenInExplore: Boolean
        get() = prefs.getBoolean(KEY_EXPLORE_HIDE_EMPTY_SOURCES, false)
        set(value) = prefs.edit { putBoolean(KEY_EXPLORE_HIDE_EMPTY_SOURCES, value) }

    var explorePage: ExplorePage
        get() = prefs.getEnumValue(KEY_EXPLORE_PAGE, ExplorePage.SOURCES)
        set(value) = prefs.edit { putEnumValue(KEY_EXPLORE_PAGE, value) }

    var activeTvBoxRepositoryId: String?
        get() = prefs.getString(KEY_ACTIVE_TVBOX_REPOSITORY, null)
        set(value) = prefs.edit { putString(KEY_ACTIVE_TVBOX_REPOSITORY, value) }

    var isShowSourceOnCards: Boolean
        get() = prefs.getBoolean(KEY_SHOW_SOURCE_ON_CARDS, false)
        set(value) {
            prefs.edit { putBoolean(KEY_SHOW_SOURCE_ON_CARDS, value) }
        }

    /** Whether the favourites screen warns about sources that look broken. */
    var isSourceHealthBannerEnabled: Boolean
        get() = prefs.getBoolean(KEY_SOURCE_HEALTH_BANNER, true)
        set(value) {
            prefs.edit { putBoolean(KEY_SOURCE_HEALTH_BANNER, value) }
        }

    var showExtraInfoOnCards: Boolean
        get() = prefs.getBoolean(KEY_SHOW_EXTRA_INFO_ON_CARDS, false)
        set(value) {
            prefs.edit { putBoolean(KEY_SHOW_EXTRA_INFO_ON_CARDS, value) }
        }

    var isSharedElementTransitionsEnabled: Boolean
        get() = prefs.getBoolean(KEY_SHARED_ELEMENT_TRANSITIONS, false)
        set(value) {
            prefs.edit { putBoolean(KEY_SHARED_ELEMENT_TRANSITIONS, value) }
        }

    var listToDetailsTransition: ListToDetailsTransition
        get() = prefs.getEnumValue(KEY_LIST_TO_DETAILS_TRANSITION, ListToDetailsTransition.HERO_EXPAND)
        set(value) {
            prefs.edit { putEnumValue(KEY_LIST_TO_DETAILS_TRANSITION, value) }
        }

    var detailsTransitionSpeedPercent: Int
        get() = prefs.getSafeInt(KEY_DETAILS_TRANSITION_SPEED, 100).coerceIn(DETAILS_TRANSITION_SPEED_RANGE)
        set(value) = prefs.edit { putInt(KEY_DETAILS_TRANSITION_SPEED, value.coerceIn(DETAILS_TRANSITION_SPEED_RANGE)) }

    var isReducedVisualEffectsEnabled: Boolean
        get() = if (EditionProfile.isPure) false else prefs.getBoolean(KEY_REDUCED_VISUAL_EFFECTS, false)
        set(value) = prefs.edit { putBoolean(KEY_REDUCED_VISUAL_EFFECTS, value) }

    var sourcesVersion: Int
        get() = prefs.getSafeInt(KEY_SOURCES_VERSION, 0)
        set(value) = prefs.edit { putInt(KEY_SOURCES_VERSION, value) }

    var isAllSourcesEnabled: Boolean
        get() = false
        set(@Suppress("UNUSED_PARAMETER") value) {
            clearDeprecatedAllSourcesEnabledFlag()
        }

    var jarPriorityOrder: String
        get() = prefs.getString(KEY_JAR_PRIORITY_ORDER, DEFAULT_JAR_PRIORITY_ORDER_VALUE).orEmpty()
        set(value) = prefs.edit { putString(KEY_JAR_PRIORITY_ORDER, value) }

    /** The retired "show broken sources" switch; only read once to migrate broken source rows. */
    val isShowBrokenSources: Boolean
        get() = prefs.getBoolean(KEY_SHOW_BROKEN_SOURCES, false)

    var isBrokenSourceVisibilityMigrated: Boolean
        get() = prefs.getBoolean(KEY_BROKEN_SOURCE_VISIBILITY_MIGRATED, false)
        set(value) = prefs.edit { putBoolean(KEY_BROKEN_SOURCE_VISIBILITY_MIGRATED, value) }

    /** The seeded "Read later" Favorites category has been checked once for the neutral "Later" name (#991). */
    var isLegacyLaterCategoryRenamed: Boolean
        get() = prefs.getBoolean(KEY_LEGACY_LATER_CATEGORY_RENAMED, false)
        set(value) = prefs.edit { putBoolean(KEY_LEGACY_LATER_CATEGORY_RENAMED, value) }

    /**
     * The legacy single search switch. It is no longer written by search: the search scope has its own
     * [org.skepsun.kototoro.search.domain.SearchScopePrefs], which reads this value once when nothing is stored yet.
     */
    var isSearchHideEmptySourcesEnabled: Boolean
        get() = prefs.getBoolean(KEY_SEARCH_HIDE_EMPTY_SOURCES, false)
        set(value) = prefs.edit { putBoolean(KEY_SEARCH_HIDE_EMPTY_SOURCES, value) }

    val searchScopePrefs: org.skepsun.kototoro.search.domain.SearchScopePrefs
        get() = org.skepsun.kototoro.search.domain.SearchScopePrefs(prefs)

    var isReaderTranslationEnabled: Boolean
        get() = if (EditionProfile.isPure) false else prefs.getBoolean(KEY_READER_TRANSLATION_ENABLED, false)
        set(value) = prefs.edit { putBoolean(KEY_READER_TRANSLATION_ENABLED, value) }

    var isReaderTranslationShowTranslated: Boolean
        get() = if (EditionProfile.isPure) false else prefs.getBoolean(KEY_READER_TRANSLATION_SHOW_TRANSLATED, true)
        set(value) = prefs.edit { putBoolean(KEY_READER_TRANSLATION_SHOW_TRANSLATED, value) }

    val isReaderTranslationDebugLogsEnabled: Boolean
        get() = prefs.getBoolean(KEY_READER_TRANSLATION_DEBUG_LOGS, false)

    var isReaderTranslationQualityFilterEnabled: Boolean
        get() = prefs.getBoolean(KEY_READER_TRANSLATION_QUALITY_FILTER_ENABLED, true)
        set(value) = prefs.edit { putBoolean(KEY_READER_TRANSLATION_QUALITY_FILTER_ENABLED, value) }

    /** Whether the names of the characters of a linked comic are added to its glossary without asking. */
    var isBookGlossaryAutoFillEnabled: Boolean
        get() = if (EditionProfile.isPure) false else prefs.getBoolean(KEY_BOOK_GLOSSARY_AUTO_FILL, true)
        set(value) = prefs.edit { putBoolean(KEY_BOOK_GLOSSARY_AUTO_FILL, value) }

    /** Whether common terms of comics are translated with the built-in glossary. */
    var isPresetGlossaryEnabled: Boolean
        get() = if (EditionProfile.isPure) false else prefs.getBoolean(KEY_PRESET_GLOSSARY, true)
        set(value) = prefs.edit { putBoolean(KEY_PRESET_GLOSSARY, value) }

    var readerTranslationSourceLanguage: String
        get() = prefs.getString(KEY_READER_TRANSLATION_SOURCE_LANG, "auto") ?: "auto"
        set(value) = prefs.edit { putString(KEY_READER_TRANSLATION_SOURCE_LANG, value) }

    var readerTranslationTargetLanguage: String
        get() = prefs.getString(KEY_READER_TRANSLATION_TARGET_LANG, "zh") ?: "zh"
        set(value) = prefs.edit { putString(KEY_READER_TRANSLATION_TARGET_LANG, value) }

    var readerTranslationOcrQuality: ReaderOcrQuality
        get() = prefs.getEnumValue(KEY_READER_TRANSLATION_OCR_QUALITY, ReaderOcrQuality.BALANCED)
        set(value) = prefs.edit { putEnumValue(KEY_READER_TRANSLATION_OCR_QUALITY, value) }

    var readerTranslationOcrMode: ReaderOcrMode
        get() = prefs.getEnumValue(
            KEY_READER_TRANSLATION_OCR_MODE,
            if (prefs.getString(KEY_READER_TRANSLATION_PADDLE_DET_MODEL_ID, null).isNullOrBlank() ||
                prefs.getString(KEY_READER_TRANSLATION_PADDLE_DET_MODEL_ID, null) == "MLKIT"
            ) {
                ReaderOcrMode.BASIC
            } else {
                ReaderOcrMode.ADVANCED
            },
        )
        set(value) = prefs.edit { putEnumValue(KEY_READER_TRANSLATION_OCR_MODE, value) }

    val readerTranslationOcrEngine: ReaderOcrEngine
        get() = when (readerTranslationOcrMode) {
            ReaderOcrMode.BASIC -> ReaderOcrEngine.MLKIT
            ReaderOcrMode.ADVANCED -> ReaderOcrEngine.PADDLE
        }

    val readerTranslationMode: ReaderTranslationMode
        get() = when (prefs.getEnumValue(KEY_READER_TRANSLATION_MODE, ReaderTranslationMode.LOCAL_ONLY)) {
            ReaderTranslationMode.LOCAL_FIRST -> ReaderTranslationMode.LOCAL_ONLY
            else -> prefs.getEnumValue(KEY_READER_TRANSLATION_MODE, ReaderTranslationMode.LOCAL_ONLY)
        }

    val readerTranslationRetryEnabled: Boolean
        get() = prefs.getBoolean(KEY_READER_TRANSLATION_RETRY_ENABLED, false)

    val readerTranslationApiEndpoint: String
        get() = prefs.getString(KEY_READER_TRANSLATION_API_ENDPOINT, "") ?: ""

    val readerTranslationApiKey: String
        get() = prefs.getString(KEY_READER_TRANSLATION_API_KEY, "") ?: ""

    val readerTranslationApiModel: String
        get() = prefs.getString(KEY_READER_TRANSLATION_API_MODEL, "gpt-4o-mini") ?: "gpt-4o-mini"

    val readerTranslationApiProviderPreset: String
        get() = prefs.getString(KEY_READER_TRANSLATION_API_PROVIDER_PRESET, "CUSTOM")
            ?.trim()
            ?.uppercase()
            ?.takeIf { it.isNotBlank() }
            ?: "CUSTOM"

    val readerTranslationApiCustomHeaders: String
        get() = prefs.getString(KEY_READER_TRANSLATION_API_CUSTOM_HEADERS, "") ?: ""

    var remoteTranslationConsentedEndpoints: Set<String>
        get() = prefs.getStringSet(KEY_REMOTE_TRANSLATION_CONSENTED_ENDPOINTS, emptySet())
            ?.toSet()
            .orEmpty()
        set(value) = prefs.edit {
            putStringSet(KEY_REMOTE_TRANSLATION_CONSENTED_ENDPOINTS, value.toSet())
        }

    fun recordRemoteTranslationConsent(consentKey: String) {
        val current = remoteTranslationConsentedEndpoints
        val updated = RemoteTranslationConsentPolicy.recordConsent(
            existingKeys = current,
            consentKey = consentKey,
        )
        if (updated != current) {
            remoteTranslationConsentedEndpoints = updated
        }
    }

    val readerTranslationBubbleGroupingTuning: String
        get() = prefs.getString(KEY_READER_TRANSLATION_BUBBLE_GROUPING_TUNING, "BALANCED") ?: "BALANCED"

    var isReaderTranslationBubbleDetectorEnabled: Boolean
        get() = prefs.getBoolean(KEY_READER_TRANSLATION_BUBBLE_DETECTOR_ENABLED, true)
        set(value) = prefs.edit { putBoolean(KEY_READER_TRANSLATION_BUBBLE_DETECTOR_ENABLED, value) }

    var isReaderTranslationBubbleGroupingEnabled: Boolean
        get() = prefs.getBoolean(KEY_READER_TRANSLATION_BUBBLE_GROUPING_ENABLED, true)
        set(value) = prefs.edit { putBoolean(KEY_READER_TRANSLATION_BUBBLE_GROUPING_ENABLED, value) }

    val readerTranslationOverlayCompactness: String
        get() = prefs.getString(KEY_READER_TRANSLATION_OVERLAY_COMPACTNESS, "BALANCED") ?: "BALANCED"

    val readerTranslationRenderStyle: String
        get() = prefs.getString(KEY_READER_TRANSLATION_RENDER_STYLE, "COMPACT_OVERLAY") ?: "COMPACT_OVERLAY"

    val readerTranslationPaddleModelPath: String
        get() = prefs.getString(KEY_READER_TRANSLATION_PADDLE_MODEL_PATH, "") ?: ""

    /**
     * The recognizer chosen for the languages of [group], or `AUTO`.
     *
     * Until a group has its own choice, the single recognizer that older versions stored for every language still
     * applies to the groups it can read.
     */
    fun getReaderTranslationRecModelSelection(group: ReaderOcrLanguageGroup): String {
        val stored = prefs.getString(readerTranslationRecModelKey(group), null)
            ?: when (val shared = prefs.getString(KEY_READER_TRANSLATION_PADDLE_OFFICIAL_MODEL_ID, null)) {
                "en_ppocrv5_mobile_rec_onnx" -> "latin_ppocrv5_mobile_rec_onnx"
                "korean_ppocrv3_mobile_rec_onnx" -> "korean_ppocrv5_mobile_rec_onnx"
                else -> shared
            }
        // Where AUTO means the successor, it also keeps reading with the former model until the successor is installed.
        val selected = when (stored) {
            "charspot_base_q8_fast" ->
                if (group == ReaderOcrLanguageGroup.JAPANESE) OCR_MODEL_AUTO else "charspot_v2_small_fast"

            "hayai_ocr_v27_zh_int4" -> when (group) {
                ReaderOcrLanguageGroup.CHINESE,
                ReaderOcrLanguageGroup.ENGLISH,
                ReaderOcrLanguageGroup.KOREAN,
                -> OCR_MODEL_AUTO

                else -> "hayai_ocr_v27_cjk_int4"
            }

            else -> stored
        }
        return selected?.takeIf { it in group.recognizerModelIds } ?: OCR_MODEL_AUTO
    }

    fun setReaderTranslationRecModelSelection(group: ReaderOcrLanguageGroup, modelId: String) {
        prefs.edit { putString(readerTranslationRecModelKey(group), modelId) }
    }

    /** The detector chosen for the languages of [group], or `AUTO`. Falls back like the recognizer. */
    fun getReaderTranslationDetModelSelection(group: ReaderOcrLanguageGroup): String {
        val stored = prefs.getString(readerTranslationDetModelKey(group), null)
            ?: prefs.getString(KEY_READER_TRANSLATION_PADDLE_DET_MODEL_ID, null)
        return stored?.takeIf {
            it == "comic_text_detector_onnx" ||
                it == "comic_text_rtdetr_v4s_int8" ||
                it == "manga_default_det_20241225_onnx"
        } ?: OCR_MODEL_AUTO
    }

    fun setReaderTranslationDetModelSelection(group: ReaderOcrLanguageGroup, modelId: String) {
        prefs.edit { putString(readerTranslationDetModelKey(group), modelId) }
    }

    /** The recognizer for a page in [language]: a model, `AUTO`, or `MLKIT` in the basic mode. */
    fun readerTranslationRecModelId(language: String?): String = when (readerTranslationOcrMode) {
        ReaderOcrMode.BASIC -> "MLKIT"
        ReaderOcrMode.ADVANCED -> getReaderTranslationRecModelSelection(ReaderOcrLanguageGroup.of(language))
    }

    fun isReaderTranslationDetModelAutomatic(language: String?): Boolean =
        readerTranslationOcrMode == ReaderOcrMode.ADVANCED &&
            getReaderTranslationDetModelSelection(ReaderOcrLanguageGroup.of(language)) == OCR_MODEL_AUTO

    /**
     * The detector for a page in [language], or `MLKIT` in the basic mode.
     *
     * Automatic selection reads as the general detector here, so that translations cached before it existed stay
     * valid. The page pipeline replaces it where another detector fits the recognizer better.
     */
    fun readerTranslationDetModelId(language: String?): String = when (readerTranslationOcrMode) {
        ReaderOcrMode.BASIC -> "MLKIT"
        ReaderOcrMode.ADVANCED -> getReaderTranslationDetModelSelection(ReaderOcrLanguageGroup.of(language))
            .takeUnless { it == OCR_MODEL_AUTO }
            ?: DEFAULT_READER_TRANSLATION_PADDLE_DET_MODEL_ID
    }

    /** Changes whenever the models of any language do. */
    val readerTranslationOcrModelsSignature: String
        get() = ReaderOcrLanguageGroup.entries.joinToString(",") { group ->
            val language = group.representativeLanguage
            "${readerTranslationRecModelId(language)}/${readerTranslationDetModelId(language)}/" +
                isReaderTranslationDetModelAutomatic(language)
        }

    val readerTranslationOcrDetectionMaxSide: Int
        get() = readerTranslationOcrQuality.detectionMaxSide

    val readerTranslationOcrDetectionThreshold: Float
        get() = DEFAULT_READER_TRANSLATION_OCR_DETECTION_THRESHOLD

    val readerTranslationOcrMinBoxSize: Int
        get() = readerTranslationOcrQuality.minBoxSize

    val readerTranslationOcrRecognitionThreshold: Float
        get() = DEFAULT_READER_TRANSLATION_OCR_RECOGNITION_THRESHOLD

    val readerTranslationOcrRecognitionMaxWidth: Int
        get() = DEFAULT_READER_TRANSLATION_OCR_RECOGNITION_MAX_WIDTH

    val readerTranslationOcrRecognitionBatchSize: Int
        get() = DEFAULT_READER_TRANSLATION_OCR_RECOGNITION_BATCH_SIZE

    val readerTranslationPaddleModelUrl: String
        get() = prefs.getString(KEY_READER_TRANSLATION_PADDLE_MODEL_URL, null)
            ?: context.getString(R.string.reader_translation_paddle_model_url_default)

    val readerTranslationPaddleModelVersion: String
        get() = prefs.getString(KEY_READER_TRANSLATION_PADDLE_MODEL_VERSION, null)
            ?: context.getString(R.string.reader_translation_paddle_model_version_default)

    val readerTranslationPaddleModelSha256: String
        get() = prefs.getString(KEY_READER_TRANSLATION_PADDLE_MODEL_SHA256, null)
            ?: context.getString(R.string.reader_translation_paddle_model_sha256_default)

    val readerTranslationPaddleDetModelUrl: String
        get() = prefs.getString(KEY_READER_TRANSLATION_PADDLE_DET_MODEL_URL, "") ?: ""

    val readerTranslationPaddleDetModelVersion: String
        get() = prefs.getString(KEY_READER_TRANSLATION_PADDLE_DET_MODEL_VERSION, "") ?: ""

    val readerTranslationPaddleDetModelSha256: String
        get() = prefs.getString(KEY_READER_TRANSLATION_PADDLE_DET_MODEL_SHA256, "") ?: ""

    val readerTranslationPaddleRecModelUrl: String
        get() = prefs.getString(KEY_READER_TRANSLATION_PADDLE_REC_MODEL_URL, "") ?: ""

    val readerTranslationPaddleRecModelVersion: String
        get() = prefs.getString(KEY_READER_TRANSLATION_PADDLE_REC_MODEL_VERSION, "") ?: ""

    val readerTranslationPaddleRecModelSha256: String
        get() = prefs.getString(KEY_READER_TRANSLATION_PADDLE_REC_MODEL_SHA256, "") ?: ""

    val readerTranslationPaddleClsModelUrl: String
        get() = prefs.getString(KEY_READER_TRANSLATION_PADDLE_CLS_MODEL_URL, "") ?: ""

    val readerTranslationPaddleClsModelVersion: String
        get() = prefs.getString(KEY_READER_TRANSLATION_PADDLE_CLS_MODEL_VERSION, "") ?: ""

    val readerTranslationPaddleClsModelSha256: String
        get() = prefs.getString(KEY_READER_TRANSLATION_PADDLE_CLS_MODEL_SHA256, "") ?: ""

    var readerTranslationBubbleYoloUrl: String
        get() = prefs.getString(KEY_READER_TRANSLATION_BUBBLE_YOLO_URL, "") ?: ""
        set(value) = prefs.edit { putString(KEY_READER_TRANSLATION_BUBBLE_YOLO_URL, value) }

    var readerTranslationOnnxModelId: String
        get() = OfflineTranslationModel.find(prefs.getString(KEY_READER_TRANSLATION_ONNX_MODEL_ID, null))?.id.orEmpty()
        set(value) = prefs.edit { putString(KEY_READER_TRANSLATION_ONNX_MODEL_ID, value) }

    var readerTranslationBubbleDetectorModelId: String
        get() = prefs.getString(KEY_READER_TRANSLATION_BUBBLE_DETECTOR_MODEL_ID, "AUTO") ?: "AUTO"
        set(value) = prefs.edit { putString(KEY_READER_TRANSLATION_BUBBLE_DETECTOR_MODEL_ID, value) }

    fun getReaderTranslationBubbleDetectorNmsKey(modelId: String): String {
        return "reader_translation_bubble_detector_nms_${modelId.replace(Regex("[^a-zA-Z0-9]"), "_")}"
    }

    fun getBubbleDetectorNms(modelId: String): Float {
        return prefs.getSafeInt(getReaderTranslationBubbleDetectorNmsKey(modelId), 45) / 100f
    }

    fun setBubbleDetectorNms(modelId: String, value: Float) {
        val key = getReaderTranslationBubbleDetectorNmsKey(modelId)
        prefs.edit { putInt(key, (value * 100).toInt()) }
    }

    var readerThreads: Int
        get() = prefs.getSafeInt(KEY_READER_THREADS, 3)
        set(value) = prefs.edit { putInt(KEY_READER_THREADS, value.coerceIn(1, 10)) }

    var readerPrefetchLimit: Int
        get() = prefs.getSafeInt(KEY_READER_PREFETCH_LIMIT, 6)
        set(value) = prefs.edit { putInt(KEY_READER_PREFETCH_LIMIT, value.coerceIn(1, 20)) }

    var pagesSaveMangaTitleLength: Int
        get() = prefs.getSafeInt(
            KEY_PAGES_SAVE_MANGA_TITLE_LENGTH,
            DEFAULT_PAGES_SAVE_MANGA_TITLE_LENGTH,
        ).coerceIn(PAGES_SAVE_MANGA_TITLE_LENGTH_MIN, PAGES_SAVE_MANGA_TITLE_LENGTH_MAX)
        set(value) = prefs.edit {
            putInt(
                KEY_PAGES_SAVE_MANGA_TITLE_LENGTH,
                value.coerceIn(PAGES_SAVE_MANGA_TITLE_LENGTH_MIN, PAGES_SAVE_MANGA_TITLE_LENGTH_MAX),
            )
        }

    var screenshotsPolicy: ScreenshotsPolicy
        get() = prefs.getEnumValue(KEY_SCREENSHOTS_POLICY, ScreenshotsPolicy.ALLOW)
        set(value) = prefs.edit { putEnumValue(KEY_SCREENSHOTS_POLICY, value) }

    var isAdBlockEnabled: Boolean
        get() = prefs.getBoolean(KEY_ADBLOCK, false)
        set(value) = prefs.edit { putBoolean(KEY_ADBLOCK, value) }

    var userSpecifiedContentDirectories: Set<File>
        get() {
            val set = prefs.getStringSet(KEY_LOCAL_MANGA_DIRS, emptySet()).orEmpty()
            return set.mapNotNullToSet { File(it).takeIfReadable() }
        }
        set(value) {
            val set = value.mapToSet { it.absolutePath }
            prefs.edit { putStringSet(KEY_LOCAL_MANGA_DIRS, set) }
        }

    var userSpecifiedContentDirectoryUris: Set<Uri>
        get() {
            val values = prefs.getStringSet(KEY_LOCAL_MANGA_DIR_URIS, emptySet()).orEmpty()
            return if (values.isNotEmpty()) {
                values.mapToSet(Uri::parse)
            } else {
                prefs.getStringSet(KEY_LOCAL_MANGA_DIRS, emptySet()).orEmpty()
                    .mapToSet { Uri.fromFile(File(it)) }
            }
        }
        set(value) = prefs.edit {
            putStringSet(KEY_LOCAL_MANGA_DIR_URIS, value.mapToSet(Uri::toString))
        }

    var userSpecifiedNovelDirectoryUris: Set<Uri>
        get() = prefs.getStringSet(KEY_LOCAL_NOVEL_DIR_URIS, emptySet()).orEmpty().mapToSet(Uri::parse)
        set(value) = prefs.edit {
            putStringSet(KEY_LOCAL_NOVEL_DIR_URIS, value.mapToSet(Uri::toString))
        }

    var userSpecifiedVideoDirectoryUris: Set<Uri>
        get() = prefs.getStringSet(KEY_LOCAL_VIDEO_DIR_URIS, emptySet()).orEmpty().mapToSet(Uri::parse)
        set(value) = prefs.edit {
            putStringSet(KEY_LOCAL_VIDEO_DIR_URIS, value.mapToSet(Uri::toString))
        }

    var mangaStorageUri: Uri?
        get() = prefs.getString(KEY_LOCAL_STORAGE_URI, null)?.let(Uri::parse)
            ?: prefs.getString(KEY_LOCAL_STORAGE, null)?.let { Uri.fromFile(File(it)) }
        set(value) {
            if (value != null && value !in userSpecifiedContentDirectoryUris) {
                userSpecifiedContentDirectoryUris += value
            }
            prefs.edit {
                if (value == null) {
                    remove(KEY_LOCAL_STORAGE_URI)
                } else {
                    putString(KEY_LOCAL_STORAGE_URI, value.toString())
                }
            }
        }

    var novelStorageUri: Uri?
        get() = prefs.getString(KEY_LOCAL_NOVEL_STORAGE_URI, null)?.let(Uri::parse)
            ?: prefs.getString(KEY_LOCAL_NOVEL_STORAGE, null)?.let { Uri.fromFile(File(it)) }
        set(value) {
            if (value != null && value !in userSpecifiedNovelDirectoryUris) {
                userSpecifiedNovelDirectoryUris += value
            }
            prefs.edit {
                if (value == null) remove(KEY_LOCAL_NOVEL_STORAGE_URI) else putString(KEY_LOCAL_NOVEL_STORAGE_URI, value.toString())
            }
        }

    var videoStorageUri: Uri?
        get() = prefs.getString(KEY_LOCAL_VIDEO_STORAGE_URI, null)?.let(Uri::parse)
            ?: prefs.getString(KEY_LOCAL_VIDEO_STORAGE, null)?.let { Uri.fromFile(File(it)) }
        set(value) {
            if (value != null && value !in userSpecifiedVideoDirectoryUris) {
                userSpecifiedVideoDirectoryUris += value
            }
            prefs.edit {
                if (value == null) remove(KEY_LOCAL_VIDEO_STORAGE_URI) else putString(KEY_LOCAL_VIDEO_STORAGE_URI, value.toString())
            }
        }

    var mangaStorageDir: File?
        get() = prefs.getString(KEY_LOCAL_STORAGE, null)?.let {
            File(it)
        }?.takeIf { it.exists() && it in userSpecifiedContentDirectories }
        set(value) = prefs.edit {
            if (value == null) {
                remove(KEY_LOCAL_STORAGE)
            } else {
                val userDirs = userSpecifiedContentDirectories
                if (value !in userDirs) {
                    userSpecifiedContentDirectories = userDirs + value
                }
                putString(KEY_LOCAL_STORAGE, value.path)
            }
        }

    var novelStorageDir: File?
        get() = prefs.getString(KEY_LOCAL_NOVEL_STORAGE, null)?.let {
            File(it)
        }?.takeIf { it.exists() }
        set(value) = prefs.edit {
            if (value == null) {
                remove(KEY_LOCAL_NOVEL_STORAGE)
            } else {
                putString(KEY_LOCAL_NOVEL_STORAGE, value.path)
            }
        }

    var videoStorageDir: File?
        get() = prefs.getString(KEY_LOCAL_VIDEO_STORAGE, null)?.let {
            File(it)
        }?.takeIf { it.exists() }
        set(value) = prefs.edit {
            if (value == null) {
                remove(KEY_LOCAL_VIDEO_STORAGE)
            } else {
                putString(KEY_LOCAL_VIDEO_STORAGE, value.path)
            }
        }

    var allowDownloadOnMeteredNetwork: TriStateOption
        get() = prefs.getEnumValue(KEY_DOWNLOADS_METERED_NETWORK, TriStateOption.ASK)
        set(value) = prefs.edit { putEnumValue(KEY_DOWNLOADS_METERED_NETWORK, value) }

    var preferredDownloadFormat: DownloadFormat
        get() = prefs.getEnumValue(KEY_DOWNLOADS_FORMAT, DownloadFormat.AUTOMATIC)
        set(value) = prefs.edit { putEnumValue(KEY_DOWNLOADS_FORMAT, value) }

    var downloadThreads: Int
        get() = DownloadPolicy.threads(prefs.getSafeInt(KEY_DOWNLOADS_THREADS, DOWNLOADS_THREADS_DEFAULT))
        set(value) = prefs.edit { putInt(KEY_DOWNLOADS_THREADS, DownloadPolicy.threads(value)) }

    var downloadMaxActiveSeries: Int
        get() = DownloadPolicy.maxActiveSeries(
            prefs.getSafeInt(KEY_DOWNLOADS_MAX_ACTIVE_SERIES, DOWNLOADS_MAX_ACTIVE_SERIES_DEFAULT),
        )
        set(value) = prefs.edit { putInt(KEY_DOWNLOADS_MAX_ACTIVE_SERIES, DownloadPolicy.maxActiveSeries(value)) }

    var downloadRequestDelayMs: Int
        get() = DownloadPolicy.requestDelayMs(prefs.getSafeInt(KEY_DOWNLOADS_REQUEST_DELAY, DOWNLOADS_REQUEST_DELAY_DEFAULT))
        set(value) = prefs.edit { putInt(KEY_DOWNLOADS_REQUEST_DELAY, DownloadPolicy.requestDelayMs(value)) }

    var downloadRetryCount: Int
        get() = DownloadPolicy.retryCount(prefs.getSafeInt(KEY_DOWNLOADS_RETRY_COUNT, DOWNLOADS_RETRY_COUNT_DEFAULT))
        set(value) = prefs.edit { putInt(KEY_DOWNLOADS_RETRY_COUNT, DownloadPolicy.retryCount(value)) }

    var downloadRetryDelayMs: Int
        get() = DownloadPolicy.retryDelayMs(prefs.getSafeInt(KEY_DOWNLOADS_RETRY_DELAY, DOWNLOADS_RETRY_DELAY_DEFAULT))
        set(value) = prefs.edit { putInt(KEY_DOWNLOADS_RETRY_DELAY, DownloadPolicy.retryDelayMs(value)) }

    var downloadChapterDelay: Int
        get() = prefs.getSafeInt(KEY_DOWNLOADS_CHAPTER_DELAY, 0).coerceIn(0, 10)
        set(value) = prefs.edit { putInt(KEY_DOWNLOADS_CHAPTER_DELAY, value.coerceIn(0, 10)) }

    var isSuggestionsEnabled: Boolean
        get() = if (EditionProfile.isPure) true else prefs.getBoolean(KEY_SUGGESTIONS, false)
        set(value) = prefs.edit { putBoolean(KEY_SUGGESTIONS, value) }

    var isBrowseTrackingRecommendationsEnabled: Boolean
        get() = if (EditionProfile.isPure) true else prefs.getBoolean(KEY_BROWSE_TRACKING_RECOMMENDATIONS, true)
        set(value) = prefs.edit { putBoolean(KEY_BROWSE_TRACKING_RECOMMENDATIONS, value) }

    var isBrowseMoreTrackingRecommendationsEnabled: Boolean
        get() = if (EditionProfile.isPure) true else prefs.getBoolean(KEY_BROWSE_MORE_TRACKING_RECOMMENDATIONS, false)
        set(value) = prefs.edit { putBoolean(KEY_BROWSE_MORE_TRACKING_RECOMMENDATIONS, value) }

    val isSuggestionsWiFiOnly: Boolean
        get() = prefs.getBoolean(KEY_SUGGESTIONS_WIFI_ONLY, false)

    var isSuggestionsExcludeNsfw: Boolean
        get() = if (EditionProfile.isPure) isNsfwContentDisabled else prefs.getBoolean(KEY_SUGGESTIONS_EXCLUDE_NSFW, false)
        set(value) = prefs.edit { putBoolean(KEY_SUGGESTIONS_EXCLUDE_NSFW, value) }

    val isSuggestionsIncludeDisabledSources: Boolean
        get() = if (EditionProfile.isPure) false else prefs.getBoolean(KEY_SUGGESTIONS_DISABLED_SOURCES, false)

    val isSuggestionsNotificationAvailable: Boolean
        get() = prefs.getBoolean(KEY_SUGGESTIONS_NOTIFICATIONS, false)

    // Tag lists are parsed with the rule shared with the Windows settings (core-domain SuggestionRules).
    var suggestionsLanguage: org.skepsun.kototoro.suggestions.domain.SuggestionLanguage
        get() = org.skepsun.kototoro.suggestions.domain.SuggestionLanguage.of(
            prefs.getString(org.skepsun.kototoro.suggestions.domain.SuggestionLanguage.PREFERENCE_KEY, null),
        )
        set(value) = prefs.edit {
            putString(org.skepsun.kototoro.suggestions.domain.SuggestionLanguage.PREFERENCE_KEY, value.name)
        }

    var suggestionsLanguageOnly: Boolean
        get() = prefs.getBoolean(org.skepsun.kototoro.suggestions.domain.SuggestionLanguage.ONLY_PREFERENCE_KEY, false)
        set(value) = prefs.edit {
            putBoolean(org.skepsun.kototoro.suggestions.domain.SuggestionLanguage.ONLY_PREFERENCE_KEY, value)
        }

    val suggestionsTagsBlacklist: Set<String>
        get() = org.skepsun.kototoro.suggestions.domain.parseSuggestionTags(
            prefs.getString(KEY_SUGGESTIONS_EXCLUDE_TAGS, null),
        )

    val suggestionsTagsWhitelist: Set<String>
        get() = org.skepsun.kototoro.suggestions.domain.parseSuggestionTags(
            prefs.getString(KEY_SUGGESTIONS_PREFERRED_TAGS, null),
        )

    /** Whether a source's share of the suggestions follows how much of the library came from it (default on). */
    var isSuggestionsWeighSourcesByUse: Boolean
        get() = prefs.getBoolean(KEY_SUGGESTIONS_WEIGH_SOURCES, true)
        set(value) = prefs.edit { putBoolean(KEY_SUGGESTIONS_WEIGH_SOURCES, value) }

    /** Hours between background rebuilds of the suggestions; 0 rebuilds them only when asked. */
    var suggestionsUpdateIntervalHours: Int
        get() = prefs.getInt(KEY_SUGGESTIONS_INTERVAL_HOURS, org.skepsun.kototoro.suggestions.domain.SUGGESTIONS_INTERVAL_HOURS)
        set(value) = prefs.edit { putInt(KEY_SUGGESTIONS_INTERVAL_HOURS, value) }

    /** Per-source page cursors of incremental suggestion loading, see [org.skepsun.kototoro.suggestions.domain.SuggestionCursors]. */
    var suggestionsCursors: Set<String>
        get() = prefs.getStringSet(KEY_SUGGESTIONS_CURSORS, emptySet()).orEmpty()
        set(value) = prefs.edit { putStringSet(KEY_SUGGESTIONS_CURSORS, value) }

    /** Picks which of the reader's genres each source is asked for; only a manual refresh changes it. */
    var suggestionsRotationSeed: Long
        get() = prefs.getSafeLong(KEY_SUGGESTIONS_ROTATION_SEED, 0L)
        set(value) = prefs.edit { putLong(KEY_SUGGESTIONS_ROTATION_SEED, value) }

    /** When the stored suggestions were last rebuilt, 0 if never. */
    var suggestionsGeneratedAt: Long
        get() = prefs.getSafeLong(KEY_SUGGESTIONS_GENERATED_AT, 0L)
        set(value) = prefs.edit { putLong(KEY_SUGGESTIONS_GENERATED_AT, value) }

    val suggestionsPreferredSources: Set<String>
        get() = prefs.getStringSet(KEY_SUGGESTIONS_PREFERRED_SOURCES, emptySet()).orEmpty()

    val suggestionsExcludedSources: Set<String>
        get() = prefs.getStringSet(KEY_SUGGESTIONS_EXCLUDED_SOURCES, emptySet()).orEmpty()

    val isReaderBarEnabled: Boolean
        get() = prefs.getBoolean(KEY_READER_BAR, true)

    val isReaderBarTransparent: Boolean
        get() = prefs.getBoolean(KEY_READER_BAR_TRANSPARENT, true)

    var readerInfoBarLayout: ReaderInfoBarLayout
        get() = prefs.getEnumValue(KEY_READER_BAR_LAYOUT, ReaderInfoBarLayout.CENTERED)
        set(value) = prefs.edit { putEnumValue(KEY_READER_BAR_LAYOUT, value) }

    val isReaderInfoBarCutoutAvoidanceEnabled: Boolean
        get() = prefs.getBoolean(KEY_READER_BAR_CUTOUT_AVOIDANCE, false)

    val isReaderChapterToastEnabled: Boolean
        get() = prefs.getBoolean(KEY_READER_CHAPTER_TOAST, true)

    /**
     * 读到最后一页（或手动「标记为已读」）时，把阅读状态自动写成「已完成」。
     * 用户在详情页明确选过的状态（搁置 / 弃坑 / 重读 / 已完成）不会被覆盖；默认开启（issue #750）。
     */
    var isAutoMarkCompletedEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_MARK_COMPLETED, true)
        set(value) = prefs.edit { putBoolean(KEY_AUTO_MARK_COMPLETED, value) }

    /** 连续滚动时在章节之间显示分隔卡片（漫画条漫与小说滚动模式共用），默认关闭以保持原有的无缝拼接。 */
    val isReaderChapterBreakEnabled: Boolean
        get() = prefs.getBoolean(KEY_READER_CHAPTER_BREAK, false)

    var isReaderDoubleTapDragReversed: Boolean
        get() = prefs.getBoolean(KEY_READER_DOUBLE_TAP_DRAG_REVERSED, false)
        set(value) = prefs.edit { putBoolean(KEY_READER_DOUBLE_TAP_DRAG_REVERSED, value) }

    var isReaderProgressVisible: Boolean
        get() = prefs.getBoolean(KEY_READER_PROGRESS_VISIBLE, true)
        set(value) = prefs.edit { putBoolean(KEY_READER_PROGRESS_VISIBLE, value) }

    var readerProgressPosition: ReaderProgressPosition
        get() = prefs.getEnumValue(KEY_READER_PROGRESS_POSITION, ReaderProgressPosition.RIGHT)
        set(value) {
            val modes = readerSideProgressModes
            prefs.edit {
                // Legacy builds encoded all/none in the position alone. Keep the resolved modes
                // when the user changes the side before opening the multiselect.
                putStringSet(KEY_READER_SIDE_PROGRESS_MODES, modes.map { it.name }.toSet())
                putEnumValue(KEY_READER_PROGRESS_POSITION, value)
            }
        }

    var readerSideProgressModes: Set<ReaderMode>
        get() = prefs.getStringSet(KEY_READER_SIDE_PROGRESS_MODES, null)?.let { selected ->
            ReaderMode.entries.filterTo(mutableSetOf()) { it.name in selected }
        } ?: ReaderSideProgressSettings.modesFromLegacyPosition(prefs.getString(KEY_READER_PROGRESS_POSITION, null))
        set(value) = prefs.edit {
            putStringSet(KEY_READER_SIDE_PROGRESS_MODES, value.map { it.name }.toSet())
        }

    var readerSideProgressHeight: Int
        get() = prefs.getInt(KEY_READER_SIDE_PROGRESS_HEIGHT, ReaderSideProgressSettings.DEFAULT_HEIGHT_PERCENT)
            .coerceIn(ReaderSideProgressSettings.heightRange)
        set(value) = prefs.edit {
            putInt(KEY_READER_SIDE_PROGRESS_HEIGHT, value.coerceIn(ReaderSideProgressSettings.heightRange))
        }

    val readerSideProgressSettings: ReaderSideProgressSettings
        get() = ReaderSideProgressSettings(readerSideProgressModes, readerSideProgressHeight, readerProgressPosition)

    /**
     * 章节标题（作品名 + 章节名）放在底部进度条上方，而不是顶部栏中间。
     * 顶部那颗标题药丸只有「看」的作用，单手够不到；想要它顺手就打开这个（issue #509）。
     */
    var isReaderChapterTitleAtBottom: Boolean
        get() = prefs.getBoolean(KEY_READER_CHAPTER_TITLE_BOTTOM, false)
        set(value) = prefs.edit { putBoolean(KEY_READER_CHAPTER_TITLE_BOTTOM, value) }

    var isReaderMenuBlurHidden: Boolean
        get() = if (EditionProfile.isPure) true else prefs.getBoolean(KEY_READER_HIDE_MENU_BLUR, false)
        set(value) = prefs.edit { putBoolean(KEY_READER_HIDE_MENU_BLUR, value) }

    /**
     * 右侧那列悬浮按钮不跟着其他控件一起隐藏，而是一直留在屏幕上。
     * 默认关（点一下屏幕才弹出）；想少点一次就打开这个（issue #683）。
     */
    var isReaderFloatingControlsPinned: Boolean
        get() = prefs.getBoolean(KEY_READER_FLOATING_CONTROLS_PINNED, false)
        set(value) = prefs.edit { putBoolean(KEY_READER_FLOATING_CONTROLS_PINNED, value) }

    var keepReaderBackInImmersive: Boolean
        get() = prefs.getBoolean(KEY_READER_KEEP_BACK_IN_IMMERSIVE, false)
        set(value) = prefs.edit { putBoolean(KEY_READER_KEEP_BACK_IN_IMMERSIVE, value) }

    var isReaderSuperResolutionEnabled: Boolean
        get() = if (EditionProfile.isPure) false else prefs.getBoolean(KEY_READER_SUPER_RESOLUTION_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_READER_SUPER_RESOLUTION_ENABLED, value).apply()

    val readerSuperResolutionEngine: String
        get() = prefs.getString(KEY_READER_SUPER_RESOLUTION_ENGINE, "ANIME4K") ?: "ANIME4K"

    val readerSuperResolutionAnime4kMode: String
        get() = prefs.getString(KEY_READER_SUPER_RESOLUTION_ANIME4K_MODE, "ANIME4K_A") ?: "ANIME4K_A"

    val readerSuperResolutionModel: String
        get() = prefs.getString(KEY_READER_SUPER_RESOLUTION_MODEL, "SE") ?: "SE"

    val readerSuperResolutionNoiseLevel: Int
        get() = prefs.getString(KEY_READER_SUPER_RESOLUTION_NOISE_LEVEL, "-1")?.toIntOrNull() ?: -1

    val readerSuperResolutionCacheLimitMb: Int
        get() = prefs.getString(KEY_READER_SUPER_RESOLUTION_CACHE_LIMIT, "512")?.toIntOrNull() ?: 512

    val isReaderSuperResolutionSkipSharpPages: Boolean
        get() = prefs.getBoolean(KEY_READER_SUPER_RESOLUTION_SKIP_SHARP, true)

    var readerSuperResolutionOutputQuality: Int
        get() = prefs.getInt(
            KEY_READER_SUPER_RESOLUTION_OUTPUT_QUALITY,
            org.skepsun.kototoro.reader.domain.ReaderSuperResolutionManager.DEFAULT_OUTPUT_QUALITY,
        ).coerceIn(
            org.skepsun.kototoro.reader.domain.ReaderSuperResolutionManager.MIN_OUTPUT_QUALITY,
            org.skepsun.kototoro.reader.domain.ReaderSuperResolutionManager.MAX_OUTPUT_QUALITY,
        )
        set(value) {
            prefs.edit {
                putInt(
                    KEY_READER_SUPER_RESOLUTION_OUTPUT_QUALITY,
                    value.coerceIn(
                        org.skepsun.kototoro.reader.domain.ReaderSuperResolutionManager.MIN_OUTPUT_QUALITY,
                        org.skepsun.kototoro.reader.domain.ReaderSuperResolutionManager.MAX_OUTPUT_QUALITY,
                    ),
                )
            }
        }

    val isReaderLiveSeekEnabled: Boolean
        // Preserve previews selected before live seeking was introduced.
        get() = prefs.getBoolean(KEY_READER_LIVE_SEEK, !prefs.getBoolean(KEY_READER_SLIDER_PREVIEW, false))

    val isReaderSliderPreviewEnabled: Boolean
        get() = !isReaderLiveSeekEnabled && prefs.getBoolean(KEY_READER_SLIDER_PREVIEW, false)

    val isReadingBreakReminderEnabled: Boolean
        get() = prefs.getBoolean(KEY_READING_BREAK_REMINDER, false)

    val isReaderKeepScreenOn: Boolean
        get() = prefs.getBoolean(KEY_READER_SCREEN_ON, true)

    var readerColorFilter: ReaderColorFilter?
        get() = runCatching {
            ReaderColorFilter(
                brightness = prefs.getSafeFloat(KEY_CF_BRIGHTNESS, ReaderColorFilter.EMPTY.brightness),
                contrast = prefs.getSafeFloat(KEY_CF_CONTRAST, ReaderColorFilter.EMPTY.contrast),
                isInverted = prefs.getBoolean(KEY_CF_INVERTED, ReaderColorFilter.EMPTY.isInverted),
                isGrayscale = prefs.getBoolean(KEY_CF_GRAYSCALE, ReaderColorFilter.EMPTY.isGrayscale),
                isBookBackground = prefs.getBoolean(KEY_CF_BOOK, ReaderColorFilter.EMPTY.isBookBackground),
            ).takeUnless { it.isEmpty }
        }.getOrNull()
        set(value) {
            prefs.edit {
                if (value != null) {
                    putFloat(KEY_CF_BRIGHTNESS, value.brightness)
                    putFloat(KEY_CF_CONTRAST, value.contrast)
                    putBoolean(KEY_CF_INVERTED, value.isInverted)
                    putBoolean(KEY_CF_GRAYSCALE, value.isGrayscale)
                    putBoolean(KEY_CF_BOOK, value.isBookBackground)
                } else {
                    remove(KEY_CF_BRIGHTNESS)
                    remove(KEY_CF_CONTRAST)
                    remove(KEY_CF_INVERTED)
                    remove(KEY_CF_GRAYSCALE)
                    remove(KEY_CF_BOOK)
                }
            }
        }

    var readerComparisonMode: org.skepsun.kototoro.reader.ui.colorfilter.ReaderComparisonMode
        get() = prefs.getEnumValue(
            KEY_READER_COMPARISON_MODE,
            org.skepsun.kototoro.reader.ui.colorfilter.ReaderComparisonMode.AUTO,
        )
        set(value) = prefs.edit { putEnumValue(KEY_READER_COMPARISON_MODE, value) }

    var readerUpsamplingMode: org.skepsun.kototoro.reader.ui.scaling.ReaderUpsamplingMode
        get() = prefs.getEnumValue(
            KEY_READER_UPSAMPLING_MODE,
            org.skepsun.kototoro.reader.ui.scaling.ReaderUpsamplingMode.DEFAULT,
        )
        set(value) = prefs.edit { putEnumValue(KEY_READER_UPSAMPLING_MODE, value) }

    var readerDownsamplingMode: org.skepsun.kototoro.reader.ui.scaling.ReaderDownsamplingMode
        get() = prefs.getEnumValue(
            KEY_READER_DOWNSAMPLING_MODE,
            org.skepsun.kototoro.reader.ui.scaling.ReaderDownsamplingMode.DEFAULT,
        )
        set(value) = prefs.edit { putEnumValue(KEY_READER_DOWNSAMPLING_MODE, value) }

    var imagesProxy: Int
        get() {
            val raw = prefs.getString(KEY_IMAGES_PROXY, null)?.toIntOrNull()
            return raw ?: if (prefs.getBoolean(KEY_IMAGES_PROXY_OLD, false)) 0 else -1
        }
        set(value) = prefs.edit { putString(KEY_IMAGES_PROXY, value.toString()) }

    var dnsOverHttps: DoHProvider
        get() = prefs.getEnumValue(KEY_DOH, DoHProvider.NONE)
        set(value) = prefs.edit { putString(KEY_DOH, value.name) }

    var dohCustomUrl: String?
        get() = prefs.getString(KEY_DOH_CUSTOM_URL, null)?.nullIfEmpty()
        set(value) = prefs.edit { putString(KEY_DOH_CUSTOM_URL, value?.nullIfEmpty()) }

    var dohCustomIps: String?
        get() = prefs.getString(KEY_DOH_CUSTOM_IPS, null)?.nullIfEmpty()
        set(value) = prefs.edit { putString(KEY_DOH_CUSTOM_IPS, value?.nullIfEmpty()) }

    var isSSLBypassEnabled: Boolean
        get() = prefs.getBoolean(KEY_SSL_BYPASS, false)
        set(value) = prefs.edit { putBoolean(KEY_SSL_BYPASS, value) }

    /**
     * Cloudflare 自动验证策略（见 [CloudflareStrategy]）。默认 [CloudflareStrategy.MIHON]
     * （Komikku/Mihon 风格：拦截器内离屏 WebView 求解 + 重试，解不动转人工浏览器）。
     *
     * - MANUAL：无自动求解，挑战抛 CloudFlareProtectedException 走人工浏览器。
     * - MIHON：Mihon/Komikku 风格，拦截器内离屏 WebView 求解后重试原请求。
     * - TRANSPORT：归档的旧 Browser Transport（fetchWithBrowserContext /
     *   resolveCaptchaAutomatically），显式选择才启用。
     * 解析器侧 WebView API（evaluateJs / loadPageHtml / sniff* / loginAndCheck /
     * WebViewRequestInterceptorExecutor）不受本策略影响。
     */
    var cloudflareStrategy: CloudflareStrategy
        get() = prefs.getEnumValue(KEY_CLOUDFLARE_STRATEGY, CloudflareStrategy.MIHON)
        set(value) = prefs.edit { putEnumValue(KEY_CLOUDFLARE_STRATEGY, value) }

    val proxyType: Proxy.Type
        get() {
            val raw = prefs.getString(KEY_PROXY_TYPE, null) ?: return Proxy.Type.DIRECT
            return enumValues<Proxy.Type>().find { it.name == raw } ?: Proxy.Type.DIRECT
        }

    val proxyAddress: String?
        get() = prefs.getString(KEY_PROXY_ADDRESS, null)

    val proxyPort: Int
        get() = prefs.getString(KEY_PROXY_PORT, null)?.toIntOrNull() ?: 0

    val proxyLogin: String?
        get() = prefs.getString(KEY_PROXY_LOGIN, null)?.nullIfEmpty()

    val proxyPassword: String?
        get() = prefs.getString(KEY_PROXY_PASSWORD, null)?.nullIfEmpty()

    var localListOrder: SortOrder
        get() = prefs.getEnumValue(KEY_LOCAL_LIST_ORDER, SortOrder.NEWEST)
        set(value) = prefs.edit { putEnumValue(KEY_LOCAL_LIST_ORDER, value) }

    var historySortOrder: ListSortOrder
        get() = prefs.getEnumValue(KEY_HISTORY_ORDER, ListSortOrder.LAST_READ)
        set(value) = prefs.edit { putEnumValue(KEY_HISTORY_ORDER, value) }

    var allFavoritesSortOrder: ListSortOrder
        get() = prefs.getEnumValue(KEY_FAVORITES_ORDER, ListSortOrder.NEWEST)
        set(value) = prefs.edit { putEnumValue(KEY_FAVORITES_ORDER, value) }

    /** Follows favourite categories to their new numbers, once per [token]. */
    internal fun remapFavouriteCategories(mapping: Map<Long, Long>, token: String) = prefs.remapOnce(token) {
        mapping[defaultFavouriteCategoryId]?.let { putLong(KEY_DEFAULT_FAVOURITE_CATEGORY, it) }
        val folders = favouritesFolderSortPrefs.remapCategories(mapping)
        putString(
            KEY_FAVOURITES_FOLDER_SORT_ORDERS,
            org.skepsun.kototoro.favourites.domain.library.FavouriteFolderSortPrefs.encodeOrders(folders.orders),
        )
        putString(
            KEY_FAVOURITES_FOLDER_MANUAL_ORDERS,
            org.skepsun.kototoro.favourites.domain.library.FavouriteFolderSortPrefs.encodeManualOrders(folders.manualOrders),
        )
    }

    var favouritesFolderSortPrefs: org.skepsun.kototoro.favourites.domain.library.FavouriteFolderSortPrefs
        get() = org.skepsun.kototoro.favourites.domain.library.FavouriteFolderSortPrefs(
            orders = org.skepsun.kototoro.favourites.domain.library.FavouriteFolderSortPrefs.decodeOrders(
                prefs.getString(KEY_FAVOURITES_FOLDER_SORT_ORDERS, null),
            ),
            manualOrders = org.skepsun.kototoro.favourites.domain.library.FavouriteFolderSortPrefs.decodeManualOrders(
                prefs.getString(KEY_FAVOURITES_FOLDER_MANUAL_ORDERS, null),
            ),
        )
        set(value) = prefs.edit {
            putString(
                KEY_FAVOURITES_FOLDER_SORT_ORDERS,
                org.skepsun.kototoro.favourites.domain.library.FavouriteFolderSortPrefs.encodeOrders(value.orders),
            )
            putString(
                KEY_FAVOURITES_FOLDER_MANUAL_ORDERS,
                org.skepsun.kototoro.favourites.domain.library.FavouriteFolderSortPrefs.encodeManualOrders(value.manualOrders),
            )
        }

    /**
     * Category that the details page's favourite button saves into without asking; 0 keeps the category dialog.
     * An id that no longer matches a category is ignored by the caller, so a deleted category falls back to the dialog.
     */
    var defaultFavouriteCategoryId: Long
        get() = prefs.getSafeLong(KEY_DEFAULT_FAVOURITE_CATEGORY, 0L)
        set(value) = prefs.edit { putLong(KEY_DEFAULT_FAVOURITE_CATEGORY, value) }

    var isFavouritesShelfEnabled: Boolean
        get() = prefs.getBoolean(KEY_FAVOURITES_SHELF, true)
        set(value) = prefs.edit { putBoolean(KEY_FAVOURITES_SHELF, value) }

    /** Komikku's inverse of `pref_hide_missing_chapter_indicators`: gap dividers and the missing total in chapter lists. */
    var isMissingChapterIndicatorsEnabled: Boolean
        get() = prefs.getBoolean(KEY_MISSING_CHAPTER_INDICATORS, true)
        set(value) = prefs.edit { putBoolean(KEY_MISSING_CHAPTER_INDICATORS, value) }

    var isRelatedContentEnabled: Boolean
        get() = prefs.getBoolean(KEY_RELATED_MANGA, true)
        set(value) = prefs.edit { putBoolean(KEY_RELATED_MANGA, value) }

    val isWebtoonZoomEnabled: Boolean
        get() = prefs.getBoolean(KEY_WEBTOON_ZOOM, true)

    var isWebtoonGapsEnabled: Boolean
        get() = prefs.getBoolean(KEY_WEBTOON_GAPS, false)
        set(value) = prefs.edit { putBoolean(KEY_WEBTOON_GAPS, value) }

    var isWebtoonPullGestureEnabled: Boolean
        get() = prefs.getBoolean(KEY_WEBTOON_PULL_GESTURE, false)
        set(value) = prefs.edit { putBoolean(KEY_WEBTOON_PULL_GESTURE, value) }

    val webtoonVolumeKeyScrollDistancePercent: Int
        get() = prefs.getSafeInt(
            KEY_WEBTOON_VOLUME_KEY_SCROLL_DISTANCE,
            DEFAULT_WEBTOON_VOLUME_KEY_SCROLL_DISTANCE,
        ).coerceIn(
            MIN_WEBTOON_VOLUME_KEY_SCROLL_DISTANCE,
            MAX_WEBTOON_VOLUME_KEY_SCROLL_DISTANCE,
        )

    /** Hides titles already in the library (favourites) from source catalogs; off by default. */
    var isBrowseHideInLibrary: Boolean
        get() = prefs.getBoolean(KEY_BROWSE_HIDE_IN_LIBRARY, false)
        set(value) = prefs.edit { putBoolean(KEY_BROWSE_HIDE_IN_LIBRARY, value) }

    /** Keeps the vertical webtoon strip from being pinched narrower than the screen; zooming in is unaffected. */
    val isWebtoonMinZoomLocked: Boolean
        get() = prefs.getBoolean(KEY_WEBTOON_LOCK_MIN_ZOOM, false)

    @get:FloatRange(from = 0.0, to = 0.5)
    val defaultWebtoonZoomOut: Float
        get() = prefs.getSafeInt(KEY_WEBTOON_ZOOM_OUT, 0).coerceIn(0, 50) / 100f

    @get:FloatRange(from = 0.0, to = 1.0)
    var readerAutoscrollSpeed: Float
        get() = prefs.getSafeFloat(KEY_READER_AUTOSCROLL_SPEED, DEFAULT_READER_AUTOSCROLL_SPEED)
        set(@FloatRange(from = 0.0, to = 1.0) value) = prefs.edit {
            putFloat(
                KEY_READER_AUTOSCROLL_SPEED,
                value,
            )
        }

    var isReaderAutoscrollFabVisible: Boolean
        get() = prefs.getBoolean(KEY_READER_AUTOSCROLL_FAB, true)
        set(value) = prefs.edit { putBoolean(KEY_READER_AUTOSCROLL_FAB, value) }

    val isPagesPreloadEnabled: Boolean
        get() {
            if (isBackgroundNetworkRestricted()) {
                return false
            }
            val policy = NetworkPolicy.from(
                prefs.getString(KEY_PAGES_PRELOAD, null),
                NetworkPolicy.NON_METERED,
            )
            return policy.isNetworkAllowed(connectivityManager)
        }

    var pagesPreloadPolicy: NetworkPolicy
        get() = NetworkPolicy.from(prefs.getString(KEY_PAGES_PRELOAD, null), NetworkPolicy.NON_METERED)
        set(value) = prefs.edit {
            putString(KEY_PAGES_PRELOAD, when (value) {
                NetworkPolicy.ALWAYS -> "1"
                NetworkPolicy.NON_METERED -> "2"
                NetworkPolicy.NEVER -> "0"
            })
        }

    val is32BitColorsEnabled: Boolean
        get() = prefs.getBoolean(KEY_32BIT_COLOR, false)

    val isDiscordRpcEnabled: Boolean
        get() = if (EditionProfile.isPure) false else prefs.getBoolean(KEY_DISCORD_RPC, false)

    val isDiscordRpcSkipNsfw: Boolean
        get() = prefs.getBoolean(KEY_DISCORD_RPC_SKIP_NSFW, false)

    var discordToken: String?
        get() = prefs.getString(KEY_DISCORD_TOKEN, null)?.trim()?.nullIfEmpty()
        set(value) = prefs.edit { putString(KEY_DISCORD_TOKEN, value?.nullIfEmpty()) }

    var discordRefreshToken: String?
        get() = prefs.getString(KEY_DISCORD_REFRESH_TOKEN, null)?.trim()?.nullIfEmpty()
        set(value) = prefs.edit { putString(KEY_DISCORD_REFRESH_TOKEN, value?.nullIfEmpty()) }

    var discordCodeVerifier: String?
        get() = prefs.getString(KEY_DISCORD_CODE_VERIFIER, null)
        set(value) = prefs.edit {
            if (value == null) {
                remove(KEY_DISCORD_CODE_VERIFIER)
            } else {
                putString(KEY_DISCORD_CODE_VERIFIER, value)
            }
        }

    val isPeriodicalBackupEnabled: Boolean
        get() = isBackupWebDavUploadEnabled || isLocalAutoBackupEnabled

    /** Full backups into [periodicalBackupDirectory] without WebDAV. Written by `AutoSyncMethodSwitch` only. */
    var isLocalAutoBackupEnabled: Boolean
        get() = prefs.getBoolean(KEY_BACKUP_LOCAL_AUTO, false)
        set(value) = prefs.edit { putBoolean(KEY_BACKUP_LOCAL_AUTO, value) }

    var periodicalBackupFrequency: Float
        get() = prefs.getString(KEY_BACKUP_PERIODICAL_FREQUENCY, null)?.toFloatOrNull() ?: 7f
        set(value) = prefs.edit { putString(KEY_BACKUP_PERIODICAL_FREQUENCY, value.toString()) }

    val periodicalBackupFrequencyMillis: Long
        get() = (TimeUnit.DAYS.toMillis(1) * periodicalBackupFrequency).toLong()

    var isPeriodicalBackupTrimEnabled: Boolean
        get() = prefs.getBoolean(KEY_BACKUP_PERIODICAL_TRIM, true)
        set(value) = prefs.edit { putBoolean(KEY_BACKUP_PERIODICAL_TRIM, value) }

    var periodicalBackupCount: Int
        get() = prefs.getSafeInt(KEY_BACKUP_PERIODICAL_COUNT, 10)
        set(value) = prefs.edit { putInt(KEY_BACKUP_PERIODICAL_COUNT, value) }

    val periodicalBackupMaxCount: Int
        get() = if (isPeriodicalBackupTrimEnabled) {
            periodicalBackupCount
        } else {
            Int.MAX_VALUE
        }

    val periodicalBackupRemoteMaxCount: Int
        get() = periodicalBackupCount.coerceAtLeast(1)

    var periodicalBackupDirectory: Uri?
        get() = prefs.getString(KEY_BACKUP_PERIODICAL_OUTPUT, null)?.toUriOrNull()
        set(value) = prefs.edit { putString(KEY_BACKUP_PERIODICAL_OUTPUT, value?.toString()) }

    val isBackupTelegramUploadEnabled: Boolean
        get() = prefs.getBoolean(KEY_BACKUP_TG_ENABLED, false)

    val backupTelegramChatId: String?
        get() = prefs.getString(KEY_BACKUP_TG_CHAT, null)?.nullIfEmpty()

    // WebDAV backup settings
    var isBackupWebDavUploadEnabled: Boolean
        get() = prefs.getBoolean(KEY_BACKUP_WEBDAV_ENABLED, false)
        set(value) = prefs.edit { putBoolean(KEY_BACKUP_WEBDAV_ENABLED, value) }

    // 是否在上传到 WebDAV 后保留本地副本
    var isBackupWebDavKeepLocalCopyEnabled: Boolean
        get() = prefs.getBoolean(KEY_BACKUP_WEBDAV_KEEP_LOCAL_COPY, true)
        set(value) = prefs.edit { putBoolean(KEY_BACKUP_WEBDAV_KEEP_LOCAL_COPY, value) }

    var backupWebDavServerUrl: String?
        get() = prefs.getString(KEY_BACKUP_WEBDAV_URL, null)?.trim()?.nullIfEmpty()
        set(value) = prefs.edit { putString(KEY_BACKUP_WEBDAV_URL, value?.trim()?.nullIfEmpty()) }

    var backupWebDavUsername: String?
        get() = prefs.getString(KEY_BACKUP_WEBDAV_USERNAME, null)?.trim()?.nullIfEmpty()
        set(value) = prefs.edit { putString(KEY_BACKUP_WEBDAV_USERNAME, value?.trim()?.nullIfEmpty()) }

    var backupWebDavPassword: String?
        get() = prefs.getString(KEY_BACKUP_WEBDAV_PASSWORD, null)?.nullIfEmpty()
        set(value) = prefs.edit { putString(KEY_BACKUP_WEBDAV_PASSWORD, value?.nullIfEmpty()) }

    var backupWebDavRemotePath: String?
        get() = prefs.getString(KEY_BACKUP_WEBDAV_PATH, null)?.trim()?.nullIfEmpty()
        set(value) = prefs.edit { putString(KEY_BACKUP_WEBDAV_PATH, value?.trim()?.nullIfEmpty()) }

    // 是否启用数据自动同步（监听数据变更并自动上传至 WebDAV）
    // 数据版本号（用于版本化命名与兼容性判断）
    var backupWebDavDataVersion: Int
        get() = prefs.getSafeInt(KEY_BACKUP_WEBDAV_DATA_VERSION, 1)
        set(value) = prefs.edit { putInt(KEY_BACKUP_WEBDAV_DATA_VERSION, value) }

    val backupDeviceId: String
        get() = prefs.getString(KEY_BACKUP_DEVICE_ID, null) ?: UUID.randomUUID().toString().also {
            prefs.edit { putString(KEY_BACKUP_DEVICE_ID, it) }
        }

    var isBackupWebDavAutoRestoreEnabled: Boolean
        get() = prefs.getBoolean(KEY_BACKUP_WEBDAV_AUTO_RESTORE, false)
        set(value) = prefs.edit { putBoolean(KEY_BACKUP_WEBDAV_AUTO_RESTORE, value) }

    var backupWebDavLastRestoreTime: Long
        get() = prefs.getSafeLong(KEY_BACKUP_WEBDAV_LAST_RESTORE_TIME, 0L)
        set(value) = prefs.edit { putLong(KEY_BACKUP_WEBDAV_LAST_RESTORE_TIME, value) }

    var backupWebDavLastUploadTime: Long
        get() = prefs.getSafeLong(KEY_BACKUP_WEBDAV_LAST_UPLOAD_TIME, 0L)
        set(value) = prefs.edit { putLong(KEY_BACKUP_WEBDAV_LAST_UPLOAD_TIME, value) }

    // 自动恢复最近一次“检查”的时间（不一定发生了恢复，仅记录检查节流）
    var backupWebDavLastAutoRestoreCheckTime: Long
        get() = prefs.getSafeLong(KEY_BACKUP_WEBDAV_LAST_AUTO_RESTORE_CHECK_TIME, 0L)
        set(value) = prefs.edit { putLong(KEY_BACKUP_WEBDAV_LAST_AUTO_RESTORE_CHECK_TIME, value) }

    // 最近一次 WebDAV 上传类型："auto"（自动）或 "manual"（手动）
    var backupWebDavLastUploadKind: String?
        get() = prefs.getString(KEY_BACKUP_WEBDAV_LAST_UPLOAD_KIND, null)
        set(value) = prefs.edit { putString(KEY_BACKUP_WEBDAV_LAST_UPLOAD_KIND, value) }

    var backupWebDavLastManualRestoreTime: Long
        get() = prefs.getSafeLong(KEY_BACKUP_WEBDAV_LAST_MANUAL_RESTORE_TIME, 0L)
        set(value) = prefs.edit { putLong(KEY_BACKUP_WEBDAV_LAST_MANUAL_RESTORE_TIME, value) }

    var backupWebDavWriterGeneration: Int
        get() = prefs.getSafeInt(KEY_BACKUP_WEBDAV_WRITER_GENERATION, 2).coerceAtLeast(1)
        set(value) = prefs.edit { putInt(KEY_BACKUP_WEBDAV_WRITER_GENERATION, value.coerceAtLeast(1)) }

    var hasCompletedBackupWebDavV2Migration: Boolean
        get() = prefs.getBoolean(KEY_BACKUP_WEBDAV_V2_MIGRATED, false)
        set(value) = prefs.edit { putBoolean(KEY_BACKUP_WEBDAV_V2_MIGRATED, value) }

    var backupWebDavLastSeenLegacyCreatedAt: Long
        get() = prefs.getSafeLong(KEY_BACKUP_WEBDAV_LAST_SEEN_LEGACY_CREATED_AT, 0L)
        set(value) = prefs.edit { putLong(KEY_BACKUP_WEBDAV_LAST_SEEN_LEGACY_CREATED_AT, value) }

    var backupWebDavLastImportedSemanticSchemaVersion: Int
        get() = prefs.getSafeInt(KEY_BACKUP_WEBDAV_LAST_IMPORTED_SEMANTIC_SCHEMA_VERSION, 1).coerceAtLeast(1)
        set(value) = prefs.edit {
            putInt(KEY_BACKUP_WEBDAV_LAST_IMPORTED_SEMANTIC_SCHEMA_VERSION, value.coerceAtLeast(1))
        }

    var backupWebDavLastAuthoritativeSemanticSchemaVersion: Int
        get() = prefs.getSafeInt(KEY_BACKUP_WEBDAV_LAST_AUTHORITATIVE_SEMANTIC_SCHEMA_VERSION, 1).coerceAtLeast(1)
        set(value) = prefs.edit {
            putInt(KEY_BACKUP_WEBDAV_LAST_AUTHORITATIVE_SEMANTIC_SCHEMA_VERSION, value.coerceAtLeast(1))
        }

    var isReadingTimeEstimationEnabled: Boolean
        get() = prefs.getBoolean(KEY_READING_TIME, true)
        set(value) = prefs.edit { putBoolean(KEY_READING_TIME, value) }

    var isPagesSavingAskEnabled: Boolean
        get() = prefs.getBoolean(KEY_PAGES_SAVE_ASK, true)
        set(value) = prefs.edit { putBoolean(KEY_PAGES_SAVE_ASK, value) }

    var isPagesSavePerMangaFolder: Boolean
        get() = prefs.getBoolean(KEY_PAGES_SAVE_PER_MANGA_FOLDER, false)
        set(value) = prefs.edit { putBoolean(KEY_PAGES_SAVE_PER_MANGA_FOLDER, value) }

    var isStatsEnabled: Boolean
        get() = prefs.getBoolean(KEY_STATS_ENABLED, true)
        set(value) = prefs.edit { putBoolean(KEY_STATS_ENABLED, value) }

    /** Community ratings and comments; off until the reader opts in, since everything they publish is public. */
    var isCommunityEnabled: Boolean
        get() = if (EditionProfile.isPure) false else prefs.getBoolean(KEY_COMMUNITY_ENABLED, false)
        set(value) = prefs.edit { putBoolean(KEY_COMMUNITY_ENABLED, value) }

    /** Whether ratings of adult works may be published; off by default (community plan §8). */
    var isCommunityNsfwRatingEnabled: Boolean
        get() = prefs.getBoolean(KEY_COMMUNITY_NSFW, false)
        set(value) = prefs.edit { putBoolean(KEY_COMMUNITY_NSFW, value) }

    /** Whether ratings and comments name the source they were made on (community plan §10.3); on by default. */
    var isCommunityShareSourcesEnabled: Boolean
        get() = prefs.getBoolean(KEY_COMMUNITY_SHARE_SOURCES, true)
        set(value) = prefs.edit { putBoolean(KEY_COMMUNITY_SHARE_SOURCES, value) }

    val isAutoLocalChaptersCleanupEnabled: Boolean
        get() = prefs.getBoolean(KEY_CHAPTERS_CLEAR_AUTO, false)

    fun isPagesCropEnabled(mode: ReaderMode): Boolean {
        val rawValue = prefs.getStringSet(KEY_READER_CROP, emptySet())
        if (rawValue.isNullOrEmpty()) {
            return false
        }
        val needle = if (mode.isContinuous) READER_CROP_WEBTOON else READER_CROP_PAGED
        return needle.toString() in rawValue
    }

    fun setPagesCropEnabled(mode: ReaderMode, enabled: Boolean) {
        val needle = if (mode.isContinuous) READER_CROP_WEBTOON else READER_CROP_PAGED
        val values = prefs.getStringSet(KEY_READER_CROP, emptySet()).orEmpty().toMutableSet()
        if (enabled) {
            values += needle.toString()
        } else {
            values -= needle.toString()
        }
        prefs.edit {
            if (values.isEmpty()) {
                remove(KEY_READER_CROP)
            } else {
                putStringSet(KEY_READER_CROP, values)
            }
        }
    }

    fun isTipEnabled(tip: String): Boolean {
        return prefs.getStringSet(KEY_TIPS_CLOSED, emptySet())?.contains(tip) != true
    }

    fun closeTip(tip: String) {
        val closedTips = prefs.getStringSet(KEY_TIPS_CLOSED, emptySet()).orEmpty()
        if (tip in closedTips) {
            return
        }
        prefs.edit { putStringSet(KEY_TIPS_CLOSED, closedTips + tip) }
    }

    fun isIncognitoModeEnabled(isNsfw: Boolean): Boolean {
        return isIncognitoModeEnabled || (isNsfw && incognitoModeForNsfw == TriStateOption.ENABLED)
    }

    fun getPagesSaveDir(context: Context): DocumentFile? =
        prefs.getString(KEY_PAGES_SAVE_DIR, null)?.toUriOrNull()?.let {
            DocumentFile.fromTreeUri(context, it)?.takeIf { it.canWrite() }
        }

    fun setPagesSaveDir(uri: Uri?) {
        prefs.edit { putString(KEY_PAGES_SAVE_DIR, uri?.toString()) }
    }

    fun getContentListBadges(): Int {
        val raw = sanitizeBadgeValues(prefs.getStringSet(KEY_MANGA_LIST_BADGES, null))
        var result = 0
        for (item in raw) {
            result = result or item.toIntOrNull().orZero()
        }
        return result
    }

    var mangaListBadges: Set<String>
        get() = sanitizeBadgeValues(prefs.getStringSet(KEY_MANGA_LIST_BADGES, null))
        set(value) = prefs.edit { putStringSet(KEY_MANGA_LIST_BADGES, sanitizeBadgeValues(value)) }

    var cardProgressStyle: CardProgressStyle
        get() = prefs.getEnumValue(KEY_CARD_PROGRESS_STYLE, CardProgressStyle.BOTTOM_BAR)
        set(value) = prefs.edit { putEnumValue(KEY_CARD_PROGRESS_STYLE, value) }

    var topBarStyle: TopBarStyle
        get() = if (EditionProfile.isPure) {
            TopBarStyle.COMPACT
        } else {
            prefs.getEnumValue(KEY_TOP_BAR_STYLE, TopBarStyle.EXPANDED_SEARCH)
        }
        set(value) = prefs.edit { putEnumValue(KEY_TOP_BAR_STYLE, value) }

    var favoritesTabsPosition: FavoritesTabsPosition
        get() = prefs.getEnumValue(KEY_FAVORITES_TABS_POSITION, FavoritesTabsPosition.BOTTOM_RAIL)
        set(value) = prefs.edit { putEnumValue(KEY_FAVORITES_TABS_POSITION, value) }

    fun subscribe(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.registerOnSharedPreferenceChangeListener(listener)
        localListeners.add(listener)
    }

    fun unsubscribe(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
        localListeners.remove(listener)
    }

    fun observeChanges(): Flow<String?> = merge(prefs.observeChanges(), localKeyChanges)

    fun observe(vararg keys: String): Flow<String?> {
        val uploadKeys = keys.filter { it in UPLOAD_LOCAL_KEYS }.toSet()
        val localKeys = keys.filter { it in SOURCE_SCORE_LOCAL_KEYS }.toSet()
        val defaultFlow = prefs.observeChanges().filter { key -> key == null || key in keys }
        val uploadFlow = if (uploadKeys.isEmpty()) {
            emptyFlow()
        } else {
            uploadPrefs.observeChanges().filter { key -> key == null || key in uploadKeys }
        }
        val localFlow = if (localKeys.isEmpty()) {
            emptyFlow()
        } else {
            sourceScoreLocalPrefs.observeChanges().filter { key -> key == null || key in localKeys }
        }
        return merge(defaultFlow, uploadFlow, localFlow)
            .onStart { emit(null) }
            .flowOn(Dispatchers.IO)
    }

    fun getAllValues(): Map<String, *> = prefs.all

    fun reconcileAfterAppUpgrade(currentVersion: Int) {
        val previousVersion = prefs.getSafeInt(KEY_APP_VERSION, 0)
        if (previousVersion == currentVersion) {
            return
        }
        if (previousVersion > 0 || prefs.all.isNotEmpty()) {
            migrateLegacyUiPreferences()
        } else {
            applyFreshInstallDefaults()
        }
        prefs.edit { putInt(KEY_APP_VERSION, currentVersion) }
    }

    /**
     * Defaults that apply only to a fresh install (no stored version and no
     * stored preferences). Existing users, including upgrades and backup
     * restores, keep whatever they had, so these must never be written from
     * an upgrade path.
     */
    private fun applyFreshInstallDefaults() {
        prefs.edit {
            putEnumValue(KEY_NAV_INDICATOR_STYLE, NavIndicatorStyle.LABELS_BELOW)
            putBoolean(KEY_NAV_FULL_WIDTH, true)
        }
    }

    /**
     * Replaces the restorable settings with [m]: those missing from it return to their defaults. What this edition does
     * not restore is neither written nor cleared, so the local values stay.
     */
    fun upsertAll(m: Map<String, *>) {
        val isReplaced = { key: String -> BackupSettingsFilter.isRestorableKey(key, EditionProfile.isPure) }
        prefs.edit {
            // Key by key instead of clear(), which does not notify listeners on every Android version.
            prefs.all.keys.filter(isReplaced).forEach { remove(it) }
            putAll(m.filterKeys(isReplaced), BackupSettingsFilter.longKeys)
        }
        migrateLegacyUiPreferences()
        migrateRetiredGeminiModels()
        // These keep a copy in memory that does not follow the preferences.
        org.skepsun.kototoro.tracking.discovery.domain.AndroidTrackerTitles.reload()
        SourceNsfwOverrides.update(sourceNsfwOverrides, sourceSfwOverrides)
        migrateLegacySourceScoreUploadPrefs()
    }

    private fun migrateLegacyUiPreferences() {
        migrateLegacyAppearancePreferences()
        val sanitizedSearchSuggestionTypes = searchSuggestionTypes
        val sanitizedBadges = mangaListBadges
        val sanitizedSelectedGroupTab = BrowseGroupTab.fromId(getSelectedGroupTab() ?: BrowseGroupTab.All.id).id
        val sanitizedSelectedSourceTags = SourceTag
            .sanitizeQuickFilterSelection(SourceTag.fromIds(getSelectedSourceTags()))
            .mapToSet { it.id }
        // Glass Finish Tuner scope configs (Global + 5 roles), encoded without
        // touching the editor (the edit block's receiver is the Editor).
        val glassTuningBackup = GlassTuningScope.entries.associate { scope ->
            val raw = prefs.getString(scope.storageKey, null)
            val config = GlassTuning.decode(raw)
            scope.storageKey to GlassTuning.encode(
                if (config.initialized) config else GlassTuning.defaultConfig(scope),
            )
        }
        prefs.edit {
            putInt(KEY_NAV_HEIGHT, navHeight)
            putInt(KEY_NAV_FLOATING_HEIGHT, navFloatingHeight)
            putBoolean(KEY_NAV_LABELS_ALWAYS_VISIBLE, isNavLabelsAlwaysVisible)
            putEnumValue(KEY_NAV_INDICATOR_STYLE, navIndicatorStyle)
            putBoolean(KEY_NAV_FULL_WIDTH, isNavFullWidth)
            putBoolean(KEY_NAV_CAPSULE, isNavCapsuleEnabled)
            putBoolean(KEY_NAV_ACCENT_SAMPLE_BLUE, isSampleBlueNavAccentEnabled)
            putInt(KEY_GRID_SIZE, gridSize)
            putInt(KEY_GRID_SIZE_PAGES, gridSizePages)
            putFloat(KEY_PAGE_THUMBNAIL_ASPECT_RATIO, pageThumbnailAspectRatio)
            putInt(KEY_PANORAMA_BLUR, panoramaCoverBlur)
            putInt(KEY_PANORAMA_TRANSITION_INTENSITY, panoramaTransitionRange)
            putInt(KEY_PANORAMA_TOP_OPACITY, panoramaTopOpacity)
            putBoolean(KEY_DETAILS_PANORAMA_LIMIT_TO_INFO_CARD_MIDPOINT, isDetailsPanoramaLimitedToInfoCardMidpoint)
            putBoolean(KEY_DETAILS_PANORAMA_SCROLL_LINKED, isDetailsPanoramaScrollLinkedEnabled)
            putString(KEY_POPUP_RADIUS, popupRadius.toString())
            putInt(KEY_GLASS_IMMERSIVE_STRENGTH, glassImmersiveStrengthPercent)
            putInt(KEY_GLASS_EDGE_BLUR, glassEdgeBlurRadiusDp)
            putBoolean(KEY_GLASS_IMMERSIVE_TOP, isGlassImmersiveTopEnabled)
            putBoolean(KEY_GLASS_IMMERSIVE_BOTTOM, isGlassImmersiveBottomEnabled)
            putEnumValue(KEY_GLASS_BLUR_QUALITY, glassBlurQuality)
            putBoolean(KEY_GLASS_EFFECT_ENABLED, isGlassEffectEnabled)
            putBoolean(KEY_REDUCED_VISUAL_EFFECTS, isReducedVisualEffectsEnabled)
            // Glass Finish Tuner scope configs (Global + 5 roles).
            glassTuningBackup.forEach { (key, value) -> putString(key, value) }
            putStringSet(KEY_SEARCH_SUGGESTION_TYPES, sanitizedSearchSuggestionTypes.mapToSet { it.name })
            putStringSet(KEY_MANGA_LIST_BADGES, sanitizedBadges)
            putString(KEY_SELECTED_GROUP_TAB, sanitizedSelectedGroupTab)
            putString(KEY_SELECTED_SOURCE_TAGS, sanitizedSelectedSourceTags.joinToString(","))
            putLong(KEY_BACKUP_WEBDAV_LAST_RESTORE_TIME, backupWebDavLastRestoreTime)
            putLong(KEY_BACKUP_WEBDAV_LAST_UPLOAD_TIME, backupWebDavLastUploadTime)
            putLong(KEY_BACKUP_WEBDAV_LAST_AUTO_RESTORE_CHECK_TIME, backupWebDavLastAutoRestoreCheckTime)
            putLong(KEY_BACKUP_WEBDAV_LAST_MANUAL_RESTORE_TIME, backupWebDavLastManualRestoreTime)
            putInt(KEY_BACKUP_WEBDAV_WRITER_GENERATION, backupWebDavWriterGeneration)
            putBoolean(KEY_BACKUP_WEBDAV_V2_MIGRATED, hasCompletedBackupWebDavV2Migration)
            putLong(KEY_BACKUP_WEBDAV_LAST_SEEN_LEGACY_CREATED_AT, backupWebDavLastSeenLegacyCreatedAt)
        }
    }

    private fun sanitizeBadgeValues(values: Set<String>?): Set<String> {
        if (values == null) return mangaListBadgesDefault
        val sanitized = values.filterTo(LinkedHashSet(values.size)) { it in mangaListBadgesDefault }
        return when {
            sanitized.isNotEmpty() -> sanitized
            values.isEmpty() -> emptySet()
            else -> mangaListBadgesDefault
        }
    }

    private fun Int?.orZero(): Int = this ?: 0

    private fun String.toUriOrNull(): Uri? = if (isBlank()) null else Uri.parse(this)

    private fun File.takeIfReadable(): File? = takeIf { canRead() }

    private fun <E : Enum<E>> SharedPreferences.getEnumValue(key: String, defaultValue: E): E {
        val raw = getString(key, null) ?: return defaultValue
        return defaultValue.javaClass.enumConstants?.firstOrNull { it.name == raw } ?: defaultValue
    }

    private fun <E : Enum<E>> SharedPreferences.Editor.putEnumValue(key: String, value: E?) {
        putString(key, value?.name)
    }

    private fun SharedPreferences.observeChanges(): Flow<String?> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            trySend(key)
        }
        registerOnSharedPreferenceChangeListener(listener)
        awaitClose { unregisterOnSharedPreferenceChangeListener(listener) }
    }

    /**
     * Get the selected browse group tab ID
     */
    fun getSelectedGroupTab(): String? {
        return prefs.getString(KEY_SELECTED_GROUP_TAB, null)
    }

    /**
     * Set the selected browse group tab ID
     */
    fun setSelectedGroupTab(tabId: String) {
        prefs.edit { putString(KEY_SELECTED_GROUP_TAB, tabId) }
    }

    /**
     * Get the selected source filter ID
     */
    fun getSelectedSourceFilter(): String? {
        return prefs.getString(KEY_SELECTED_SOURCE_FILTER, null)
    }

    /**
     * Set the selected source filter ID
     */
    fun setSelectedSourceFilter(filterId: String) {
        prefs.edit { putString(KEY_SELECTED_SOURCE_FILTER, filterId) }
    }

    /**
     * Get the selected source tags (comma-separated) for browse page
     */
    fun getSelectedSourceTags(): Set<String> {
        val raw = prefs.getString(KEY_SELECTED_SOURCE_TAGS, null) ?: return emptySet()
        return raw.split(",").mapNotNull { it.trim().takeIf { part -> part.isNotEmpty() } }.toSet()
    }

    /**
     * Set the selected source tags for browse page
     */
    fun setSelectedSourceTags(tags: Set<String>) {
        val value = tags.joinToString(separator = ",")
        prefs.edit { putString(KEY_SELECTED_SOURCE_TAGS, value) }
    }

    /**
     * Get the selected adult filter ID for browse page
     */
    fun getSelectedAdultFilter(): String? {
        return prefs.getString(KEY_SELECTED_ADULT_FILTER, null)
    }

    /**
     * Set the selected adult filter ID for browse page
     */
    fun setSelectedAdultFilter(filterId: String) {
        prefs.edit { putString(KEY_SELECTED_ADULT_FILTER, filterId) }
    }

    private fun clearDeprecatedAllSourcesEnabledFlag() {
        if (prefs.contains(KEY_SOURCES_ENABLED_ALL)) {
            prefs.edit { remove(KEY_SOURCES_ENABLED_ALL) }
        }
    }

    private fun isBackgroundNetworkRestricted(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            connectivityManager.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
        } else {
            false
        }
    }

    companion object {
        private val CORNER_RADIUS_ALLOWED_VALUES = setOf(-1, 12, 16, 20, 24)


        const val KEY_SHOW_LANGUAGE_PRESET_FILTER = "show_language_preset_filter"
        const val KEY_HIDDEN_LANGUAGE_PRESET = "hidden_language_preset"
        const val KEY_SHOW_CONTENT_TYPE_FILTER = "show_content_type_filter"
        const val KEY_HIDDEN_CONTENT_TYPE = "hidden_content_type"
        const val KEY_SHOW_SOURCE_TAG_FILTER = "show_source_tag_filter"
        const val KEY_HIDDEN_SOURCE_TAG = "hidden_source_tag"
        const val KEY_ACTIVE_SOURCE_PRESET_ID = "active_source_preset_id"
        const val KEY_SOURCES_GROUPED_BY_LANGUAGE = "sources_grouped_by_language"
        const val KEY_EXPLORE_SOURCE_PILLS = "explore_source_pills"
        const val KEY_EXPLORE_STACK_CATEGORIES = "explore_stack_categories"
        const val KEY_EXPLORE_SOURCE_ROWS = "explore_source_rows"
        const val EXPLORE_SOURCE_ROWS_ALL = 0
        const val EXPLORE_SOURCE_ROWS_DEFAULT = 2
        const val KEY_CUSTOM_GLASS_PRESETS = "custom_glass_presets"
        const val KEY_EXPLORE_HIDE_EMPTY_SOURCES = "explore_hide_empty_sources"
        const val KEY_EXPLORE_PAGE = "explore_page"
        const val KEY_DISCOVERY_FEED_ROWS = "discovery_feed_rows"
        const val KEY_DISCOVERY_FEED_HIDE_IN_LIBRARY = "discovery_feed_hide_in_library"
        const val KEY_ACTIVE_TVBOX_REPOSITORY = "active_tvbox_repository"

        const val TRACK_HISTORY = "history"
        const val TRACK_FAVOURITES = "favourites"

        const val KEY_ADBLOCK = "adblock"
        const val KEY_LIST_MODE = "list_mode_2"
        const val KEY_LIST_MODE_BROWSE = "list_mode_browse"
        const val KEY_LIST_MODE_HOME = "list_mode_home"
        const val KEY_HOME_SECTION_LIST_MODE_HISTORY = "home_section_list_mode_history"
        const val KEY_HOME_SECTION_LIST_MODE_UPDATES = "home_section_list_mode_updates"
        const val KEY_HOME_SECTION_LIST_MODE_RECOMMENDATIONS = "home_section_list_mode_recommendations"
        const val KEY_HOME_SECTION_GRID_SIZE_HISTORY = "home_section_grid_size_history"
        const val KEY_HOME_SECTION_GRID_SIZE_UPDATES = "home_section_grid_size_updates"
        const val KEY_HOME_SECTION_GRID_SIZE_RECOMMENDATIONS = "home_section_grid_size_recommendations"
        const val KEY_HOME_SECTION_RAIL_ROWS_HISTORY = "home_section_rail_rows_history"
        const val KEY_HOME_SHOW_RECENT_SEARCHES = "home_show_recent_searches"
        const val KEY_HOME_HIDDEN_QUICK_ACTIONS = "home_hidden_quick_actions"
        const val KEY_HOME_SECTION_RAIL_ROWS_UPDATES = "home_section_rail_rows_updates"
        const val KEY_HOME_SECTION_RAIL_ROWS_RECOMMENDATIONS = "home_section_rail_rows_recommendations"
        const val KEY_HOME_HERO_STYLE = "home_hero_style"
        const val KEY_HOME_HERO_MODE = "home_hero_mode"
        const val KEY_HOME_HERO_BACKGROUND = "home_hero_background"
        const val KEY_HOME_HERO_CONTENT_LAYOUT = "home_hero_content_layout"
        const val KEY_LIST_MODE_HISTORY = "list_mode_history"
        const val KEY_LIST_MODE_FAVORITES = "list_mode_favorites"
        const val KEY_LIST_MODE_UPDATED = "list_mode_updated"
        const val KEY_LIST_MODE_SEARCH = "list_mode_search"
        const val KEY_LIST_MODE_SUGGESTIONS = "list_mode_suggestions"
        const val KEY_THEME = "theme"
        const val KEY_COLOR_THEME = "color_theme"
        const val KEY_THEME_AMOLED = "amoled_theme"
        const val KEY_PURE_SEED_COLOR = "pure_seed_color"
        const val KEY_PURE_COVER_ADAPTIVE_TINT = "pure_cover_adaptive_tint"
        const val KEY_BACKGROUND_STYLE = "background_style"
        const val KEY_BACKGROUND_ARTWORK_OPACITY = "background_artwork_opacity"
        const val KEY_BACKGROUND_ARTWORK_OVERLAY_STRENGTH = "background_artwork_overlay_strength"
        const val KEY_BACKGROUND_ARTWORK_BLUR = "background_artwork_blur"
        const val KEY_BACKGROUND_ARTWORK_SOURCE = "background_artwork_source"
        const val KEY_BACKGROUND_ARTWORK_URI = "background_artwork_uri"
        const val KEY_MATERIAL_EXPRESSIVE_COMPONENTS = "material_expressive_components"
        const val KEY_INTERFACE_STYLE = "interface_style"
        const val KEY_APP_FONT_PRESET = "app_font_preset"
        const val KEY_EXPRESSIVE_APP_FONT_PRESET = "expressive_app_font_preset"
        const val KEY_TABLET_UI_MODE = "tablet_ui_mode"
        const val KEY_UI_PRESENTATION_MODE = "ui_presentation_mode"
        const val KEY_TABLET_LIST_PREVIEW = "tablet_list_preview"
        const val KEY_TABLET_LIST_PREVIEW_MODE = "tablet_list_preview_mode"
        const val KEY_TABLET_PREVIEW_CARD_STYLE = "tablet_preview_card_style"
        val DEFAULT_TABLET_PREVIEW_CARD_STYLE = TabletPreviewCardStyle.APPLE_MUSIC
        const val KEY_TABLET_LIST_FILTER_PANEL_DEFAULT = "tablet_list_filter_panel_default"
        const val KEY_OFFLINE_DISABLED = "no_offline"
        const val KEY_PAGES_CACHE_CLEAR = "pages_cache_clear"
        const val KEY_CHAPTER_THUMBS_CACHE_CLEAR = "chapter_thumbs_cache_clear"
        const val KEY_NOVEL_CACHE_CLEAR = "novel_cache_clear"
        const val KEY_VIDEO_CACHE_CLEAR = "video_cache_clear"
            const val KEY_VIDEO_PROXY_CACHE_CLEAR = "video_proxy_cache_clear"
            const val KEY_TORRENT_CACHE_CLEAR = "torrent_cache_clear"
        const val KEY_VIDEO_DANMAKU_CACHE_CLEAR = "video_danmaku_cache_clear"
        const val KEY_HTTP_CACHE_CLEAR = "http_cache_clear"
        const val KEY_FAVICONS_CACHE_CLEAR = "favicons_cache_clear"
        const val KEY_TTS_CACHE_CLEAR = "tts_cache_clear"
        const val KEY_SR_CACHE_CLEAR = "sr_cache_clear"
        const val KEY_COOKIES_CLEAR = "cookies_clear"
        const val KEY_CHAPTERS_CLEAR = "chapters_clear"
        const val KEY_CHAPTERS_CLEAR_AUTO = "chapters_clear_auto"
        const val KEY_THUMBS_CACHE_CLEAR = "thumbs_cache_clear"
        const val KEY_LOCAL_MANGA_CLEAR = "local_manga_clear"
        const val KEY_LOCAL_NOVELS_CLEAR = "local_novels_clear"
        const val KEY_LOCAL_VIDEOS_CLEAR = "local_videos_clear"
        const val KEY_SEARCH_HISTORY_CLEAR = "search_history_clear"
        const val KEY_UPDATES_FEED_CLEAR = "updates_feed_clear"
        const val KEY_GRID_SIZE = "grid_size"
        const val KEY_GRID_SIZE_PAGES = "grid_size_pages"
        const val KEY_GRID_SIZE_CHAPTERS = "grid_size_chapters"
        const val KEY_PAGE_THUMBNAIL_ASPECT_RATIO = "page_thumbnail_aspect_ratio"
        const val KEY_PAGE_THUMBNAILS_FIT_PREVIEW = "page_thumbnails_fit_preview"
        const val KEY_RAIL_ANIMATION_INTENSITY = "rail_animation_intensity"
        const val KEY_LOCAL_STORAGE = "local_storage"
        const val KEY_LOCAL_NOVEL_STORAGE = "local_novel_storage"
        const val KEY_LOCAL_VIDEO_STORAGE = "local_video_storage"
        const val KEY_LOCAL_STORAGE_URI = "local_storage_uri"
        const val KEY_LOCAL_NOVEL_STORAGE_URI = "local_novel_storage_uri"
        const val KEY_LOCAL_VIDEO_STORAGE_URI = "local_video_storage_uri"
        const val KEY_LOCAL_NOVEL_DIR_URIS = "local_novel_dir_uris"
        const val KEY_LOCAL_VIDEO_DIR_URIS = "local_video_dir_uris"
        const val KEY_READER_DOUBLE_PAGES = "reader_double_pages"
        const val KEY_READER_DOUBLE_FOLDABLE = "reader_double_foldable"
        const val KEY_READER_BUBBLE_OCR_LANGUAGE = "reader_bubble_ocr_language"
        const val KEY_READER_BUBBLE_DICTIONARY = "reader_bubble_dictionary"
        const val KEY_READER_SMART_ZOOM = "reader_smart_zoom"
        const val KEY_READER_DOUBLE_COVER_PAGE = "reader_double_cover_page"
        const val KEY_READER_SPLIT_PAGES = "reader_split_pages"
        const val KEY_READER_ZOOM_BUTTONS = "reader_zoom_buttons"
        const val KEY_READER_CONTROL_LABELS = "reader_control_labels"
        const val KEY_READER_CONTROL_LTR = "reader_taps_ltr"
        const val KEY_READER_NAVIGATION_INVERTED = "reader_navigation_inverted"
        const val KEY_READER_FULLSCREEN = "reader_fullscreen"
        const val KEY_READER_VOLUME_BUTTONS = "reader_volume_buttons"
        const val KEY_READER_ORIENTATION = "reader_orientation"
        const val KEY_TRACKER_ENABLED = "tracker_enabled"
        const val KEY_TRACKER_WIFI_ONLY = "tracker_wifi"
        const val KEY_TRACKER_FREQUENCY = "tracker_freq"
        const val KEY_TRACK_SOURCES = "track_sources"
        const val KEY_TRACKER_NOTIFICATIONS = "tracker_notifications"
        const val KEY_TRACKER_WEBHOOK_ENABLED = "tracker_webhook_enabled"
        const val KEY_TRACKER_WEBHOOK_URL = "tracker_webhook_url"
        const val KEY_TRACKER_WEBHOOK_LAST_SENT = "tracker_webhook_last_sent"
        const val KEY_TRACKER_TWO_WAY_PROGRESS = "tracker_two_way_progress"
        const val KEY_AUTO_TRACKING_SUGGESTIONS = "auto_tracking_suggestions"
        const val KEY_AUTO_TRACKING_IMAGE_COLLECTIONS = "auto_tracking_image_collections"
        const val KEY_ENABLED_TRACKING_SOURCES = "enabled_tracking_suggestion_sources"
        const val KEY_HIDDEN_TRACKING_SOURCES = "hidden_tracking_suggestion_sources"
        const val KEY_PREFERRED_TRACKING_SITE = "preferred_tracking_site"
        const val KEY_TRACKER_NO_NSFW = "tracker_no_nsfw"
        const val KEY_TRACKER_SKIP_COMPLETED = "tracker_skip_completed"
        const val KEY_TRACKER_SKIP_NOT_STARTED = "tracker_skip_not_started"
        const val KEY_TRACKER_SKIP_UNREAD = "tracker_skip_unread"
        const val KEY_TRACKER_MARK_DUPLICATES_READ = "tracker_mark_duplicates_read"
        const val KEY_TRACKER_DOWNLOAD = "tracker_download"
        const val KEY_NOTIFICATIONS_SOUND = "notifications_sound"
        const val KEY_NOTIFICATIONS_VIBRATE = "notifications_vibrate"
        const val KEY_NOTIFICATIONS_LIGHT = "notifications_light"
        const val KEY_READER_ANIMATION = "reader_animation2"
        const val KEY_EINK_MODE = "eink_mode"
        const val KEY_EINK_REFRESH = "eink_refresh"
        const val KEY_EINK_REFRESH_DURATION = "eink_refresh_duration"
        const val KEY_EINK_REFRESH_EVERY = "eink_refresh_every"
        const val KEY_EINK_REFRESH_COLOR = "eink_refresh_color"
        const val KEY_READER_CONTROLS = "reader_controls"
        const val KEY_NOVEL_READER_CONTROLS = "novel_reader_controls"
        const val KEY_READER_MODE = "reader_mode"
        const val KEY_READER_MODE_DETECT = "reader_mode_detect"
        const val KEY_READER_CONTINUOUS_HORIZONTAL_REVERSED = "reader_continuous_horizontal_reversed"
        const val KEY_READER_CROP = "reader_crop"
        const val EINK_REFRESH_DURATION_DEFAULT = 300
        const val EINK_REFRESH_DURATION_MIN = 100
        const val EINK_REFRESH_DURATION_MAX = 1000
        const val EINK_REFRESH_EVERY_DEFAULT = 1
        const val EINK_REFRESH_EVERY_MIN = 1
        const val EINK_REFRESH_EVERY_MAX = 10
        const val KEY_AVAILABLE_SOURCES = "available_sources"
        const val KEY_EMPTY_SOURCES = "empty_sources"
        const val KEY_CLOUDFLARE_SOURCES = "cloudflare_sources"

        /** The device-local upload preference file; excluded explicitly in all three Android backup rule files. */
        const val PREFS_SOURCE_SCORE_UPLOAD_LOCAL = "source_score_upload_local"

        /** The device-local score switch/region/state preference file; excluded like the upload file. */
        const val PREFS_SOURCE_SCORE_LOCAL = "source_score_local"

        val SOURCE_SCORE_LOCAL_KEYS: Set<String> = setOf(
            KEY_SOURCE_SCORE_DOWNLOAD,
            KEY_SOURCE_SCORE_ADULT,
            KEY_SOURCE_SCORE_REGION,
            KEY_SOURCE_SCORE_SYNC_STATE,
        )

        val UPLOAD_LOCAL_KEYS: Set<String> = setOf(
            KEY_SOURCE_SCORE_UPLOAD,
            KEY_SOURCE_SCORE_UPLOAD_SINCE,
            KEY_SOURCE_SCORE_UPLOAD_STATE,
        )

        /** Keys that describe this device only: excluded from backups and sync, kept on restore. */
        val DEVICE_LOCAL_KEYS: Set<String> = setOf(
            KEY_AVAILABLE_SOURCES,
            KEY_EMPTY_SOURCES,
            KEY_CLOUDFLARE_SOURCES,
            // When this device last synced. Taken from another one, they would skip a check or an upload here.
            KEY_BACKUP_WEBDAV_LAST_RESTORE_TIME,
            KEY_BACKUP_WEBDAV_LAST_UPLOAD_TIME,
            KEY_BACKUP_WEBDAV_LAST_UPLOAD_KIND,
            KEY_BACKUP_WEBDAV_LAST_AUTO_RESTORE_CHECK_TIME,
            KEY_BACKUP_WEBDAV_LAST_MANUAL_RESTORE_TIME,
            // The directory was picked on this device; a backup must not make another one start writing files.
            KEY_BACKUP_LOCAL_AUTO,
            // Consent and region belong to the device they were chosen on.
            KEY_SOURCE_SCORE_DOWNLOAD,
            KEY_SOURCE_SCORE_ADULT,
            KEY_SOURCE_SCORE_REGION,
            KEY_SOURCE_SCORE_SYNC_STATE,
            KEY_SOURCE_SCORE_UPLOAD,
            KEY_SOURCE_SCORE_UPLOAD_SINCE,
            KEY_SOURCE_SCORE_UPLOAD_STATE,
        )

        const val KEY_APP_PASSWORD = "app_password"
        const val KEY_APP_PASSWORD_NUMERIC = "app_password_num"
        const val KEY_PROTECT_APP_BIOMETRIC = "protect_app_bio"
        const val KEY_ZOOM_MODE = "zoom_mode"
        const val KEY_READER_PAN_BEFORE_TURN = "reader_pan_before_turn"
        const val KEY_BACKUP_PERIODICAL_FREQUENCY = "backup_periodic_freq"
        const val KEY_BACKUP_PERIODICAL_TRIM = "backup_periodic_trim"
        const val KEY_BACKUP_PERIODICAL_COUNT = "backup_periodic_count"
        const val KEY_BACKUP_PERIODICAL_OUTPUT = "backup_periodic_output"
        const val KEY_BACKUP_LOCAL_AUTO = "backup_periodic_local_auto"
        const val KEY_HISTORY_GROUPING = "history_grouping"
        const val KEY_UPDATED_GROUPING = "updated_grouping"
        const val KEY_PROGRESS_INDICATORS = "progress_indicators"
        const val KEY_REVERSE_CHAPTERS = "reverse_chapters"
        const val KEY_GRID_VIEW_CHAPTERS = "grid_view_chapters"
        const val KEY_HIDE_READ_CHAPTERS = "hide_read_chapters"
        const val KEY_KEEP_READ_CHAPTERS_DIMMED = "keep_read_chapters_dimmed"
        const val KEY_MERGE_REPEATED_CHAPTERS = "merge_repeated_chapters"
        const val KEY_CHAPTER_DOWNLOAD_BUTTON = "chapter_download_button"
        const val KEY_CHAPTER_TRANSLATE_BUTTON = "chapter_translate_button"
        const val KEY_CHAPTER_THUMBNAILS = "chapter_thumbnails"
        const val KEY_INCOGNITO_NSFW = "incognito_nsfw"
        const val KEY_READER_TRANSLATION_ENABLED = "reader_translation_enabled"
        const val KEY_READER_TRANSLATION_SHOW_TRANSLATED = "reader_translation_show_translated"
        const val KEY_READER_TRANSLATION_DEBUG_LOGS = "reader_translation_debug_logs"
        const val KEY_READER_TRANSLATION_QUALITY_FILTER_ENABLED = "reader_translation_quality_filter_enabled"
        const val KEY_BOOK_GLOSSARY_AUTO_FILL = "book_glossary_auto_fill"
        const val KEY_PRESET_GLOSSARY = "preset_glossary"
        const val KEY_READER_TRANSLATION_SOURCE_LANG = "reader_translation_source_lang"
        const val KEY_READER_TRANSLATION_TARGET_LANG = "reader_translation_target_lang"
        const val KEY_READER_TRANSLATION_OCR_ENGINE = "reader_translation_ocr_engine"
        const val KEY_READER_TRANSLATION_MODE = "reader_translation_mode"
        const val KEY_READER_TRANSLATION_PIPELINE_MODE = "reader_translation_pipeline_mode"
        const val KEY_READER_TRANSLATION_API_ENDPOINT = "reader_translation_api_endpoint"
        const val KEY_READER_TRANSLATION_API_KEY = "reader_translation_api_key"
        const val KEY_READER_TRANSLATION_RETRY_ENABLED = "reader_translation_retry_enabled"
        const val KEY_READER_TRANSLATION_API_MODEL = "reader_translation_api_model"
        const val KEY_READER_TRANSLATION_API_PROVIDER_PRESET = "reader_translation_api_provider_preset"
        const val KEY_READER_TRANSLATION_API_CUSTOM_HEADERS = "reader_translation_api_custom_headers"
        const val KEY_REMOTE_TRANSLATION_CONSENTED_ENDPOINTS = "remote_translation_consented_endpoints"

        const val KEY_READER_TRANSLATION_BUBBLE_GROUPING_TUNING = "reader_translation_bubble_grouping_tuning"
        const val KEY_READER_TRANSLATION_BUBBLE_DETECTOR_ENABLED = "reader_translation_bubble_detector_enabled"
        const val KEY_READER_TRANSLATION_BUBBLE_GROUPING_ENABLED = "reader_translation_bubble_grouping_enabled"
        const val KEY_READER_TRANSLATION_OVERLAY_COMPACTNESS = "reader_translation_overlay_compactness"
        const val KEY_READER_TRANSLATION_RENDER_STYLE = "reader_translation_render_style"
        const val KEY_READER_TRANSLATION_PADDLE_MODEL_PATH = "reader_translation_paddle_model_path"
        const val KEY_READER_TRANSLATION_OCR_QUALITY = "reader_translation_ocr_quality"
        const val KEY_READER_TRANSLATION_OCR_MODE = "reader_translation_ocr_mode"
        const val OCR_MODEL_AUTO = "AUTO"

        fun readerTranslationRecModelKey(group: ReaderOcrLanguageGroup) = "reader_translation_ocr_rec_model_${group.key}"

        fun readerTranslationDetModelKey(group: ReaderOcrLanguageGroup) = "reader_translation_ocr_det_model_${group.key}"

        val READER_TRANSLATION_OCR_MODEL_KEYS: Set<String> = ReaderOcrLanguageGroup.entries.flatMapTo(
            linkedSetOf(KEY_READER_TRANSLATION_PADDLE_OFFICIAL_MODEL_ID, KEY_READER_TRANSLATION_PADDLE_DET_MODEL_ID),
        ) { listOf(readerTranslationRecModelKey(it), readerTranslationDetModelKey(it)) }

        const val KEY_READER_TRANSLATION_PADDLE_OFFICIAL_MODEL_ID = "reader_translation_paddle_official_model_id"
        const val KEY_READER_TRANSLATION_PADDLE_DET_MODEL_ID = "reader_translation_paddle_det_model_id"
        const val DEFAULT_READER_TRANSLATION_PADDLE_DET_MODEL_ID = "manga_default_det_20241225_onnx"
        const val DEFAULT_READER_TRANSLATION_OCR_DETECTION_THRESHOLD = 0.4f
        const val DEFAULT_READER_TRANSLATION_OCR_RECOGNITION_THRESHOLD = 0.1f
        const val DEFAULT_READER_TRANSLATION_OCR_RECOGNITION_MAX_WIDTH = 320
        const val DEFAULT_READER_TRANSLATION_OCR_RECOGNITION_BATCH_SIZE = 16
        const val KEY_READER_TRANSLATION_PADDLE_MODEL_URL = "reader_translation_paddle_model_url"
        const val KEY_READER_TRANSLATION_PADDLE_MODEL_VERSION = "reader_translation_paddle_model_version"
        const val KEY_READER_TRANSLATION_PADDLE_MODEL_SHA256 = "reader_translation_paddle_model_sha256"
        const val KEY_READER_TRANSLATION_PADDLE_DET_MODEL_URL = "reader_translation_paddle_det_model_url"
        const val KEY_READER_TRANSLATION_PADDLE_DET_MODEL_VERSION = "reader_translation_paddle_det_model_version"
        const val KEY_READER_TRANSLATION_PADDLE_DET_MODEL_SHA256 = "reader_translation_paddle_det_model_sha256"
        const val KEY_READER_TRANSLATION_PADDLE_REC_MODEL_URL = "reader_translation_paddle_rec_model_url"
        const val KEY_READER_TRANSLATION_PADDLE_REC_MODEL_VERSION = "reader_translation_paddle_rec_model_version"
        const val KEY_READER_TRANSLATION_PADDLE_REC_MODEL_SHA256 = "reader_translation_paddle_rec_model_sha256"
        const val KEY_READER_TRANSLATION_PADDLE_CLS_MODEL_URL = "reader_translation_paddle_cls_model_url"
        const val KEY_READER_TRANSLATION_PADDLE_CLS_MODEL_VERSION = "reader_translation_paddle_cls_model_version"
        const val KEY_READER_TRANSLATION_PADDLE_CLS_MODEL_SHA256 = "reader_translation_paddle_cls_model_sha256"
        const val KEY_READER_TRANSLATION_ONNX_MODEL_ID = "reader_translation_onnx_model_id"
        const val KEY_READER_TRANSLATION_BUBBLE_DETECTOR_MODEL_ID = "reader_translation_bubble_detector_model_id"
        const val KEY_READER_TRANSLATION_BUBBLE_YOLO_URL = "reader_translation_bubble_yolo_url"
        const val KEY_SCREENSHOTS_POLICY = "screenshots_policy"
        const val KEY_READER_THREADS = "reader_threads"
        const val KEY_READER_PREFETCH_LIMIT = "reader_prefetch_limit"
        const val KEY_PAGES_PRELOAD = "pages_preload"
        const val KEY_SUGGESTIONS = "suggestions"
        const val KEY_BROWSE_TRACKING_RECOMMENDATIONS = "browse_tracking_recommendations"
        const val KEY_BROWSE_MORE_TRACKING_RECOMMENDATIONS = "browse_more_tracking_recommendations"
        const val KEY_PURE_BROWSE_HOME_CHOICE = "pure_browse_home_choice"
        const val KEY_SUGGESTIONS_WIFI_ONLY = "suggestions_wifi"
        const val KEY_SUGGESTIONS_EXCLUDE_NSFW = "suggestions_exclude_nsfw"
        const val KEY_SUGGESTIONS_EXCLUDE_TAGS = "suggestions_exclude_tags"
        const val KEY_SUGGESTIONS_PREFERRED_TAGS = "suggestions_preferred_tags"
        const val KEY_SUGGESTIONS_PREFERRED_SOURCES = "suggestions_preferred_sources"
        const val KEY_SUGGESTIONS_EXCLUDED_SOURCES = "suggestions_excluded_sources"
        const val KEY_SUGGESTIONS_WEIGH_SOURCES = "suggestions_weigh_sources"
        const val KEY_SUGGESTIONS_INTERVAL_HOURS = "suggestions_interval_hours"
        const val KEY_SUGGESTIONS_CURSORS = "suggestions_cursors"
        const val KEY_SUGGESTIONS_ROTATION_SEED = "suggestions_rotation_seed"
        const val KEY_SUGGESTIONS_GENERATED_AT = "suggestions_generated_at"
        const val KEY_SUGGESTIONS_DISABLED_SOURCES = "suggestions_disabled_sources"
        const val KEY_SUGGESTIONS_NOTIFICATIONS = "suggestions_notifications"
        const val KEY_DOWNLOADS_METERED_NETWORK = "downloads_metered_network"
        const val KEY_DOWNLOADS_FORMAT = "downloads_format"
        const val KEY_DOWNLOADS_THREADS = "downloads_threads"
        const val KEY_DOWNLOADS_MAX_ACTIVE_SERIES = "downloads_max_active_series"
        const val UNLIMITED_SERIES = DownloadPolicy.MAX_ACTIVE_SERIES_UNLIMITED
        const val KEY_DOWNLOADS_REQUEST_DELAY = "downloads_request_delay"
        const val KEY_DOWNLOADS_RETRY_COUNT = "downloads_retry_count"
        const val KEY_DOWNLOADS_RETRY_DELAY = "downloads_retry_delay"
        const val KEY_DOWNLOADS_CHAPTER_DELAY = "downloads_chapter_delay"
        const val KEY_DOWNLOADS_VIDEO_QUALITY = "downloads_video_quality"
        const val KEY_DOWNLOADS_EXTERNAL_APP = "downloads_external_app"
        const val KEY_DOWNLOADS_NOVEL_IMAGES = "downloads_novel_images"
        const val KEY_ALL_FAVOURITES_VISIBLE = "all_favourites_visible"
        const val KEY_DEFAULT_FAVOURITE_CATEGORY = "favourite_default_category"
        const val KEY_DOH = "doh"
        const val KEY_DOH_CUSTOM_URL = "doh_custom_url"
        const val KEY_DOH_CUSTOM_IPS = "doh_custom_ips"
        const val KEY_EXIT_CONFIRM = "exit_confirm"
        const val KEY_INCOGNITO_MODE = "incognito"
        const val KEY_READER_MULTITASK = "reader_multitask"
        const val KEY_READER_BAR = "reader_bar"
        const val KEY_READER_BAR_TRANSPARENT = "reader_bar_transparent"
        const val KEY_READER_BAR_LAYOUT = "reader_bar_layout"
        const val KEY_READER_BAR_CUTOUT_AVOIDANCE = "reader_bar_cutout_avoidance"
        const val KEY_READER_CHAPTER_TOAST = "reader_chapter_toast"
        const val KEY_AUTO_MARK_COMPLETED = "auto_mark_completed"
        const val KEY_READER_CHAPTER_BREAK = "reader_chapter_break"
        const val KEY_READER_DOUBLE_TAP_DRAG_REVERSED = "reader_double_tap_drag_reversed"
        const val KEY_READER_PROGRESS_VISIBLE = "reader_progress_visible"
        const val KEY_READER_PROGRESS_POSITION = "reader_progress_position"
        const val KEY_READER_SIDE_PROGRESS_MODES = "reader_side_progress_modes"
        const val KEY_READER_SIDE_PROGRESS_HEIGHT = "reader_side_progress_height"
        const val KEY_READER_CHAPTER_TITLE_BOTTOM = "reader_chapter_title_bottom"
        const val KEY_READER_HIDE_MENU_BLUR = "reader_hide_menu_blur"
        const val KEY_READER_FLOATING_CONTROLS_PINNED = "reader_floating_controls_pinned"
        const val KEY_READER_KEEP_BACK_IN_IMMERSIVE = "reader_keep_back_in_immersive"
        const val KEY_READER_SUPER_RESOLUTION_ENABLED = "reader_super_resolution_enabled"
        const val KEY_READER_SUPER_RESOLUTION_ENGINE = "reader_super_resolution_engine"
        const val KEY_READER_SUPER_RESOLUTION_ANIME4K_MODE = "reader_super_resolution_anime4k_mode"
        const val KEY_READER_SUPER_RESOLUTION_MODEL = "reader_super_resolution_model"
        const val KEY_READER_SUPER_RESOLUTION_NOISE_LEVEL = "reader_super_resolution_noise_level"
        const val KEY_READER_SUPER_RESOLUTION_CACHE_LIMIT = "reader_super_resolution_cache_limit"
        const val KEY_READER_SUPER_RESOLUTION_SKIP_SHARP = "reader_super_resolution_skip_sharp"
        const val KEY_READER_SUPER_RESOLUTION_OUTPUT_QUALITY = "reader_super_resolution_output_quality"
        const val KEY_READER_BACKGROUND = "reader_background"
        const val KEY_VIDEO_DECODER_MODE = "video_decoder_mode"
        const val KEY_VIDEO_STREAMING_QUALITY = "video_streaming_quality"
        const val KEY_VIDEO_SUPER_RES_MODE = "video_super_resolution_mode"
        const val KEY_VIDEO_ENHANCEMENT_ALGORITHM = "video_enhancement_algorithm"
        const val KEY_VIDEO_ANIME4K_PRESET = "video_anime4k_preset"
        const val KEY_VIDEO_FSR_SHARPNESS = "video_fsr_sharpness"
        const val KEY_VIDEO_ENHANCEMENT_REMEMBER = "video_enhancement_remember"
        const val KEY_VIDEO_ENHANCEMENT_REMEMBERED_ENABLED = "video_enhancement_remembered_enabled"
        const val KEY_VIDEO_DANMAKU_ENABLED = "video_danmaku_enabled"
        const val KEY_VIDEO_DANMAKU_SIZE = "video_danmaku_size"
        const val KEY_VIDEO_DANMAKU_SPEED = "video_danmaku_speed"
        const val KEY_VIDEO_DANMAKU_OPACITY = "video_danmaku_opacity"
        const val KEY_VIDEO_DANMAKU_STROKE = "video_danmaku_stroke"
        const val KEY_VIDEO_DANMAKU_SHOW_SCROLL = "video_danmaku_show_scroll"
        const val KEY_VIDEO_DANMAKU_SHOW_TOP = "video_danmaku_show_top"
        const val KEY_VIDEO_DANMAKU_SHOW_BOTTOM = "video_danmaku_show_bottom"
        const val KEY_VIDEO_DANMAKU_MAX_SCROLL_LINES = "video_danmaku_max_scroll_lines"
        const val KEY_VIDEO_DANMAKU_MAX_TOP_LINES = "video_danmaku_max_top_lines"
        const val KEY_VIDEO_DANMAKU_MAX_BOTTOM_LINES = "video_danmaku_max_bottom_lines"
        const val KEY_VIDEO_DANMAKU_MAX_SCREEN_NUM = "video_danmaku_max_screen_num"
        const val KEY_VIDEO_DANMAKU_SOURCE_DANDAN = "video_danmaku_source_dandan"
        const val KEY_VIDEO_DANMAKU_SOURCE_BILIBILI = "video_danmaku_source_bilibili"
        const val KEY_VIDEO_DANMAKU_SOURCE_QQ = "video_danmaku_source_qq"
        const val KEY_VIDEO_DANMAKU_CACHE_MB = "video_danmaku_cache_mb"
        const val KEY_VIDEO_PLAYBACK_SPEED = "video_playback_speed"
        const val KEY_VIDEO_DEFAULT_SPEED = "video_default_speed"
        const val KEY_VIDEO_SEEK_FORWARD_MS = "video_seek_forward_ms"
        const val KEY_VIDEO_SEEK_BACKWARD_MS = "video_seek_backward_ms"

        const val KEY_VIDEO_SUBTITLE_FONT_SIZE = "video_subtitle_font_size"
        const val KEY_VIDEO_SUBTITLE_BOLD = "video_subtitle_bold"
        const val KEY_VIDEO_SUBTITLE_ITALIC = "video_subtitle_italic"
        const val KEY_VIDEO_SUBTITLE_FONT_FAMILY = "video_subtitle_font_family"
        const val KEY_VIDEO_SUBTITLE_EDGE_STYLE = "video_subtitle_edge_style"
        const val KEY_VIDEO_SUBTITLE_CUSTOM_FONT = "video_subtitle_custom_font"
        const val KEY_VIDEO_SUBTITLE_TEXT_COLOR = "video_subtitle_text_color"
        const val KEY_VIDEO_SUBTITLE_BORDER_COLOR = "video_subtitle_border_color"
        const val KEY_VIDEO_SUBTITLE_BORDER_SIZE = "video_subtitle_border_size"
        const val KEY_VIDEO_SUBTITLE_BG_COLOR = "video_subtitle_bg_color"
        const val KEY_VIDEO_SUBTITLE_BG_STYLE = "video_subtitle_bg_style"
        const val KEY_VIDEO_SUBTITLE_BG_CORNER_RADIUS = "video_subtitle_bg_corner_radius"
        const val KEY_VIDEO_SUBTITLE_BG_PADDING_H = "video_subtitle_bg_padding_h"
        const val KEY_VIDEO_SUBTITLE_BG_PADDING_V = "video_subtitle_bg_padding_v"
        const val KEY_VIDEO_SUBTITLE_ALIGN_X = "video_subtitle_align_x"
        const val KEY_VIDEO_SUBTITLE_POSITION = "video_subtitle_position"
        const val KEY_VIDEO_VOLUME_BOOST = "video_volume_boost"
        const val KEY_VIDEO_AUTO_PICTURE_IN_PICTURE = "video_auto_picture_in_picture"
        const val KEY_VIDEO_AUTO_NEXT = "video_auto_next"
        const val KEY_VIDEO_LANDSCAPE_SENSOR = "video_landscape_sensor"
        const val KEY_VIDEO_ORIENTATION = "video_orientation"
        const val KEY_VIDEO_LAST_ORIENTATION_LANDSCAPE = "video_last_orientation_landscape"
        const val KEY_VIDEO_CACHE_MB = "video_cache_mb"
            const val KEY_VIDEO_PROXY_CACHE_MB = "video_proxy_cache_mb"
            const val KEY_TORRENT_CACHE_MB = "torrent_cache_mb"
        const val KEY_THUMBS_CACHE_MB = "thumbs_cache_mb"
        const val KEY_CHAPTER_THUMBS_CACHE_MB = "chapter_thumbs_cache_mb"
        const val KEY_FAVICON_CACHE_MB = "favicon_cache_mb"
        const val KEY_PAGES_CACHE_MB = "pages_cache_mb"
        const val KEY_NOVEL_CACHE_MB = "novel_cache_mb"
        const val KEY_HTTP_CACHE_MB_LIMIT = "http_cache_mb_limit"
        const val KEY_TTS_CACHE_MB = "tts_cache_mb"
        const val KEY_VIDEO_ASPECT_RATIO = "video_aspect_ratio"
        const val KEY_VIDEO_DOUBLE_TAP_SEEK_ENABLED = "video_double_tap_seek_enabled"
        const val KEY_VIDEO_SWIPE_SEEK_RANGE_SEC = "video_swipe_seek_range_sec"
        const val KEY_VIDEO_GLASS_CONTROLS = "video_glass_controls"
        const val KEY_VIDEO_WATCHED_THRESHOLD = "video_watched_threshold"
        const val KEY_READER_SCREEN_ON = "reader_screen_on"
        const val KEY_READING_BREAK_REMINDER = "reading_break_reminder"
        const val KEY_READER_LIVE_SEEK = "reader_live_seek"
        const val KEY_READER_SLIDER_PREVIEW = "reader_slider_preview"
        const val KEY_SHORTCUTS = "dynamic_shortcuts"
        const val KEY_READER_OPTIMIZE = "reader_optimize"
        const val KEY_READER_REDUCE_PRELOAD = "reader_reduce_offscreen_quality"
        const val KEY_AVIF_ANIMATION_MEMORY_LIMIT = "avif_animation_memory_limit_mb"
        const val KEY_AVIF_ANIMATION_DOWNSAMPLING = "avif_animation_downsampling"
        const val KEY_READER_EXPERIMENTAL_SCENE_ENGINE = "reader_experimental_scene_engine"
        const val KEY_READER_EXPERIMENTAL_PAGED_SCENE_ENGINE = "reader_experimental_paged_scene_engine"
        const val KEY_LOCAL_LIST_ORDER = "local_order"
        const val KEY_HISTORY_ORDER = "history_order"
        const val KEY_FAVORITES_ORDER = "fav_order"
        const val KEY_FAVOURITES_FOLDER_SORT_ORDERS = "fav_folder_orders"
        const val KEY_FAVOURITES_FOLDER_MANUAL_ORDERS = "fav_folder_manual_orders"
        const val KEY_FAVOURITES_SHELF = "favourites_shelf"
        const val KEY_WEBTOON_GAPS = "webtoon_gaps"
        const val KEY_WEBTOON_ZOOM = "webtoon_zoom"
        const val KEY_WEBTOON_ZOOM_OUT = "webtoon_zoom_out"
        const val KEY_WEBTOON_LOCK_MIN_ZOOM = "webtoon_lock_min_zoom"
        const val KEY_BROWSE_HIDE_IN_LIBRARY = "browse_hide_in_library"
        const val KEY_WEBTOON_VOLUME_KEY_SCROLL_DISTANCE = "webtoon_volume_key_scroll_distance"
        const val DEFAULT_WEBTOON_VOLUME_KEY_SCROLL_DISTANCE = 90
        const val MIN_WEBTOON_VOLUME_KEY_SCROLL_DISTANCE = 10
        const val MAX_WEBTOON_VOLUME_KEY_SCROLL_DISTANCE = 100
        const val DOWNLOADS_THREADS_DEFAULT = DownloadPolicy.THREADS_DEFAULT
        const val DOWNLOADS_MAX_ACTIVE_SERIES_DEFAULT = DownloadPolicy.MAX_ACTIVE_SERIES_DEFAULT
        private const val DOWNLOADS_REQUEST_DELAY_DEFAULT = DownloadPolicy.REQUEST_DELAY_DEFAULT_MS
        private const val DOWNLOADS_RETRY_COUNT_DEFAULT = DownloadPolicy.RETRY_COUNT_DEFAULT
        private const val DOWNLOADS_RETRY_DELAY_DEFAULT = DownloadPolicy.RETRY_DELAY_DEFAULT_MS
        const val KEY_WEBTOON_PULL_GESTURE = "webtoon_pull_gesture"
        const val KEY_PREFETCH_CONTENT = "prefetch_content"
        const val KEY_APP_LOCALE = "app_locale"
        const val KEY_CONTENT_LANGUAGES = "content_languages"
        const val KEY_EXTENSION_LANGUAGES = "extension_languages"
        const val KEY_STRICT_EXTENSION_LANGUAGE_FILTER = "strict_extension_language_filter"
        const val KEY_EXTENSION_INSTALL_POLICIES = "extension_install_policies"
        const val KEY_SIDELOAD_SYSTEM_APK_UPDATES = "sideload_system_apk_updates"
        const val KEY_GITHUB_MIRROR = "github_mirror"
        const val KEY_APP_UPDATE_MIRROR = "app_update_mirror"
        const val KEY_GITHUB_MIRROR_SYNC_URL = "github_mirror_sync_url"
        const val KEY_APP_UPDATE_SOURCE = "app_update_source"
        const val KEY_SOURCE_HEALTH_BANNER = "source_health_banner"
        const val KEY_SHOW_EXTRA_INFO_ON_CARDS = "show_extra_info_on_cards"

        fun listModeKeyOf(section: ListDisplaySection): String = when (section) {
            ListDisplaySection.FAVORITES -> KEY_LIST_MODE_FAVORITES
            ListDisplaySection.HISTORY -> KEY_LIST_MODE_HISTORY
            ListDisplaySection.SUGGESTIONS -> KEY_LIST_MODE_SUGGESTIONS
            ListDisplaySection.UPDATED -> KEY_LIST_MODE_UPDATED
            ListDisplaySection.BROWSE -> KEY_LIST_MODE_BROWSE
            ListDisplaySection.SEARCH -> KEY_LIST_MODE_SEARCH
            ListDisplaySection.LOCAL, ListDisplaySection.FEED -> "list_mode_${section.id}"
        }

        fun gridSizeKeyOf(section: ListDisplaySection) = "grid_size_${section.id}"
        fun extraInfoKeyOf(section: ListDisplaySection) = "show_extra_info_${section.id}"

        /** Keys that change what [listModeOf] returns: the page's own one and the general fallback. */
        fun listModeKeysOf(section: ListDisplaySection?): Set<String> =
            setOfNotNull(KEY_LIST_MODE, section?.let(::listModeKeyOf))

        fun gridSizeKeysOf(section: ListDisplaySection?): Set<String> =
            setOfNotNull(KEY_GRID_SIZE, section?.let(::gridSizeKeyOf))

        fun extraInfoKeysOf(section: ListDisplaySection?): Set<String> =
            setOfNotNull(KEY_SHOW_EXTRA_INFO_ON_CARDS, section?.let(::extraInfoKeyOf))
        const val KEY_ONNX_MODEL_SOURCE = "onnx_model_source"
        const val KEY_HUGGINGFACE_MIRROR = "huggingface_mirror"
        const val KEY_BANGUMI_MIRROR = "bangumi_mirror"
        const val KEY_BANGUMI_MIRROR_CUSTOM_BASE = "bangumi_mirror_custom_base"
        const val KEY_BANGUMI_MIRROR_CUSTOM_API_BASE = "bangumi_mirror_custom_api_base"
        const val KEY_LNREADER_REPOS = "lnreader_repository_urls"
        const val KEY_LEGADO_REPOS = "legado_repository_urls"
        const val KEY_TVBOX_REPOS = "tvbox_repository_urls"
        const val KEY_REPOSITORY_CUSTOM_NAMES = "repository_custom_names"
        const val KEY_SOURCES_GRID = "sources_grid"
        const val KEY_SHOW_SOURCE_ON_CARDS = "show_source_on_cards"
        const val KEY_SHARED_ELEMENT_TRANSITIONS = "shared_element_transitions"
        const val KEY_LIST_TO_DETAILS_TRANSITION = "list_to_details_transition"
        const val KEY_DETAILS_TRANSITION_SPEED = "details_transition_speed_percent"
        val DETAILS_TRANSITION_SPEED_RANGE = 50..200
        const val KEY_UPDATES_UNSTABLE = "updates_unstable"
        const val KEY_TIPS_CLOSED = "tips_closed"
        const val KEY_SSL_BYPASS = "ssl_bypass"
        const val KEY_CLOUDFLARE_STRATEGY = "cloudflare_strategy"
        const val KEY_READER_AUTOSCROLL_SPEED = "as_speed"
        const val DEFAULT_READER_AUTOSCROLL_SPEED = org.skepsun.kototoro.reader.core.ReaderAutoScroll.DEFAULT_SPEED
        const val KEY_READER_AUTOSCROLL_FAB = "as_fab"
        const val KEY_READER_AUTOSCROLL_PAUSE_ON_UI = "as_pause_ui"
        const val KEY_MIRROR_SWITCHING = "mirror_switching"
        const val KEY_PROXY_TYPE = "proxy_type_2"
        const val KEY_PROXY_ADDRESS = "proxy_address"
        const val KEY_PROXY_PORT = "proxy_port"
        const val KEY_PROXY_LOGIN = "proxy_login"
        const val KEY_PROXY_PASSWORD = "proxy_password"
        const val KEY_IMAGES_PROXY = "images_proxy_2"
        const val KEY_LOCAL_MANGA_DIRS = "local_manga_dirs"
        const val KEY_LOCAL_MANGA_DIR_URIS = "local_manga_dir_uris"
        const val KEY_HISTORY_EXCLUDE_NSFW = "history_exclude_nsfw"
        const val KEY_FAVOURITES_EXCLUDE_NSFW = "favourites_exclude_nsfw"
        const val KEY_FEED_EXCLUDE_NSFW = "feed_exclude_nsfw"
        const val KEY_BOOKMARKS_EXCLUDE_NSFW = "bookmarks_exclude_nsfw"
        const val KEY_DISABLE_NSFW = "no_nsfw"
        const val KEY_SOURCE_NSFW_OVERRIDES = "source_nsfw_overrides"
        const val KEY_SOURCE_SFW_OVERRIDES = "source_sfw_overrides"
        const val KEY_GLOBAL_TAG_BLACKLIST = "global_tag_blacklist"
        const val KEY_RELATED_MANGA = "related_manga"
        const val KEY_MISSING_CHAPTER_INDICATORS = "missing_chapter_indicators"
        const val KEY_NAV_MAIN = "nav_main"
        const val KEY_STARTUP_PAGE = "startup_page"
        const val STARTUP_PAGE_RESTORE = "RESTORE"
        const val KEY_NAV_MAIN_LEGACY_THREE_MIGRATED = "nav_main_legacy_three_migrated"
        const val KEY_NAV_LABELS = "nav_labels"
        const val KEY_NAV_LABELS_ALWAYS_VISIBLE = "nav_labels_always_visible"
        const val KEY_TABLET_NAV_BAR_LEFT = "tablet_nav_bar_left"
        const val KEY_TABLET_NAV_LABELS = "tablet_nav_labels"
        const val KEY_NAV_PINNED = "nav_pinned"
        const val KEY_NAV_FLOATING = "nav_floating"
        const val KEY_NAV_LAYERED_SURFACE = "nav_layered_surface"
        const val KEY_NAV_EXPRESSIVE_PILL = "nav_expressive_pill"
        const val KEY_NAV_INDICATOR_STYLE = "nav_indicator_style"
        const val KEY_NAV_FULL_WIDTH = "nav_full_width"
        const val KEY_NAV_INDICATOR_FULL_WIDTH = "nav_indicator_full_width"
        const val KEY_NAV_CAPSULE = "nav_capsule"
        const val KEY_NAV_HEIGHT = "nav_height"
        const val KEY_NAV_FLOATING_HEIGHT = "nav_floating_height"
        const val KEY_MAIN_FAB = "main_fab"
        const val KEY_NAV_ACCENT_SAMPLE_BLUE = "nav_accent_sample_blue"

        const val KEY_LOADING_CIRCLE_STYLE = "loading_circle_style"
        const val KEY_POPUP_RADIUS = "popup_radius"
        const val KEY_GLASS_IMMERSIVE_STRENGTH = "glass_immersive_strength"
        const val KEY_GLASS_EDGE_BLUR = "glass_edge_blur"
        const val KEY_GLASS_IMMERSIVE_TOP = "glass_immersive_top"
        const val KEY_GLASS_IMMERSIVE_BOTTOM = "glass_immersive_bottom"
        const val KEY_GLASS_BLUR_QUALITY = "glass_blur_quality"
        const val GLASS_EDGE_BLUR_DEFAULT_DP = 16
        const val GLASS_EDGE_BLUR_MAX_DP = 40
        const val KEY_GLASS_EFFECT_ENABLED = "glass_effect_enabled"
        const val KEY_REDUCED_VISUAL_EFFECTS = "reduced_visual_effects"
        const val KEY_DETAILS_PANORAMA_SCROLL_LINKED = "details_panorama_scroll_linked"
        const val KEY_32BIT_COLOR = "enhanced_colors"
        const val KEY_SOURCES_ORDER = "sources_sort_order"
        const val KEY_SOURCE_SCORE_DOWNLOAD = "source_score_download"
        const val KEY_SOURCE_SCORE_ADULT = "source_score_adult"
        const val KEY_SOURCE_SCORE_REGION = "source_score_region"
        const val KEY_SOURCE_SCORE_SYNC_STATE = "source_score_sync_state"
        const val KEY_SOURCE_SCORE_UPLOAD = "source_score_upload"
        const val KEY_SOURCE_SCORE_UPLOAD_SINCE = "source_score_upload_since"
        const val KEY_SOURCE_SCORE_UPLOAD_STATE = "source_score_upload_state"
        const val KEY_CF_BRIGHTNESS = "cf_brightness"
        const val KEY_CF_CONTRAST = "cf_contrast"
        const val KEY_CF_INVERTED = "cf_inverted"
        const val KEY_CF_GRAYSCALE = "cf_grayscale"
        const val KEY_CF_BOOK = "cf_book"
        const val KEY_READER_COMPARISON_MODE = "reader_comparison_mode"
        const val KEY_READER_UPSAMPLING_MODE = "reader_upsampling_mode"
        const val KEY_READER_DOWNSAMPLING_MODE = "reader_downsampling_mode"
        const val KEY_PAGES_TAB = "pages_tab"
        const val KEY_DETAILS_TRANSLATE_BUTTON = "details_translate_button"
        const val KEY_MODERN_DETAILS_DOCK = "modern_details_dock"
        const val KEY_DETAILS_TAB = "details_tab"
        const val KEY_DETAILS_LAST_TAB = "details_last_tab"
        const val KEY_READING_TIME = "reading_time"
        const val KEY_PAGES_SAVE_DIR = "pages_dir"
        const val KEY_PAGES_SAVE_ASK = "pages_dir_ask"
        const val KEY_PAGES_SAVE_PER_MANGA_FOLDER = "pages_dir_per_manga"
        const val KEY_PAGES_SAVE_MANGA_TITLE_LENGTH = "pages_save_manga_title_length"
        const val DEFAULT_PAGES_SAVE_MANGA_TITLE_LENGTH = 24
        const val PAGES_SAVE_MANGA_TITLE_LENGTH_MIN = 12
        const val PAGES_SAVE_MANGA_TITLE_LENGTH_MAX = 64
        const val KEY_STATS_ENABLED = "stats_on"
        const val KEY_COMMUNITY_ENABLED = "community_enabled"
        const val KEY_COMMUNITY_NSFW = "community_nsfw_ratings"
        const val KEY_COMMUNITY_SHARE_SOURCES = "community_share_sources"
        const val KEY_DISMISSED_FEED_ENTRIES = "dismissed_feed_entries"
        const val KEY_FEED_HEADER = "feed_header"
        const val KEY_FEED_LIMIT = "feed_limit"
        const val KEY_SEARCH_SUGGESTION_TYPES = "search_suggest_types"
        const val KEY_SOURCES_VERSION = "sources_version"
        const val KEY_SOURCES_ENABLED_ALL = "sources_enabled_all"
        const val KEY_SHOW_BROKEN_SOURCES = "show_broken_sources"
        const val KEY_BROKEN_SOURCE_VISIBILITY_MIGRATED = "broken_source_visibility_migrated"
        const val KEY_LEGACY_LATER_CATEGORY_RENAMED = "legacy_later_category_renamed"
        const val KEY_SEARCH_HIDE_EMPTY_SOURCES = "search_hide_empty_sources"

        // Tier 2: the persisted search scope, owned by the search page and the search overlay only.
        const val KEY_SEARCH_SCOPE_SOURCE_TYPES = "search_scope_source_types"
        const val KEY_SEARCH_SCOPE_CONTENT_KINDS = "search_scope_content_kinds"
        const val KEY_SEARCH_SCOPE_ALL_TVBOX_REPOS = "search_scope_all_tvbox_repositories"
        const val KEY_SEARCH_SCOPE_PINNED_ONLY = "search_scope_pinned_only"
        const val KEY_SEARCH_SCOPE_HIDE_EMPTY = "search_scope_hide_empty"
        const val KEY_SEARCH_SCOPE_LANGUAGE_PRESET_ID = "search_scope_language_preset_id"
        const val KEY_JAR_PRIORITY_ORDER = "jar_priority_order"
        const val KEY_QUICK_FILTER = "quick_filter"
        const val KEY_COLLAPSE_DESCRIPTION = "description_collapse"
        const val KEY_DETAILS_SUMMARY_CARDS = "details_summary_cards"
        const val KEY_PANORAMA_ENABLED = "panorama_enabled"
        const val KEY_PANORAMA_BLUR = "panorama_blur"
        const val KEY_PANORAMA_TRANSITION_INTENSITY = "panorama_transition_intensity"
        const val KEY_PANORAMA_TOP_OPACITY = "panorama_top_opacity"
        const val KEY_PANORAMA_ANIMATION_ENABLED = "panorama_animation_enabled"
        const val KEY_DETAILS_PANORAMA_LIMIT_TO_INFO_CARD_MIDPOINT = "details_panorama_limit_to_info_card_midpoint"

        const val KEY_BACKUP_TG_ENABLED = "backup_periodic_tg_enabled"
        const val KEY_BACKUP_TG_CHAT = "backup_periodic_tg_chat_id"
        // WebDAV backup keys
        const val KEY_BACKUP_WEBDAV_ENABLED = "backup_periodic_webdav_enabled"
        const val KEY_BACKUP_WEBDAV_URL = "backup_periodic_webdav_server_url"
        const val KEY_BACKUP_WEBDAV_USERNAME = "backup_periodic_webdav_username"
        const val KEY_BACKUP_WEBDAV_PASSWORD = "backup_periodic_webdav_password"
        const val KEY_BACKUP_WEBDAV_PATH = "backup_periodic_webdav_remote_path"
        const val KEY_BACKUP_WEBDAV_KEEP_LOCAL_COPY = "backup_periodic_webdav_keep_local_copy"
        const val KEY_BACKUP_WEBDAV_AUTO_RESTORE = "backup_periodic_webdav_auto_restore"
        const val KEY_BACKUP_WEBDAV_LAST_RESTORE_TIME = "backup_periodic_webdav_last_restore_time"
        const val KEY_BACKUP_WEBDAV_LAST_UPLOAD_TIME = "backup_periodic_webdav_last_upload_time"
        const val KEY_BACKUP_WEBDAV_LAST_AUTO_RESTORE_CHECK_TIME = "backup_periodic_webdav_last_auto_restore_check_time"
        const val KEY_BACKUP_WEBDAV_LAST_UPLOAD_KIND = "backup_periodic_webdav_last_upload_kind"
        const val KEY_BACKUP_WEBDAV_LAST_MANUAL_RESTORE_TIME = "backup_periodic_webdav_last_manual_restore_time"
        const val KEY_BACKUP_WEBDAV_WRITER_GENERATION = "backup_periodic_webdav_writer_generation"
        const val KEY_BACKUP_WEBDAV_V2_MIGRATED = "backup_periodic_webdav_v2_migrated"
        const val KEY_BACKUP_WEBDAV_LAST_SEEN_LEGACY_CREATED_AT = "backup_periodic_webdav_last_seen_legacy_created_at"
        const val KEY_BACKUP_WEBDAV_LAST_IMPORTED_SEMANTIC_SCHEMA_VERSION =
            "backup_periodic_webdav_last_imported_semantic_schema_version"
        const val KEY_BACKUP_WEBDAV_LAST_AUTHORITATIVE_SEMANTIC_SCHEMA_VERSION =
            "backup_periodic_webdav_last_authoritative_semantic_schema_version"

        // WebDAV 自动同步与数据版本
        const val KEY_BACKUP_WEBDAV_DATA_VERSION = "backup_periodic_webdav_data_version"
        const val KEY_BACKUP_DEVICE_ID = "backup_device_id"

        const val KEY_MANGA_LIST_BADGES = "manga_list_badges"
        const val KEY_CARD_PROGRESS_STYLE = "card_progress_style"
        const val KEY_TOP_BAR_STYLE = "top_bar_style"
        const val KEY_FAVORITES_TABS_POSITION = "favorites_tabs_position"
        const val KEY_BADGES_TOP_LEFT = "badges_top_left"
        const val KEY_BADGES_TOP_RIGHT = "badges_top_right"
        const val KEY_BADGES_BOTTOM_LEFT = "badges_bottom_left"
        const val KEY_BADGES_BOTTOM_RIGHT = "badges_bottom_right"
        /** Replaces the four per-corner badge keys above, which are only read to carry choices over. */
        const val KEY_CARD_BADGES = "card_badges"
        const val KEY_TAGS_WARNINGS = "tags_warnings"
        const val KEY_DISCORD_RPC = "discord_rpc"
        const val KEY_DISCORD_RPC_SKIP_NSFW = "discord_rpc_skip_nsfw"
        const val KEY_DISCORD_TOKEN = "discord_token"
        const val KEY_DISCORD_REFRESH_TOKEN = "discord_refresh_token"
        const val KEY_DISCORD_CODE_VERIFIER = "discord_code_verifier"
        const val KEY_SELECTED_GROUP_TAB = "selected_group_tab"
        const val KEY_SELECTED_SOURCE_FILTER = "selected_source_filter"
        const val KEY_SELECTED_SOURCE_TAGS = "selected_source_tags"
        const val KEY_SELECTED_ADULT_FILTER = "selected_adult_filter"

        // keys for non-persistent preferences
        const val KEY_APP_VERSION = "app_version"
        const val KEY_LINK_WEBLATE = "about_app_translation"
        const val KEY_LINK_DISCORD = "about_discord"
        const val KEY_LINK_GITHUB = "about_github"
        const val KEY_LINK_DONATE = "about_donate"
        const val KEY_LINK_AFDIAN = "about_donate_afdian"
        const val KEY_LINK_MANUAL = "about_help"
        const val KEY_OPEN_BROWSER = "open_browser"
        const val KEY_CLEAR_MANGA_DATA = "manga_data_clear"
        const val KEY_WEBVIEW_CLEAR = "webview_clear"

        // old keys are for migration only
        private const val KEY_IMAGES_PROXY_OLD = "images_proxy"

        // values
        private const val READER_CROP_PAGED = 1
        private const val READER_CROP_WEBTOON = 2

        const val KEY_ACTIVE_SPACE = "entity_space_active"
        const val KEY_ENTITY_SPACE_ENABLED = "entity_space_enabled"
        const val KEY_SPACE_SWITCHER_ENABLED = "entity_space_switcher_enabled"
        const val KEY_SPACE_PERSISTENT_NAVIGATION_ENABLED = "entity_space_persistent_navigation_enabled"
        const val KEY_SPACE_IMMERSIVE_SWITCH_ENABLED = "entity_space_immersive_switch_enabled"
        const val KEY_SPACE_ROUTE_PREFERENCES_ENABLED = "entity_space_route_preferences_enabled"
        const val KEY_SPACE_SWITCHER_POSITION = "entity_space_switcher_position"
    }

    private val detailsCoverPrefs by lazy {
        context.getSharedPreferences("details_cover_choices", Context.MODE_PRIVATE)
    }

    internal fun getDetailsCoverChoice(workId: Long): String? =
        detailsCoverPrefs.getString(workId.toString(), null)

    private val detailsCoverChangeVersion = MutableStateFlow(0L)
    internal val detailsCoverChanges = detailsCoverChangeVersion.asStateFlow()

    internal fun detailsCoverChoicesSnapshot(): Map<String, *> = detailsCoverPrefs.all

    internal fun setDetailsCoverChoice(workId: Long, choice: String?) {
        if (getDetailsCoverChoice(workId) == choice) return
        detailsCoverPrefs.edit {
            if (choice == null) remove(workId.toString()) else putString(workId.toString(), choice)
        }
        detailsCoverChangeVersion.update { it + 1 }
    }

    // ==================== Video Intro/Outro Skip ====================

    private val skipPrefs by lazy {
        context.getSharedPreferences("video_skip_times", Context.MODE_PRIVATE)
    }

    fun getIntroEndMs(mangaId: Long): Long = skipPrefs.getLong("intro_end_$mangaId", 0L)

    fun setIntroEndMs(mangaId: Long, ms: Long) {
        skipPrefs.edit { putLong("intro_end_$mangaId", ms) }
    }

    fun clearIntroEndMs(mangaId: Long) {
        skipPrefs.edit { remove("intro_end_$mangaId") }
    }

    fun getOutroStartMs(mangaId: Long): Long = skipPrefs.getLong("outro_start_$mangaId", 0L)

    fun setOutroStartMs(mangaId: Long, ms: Long) {
        skipPrefs.edit { putLong("outro_start_$mangaId", ms) }
    }

    fun clearOutroStartMs(mangaId: Long) {
        skipPrefs.edit { remove("outro_start_$mangaId") }
    }

    /** The stream picked by hand in the quality menu for [mangaId], encoded by `RememberedVideoStream`. */
    fun getRememberedVideoStream(mangaId: Long): String? = skipPrefs.getString("video_stream_$mangaId", null)

    fun setRememberedVideoStream(mangaId: Long, encoded: String) {
        skipPrefs.edit { putString("video_stream_$mangaId", encoded) }
    }

    // ==================== Filter Pill Settings ====================

    var activeSpaceId: String
        get() = prefs.getString(KEY_ACTIVE_SPACE, "builtin:manga") ?: "builtin:manga"
        set(value) = prefs.edit { putString(KEY_ACTIVE_SPACE, value) }

    var isEntitySpaceEnabled: Boolean
        get() = if (EditionProfile.isPure) false else prefs.getBoolean(KEY_ENTITY_SPACE_ENABLED, true)
        set(value) = prefs.edit { putBoolean(KEY_ENTITY_SPACE_ENABLED, value) }

    var isSpaceSwitcherEnabled: Boolean
        get() = if (EditionProfile.isPure) false else prefs.getBoolean(KEY_SPACE_SWITCHER_ENABLED, true)
        set(value) = prefs.edit { putBoolean(KEY_SPACE_SWITCHER_ENABLED, value) }

    var isSpacePersistentNavigationEnabled: Boolean
        get() = if (EditionProfile.isPure) false else prefs.getBoolean(KEY_SPACE_PERSISTENT_NAVIGATION_ENABLED, true)
        set(value) = prefs.edit { putBoolean(KEY_SPACE_PERSISTENT_NAVIGATION_ENABLED, value) }

    var isSpaceImmersiveSwitchEnabled: Boolean
        get() = if (EditionProfile.isPure) false else prefs.getBoolean(KEY_SPACE_IMMERSIVE_SWITCH_ENABLED, true)
        set(value) = prefs.edit { putBoolean(KEY_SPACE_IMMERSIVE_SWITCH_ENABLED, value) }

    var isSpaceRoutePreferencesEnabled: Boolean
        get() = if (EditionProfile.isPure) false else prefs.getBoolean(KEY_SPACE_ROUTE_PREFERENCES_ENABLED, true)
        set(value) = prefs.edit { putBoolean(KEY_SPACE_ROUTE_PREFERENCES_ENABLED, value) }

    var spaceSwitcherPosition: SpaceSwitcherPosition
        get() = prefs.getString(KEY_SPACE_SWITCHER_POSITION, null)
            ?.let { value -> SpaceSwitcherPosition.entries.firstOrNull { it.name == value } }
            ?: SpaceSwitcherPosition.TOP_RIGHT
        set(value) = prefs.edit { putString(KEY_SPACE_SWITCHER_POSITION, value.name) }

}
