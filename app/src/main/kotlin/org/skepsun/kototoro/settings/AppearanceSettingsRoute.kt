package org.skepsun.kototoro.settings

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.os.AppShortcutManager
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.AppFontPreset
import org.skepsun.kototoro.core.prefs.BackgroundArtworkSource
import org.skepsun.kototoro.core.prefs.BackgroundStyle
import org.skepsun.kototoro.core.prefs.ColorScheme
import org.skepsun.kototoro.core.ui.compose.DetailsMediaStyle
import org.skepsun.kototoro.core.prefs.HomeHeroBackground
import org.skepsun.kototoro.core.prefs.ListToDetailsTransition
import org.skepsun.kototoro.core.prefs.HomeHeroContentLayout
import org.skepsun.kototoro.core.prefs.HomeHeroMode
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.prefs.ListMode
import org.skepsun.kototoro.core.prefs.NavIndicatorStyle
import org.skepsun.kototoro.core.prefs.NavItem
import org.skepsun.kototoro.core.prefs.CardProgressStyle
import org.skepsun.kototoro.core.prefs.FavoritesTabsPosition
import org.skepsun.kototoro.core.prefs.ProgressIndicatorMode
import org.skepsun.kototoro.core.prefs.TopBarStyle
import org.skepsun.kototoro.core.prefs.ScreenshotsPolicy
import org.skepsun.kototoro.core.prefs.SearchSuggestionType
import org.skepsun.kototoro.core.prefs.TabletListPreviewMode
import org.skepsun.kototoro.core.prefs.TabletUiMode
import org.skepsun.kototoro.core.prefs.UiPresentationMode
import org.skepsun.kototoro.core.ui.preview.TabletPreviewCardStyle
import org.skepsun.kototoro.core.ui.glass.GlassCustomPreset
import org.skepsun.kototoro.core.ui.glass.GlassTuning
import org.skepsun.kototoro.core.ui.glass.GlassTuningController
import org.skepsun.kototoro.core.ui.glass.GlassTuningParam
import org.skepsun.kototoro.core.ui.glass.GlassTuningScope
import org.skepsun.kototoro.core.ui.glass.rememberGlassCustomPresets
import org.skepsun.kototoro.core.ui.glass.rememberGlassTuning
import org.skepsun.kototoro.core.ui.glass.toCustomPreset
import org.skepsun.kototoro.settings.compose.glass.GlassPreset
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.core.prefs.normalized
import org.skepsun.kototoro.core.ui.theme.KototoroTheme
import org.skepsun.kototoro.core.ui.util.ActivityRecreationHandle
import org.skepsun.kototoro.core.util.LocaleComparator
import org.skepsun.kototoro.core.util.ext.getLocalesConfig
import org.skepsun.kototoro.core.util.ext.processLifecycleScope
import org.skepsun.kototoro.core.util.ext.resolveName
import org.skepsun.kototoro.core.util.ext.sortedWithSafe
import org.skepsun.kototoro.core.util.ext.toList
import org.skepsun.kototoro.explore.data.SourcePreset
import org.skepsun.kototoro.explore.data.SourcePresetsRepository
import org.skepsun.kototoro.explore.ui.model.BrowseGroupTab
import org.skepsun.kototoro.explore.ui.model.SourceTag
import org.skepsun.kototoro.explore.ui.model.titleRes
import org.skepsun.kototoro.parsers.util.toTitleCase
import org.skepsun.kototoro.settings.compose.AppearanceSettingsOptions
import org.skepsun.kototoro.settings.compose.AppearanceSettingsPage
import org.skepsun.kototoro.settings.compose.AppearanceSettingsScreen
import org.skepsun.kototoro.settings.compose.AppearanceSettingsUiState
import org.skepsun.kototoro.settings.compose.PanoramaEffectPreset
import org.skepsun.kototoro.settings.compose.PanoramaLayoutMode
import org.skepsun.kototoro.settings.compose.SettingsChoiceOption
import org.skepsun.kototoro.settings.compose.resolvePanoramaEffectPreset
import org.skepsun.kototoro.settings.protect.ProtectSetupActivity

@Composable
fun AppearanceSettingsRoute(
    page: AppearanceSettingsPage = AppearanceSettingsPage.OVERVIEW,
    settings: AppSettings,
    activityRecreationHandle: ActivityRecreationHandle,
    appShortcutManager: AppShortcutManager,
    sourcePresetsRepository: SourcePresetsRepository,
    onOpenNavConfig: () -> Unit,
    onOpenPanoramaSettings: () -> Unit,
    onOpenProtectSetup: () -> Unit,
    onOpenGlassSettings: () -> Unit = {},
    onOpenBadgesSettings: () -> Unit = {},
    onOpenSearchFiltersSettings: () -> Unit = {},
    onOpenNavigationSettings: () -> Unit = {},
    onOpenListSettings: () -> Unit = {},
    onOpenDetailsSettings: () -> Unit = {},
    onOpenHomeSettings: () -> Unit = {},
    onOpenInterfaceSettings: () -> Unit = {},
    onOpenImmersiveSettings: () -> Unit = {},
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val coroutineScope = rememberCoroutineScope()
    val coordinator = remember(context, settings, activityRecreationHandle) {
        AppearanceSettingsCoordinator(
            context = context,
            settings = settings,
            activityRecreationHandle = activityRecreationHandle,
            onOpenProtectSetup = onOpenProtectSetup,
        )
    }

    val colorScheme = settings.observeAsState(AppSettings.KEY_COLOR_THEME) { colorScheme }.value
    val interfaceStyle = settings.observeAsState(AppSettings.KEY_INTERFACE_STYLE) { interfaceStyle }.value
    val theme = settings.observeAsState(AppSettings.KEY_THEME) { theme }.value
    val backgroundStyle = settings.observeAsState(AppSettings.KEY_BACKGROUND_STYLE) { backgroundStyle }.value
    val backgroundArtworkOpacity = settings.observeAsState(
        AppSettings.KEY_BACKGROUND_ARTWORK_OPACITY,
    ) { backgroundArtworkOpacity }.value
    val backgroundArtworkOverlayStrength = settings.observeAsState(
        AppSettings.KEY_BACKGROUND_ARTWORK_OVERLAY_STRENGTH,
    ) { backgroundArtworkOverlayStrength }.value
    val backgroundArtworkBlur = settings.observeAsState(
        AppSettings.KEY_BACKGROUND_ARTWORK_BLUR,
    ) { backgroundArtworkBlur }.value
    val backgroundArtworkSource = settings.observeAsState(
        AppSettings.KEY_BACKGROUND_ARTWORK_SOURCE,
    ) { backgroundArtworkSource }.value
    val backgroundArtworkUri = settings.observeAsState(
        AppSettings.KEY_BACKGROUND_ARTWORK_URI,
    ) { backgroundArtworkUri }.value
    val isSuggestionsEnabled = settings.observeAsState(AppSettings.KEY_SUGGESTIONS) { isSuggestionsEnabled }.value
    val isAmoledTheme = settings.observeAsState(AppSettings.KEY_THEME_AMOLED) { isAmoledTheme }.value
    val appFontPreset = settings.observeAsState(AppSettings.KEY_APP_FONT_PRESET) { appFontPreset }.value
    val expressiveAppFontPreset =
        settings.observeAsState(AppSettings.KEY_EXPRESSIVE_APP_FONT_PRESET) { expressiveAppFontPreset }.value
    val isReducedVisualEffectsEnabled =
        settings.observeAsState(AppSettings.KEY_REDUCED_VISUAL_EFFECTS) { isReducedVisualEffectsEnabled }.value
    val tabletUiMode = settings.observeAsState(AppSettings.KEY_TABLET_UI_MODE) { tabletUiMode }.value
    val presentationMode = settings.observeAsState(AppSettings.KEY_UI_PRESENTATION_MODE) {
        uiPresentationMode
    }.value
    val appLocale = settings.observeAsState(AppSettings.KEY_APP_LOCALE) { appLocales.toLanguageTags() }.value
    val loadingCircleStyle = settings.observeAsState(AppSettings.KEY_LOADING_CIRCLE_STYLE) { loadingCircleStyle }.value
    val popupRadius = settings.observeAsState(AppSettings.KEY_POPUP_RADIUS) { popupRadius }.value
    val persistedHomeHeroMode = settings.observeAsState(
        AppSettings.KEY_HOME_HERO_MODE,
        AppSettings.KEY_HOME_HERO_STYLE,
    ) { homeHeroMode }.value
    var homeHeroMode by remember(persistedHomeHeroMode) {
        mutableStateOf(persistedHomeHeroMode)
    }
    val homeHeroBackground = settings.observeAsState(
        AppSettings.KEY_HOME_HERO_BACKGROUND,
        AppSettings.KEY_HOME_HERO_STYLE,
    ) { homeHeroBackground }.value
    val homeHeroContentLayout = settings.observeAsState(
        AppSettings.KEY_HOME_HERO_CONTENT_LAYOUT,
        AppSettings.KEY_HOME_HERO_STYLE,
    ) { homeHeroContentLayout }.value
    val listMode = settings.observeAsState(AppSettings.KEY_LIST_MODE) { listMode }.value
    val gridSize = settings.observeAsState(AppSettings.KEY_GRID_SIZE) { gridSize }.value
    val railAnimationIntensityPercent =
        settings.observeAsState(AppSettings.KEY_RAIL_ANIMATION_INTENSITY) { railAnimationIntensityPercent }.value
    val isQuickFilterEnabled = settings.observeAsState(AppSettings.KEY_QUICK_FILTER) { isQuickFilterEnabled }.value
    val tabletListPreviewMode = settings.observeAsState(AppSettings.KEY_TABLET_LIST_PREVIEW_MODE) {
        tabletListPreviewMode
    }.value
    val tabletPreviewCardStyle = settings.observeAsState(AppSettings.KEY_TABLET_PREVIEW_CARD_STYLE) {
        tabletPreviewCardStyle
    }.value
    val isTabletNavBarOnLeft = settings.observeAsState(AppSettings.KEY_TABLET_NAV_BAR_LEFT) {
        isTabletNavBarOnLeft
    }.value
    val isTabletNavLabelsVisible = settings.observeAsState(AppSettings.KEY_TABLET_NAV_LABELS) {
        isTabletNavLabelsVisible
    }.value
    val isTabletListFilterPanelDefaultOpen = settings.observeAsState(
        AppSettings.KEY_TABLET_LIST_FILTER_PANEL_DEFAULT,
    ) { isTabletListFilterPanelDefaultOpen }.value
    val progressIndicatorMode = settings.observeAsState(AppSettings.KEY_PROGRESS_INDICATORS) { progressIndicatorMode }.value
    val cardProgressStyle = settings.observeAsState(AppSettings.KEY_CARD_PROGRESS_STYLE) { cardProgressStyle }.value
    val topBarStyle = settings.observeAsState(AppSettings.KEY_TOP_BAR_STYLE) { topBarStyle }.value
    val favoritesTabsPosition = settings.observeAsState(AppSettings.KEY_FAVORITES_TABS_POSITION) { favoritesTabsPosition }.value
    val mangaListBadges = settings.observeAsState(AppSettings.KEY_MANGA_LIST_BADGES) { mangaListBadges }.value
    val isDescriptionExpanded = settings.observeAsState(AppSettings.KEY_COLLAPSE_DESCRIPTION) { isDescriptionExpanded }.value
    val detailsStyle = settings.observeAsState(
        AppSettings.KEY_DETAILS_STYLE_CUSTOM,
        AppSettings.KEY_DETAILS_STYLE_MANGA,
        AppSettings.KEY_DETAILS_STYLE_NOVEL,
        AppSettings.KEY_DETAILS_STYLE_VIDEO,
    ) { detailsStyleSelection }.value
    val isDetailsSummaryCardsEnabled =
        settings.observeAsState(AppSettings.KEY_DETAILS_SUMMARY_CARDS) { isDetailsSummaryCardsEnabled }.value
    val isPanoramaCoverEnabled = settings.observeAsState(AppSettings.KEY_PANORAMA_ENABLED) { isPanoramaCoverEnabled }.value
    val panoramaCoverBlur = settings.observeAsState(AppSettings.KEY_PANORAMA_BLUR) { panoramaCoverBlur }.value
    val panoramaTransitionRange =
        settings.observeAsState(AppSettings.KEY_PANORAMA_TRANSITION_INTENSITY) { panoramaTransitionRange }.value
    val panoramaTopOpacity =
        settings.observeAsState(AppSettings.KEY_PANORAMA_TOP_OPACITY) { panoramaTopOpacity }.value
    val isPanoramaCoverAnimationEnabled =
        settings.observeAsState(AppSettings.KEY_PANORAMA_ANIMATION_ENABLED) { isPanoramaCoverAnimationEnabled }.value
    val panoramaLayoutMode = settings.observeAsState(
        AppSettings.KEY_DETAILS_PANORAMA_LIMIT_TO_INFO_CARD_MIDPOINT,
    ) {
        if (isDetailsPanoramaLimitedToInfoCardMidpoint) {
            PanoramaLayoutMode.HALF_SCREEN
        } else {
            PanoramaLayoutMode.FULL_SCREEN
        }
    }.value
    val isPagesTabEnabled = settings.observeAsState(AppSettings.KEY_PAGES_TAB) { isPagesTabEnabled }.value
    val isDetailsTranslateButtonVisible =
        settings.observeAsState(AppSettings.KEY_DETAILS_TRANSLATE_BUTTON) { isDetailsTranslateButtonVisible }.value
    val isModernDetailsDockEnabled =
        settings.observeAsState(AppSettings.KEY_MODERN_DETAILS_DOCK) { isModernDetailsDockEnabled }.value
    val defaultDetailsTab =
        settings.observeAsState(AppSettings.KEY_PAGES_TAB, AppSettings.KEY_DETAILS_TAB) { defaultDetailsTab }.value
    val searchSuggestionTypes =
        settings.observeAsState(AppSettings.KEY_SEARCH_SUGGESTION_TYPES) { searchSuggestionTypes }.value
    val mainNavItems = settings.observeAsState(AppSettings.KEY_NAV_MAIN) { mainNavItems }.value
    val listToDetailsTransition =
        settings.observeAsState(AppSettings.KEY_LIST_TO_DETAILS_TRANSITION) { listToDetailsTransition }.value
    val isShowLanguagePresetFilter =
        settings.observeAsState(AppSettings.KEY_SHOW_LANGUAGE_PRESET_FILTER) { isShowLanguagePresetFilter }.value
    val hiddenLanguagePreset =
        settings.observeAsState(AppSettings.KEY_HIDDEN_LANGUAGE_PRESET) { hiddenLanguagePreset ?: "all" }.value
    val isShowContentTypeFilter =
        settings.observeAsState(AppSettings.KEY_SHOW_CONTENT_TYPE_FILTER) { isShowContentTypeFilter }.value
    val hiddenContentType =
        settings.observeAsState(AppSettings.KEY_HIDDEN_CONTENT_TYPE) { hiddenContentType ?: "all" }.value
    val isShowSourceTagFilter =
        settings.observeAsState(AppSettings.KEY_SHOW_SOURCE_TAG_FILTER) { isShowSourceTagFilter }.value
    val hiddenSourceTag =
        settings.observeAsState(AppSettings.KEY_HIDDEN_SOURCE_TAG) { hiddenSourceTag }
            .value
            .let(coordinator::parseHiddenSourceTagSelection)
    val isMainFabEnabled = settings.observeAsState(AppSettings.KEY_MAIN_FAB) { isMainFabEnabled }.value
    val navIndicatorStyle =
        settings.observeAsState(AppSettings.KEY_NAV_INDICATOR_STYLE) { navIndicatorStyle }.value
    val isNavFullWidth = settings.observeAsState(AppSettings.KEY_NAV_FULL_WIDTH) { isNavFullWidth }.value
    val isSampleBlueNavAccentEnabled =
        settings.observeAsState(AppSettings.KEY_NAV_ACCENT_SAMPLE_BLUE) { isSampleBlueNavAccentEnabled }.value
    val glassImmersiveStrengthPercent =
        settings.observeAsState(AppSettings.KEY_GLASS_IMMERSIVE_STRENGTH) { glassImmersiveStrengthPercent }.value
    val glassEdgeBlurRadiusDp =
        settings.observeAsState(AppSettings.KEY_GLASS_EDGE_BLUR) { glassEdgeBlurRadiusDp }.value
    val isGlassImmersiveTopEnabled =
        settings.observeAsState(AppSettings.KEY_GLASS_IMMERSIVE_TOP) { isGlassImmersiveTopEnabled }.value
    val isGlassImmersiveBottomEnabled =
        settings.observeAsState(AppSettings.KEY_GLASS_IMMERSIVE_BOTTOM) { isGlassImmersiveBottomEnabled }.value
    val glassBlurQuality =
        settings.observeAsState(AppSettings.KEY_GLASS_BLUR_QUALITY) { glassBlurQuality }.value
    val isGlassEffectEnabled =
        settings.observeAsState(AppSettings.KEY_GLASS_EFFECT_ENABLED) { isGlassEffectEnabled }.value
    // Glass Finish Tuner state (Global + 5 role scopes) and its live controller.
    val glassTuning = rememberGlassTuning(settings)
    val glassTuningController = remember { GlassTuningController(settings) }
    val customGlassPresets = rememberGlassCustomPresets(settings)
    val nextCustomPresetName = stringResource(R.string.pref_glass_custom_preset_name, customGlassPresets.size + 1)
    val isNavBarPinned = settings.observeAsState(AppSettings.KEY_NAV_PINNED) { isNavBarPinned }.value
    val startupPage = settings.observeAsState(AppSettings.KEY_STARTUP_PAGE) { startupPage }.value
    val isNavLabelsVisible = settings.observeAsState(AppSettings.KEY_NAV_LABELS) { isNavLabelsVisible }.value
    val isNavLabelsAlwaysVisible =
        settings.observeAsState(AppSettings.KEY_NAV_LABELS_ALWAYS_VISIBLE) { isNavLabelsAlwaysVisible }.value
    val isNavFloating = settings.observeAsState(AppSettings.KEY_NAV_FLOATING) { isNavFloating }.value
    val isNavLayeredSurface =
        settings.observeAsState(AppSettings.KEY_NAV_LAYERED_SURFACE) { isNavLayeredSurface }.value
    val navHeight = settings.observeAsState(AppSettings.KEY_NAV_HEIGHT) { navHeight }.value
    val navFloatingHeight = settings.observeAsState(AppSettings.KEY_NAV_FLOATING_HEIGHT) { navFloatingHeight }.value
    val isNavCapsuleEnabled = settings.observeAsState(AppSettings.KEY_NAV_CAPSULE) { isNavCapsuleEnabled }.value
    val isExitConfirmationEnabled =
        settings.observeAsState(AppSettings.KEY_EXIT_CONFIRM) { isExitConfirmationEnabled }.value
    val isDynamicShortcutsEnabled =
        settings.observeAsState(AppSettings.KEY_SHORTCUTS) { isDynamicShortcutsEnabled }.value
    val isAppProtected =
        settings.observeAsState(AppSettings.KEY_APP_PASSWORD) { !appPassword.isNullOrEmpty() }.value
    val screenshotsPolicy =
        settings.observeAsState(AppSettings.KEY_SCREENSHOTS_POLICY) { screenshotsPolicy }.value
    val languagePresetOptions = sourcePresetsRepository.observeAll()
        .map { presets -> coordinator.buildLanguagePresetOptions(presets, hiddenLanguagePreset) }
        .collectAsStateWithLifecycle(
            initialValue = coordinator.buildLanguagePresetOptions(emptyList(), hiddenLanguagePreset),
        )
        .value

    val effectivePanoramaCoverAnimationEnabled =
        isPanoramaCoverAnimationEnabled && !isReducedVisualEffectsEnabled
    val panoramaPreset = resolvePanoramaEffectPreset(
        panoramaLayoutMode,
        panoramaCoverBlur,
        panoramaTransitionRange,
        panoramaTopOpacity,
    )
    val panoramaPresetLabel = context.getString(
        when (panoramaPreset) {
            PanoramaEffectPreset.CLEAR -> R.string.panorama_preset_clear
            PanoramaEffectPreset.BALANCED -> R.string.panorama_preset_balanced
            PanoramaEffectPreset.SOFT -> R.string.panorama_preset_soft
            PanoramaEffectPreset.CUSTOM -> R.string.panorama_preset_custom
        },
    )
    val panoramaLayoutModeLabel = context.getString(
        when (panoramaLayoutMode) {
            PanoramaLayoutMode.FULL_SCREEN -> R.string.panorama_mode_full_screen
            PanoramaLayoutMode.HALF_SCREEN -> R.string.panorama_mode_half_screen
        },
    )
    val panoramaCoverSummary = if (isPanoramaCoverEnabled) {
        context.getString(
            R.string.panorama_settings_entry_summary,
            panoramaLayoutModeLabel,
            panoramaPresetLabel,
            context.getString(
                if (effectivePanoramaCoverAnimationEnabled) {
                    R.string.panorama_animation_on
                } else {
                    R.string.panorama_animation_off
                },
            ),
        )
    } else {
        context.getString(R.string.panorama_settings_disabled)
    }
    val listToDetailsTransitionOptions = listOf(
        SettingsChoiceOption(
            value = ListToDetailsTransition.HERO_EXPAND,
            label = context.getString(R.string.pref_list_to_details_transition_hero),
        ),
        SettingsChoiceOption(
            value = ListToDetailsTransition.LEGACY_SLIDE,
            label = context.getString(R.string.pref_list_to_details_transition_legacy),
        ),
    )

    val backgroundStyleOptions = coordinator.buildBackgroundStyleOptions()
    val effectiveBackgroundStyle = backgroundStyle.takeIf { selected ->
        backgroundStyleOptions.any { it.value == selected }
    } ?: BackgroundStyle.DEFAULT
    val backgroundArtworkSourceOptions = coordinator.buildBackgroundArtworkSourceOptions(isSuggestionsEnabled)
    val effectiveBackgroundArtworkSource = backgroundArtworkSource.takeIf { selected ->
        backgroundArtworkSourceOptions.any { it.value == selected }
    } ?: BackgroundArtworkSource.LAST_READ
    val customBackgroundImageName = remember(backgroundArtworkUri) {
        backgroundArtworkUri?.let { uri ->
            runCatching { context.contentResolver.resolveName(uri) }.getOrNull()?.takeIf { it.isNotBlank() }
        }
    }
    val selectBackgroundArtworkImage = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            settings.backgroundArtworkUri = uri
            settings.backgroundArtworkSource = BackgroundArtworkSource.CUSTOM
        }
    }
    val options = AppearanceSettingsOptions(
        colorSchemes = coordinator.buildColorSchemeOptions(interfaceStyle),
        interfaceStyles = coordinator.buildInterfaceStyleOptions(),
        themes = coordinator.buildThemeOptions(),
        backgroundStyles = backgroundStyleOptions,
        backgroundArtworkSources = backgroundArtworkSourceOptions,
        fontPresets = coordinator.buildFontPresetOptions(),
        tabletListPreviewModes = coordinator.buildTabletListPreviewModeOptions(),
        tabletPreviewCardStyles = coordinator.buildTabletPreviewCardStyleOptions(),
        tabletUiModes = coordinator.buildTabletUiModeOptions(),
        presentationModes = coordinator.buildPresentationModeOptions(),
        appLocales = coordinator.buildLocaleOptions(),
        loadingCircleStyles = coordinator.buildLoadingCircleStyleOptions(),
        popupRadii = coordinator.buildPopupRadiusOptions(),
        homeHeroModes = coordinator.buildHomeHeroModeOptions(),
        homeHeroBackgrounds = coordinator.buildHomeHeroBackgroundOptions(),
        homeHeroContentLayouts = coordinator.buildHomeHeroContentLayoutOptions(),
        listModes = coordinator.buildListModeOptions(),
        progressIndicatorModes = coordinator.buildProgressIndicatorModeOptions(),
        cardProgressStyles = coordinator.buildCardProgressStyleOptions(),
        topBarStyles = coordinator.buildTopBarStyleOptions(),
        favoritesTabsPositions = coordinator.buildFavoritesTabsPositionOptions(),
        cardBadgeOptions = coordinator.buildCardBadgeOptions(),
        mangaListBadges = coordinator.buildMangaListBadgeOptions(),
        detailsTabs = coordinator.buildDetailsTabOptions(),
        detailsStyleModes = listOf(
            SettingsChoiceOption(false, context.getString(R.string.automatic)),
            SettingsChoiceOption(true, context.getString(R.string.custom)),
        ),
        detailsStyles = listOf(
            SettingsChoiceOption(DetailsMediaStyle.MANGA, context.getString(R.string.details_style_compact)),
            SettingsChoiceOption(DetailsMediaStyle.NOVEL, context.getString(R.string.details_style_editorial)),
            SettingsChoiceOption(DetailsMediaStyle.VIDEO, context.getString(R.string.details_style_centered)),
        ),
        searchSuggestionTypes = coordinator.buildSearchSuggestionTypeOptions(),
        listToDetailsTransitionOptions = listToDetailsTransitionOptions,
        navIndicatorStyleOptions = coordinator.buildNavIndicatorStyleOptions(),
        startupPageOptions = coordinator.buildStartupPageOptions(mainNavItems),
        languagePresets = languagePresetOptions,
        contentTypes = coordinator.buildContentTypeOptions(),
        sourceTags = coordinator.buildSourceTagOptions(),
        screenshotsPolicies = coordinator.buildScreenshotsPolicyOptions(),
    )

    val uiState = AppearanceSettingsUiState(
        navSummary = coordinator.buildNavSummary(mainNavItems),
        navigationGroupSummary = buildString {
            append(context.getString(R.string.appearance_navigation_group_summary))
            append(" · ")
            append(navHeight)
            append(" dp bar / ")
            append(navFloatingHeight)
            append(" dp floating")
        },
        interfaceStyle = interfaceStyle,
        colorScheme = colorScheme,
        theme = theme,
        backgroundStyle = effectiveBackgroundStyle,
        backgroundArtworkSource = effectiveBackgroundArtworkSource,
        customBackgroundImageName = customBackgroundImageName,
        backgroundArtworkOpacity = backgroundArtworkOpacity,
        backgroundArtworkOverlayStrength = backgroundArtworkOverlayStrength,
        backgroundArtworkBlur = backgroundArtworkBlur,
        isAmoledTheme = isAmoledTheme,
        appFontPreset = appFontPreset,
        expressiveAppFontPreset = expressiveAppFontPreset,
        tabletUiMode = tabletUiMode,
        presentationMode = presentationMode,
        appLocale = appLocale,
        loadingCircleStyle = loadingCircleStyle,
        popupRadius = popupRadius,
        homeHeroMode = homeHeroMode,
        homeHeroBackground = homeHeroBackground,
        homeHeroContentLayout = homeHeroContentLayout,
        listMode = listMode,
        gridSize = gridSize,
        railAnimationIntensityPercent = railAnimationIntensityPercent,
        isRailAnimationSettingsEnabled = !isReducedVisualEffectsEnabled,
        isQuickFilterEnabled = isQuickFilterEnabled,
        tabletListPreviewMode = tabletListPreviewMode,
        tabletPreviewCardStyle = tabletPreviewCardStyle,
        isTabletListFilterPanelDefaultOpen = isTabletListFilterPanelDefaultOpen,
        isTabletNavBarOnLeft = isTabletNavBarOnLeft,
        isTabletNavLabelsVisible = isTabletNavLabelsVisible,
        progressIndicatorMode = progressIndicatorMode,
        cardProgressStyle = cardProgressStyle,
        topBarStyle = topBarStyle,
        favoritesTabsPosition = favoritesTabsPosition,
        cardBadges = settings.observeAsState(AppSettings.KEY_CARD_BADGES) { cardBadges }.value,
        mangaListBadges = mangaListBadges,
        isDescriptionExpanded = isDescriptionExpanded,
        detailsStyle = detailsStyle,
        isDetailsSummaryCardsEnabled = isDetailsSummaryCardsEnabled,
        isPanoramaCoverEnabled = isPanoramaCoverEnabled,
        panoramaCoverSummary = panoramaCoverSummary,
        isPagesTabEnabled = isPagesTabEnabled,
        isDetailsTranslateButtonVisible = isDetailsTranslateButtonVisible,
        isModernDetailsDockEnabled = isModernDetailsDockEnabled,
        defaultDetailsTab = defaultDetailsTab,
        searchSuggestionTypes = searchSuggestionTypes,
        listToDetailsTransition = listToDetailsTransition,
        isListToDetailsTransitionSettingsEnabled = !isReducedVisualEffectsEnabled,
        isShowLanguagePresetFilter = isShowLanguagePresetFilter,
        hiddenLanguagePreset = hiddenLanguagePreset,
        isShowContentTypeFilter = isShowContentTypeFilter,
        hiddenContentType = hiddenContentType,
        isShowSourceTagFilter = isShowSourceTagFilter,
        hiddenSourceTag = hiddenSourceTag,
        isMainFabEnabled = isMainFabEnabled,
        isNavBarPinned = isNavBarPinned,
        startupPage = startupPage,
        isNavLabelsVisible = isNavLabelsVisible,
        isNavLabelsAlwaysVisible = isNavLabelsAlwaysVisible,
        isNavFloating = isNavFloating,
        isNavLayeredSurface = isNavLayeredSurface,
        navIndicatorStyle = navIndicatorStyle,
        isNavFullWidth = isNavFullWidth,
        isNavCapsuleEnabled = isNavCapsuleEnabled,
        isSampleBlueNavAccentEnabled = isSampleBlueNavAccentEnabled,
        navHeight = navHeight,
        navFloatingHeight = navFloatingHeight,
        isExitConfirmationEnabled = isExitConfirmationEnabled,
        isDynamicShortcutsVisible = appShortcutManager.isDynamicShortcutsAvailable(),
        isDynamicShortcutsEnabled = isDynamicShortcutsEnabled,
        isAppProtected = isAppProtected,
        screenshotsPolicy = screenshotsPolicy,
        isGlassEffectEnabled = isGlassEffectEnabled,
        isReducedVisualEffectsEnabled = isReducedVisualEffectsEnabled,
        glassImmersiveStrengthPercent = glassImmersiveStrengthPercent,
        glassEdgeBlurRadiusDp = glassEdgeBlurRadiusDp,
        isGlassImmersiveTopEnabled = isGlassImmersiveTopEnabled,
        isGlassImmersiveBottomEnabled = isGlassImmersiveBottomEnabled,
        glassBlurQuality = glassBlurQuality,
    )

    AppearanceSettingsScreen(
        page = page,
        state = uiState,
        options = options,
        emptySelectionText = context.getString(R.string.none),
        onInterfaceStyleChange = { coordinator.updateAndRestart(coroutineScope) { settings.interfaceStyle = it } },
        onColorSchemeChange = { coordinator.updateAndRestart(coroutineScope) { settings.colorScheme = it } },
        onThemeChange = coordinator::updateTheme,
        onBackgroundStyleChange = { coordinator.updateAndRestart(coroutineScope) { settings.backgroundStyle = it } },
        onBackgroundArtworkSourceChange = { source ->
            if (source == BackgroundArtworkSource.CUSTOM) {
                selectBackgroundArtworkImage.launch(arrayOf("image/*"))
            } else {
                settings.backgroundArtworkSource = source
            }
        },
        onSelectBackgroundArtworkImage = {
            selectBackgroundArtworkImage.launch(arrayOf("image/*"))
        },
        onBackgroundArtworkOpacityChange = { settings.backgroundArtworkOpacity = it },
        onBackgroundArtworkOverlayStrengthChange = { settings.backgroundArtworkOverlayStrength = it },
        onBackgroundArtworkBlurChange = { settings.backgroundArtworkBlur = it },
        onAmoledThemeChange = {
            coordinator.updateAndRestart(coroutineScope) { settings.isAmoledTheme = it }
        },
        onAppFontPresetChange = {
            coordinator.updateAndRestart(coroutineScope) { settings.appFontPreset = it }
        },
        onExpressiveAppFontPresetChange = {
            coordinator.updateAndRestart(coroutineScope) { settings.expressiveAppFontPreset = it }
        },
        onTabletUiModeChange = { settings.tabletUiMode = it },
        onPresentationModeChange = { settings.uiPresentationMode = it },
        onAppLocaleChange = coordinator::updateAppLocale,
        onLoadingCircleStyleChange = { coordinator.updateAndRestart(coroutineScope) { settings.loadingCircleStyle = it } },
        onPopupRadiusChange = { coordinator.updateAndRestart(coroutineScope) { settings.popupRadius = it } },
        onHomeHeroModeChange = {
            homeHeroMode = it
            settings.homeHeroMode = it
        },
        onHomeHeroBackgroundChange = { settings.homeHeroBackground = it },
        onHomeHeroContentLayoutChange = { settings.homeHeroContentLayout = it },
        onListModeChange = { settings.listMode = it },
        onGridSizeChange = { settings.gridSize = it },
        onRailAnimationIntensityChange = { settings.railAnimationIntensityPercent = it },
        onQuickFilterChange = { settings.isQuickFilterEnabled = it },
        onTabletListPreviewModeChange = { settings.tabletListPreviewMode = it },
        onTabletPreviewCardStyleChange = { settings.tabletPreviewCardStyle = it },
        onTabletListFilterPanelDefaultChange = { settings.isTabletListFilterPanelDefaultOpen = it },
        onTabletNavBarOnLeftChange = { settings.isTabletNavBarOnLeft = it },
        onTabletNavLabelsVisibleChange = { settings.isTabletNavLabelsVisible = it },
        onProgressIndicatorModeChange = { settings.progressIndicatorMode = it },
        onCardProgressStyleChange = { settings.cardProgressStyle = it },
        onTopBarStyleChange = { settings.topBarStyle = it },
        onFavoritesTabsPositionChange = { settings.favoritesTabsPosition = it },
        onCardBadgesChange = { settings.cardBadges = it },
        onMangaListBadgesChange = { settings.mangaListBadges = it },
        onDescriptionExpandedChange = { settings.isDescriptionExpanded = it },
        onDetailsStyleModeChange = { settings.customDetailsStylesEnabled = it },
        onDetailsStyleChange = settings::setDetailsStyle,
        onDetailsSummaryCardsEnabledChange = { settings.isDetailsSummaryCardsEnabled = it },
        onPanoramaCoverEnabledChange = { settings.isPanoramaCoverEnabled = it },
        onPanoramaSettingsClick = onOpenPanoramaSettings,
        onPagesTabEnabledChange = { settings.isPagesTabEnabled = it },
        onDetailsTranslateButtonVisibleChange = { settings.isDetailsTranslateButtonVisible = it },
        onModernDetailsDockEnabledChange = { settings.isModernDetailsDockEnabled = it },
        onDefaultDetailsTabChange = { settings.defaultDetailsTab = it },
        onSearchSuggestionTypesChange = { settings.searchSuggestionTypes = it },
        onNavConfigClick = onOpenNavConfig,
        onListToDetailsTransitionChange = { settings.listToDetailsTransition = it },
        onShowLanguagePresetFilterChange = { settings.isShowLanguagePresetFilter = it },
        onHiddenLanguagePresetChange = { settings.hiddenLanguagePreset = it },
        onShowContentTypeFilterChange = { settings.isShowContentTypeFilter = it },
        onHiddenContentTypeChange = { settings.hiddenContentType = it },
        onShowSourceTagFilterChange = { settings.isShowSourceTagFilter = it },
        onHiddenSourceTagChange = { selection ->
            settings.hiddenSourceTag = selection
                .takeIf { it.isNotEmpty() }
                ?.joinToString(",")
        },
        onMainFabChange = { settings.isMainFabEnabled = it },
        onNavPinnedChange = { settings.isNavBarPinned = it },
        onStartupPageChange = { settings.startupPage = it },
        onNavLabelsVisibleChange = {
            settings.isNavLabelsVisible = it
            if (!it) settings.isNavLabelsAlwaysVisible = false
        },
        onNavLabelsAlwaysVisibleChange = { settings.isNavLabelsAlwaysVisible = it },
        onNavFloatingChange = { settings.isNavFloating = it },
        onNavLayeredSurfaceChange = { settings.isNavLayeredSurface = it },
        onNavIndicatorStyleChange = { settings.navIndicatorStyle = it },
        onNavFullWidthChange = { settings.isNavFullWidth = it },
        onNavCapsuleChange = { settings.isNavCapsuleEnabled = it },
        onNavHeightChange = { settings.navHeight = it },
        onNavFloatingHeightChange = { settings.navFloatingHeight = it },
        onExitConfirmationChange = { settings.isExitConfirmationEnabled = it },
        onDynamicShortcutsChange = { settings.isDynamicShortcutsEnabled = it },
        onAppProtectionChange = { coordinator.updateAppProtection(it) },
        onScreenshotsPolicyChange = { settings.screenshotsPolicy = it },
        onGlassEffectEnabledChange = { settings.isGlassEffectEnabled = it },
        onReducedVisualEffectsChange = { settings.isReducedVisualEffectsEnabled = it },
        onImmersiveStrengthChange = { settings.glassImmersiveStrengthPercent = it },
        onEdgeBlurRadiusChange = { settings.glassEdgeBlurRadiusDp = it },
        onImmersiveTopChange = { settings.isGlassImmersiveTopEnabled = it },
        onImmersiveBottomChange = { settings.isGlassImmersiveBottomEnabled = it },
        onBlurQualityChange = { settings.glassBlurQuality = it },
        glassTuning = glassTuning,
        onGlassTuningSetValue = { scope, param, value ->
            glassTuningController.setValue(scope, param, value)
        },
        onGlassTuningFollowGlobal = { scope, param, follow ->
            glassTuningController.setFollowGlobal(scope, param, follow)
        },
        onGlassTuningPreset = { preset: GlassPreset ->
            glassTuningController.applyPreset(preset.config, preset.roleOverrides)
        },
        onGlassTuningReset = { glassTuningController.resetAll() },
        customGlassPresets = customGlassPresets,
        onGlassTuningSaveCustomPreset = {
            val preset = glassTuning.toCustomPreset(
                id = "custom_${System.currentTimeMillis()}",
                name = nextCustomPresetName,
            )
            settings.setCustomGlassPresetsRaw(
                GlassTuning.encodeCustomPresets(customGlassPresets + preset),
            )
        },
        onGlassTuningApplyCustomPreset = { preset ->
            glassTuningController.applyPreset(preset.config, preset.scopeOverrides())
        },
        onGlassTuningDeleteCustomPreset = { preset ->
            val remaining = customGlassPresets.filterNot { it.id == preset.id }
            if (remaining.isEmpty()) {
                settings.removeCustomGlassPresets()
            } else {
                settings.setCustomGlassPresetsRaw(GlassTuning.encodeCustomPresets(remaining))
            }
        },
        onGlassTuningExportCustomPresets = {
            if (customGlassPresets.isEmpty()) {
                Toast.makeText(
                    context,
                    R.string.pref_glass_presets_export_empty,
                    Toast.LENGTH_SHORT,
                ).show()
            } else {
                clipboard.setText(AnnotatedString(GlassTuning.encodeCustomPresets(customGlassPresets)))
                Toast.makeText(
                    context,
                    R.string.pref_glass_presets_exported,
                    Toast.LENGTH_SHORT,
                ).show()
            }
        },
        onGlassTuningImportCustomPresets = {
            val imported = GlassTuning.decodeCustomPresets(clipboard.getText()?.text)
            if (imported.isEmpty()) {
                Toast.makeText(
                    context,
                    R.string.pref_glass_presets_import_invalid,
                    Toast.LENGTH_SHORT,
                ).show()
            } else {
                val merged = (customGlassPresets + imported).distinctBy { it.id }
                settings.setCustomGlassPresetsRaw(GlassTuning.encodeCustomPresets(merged))
                Toast.makeText(
                    context,
                    context.getString(R.string.pref_glass_presets_imported, imported.size),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        },
        onSampleBlueNavAccentChange = { settings.isSampleBlueNavAccentEnabled = it },
        onGlassSettingsClick = onOpenGlassSettings,
        onBadgesSettingsClick = onOpenBadgesSettings,
        onSearchFiltersSettingsClick = onOpenSearchFiltersSettings,
        onNavigationSettingsClick = onOpenNavigationSettings,
        onListSettingsClick = onOpenListSettings,
        onDetailsSettingsClick = onOpenDetailsSettings,
        onHomeSettingsClick = onOpenHomeSettings,
        onInterfaceSettingsClick = onOpenInterfaceSettings,
        onImmersiveSettingsClick = onOpenImmersiveSettings,
    )
}

private class AppearanceSettingsCoordinator(
    private val context: Context,
    private val settings: AppSettings,
    private val activityRecreationHandle: ActivityRecreationHandle,
    private val onOpenProtectSetup: () -> Unit,
) {

    fun updateTheme(value: Int) {
        settings.theme = value
        AppCompatDelegate.setDefaultNightMode(value)
        // setDefaultNightMode recreates the foreground settings Activity. A
        // composition-bound scope is cancelled with that Activity before it
        // can refresh the stopped MainActivity, leaving the main screen on the
        // previous mode. Keep the hand-off process-scoped so every tracked
        // Activity observes FOLLOW_SYSTEM as well as explicit light/dark.
        processLifecycleScope.launch {
            delay(120)
            activityRecreationHandle.recreateAll()
        }
    }

    fun updateAppLocale(languageTags: String) {
        val locales = LocaleListCompat.forLanguageTags(languageTags)
        settings.appLocales = locales
        AppCompatDelegate.setApplicationLocales(locales)
    }

    fun updateAppProtection(isEnabled: Boolean) {
        if (isEnabled) {
            onOpenProtectSetup()
        } else {
            settings.appPassword = null
        }
    }

    fun updateAndRestart(scope: CoroutineScope, block: () -> Unit) {
        block()
        scope.launch {
            delay(400)
            activityRecreationHandle.recreateAll()
        }
    }

    fun buildNavSummary(items: List<NavItem>): String {
        return items.joinToString { context.getString(it.title) }
    }

    fun buildColorSchemeOptions(interfaceStyle: InterfaceStyle): List<SettingsChoiceOption<ColorScheme>> {
        return ColorScheme.getAvailableList()
            .filter { interfaceStyle == InterfaceStyle.IOS || it != ColorScheme.IOS }
            .map {
                SettingsChoiceOption(
                    value = it,
                    label = context.getString(it.titleResId),
                )
            }
    }

    fun buildInterfaceStyleOptions(): List<SettingsChoiceOption<InterfaceStyle>> {
        return InterfaceStyle.selectableEntries.map {
            SettingsChoiceOption(
                value = it,
                label = context.getString(it.titleResId),
            )
        }
    }

    fun buildThemeOptions(): List<SettingsChoiceOption<Int>> {
        val labels = context.resources.getStringArray(R.array.themes)
        val values = context.resources.getStringArray(R.array.values_theme).map { it.toInt() }
        return labels.zip(values).map { (label, value) -> SettingsChoiceOption(value, label) }
    }

    fun buildBackgroundStyleOptions(): List<SettingsChoiceOption<BackgroundStyle>> {
        return BackgroundStyle.selectableEntries.map { style ->
            SettingsChoiceOption(style, context.getString(style.titleResId))
        }
    }

    fun buildBackgroundArtworkSourceOptions(
        suggestionsEnabled: Boolean,
    ): List<SettingsChoiceOption<BackgroundArtworkSource>> {
        return BackgroundArtworkSource.selectableEntries
            .filter { source -> suggestionsEnabled || source != BackgroundArtworkSource.RANDOM_SUGGESTION }
            .map { source ->
                SettingsChoiceOption(source, context.getString(source.titleResId))
            }
    }

    fun buildFontPresetOptions(): List<SettingsChoiceOption<AppFontPreset>> {
        return listOf(
            SettingsChoiceOption(AppFontPreset.SYSTEM, context.getString(R.string.font_preset_system)),
            SettingsChoiceOption(AppFontPreset.ROBOTO, "Roboto"),
            SettingsChoiceOption(AppFontPreset.ROBOTO_FLEX, "Roboto Flex"),
            SettingsChoiceOption(AppFontPreset.GOOGLE_SANS, "Google Sans"),
            SettingsChoiceOption(AppFontPreset.NOTO_SANS, context.getString(R.string.font_preset_noto_sans)),
            SettingsChoiceOption(AppFontPreset.INTER, context.getString(R.string.font_preset_inter)),
            SettingsChoiceOption(AppFontPreset.ALIMAMA_FANG_YUAN_TI_VF, context.getString(R.string.font_preset_alimama_fang_yuan_ti_vf)),
            SettingsChoiceOption(AppFontPreset.SARASA_GOTHIC, context.getString(R.string.font_preset_sarasa_gothic)),
            SettingsChoiceOption(AppFontPreset.LXGW_WENKAI, context.getString(R.string.font_preset_lxgw_wenkai)),
            SettingsChoiceOption(AppFontPreset.NOTO_SANS_CJK_SC, context.getString(R.string.font_preset_noto_sans_cjk_sc)),
            SettingsChoiceOption(AppFontPreset.SOURCE_HAN_SERIF_SC, context.getString(R.string.font_preset_source_han_serif_sc)),
            SettingsChoiceOption(
                AppFontPreset.GEN_RYU_MIN_TW_S2T,
                context.getString(R.string.font_preset_gen_ryu_min_tw_s2t),
            ),
            SettingsChoiceOption(
                AppFontPreset.KAI_GEN_GOTHIC_TW_S2T,
                context.getString(R.string.font_preset_kai_gen_gothic_tw_s2t),
            ),
        )
    }

    fun buildTabletUiModeOptions(): List<SettingsChoiceOption<TabletUiMode>> {
        return listOf(
            SettingsChoiceOption(TabletUiMode.DISABLED, context.getString(R.string.tablet_ui_mode_disabled)),
            SettingsChoiceOption(TabletUiMode.RELAXED, context.getString(R.string.tablet_ui_mode_relaxed)),
            SettingsChoiceOption(TabletUiMode.STRICT, context.getString(R.string.tablet_ui_mode_strict)),
        )
    }

    fun buildPresentationModeOptions(): List<SettingsChoiceOption<UiPresentationMode>> {
        return listOf(
            SettingsChoiceOption(
                UiPresentationMode.AUTO,
                context.getString(R.string.presentation_mode_auto),
            ),
            SettingsChoiceOption(
                UiPresentationMode.STANDARD,
                context.getString(R.string.presentation_mode_standard),
            ),
            SettingsChoiceOption(
                UiPresentationMode.TV,
                context.getString(R.string.presentation_mode_tv),
            ),
        )
    }

    fun buildTabletListPreviewModeOptions(): List<SettingsChoiceOption<TabletListPreviewMode>> {
        return listOf(
            SettingsChoiceOption(
                TabletListPreviewMode.OFF,
                context.getString(R.string.pref_tablet_list_preview_off),
            ),
            SettingsChoiceOption(
                TabletListPreviewMode.SIDE_PANE,
                context.getString(R.string.pref_tablet_list_preview_side_pane),
            ),
            SettingsChoiceOption(
                TabletListPreviewMode.FLOATING,
                context.getString(R.string.pref_tablet_list_preview_floating),
            ),
        )
    }

    fun buildTabletPreviewCardStyleOptions(): List<SettingsChoiceOption<TabletPreviewCardStyle>> {
        return listOf(
            SettingsChoiceOption(
                TabletPreviewCardStyle.CLASSIC,
                context.getString(R.string.pref_tablet_preview_style_classic),
            ),
            SettingsChoiceOption(
                TabletPreviewCardStyle.APPLE_BOOKS,
                context.getString(R.string.pref_tablet_preview_style_apple_books),
            ),
            SettingsChoiceOption(
                TabletPreviewCardStyle.APPLE_TV,
                context.getString(R.string.pref_tablet_preview_style_apple_tv),
            ),
            SettingsChoiceOption(
                TabletPreviewCardStyle.APPLE_MUSIC,
                context.getString(R.string.pref_tablet_preview_style_apple_music),
            ),
        )
    }

    fun buildLocaleOptions(): List<SettingsChoiceOption<String>> {
        val locales = context.getLocalesConfig()
            .toList()
            .sortedWithSafe(LocaleComparator())
        return buildList {
            add(SettingsChoiceOption("", context.getString(R.string.follow_system)))
            locales.forEach { locale ->
                add(
                    SettingsChoiceOption(
                        value = locale.toLanguageTag(),
                        label = locale.getDisplayName(locale).toTitleCase(locale),
                    ),
                )
            }
        }
    }

    fun buildLoadingCircleStyleOptions(): List<SettingsChoiceOption<AppSettings.LoadingCircleStyle>> {
        val labels = context.resources.getStringArray(R.array.loading_circle_styles)
        return AppSettings.LoadingCircleStyle.entries.mapIndexed { index, value ->
            SettingsChoiceOption(value = value, label = labels[index])
        }
    }

    fun buildPopupRadiusOptions(): List<SettingsChoiceOption<Int>> {
        val labels = context.resources.getStringArray(R.array.popup_radius)
        val values = context.resources.getStringArray(R.array.values_popup_radius).map { it.toInt() }
        return labels.zip(values).map { (label, value) -> SettingsChoiceOption(value, label) }
    }

    fun buildListModeOptions(): List<SettingsChoiceOption<ListMode>> {
        val labels = context.resources.getStringArray(R.array.list_modes)
        return ListMode.entries.mapIndexed { index, value ->
            SettingsChoiceOption(value = value, label = labels[index])
        }
    }

    fun buildStartupPageOptions(items: List<NavItem>): List<SettingsChoiceOption<String>> = buildList {
        add(SettingsChoiceOption(AppSettings.STARTUP_PAGE_RESTORE, context.getString(R.string.startup_page_restore)))
        items.forEach { add(SettingsChoiceOption(it.name, context.getString(it.title))) }
    }

    fun buildNavIndicatorStyleOptions(): List<SettingsChoiceOption<NavIndicatorStyle>> {
        return NavIndicatorStyle.entries.map { style ->
            SettingsChoiceOption(value = style, label = context.getString(style.titleResId))
        }
    }

    fun buildHomeHeroModeOptions(): List<SettingsChoiceOption<HomeHeroMode>> {
        val labels = context.resources.getStringArray(R.array.home_hero_modes)
        return HomeHeroMode.entries.mapIndexed { index, value ->
            SettingsChoiceOption(value = value, label = labels[index])
        }
    }

    fun buildHomeHeroBackgroundOptions(): List<SettingsChoiceOption<HomeHeroBackground>> {
        val labels = context.resources.getStringArray(R.array.home_hero_backgrounds)
        return HomeHeroBackground.entries.mapIndexed { index, value ->
            SettingsChoiceOption(value = value, label = labels[index])
        }
    }

    fun buildHomeHeroContentLayoutOptions(): List<SettingsChoiceOption<HomeHeroContentLayout>> {
        val labels = context.resources.getStringArray(R.array.home_hero_content_layouts)
        return HomeHeroContentLayout.entries.mapIndexed { index, value ->
            SettingsChoiceOption(value = value, label = labels[index])
        }
    }

    fun buildProgressIndicatorModeOptions(): List<SettingsChoiceOption<ProgressIndicatorMode>> {
        val labels = context.resources.getStringArray(R.array.progress_indicators)
        return ProgressIndicatorMode.entries.mapIndexed { index, value ->
            SettingsChoiceOption(value = value, label = labels[index])
        }
    }

    fun buildCardProgressStyleOptions(): List<SettingsChoiceOption<CardProgressStyle>> {
        return CardProgressStyle.entries.map { style ->
            val labelRes = when (style) {
                CardProgressStyle.BOTTOM_BAR -> R.string.card_progress_style_bottom_bar
                CardProgressStyle.CIRCULAR_BADGE -> R.string.card_progress_style_circular_badge
            }
            SettingsChoiceOption(value = style, label = context.getString(labelRes))
        }
    }

    fun buildTopBarStyleOptions(): List<SettingsChoiceOption<TopBarStyle>> {
        return TopBarStyle.entries.map { style ->
            val labelRes = when (style) {
                TopBarStyle.EXPANDED_SEARCH -> R.string.top_bar_style_expanded_search
                TopBarStyle.COMPACT -> R.string.top_bar_style_compact
            }
            SettingsChoiceOption(value = style, label = context.getString(labelRes))
        }
    }

    fun buildFavoritesTabsPositionOptions(): List<SettingsChoiceOption<FavoritesTabsPosition>> {
        return FavoritesTabsPosition.entries.map { position ->
            val labelRes = when (position) {
                FavoritesTabsPosition.BOTTOM_RAIL -> R.string.favorites_tabs_position_bottom_rail
                FavoritesTabsPosition.TITLE_DROPDOWN -> R.string.favorites_tabs_position_title_dropdown
                FavoritesTabsPosition.INLINE_RAIL -> R.string.favorites_tabs_position_inline_rail
            }
            SettingsChoiceOption(value = position, label = context.getString(labelRes))
        }
    }

    /** Every card badge; where each one sits is fixed by its kind, so the user only picks which show. */
    fun buildCardBadgeOptions(): List<SettingsChoiceOption<String>> {
        val labels = context.resources.getStringArray(R.array.badge_options)
        val values = context.resources.getStringArray(R.array.values_badge_options)
        return labels.zip(values).map { (label, value) -> SettingsChoiceOption(value, label) } +
            SettingsChoiceOption("nsfw", context.getString(R.string.badge_nsfw))
    }

    fun buildMangaListBadgeOptions(): List<SettingsChoiceOption<String>> {
        val labels = context.resources.getStringArray(R.array.list_badges)
        val values = context.resources.getStringArray(R.array.values_list_badges)
        return labels.zip(values).map { (label, value) -> SettingsChoiceOption(value, label) }
    }

    fun buildDetailsTabOptions(): List<SettingsChoiceOption<Int>> {
        val labels = context.resources.getStringArray(R.array.details_tabs)
        val values = context.resources.getStringArray(R.array.details_tabs_values).map { it.toInt() }
        return labels.zip(values).map { (label, value) -> SettingsChoiceOption(value, label) }
    }

    fun buildSearchSuggestionTypeOptions(): List<SettingsChoiceOption<SearchSuggestionType>> {
        return SearchSuggestionType.entries.map {
            SettingsChoiceOption(
                value = it,
                label = context.getString(it.titleResId),
            )
        }
    }

    fun buildLanguagePresetOptions(
        presets: List<SourcePreset>,
        selectedValue: String? = null,
    ): List<SettingsChoiceOption<String>> {
        return buildList {
            add(SettingsChoiceOption("all", context.getString(R.string.all)))
            presets.forEach { preset ->
                add(SettingsChoiceOption(preset.id.toString(), preset.title))
            }
            if (selectedValue != null && selectedValue != "all" && none { it.value == selectedValue }) {
                add(SettingsChoiceOption(selectedValue, context.getString(R.string.loading_)))
            }
        }
    }

    fun buildContentTypeOptions(): List<SettingsChoiceOption<String>> {
        return BrowseGroupTab.getAllTabs().map {
            SettingsChoiceOption(
                value = it.id,
                label = context.getString(it.titleRes),
            )
        }
    }

    fun buildSourceTagOptions(): List<SettingsChoiceOption<String>> {
        return buildList {
            SourceTag.quickFilterEntries.forEach { tag ->
                add(
                    SettingsChoiceOption(
                        value = tag.name,
                        label = context.getString(tag.titleRes),
                    ),
                )
            }
        }
    }

    fun parseHiddenSourceTagSelection(raw: String?): Set<String> {
        if (raw.isNullOrBlank() || raw == "all") {
            return emptySet()
        }
        return SourceTag
            .sanitizeQuickFilterSelection(
                raw.split(',')
                    .mapNotNull { item ->
                        val trimmed = item.trim()
                        when {
                            trimmed.isEmpty() || trimmed == "all" -> null
                            else -> SourceTag.entries.firstOrNull { it.name == trimmed || it.id == trimmed }
                        }
                    }
                    .toSet(),
            )
            .mapTo(linkedSetOf()) { it.name }
    }

    fun buildScreenshotsPolicyOptions(): List<SettingsChoiceOption<ScreenshotsPolicy>> {
        val labels = context.resources.getStringArray(R.array.screenshots_policy)
        return ScreenshotsPolicy.entries.mapIndexed { index, value ->
            SettingsChoiceOption(value = value, label = labels[index])
        }
    }
}
