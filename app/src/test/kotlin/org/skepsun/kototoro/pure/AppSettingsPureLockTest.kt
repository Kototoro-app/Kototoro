package org.skepsun.kototoro.pure

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Resources
import android.net.ConnectivityManager
import androidx.appcompat.app.AppCompatDelegate
import androidx.preference.PreferenceManager
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.json.JSONObject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.prefs.AppFontPreset
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.BackgroundStyle
import org.skepsun.kototoro.core.prefs.BackupSettingsFilter
import org.skepsun.kototoro.core.prefs.DownloadFormat
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.prefs.ListMode
import org.skepsun.kototoro.core.prefs.ListModePolicy
import org.skepsun.kototoro.core.prefs.NavItem
import org.skepsun.kototoro.core.prefs.ReaderMode
import org.skepsun.kototoro.core.prefs.TopBarStyle
import org.skepsun.kototoro.core.prefs.TriStateOption
import org.skepsun.kototoro.core.prefs.defaultMainNavItems
import org.skepsun.kototoro.core.prefs.pureMainNavItems
import org.skepsun.kototoro.core.prefs.standardConfigurableNavItems
import org.skepsun.kototoro.core.ui.theme.PureSeedPalette
import org.skepsun.kototoro.extensions.install.ExtensionInstallPolicy
import org.skepsun.kototoro.list.ui.ListDisplaySection
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.tracking.discovery.domain.AndroidTrackerTitles
import org.skepsun.kototoro.tracking.domain.TrackingTitleLanguage

class AppSettingsPureLockTest {

    private val context = mockk<Context>()
    private val store = mutableMapOf<String, Any?>()
    private val preferences = mockk<SharedPreferences>()
    private val editor = mockk<SharedPreferences.Editor>()

    @BeforeEach
    fun setUp() {
        store.clear()
        mockkStatic(PreferenceManager::class)
        every { PreferenceManager.getDefaultSharedPreferences(context) } returns preferences
        every { context.getSystemService(Context.CONNECTIVITY_SERVICE) } returns mockk<ConnectivityManager>()
        every { context.resources } returns mockk<Resources> {
            every { getStringArray(any()) } returns emptyArray()
        }

        every { preferences.edit() } returns editor
        every { preferences.all } answers { store.toMap() }
        every { preferences.contains(any()) } answers { store.containsKey(firstArg()) }
        every { preferences.getBoolean(any(), any()) } answers {
            (store[firstArg()] as? Boolean) ?: secondArg()
        }
        every { preferences.getInt(any(), any()) } answers {
            (store[firstArg()] as? Int) ?: secondArg()
        }
        every { preferences.getLong(any(), any()) } answers {
            (store[firstArg()] as? Long) ?: secondArg()
        }
        every { preferences.getFloat(any(), any()) } answers {
            (store[firstArg()] as? Float) ?: secondArg()
        }
        every { preferences.getString(any(), any()) } answers {
            (store[firstArg()] as? String) ?: secondArg()
        }
        @Suppress("UNCHECKED_CAST")
        every { preferences.getStringSet(any(), any()) } answers {
            (store[firstArg()] as? Set<String>)?.toMutableSet()
                ?: secondArg<Set<String>?>()?.toMutableSet()
        }

        every { editor.putBoolean(any(), any()) } answers {
            store[firstArg()] = secondArg<Boolean>()
            editor
        }
        every { editor.putInt(any(), any()) } answers {
            store[firstArg()] = secondArg<Int>()
            editor
        }
        every { editor.putLong(any(), any()) } answers {
            store[firstArg()] = secondArg<Long>()
            editor
        }
        every { editor.putFloat(any(), any()) } answers {
            store[firstArg()] = secondArg<Float>()
            editor
        }
        every { editor.putString(any(), any()) } answers {
            store[firstArg()] = secondArg<String?>()
            editor
        }
        every { editor.putStringSet(any(), any()) } answers {
            store[firstArg()] = secondArg<Set<String>?>()?.toSet()
            editor
        }
        every { editor.remove(any()) } answers {
            store.remove(firstArg())
            editor
        }
        every { editor.clear() } answers {
            store.clear()
            editor
        }
        every { editor.apply() } returns Unit
        every { editor.commit() } returns true
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic(PreferenceManager::class)
    }

    @Test
    fun `pure read-through locks hold even when raw preferences contain legacy conflicting values`() {
        assumeTrue(EditionProfile.isPure, "Pure lock assertions run on the pure edition flavor")

        // Seed raw SharedPreferences with legacy iOS / M3 / glass / Spaces / AI values.
        store[AppSettings.KEY_INTERFACE_STYLE] = InterfaceStyle.IOS.name
        store[AppSettings.KEY_BACKGROUND_STYLE] = BackgroundStyle.DYNAMIC_ARTWORK_BLUR.name
        store[AppSettings.KEY_APP_FONT_PRESET] = AppFontPreset.INTER.name
        store[AppSettings.KEY_EXPRESSIVE_APP_FONT_PRESET] = AppFontPreset.GOOGLE_SANS.name
        store[AppSettings.KEY_TOP_BAR_STYLE] = TopBarStyle.EXPANDED_SEARCH.name
        store[AppSettings.KEY_ENTITY_SPACE_ENABLED] = true
        store[AppSettings.KEY_SPACE_SWITCHER_ENABLED] = true
        store[AppSettings.KEY_SPACE_PERSISTENT_NAVIGATION_ENABLED] = true
        store[AppSettings.KEY_SPACE_IMMERSIVE_SWITCH_ENABLED] = true
        store[AppSettings.KEY_SPACE_ROUTE_PREFERENCES_ENABLED] = true
        store[AppSettings.KEY_READER_MODE_DETECT] = false
        store[AppSettings.KEY_GLASS_EFFECT_ENABLED] = true
        store[AppSettings.KEY_GLASS_IMMERSIVE_TOP] = false
        store[AppSettings.KEY_GLASS_IMMERSIVE_BOTTOM] = true
        store[AppSettings.KEY_GLASS_EDGE_BLUR] = 24
        store[AppSettings.KEY_NAV_LAYERED_SURFACE] = true
        store[AppSettings.KEY_PANORAMA_ENABLED] = false
        store[AppSettings.KEY_PANORAMA_ANIMATION_ENABLED] = true
        store[AppSettings.KEY_DETAILS_PANORAMA_LIMIT_TO_INFO_CARD_MIDPOINT] = false
        store[AppSettings.KEY_DETAILS_SUMMARY_CARDS] = false
        store[AppSettings.KEY_READER_HIDE_MENU_BLUR] = false
        store[AppSettings.KEY_READER_TRANSLATION_ENABLED] = true
        store[AppSettings.KEY_READER_SUPER_RESOLUTION_ENABLED] = true
        store[AppSettings.KEY_SUGGESTIONS] = false
        store[AppSettings.KEY_SUGGESTIONS_DISABLED_SOURCES] = true
        store[AppSettings.KEY_SUGGESTIONS_EXCLUDE_NSFW] = true
        store[AppSettings.KEY_DISABLE_NSFW] = false
        store[AppSettings.KEY_COMMUNITY_ENABLED] = true
        store[AppSettings.KEY_DISCORD_RPC] = true
        store[AppSettings.KEY_NAV_MAIN] = "HOME,HISTORY,FEED"
        store[AppSettings.KEY_REDUCED_VISUAL_EFFECTS] = true

        val settings = AppSettings(context)

        settings.interfaceStyle shouldBe InterfaceStyle.MATERIAL_3_EXPRESSIVE
        settings.backgroundStyle shouldBe BackgroundStyle.DEFAULT
        settings.appFontPreset shouldBe AppFontPreset.SYSTEM
        settings.expressiveAppFontPreset shouldBe AppFontPreset.SYSTEM
        settings.topBarStyle shouldBe TopBarStyle.COMPACT
        settings.isEntitySpaceEnabled shouldBe false
        settings.isSpaceSwitcherEnabled shouldBe false
        settings.isSpacePersistentNavigationEnabled shouldBe false
        settings.isSpaceImmersiveSwitchEnabled shouldBe false
        settings.isSpaceRoutePreferencesEnabled shouldBe false
        settings.isReaderModeDetectionEnabled shouldBe true
        settings.isGlassEffectEnabled shouldBe false
        settings.isGlassImmersiveTopEnabled shouldBe true
        settings.isGlassImmersiveBottomEnabled shouldBe false
        settings.glassEdgeBlurRadiusDp shouldBe 0
        settings.isNavLayeredSurface shouldBe false
        settings.isPanoramaCoverEnabled shouldBe true
        settings.isPanoramaCoverAnimationEnabled shouldBe false
        settings.isDetailsPanoramaLimitedToInfoCardMidpoint shouldBe true
        settings.isDetailsSummaryCardsEnabled shouldBe true
        settings.isReaderMenuBlurHidden shouldBe true
        settings.isReaderTranslationEnabled shouldBe false
        settings.isReaderSuperResolutionEnabled shouldBe false
        settings.isSuggestionsEnabled shouldBe true
        settings.isSuggestionsIncludeDisabledSources shouldBe false
        settings.isSuggestionsExcludeNsfw shouldBe false
        settings.isNsfwContentDisabled = true
        store[AppSettings.KEY_SUGGESTIONS_EXCLUDE_NSFW] = false
        settings.isSuggestionsExcludeNsfw shouldBe true
        settings.isCommunityEnabled shouldBe false
        settings.isDiscordRpcEnabled shouldBe false
        settings.mainNavItems shouldBe pureMainNavItems
        // Critical: never lock reduced visual effects to true so MD3E expressive springs and hero transitions stay on.
        settings.isReducedVisualEffectsEnabled shouldBe false
    }

    @Test
    fun `every page starts as a compact grid in pure`() {
        assumeTrue(EditionProfile.isPure, "Pure layout default")
        val settings = AppSettings(context)

        settings.listModeOf(null) shouldBe ListMode.COMPACT_GRID
        settings.browseListMode shouldBe ListMode.COMPACT_GRID
        ListDisplaySection.entries.forEach { section ->
            settings.listModeOf(section) shouldBe ListMode.COMPACT_GRID
            settings.chosenListModeOf(section) shouldBe null
        }
    }

    @Test
    fun `a general layout left over from elsewhere does not reach pure pages`() {
        assumeTrue(EditionProfile.isPure, "Pure has no general layout")
        store[AppSettings.KEY_LIST_MODE] = ListMode.LIST.name
        val settings = AppSettings(context)

        settings.listMode shouldBe ListMode.COMPACT_GRID
        ListDisplaySection.entries.forEach { settings.listModeOf(it) shouldBe ListMode.COMPACT_GRID }
    }

    @Test
    fun `each page keeps its own layout and grid size after a restart`() {
        val modes = ListModePolicy.current.modes
        ListDisplaySection.entries.forEach { target ->
            modes.forEach { mode ->
                store.clear()
                val settings = AppSettings(context)
                val others = ListDisplaySection.entries - target
                val modesBefore = others.map(settings::listModeOf)
                val sizesBefore = others.map(settings::gridSizeOf)

                settings.setListModeOf(target, mode)
                settings.setGridSizeOf(target, 140)

                // A new instance reads what was stored, as after a restart.
                val reopened = AppSettings(context)
                reopened.listModeOf(target) shouldBe mode
                reopened.chosenListModeOf(target) shouldBe mode
                reopened.gridSizeOf(target) shouldBe 140
                others.map(reopened::listModeOf) shouldBe modesBefore
                others.map(reopened::gridSizeOf) shouldBe sizesBefore
            }
        }
    }

    @Test
    fun `stored movie layouts are read as the matching cover grid in pure`() {
        assumeTrue(EditionProfile.isPure, "Pure has no movie posters")
        ListDisplaySection.entries.forEach { section ->
            store[AppSettings.listModeKeyOf(section)] = ListMode.MOVIE_GRID.name
            AppSettings(context).listModeOf(section) shouldBe ListMode.GRID
            store[AppSettings.listModeKeyOf(section)] = ListMode.COMPACT_MOVIE_GRID.name
            AppSettings(context).listModeOf(section) shouldBe ListMode.COMPACT_GRID
        }
    }

    @Test
    fun `standard keeps the general layout as the fallback of every page but browse`() {
        assumeTrue(!EditionProfile.isPure, "Standard layout fallback")
        AppSettings(context).listMode shouldBe ListMode.GRID
        store[AppSettings.KEY_LIST_MODE] = ListMode.MOVIE_GRID.name
        val settings = AppSettings(context)

        settings.listMode shouldBe ListMode.MOVIE_GRID
        settings.browseListMode shouldBe ListMode.GRID
        (ListDisplaySection.entries - ListDisplaySection.BROWSE).forEach {
            settings.listModeOf(it) shouldBe ListMode.MOVIE_GRID
        }
    }

    @Test
    fun `theme, amoled, pure seed color, and cover adaptive tint remain user editable`() {
        val settings = AppSettings(context)

        // Defaults
        settings.theme shouldBe AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        settings.isAmoledTheme shouldBe false
        settings.pureSeedColorKey shouldBe PureSeedPalette.Default.key
        settings.isPureCoverAdaptiveTintEnabled shouldBe true

        // Mutations
        settings.theme = AppCompatDelegate.MODE_NIGHT_YES
        settings.isAmoledTheme = true
        settings.pureSeedColorKey = PureSeedPalette.COBALT_BLUE.key
        settings.isPureCoverAdaptiveTintEnabled = false

        settings.theme shouldBe AppCompatDelegate.MODE_NIGHT_YES
        settings.isAmoledTheme shouldBe true
        settings.pureSeedColorKey shouldBe PureSeedPalette.COBALT_BLUE.key
        settings.isPureCoverAdaptiveTintEnabled shouldBe false

        // Wallpaper dynamic & light theme round-trip
        settings.theme = AppCompatDelegate.MODE_NIGHT_NO
        settings.isAmoledTheme = false
        settings.pureSeedColorKey = PureSeedPalette.WALLPAPER_DYNAMIC.key
        settings.isPureCoverAdaptiveTintEnabled = true

        settings.theme shouldBe AppCompatDelegate.MODE_NIGHT_NO
        settings.isAmoledTheme shouldBe false
        settings.pureSeedColorKey shouldBe PureSeedPalette.WALLPAPER_DYNAMIC.key
        settings.isPureCoverAdaptiveTintEnabled shouldBe true
    }

    @Test
    fun `reader double-page preferences remain unlocked, mutable, and backup-restorable in pure`() {
        val settings = AppSettings(context)

        // Defaults
        settings.isReaderDoubleOnLandscape shouldBe false
        settings.isReaderDoubleOnFoldable shouldBe false
        settings.isReaderDoubleCoverPage shouldBe false
        settings.isReaderSplitPagesEnabled shouldBe false

        // Mutations
        settings.isReaderDoubleOnLandscape = true
        settings.isReaderDoubleOnFoldable = true
        settings.isReaderDoubleCoverPage = true
        settings.isReaderSplitPagesEnabled = true

        settings.isReaderDoubleOnLandscape shouldBe true
        settings.isReaderDoubleOnFoldable shouldBe true
        settings.isReaderDoubleCoverPage shouldBe true
        settings.isReaderSplitPagesEnabled shouldBe true

        // Backup restore allowlist includes double-page preferences in Pure
        BackupSettingsFilter.isRestorableKey(AppSettings.KEY_READER_DOUBLE_PAGES, isPure = true) shouldBe true
        BackupSettingsFilter.isRestorableKey(AppSettings.KEY_READER_DOUBLE_FOLDABLE, isPure = true) shouldBe true
        BackupSettingsFilter.isRestorableKey(AppSettings.KEY_READER_DOUBLE_COVER_PAGE, isPure = true) shouldBe true
        BackupSettingsFilter.isRestorableKey(AppSettings.KEY_READER_SPLIT_PAGES, isPure = true) shouldBe true
    }

    @Test
    fun `display options and settings page values survive a pure backup round trip`() {
        val settings = AppSettings(context)
        store.clear()
        ListDisplaySection.entries.forEach { section ->
            settings.setListModeOf(section, ListMode.LIST)
            settings.setGridSizeOf(section, 140)
            settings.setShowExtraInfoOf(section, true)
        }
        settings.gridSize = 120
        settings.showExtraInfoOnCards = true
        settings.isSourceHealthBannerEnabled = false
        settings.exploreSourceRows = 5
        settings.theme = AppCompatDelegate.MODE_NIGHT_YES
        settings.isAmoledTheme = true
        settings.pureSeedColorKey = PureSeedPalette.COBALT_BLUE.key
        settings.isPureCoverAdaptiveTintEnabled = false
        settings.isNsfwContentDisabled = true
        store[AppSettings.KEY_READER_MODE] = ReaderMode.WEBTOON.name
        settings.isReaderDoubleOnLandscape = true
        settings.isReaderDoubleOnFoldable = true
        store[AppSettings.KEY_READER_SCREEN_ON] = false
        store[AppSettings.KEY_READER_VOLUME_BUTTONS] = true
        store[AppSettings.KEY_TRACKER_ENABLED] = false
        store[AppSettings.KEY_TRACKER_WIFI_ONLY] = true
        assertSurvivesPureBackup(settings)
    }

    @Test
    fun `values of the settings sub-pages survive a pure backup round trip`() {
        val settings = AppSettings(context)
        store.clear()
        // Downloads and content directories
        settings.preferredDownloadFormat = DownloadFormat.SINGLE_CBZ
        settings.allowDownloadOnMeteredNetwork = TriStateOption.DISABLED
        settings.downloadThreads = 7
        settings.downloadMaxActiveSeries = 2
        settings.downloadRequestDelayMs = 3200
        settings.downloadRetryCount = 5
        settings.downloadRetryDelayMs = 4500
        settings.isPagesSavingAskEnabled = false
        settings.isPagesSavePerMangaFolder = true
        store[AppSettings.KEY_PAGES_SAVE_DIR] = "content://pages"
        store[AppSettings.KEY_LOCAL_STORAGE_URI] = "content://manga"
        store[AppSettings.KEY_LOCAL_MANGA_DIR_URIS] = setOf("content://manga", "content://more")
        // Backups
        settings.periodicalBackupFrequency = 3f
        settings.isPeriodicalBackupTrimEnabled = false
        settings.periodicalBackupCount = 3
        store[AppSettings.KEY_BACKUP_PERIODICAL_OUTPUT] = "content://backups"
        // Tracking accounts
        store[AndroidTrackerTitles.KEY_TITLE_LANGUAGE] = TrackingTitleLanguage.ROMAJI.key
        settings.preferredTrackingSite = ScrobblerService.MAL
        settings.automaticTrackingSuggestions = false
        settings.automaticTrackingSuggestionsForImageCollections = true
        settings.trackerTwoWayProgressEnabled = true
        store[AppSettings.KEY_HIDDEN_TRACKING_SOURCES] = """{"hidden":"Hidden"}"""
        store[AppSettings.KEY_ENABLED_TRACKING_SOURCES] = setOf("enabled")
        // Data removal
        store[AppSettings.KEY_CHAPTERS_CLEAR_AUTO] = true
        // Extension management and its settings
        settings.jarPriorityOrder = "second.jar,first.jar"
        settings.isSideloadSystemApkUpdatesEnabled = true
        settings.setExtensionInstallPolicy("JAR", ExtensionInstallPolicy.INSTALL_AND_ENABLE)
        settings.extensionLanguages = setOf("en", "ja")
        settings.isStrictExtensionLanguageFilter = true
        store[AppSettings.KEY_SOURCE_NSFW_OVERRIDES] = setOf("ADULT")
        store[AppSettings.KEY_SOURCE_SFW_OVERRIDES] = setOf("SAFE")
        // About
        store[AppSettings.KEY_UPDATES_UNSTABLE] = true

        assertSurvivesPureBackup(settings)
    }

    @Test
    fun `choices of the reader panels survive a pure backup round trip`() {
        val settings = AppSettings(context)
        store.clear()
        // Reading mode sheet
        settings.isReaderDoubleOnLandscape = true
        settings.isReaderDoubleOnFoldable = true
        // Chapter panel menu
        settings.isChaptersReverse = true
        settings.isChaptersGridView = true
        settings.isHideReadChapters = true
        settings.isMergeRepeatedChapters = true
        settings.isChapterDownloadButtonVisible = false
        settings.isChapterThumbnailsEnabled = true

        assertSurvivesPureBackup(settings)
    }

    /** As in BackupRepository: dump to JSON, drop what Pure does not restore, replace the settings. */
    private fun assertSurvivesPureBackup(settings: AppSettings) {
        val written = store.toMap()
        val json = JSONObject(settings.getAllValues().filterKeys(BackupSettingsFilter::isBackupableKey)).toString()
        val restored = JSONObject(json).let { data -> data.keys().asSequence().associateWith(data::get) }
            .filterKeys { BackupSettingsFilter.isRestorableKey(it, isPure = true) }
        store.clear()
        settings.upsertAll(restored)

        written.keys.associateWith(store::get) shouldBe written
    }

    @Test
    fun `pure navigation contract defines four fixed tabs without leaking into standard defaults`() {
        val settings = AppSettings(context)

        pureMainNavItems shouldBe listOf(
            NavItem.EXPLORE,
            NavItem.FAVORITES,
            NavItem.RECORDS,
            NavItem.SETTINGS,
        )
        defaultMainNavItems shouldNotContain NavItem.RECORDS
        defaultMainNavItems shouldNotContain NavItem.SETTINGS
        standardConfigurableNavItems shouldNotContain NavItem.RECORDS
        standardConfigurableNavItems shouldNotContain NavItem.SETTINGS
        NavItem.RECORDS.isAvailable(settings) shouldBe EditionProfile.isPure
        NavItem.SETTINGS.isAvailable(settings) shouldBe EditionProfile.isPure
    }

    @Test
    fun `standard edition excludes pure-only nav items when parsing stored navigation`() {
        assumeTrue(!EditionProfile.isPure, "Standard edition nav exclusion test runs on standard flavor")

        store[AppSettings.KEY_NAV_MAIN] = "HOME,RECORDS,SETTINGS,FAVORITES"
        store[AppSettings.KEY_NAV_MAIN_LEGACY_THREE_MIGRATED] = true

        val settings = AppSettings(context)
        settings.mainNavItems shouldBe listOf(NavItem.HOME, NavItem.FAVORITES)
    }
}
