package org.skepsun.kototoro.desktop.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import org.skepsun.kototoro.core.prefs.ReaderMode
import org.skepsun.kototoro.desktop.runtime.DesktopUpscaleModel
import org.skepsun.kototoro.reader.domain.ReaderColorFilter
import org.skepsun.kototoro.reader.ui.colorfilter.ReaderColorCorrectionLabels
import org.skepsun.kototoro.reader.ui.compose.ComposeReaderOptionsCallbacks
import org.skepsun.kototoro.reader.ui.compose.ComposeReaderOptionsState
import org.skepsun.kototoro.reader.ui.compose.ReaderDestinationActionItem
import org.skepsun.kototoro.reader.ui.compose.ReaderDestinationOptionsSheet
import org.skepsun.kototoro.reader.ui.compose.ReaderDestinationSheetStrings
import org.skepsun.kototoro.reader.ui.compose.ReaderOptionsFeatures
import org.skepsun.kototoro.reader.ui.compose.ReaderOptionsStrings
import org.skepsun.kototoro.reader.ui.compose.ReaderOptionsTab
import org.skepsun.kototoro.reader.ui.compose.design.ReaderPanelIcons
import org.skepsun.kototoro.reader.ui.compose.design.readerChapterPanelSubtitleText
import org.skepsun.kototoro.reader.ui.compose.panel.ReaderPanelSurfaceMode
import org.skepsun.kototoro.reader.ui.compose.rememberMangaReaderPanelColors

private const val COLOR_SAVE_DELAY_MS = 250L

/** Android's reader options the Windows engine supports; the rest of the panel's rows are hidden. */
internal val DesktopReaderOptionsFeatures = ReaderOptionsFeatures(
    modes = listOf(
        ReaderMode.STANDARD,
        ReaderMode.REVERSED,
        ReaderMode.VERTICAL,
        ReaderMode.WEBTOON,
        ReaderMode.CONTINUOUS_HORIZONTAL,
    ),
    doublePageFoldable = false,
    splitPages = false,
    chapterTitleAtBottom = true,
    sceneRenderers = false,
    // The Windows image pipeline keeps no page bitmap cache, but it does keep pages loaded around the viewport.
    optimization = false,
    preloadReduction = true,
    // Colour correction applies to every work and is saved as it changes.
    saveColorFilter = false,
    saveColorFilterForManga = false,
)

/**
 * Shared manga reader destination sheet (`ReaderDestinationOptionsSheet` in `core-ui`) over the desktop reader.
 * Settings Android keeps elsewhere — super-resolution models, reader actions, auto-scroll speed — open from the
 * sheet's trailing settings button, as Android's opens the reader settings.
 */
@Composable
internal fun DesktopReaderOptionsPanel(
    controller: DesktopController,
    state: DesktopAppState,
    fullscreen: Boolean,
    onToggleFullscreen: (() -> Unit)?,
    autoScroll: DesktopReaderAutoScroll,
    onDismiss: () -> Unit,
    onOpenChapters: () -> Unit,
    onOpenSettings: () -> Unit,
    translationOptions: (@Composable () -> Unit)? = null,
) {
    val settings = state.readerSettings
    val strings = remember { desktopReaderOptionsStrings() }
    val destinationStrings = remember { desktopReaderDestinationSheetStrings() }
    val features = remember(onToggleFullscreen) {
        DesktopReaderOptionsFeatures.copy(fullscreen = onToggleFullscreen != null)
    }
    // Sliders report every step; colour edits show at once and are saved once they settle.
    var colorDraft by remember { mutableStateOf<DesktopReaderColorFilter?>(null) }
    LaunchedEffect(colorDraft) {
        val draft = colorDraft ?: return@LaunchedEffect
        delay(COLOR_SAVE_DELAY_MS)
        controller.readerSettings(controller.state.value.readerSettings.copy(colorFilter = draft)).join()
        colorDraft = null
    }
    val isBookmarked = state.chapter != null && state.bookmarks.any { bookmark ->
        bookmark.chapterId == state.chapter.id && bookmark.page == state.pageIndex
    }
    val options = settings.copy(colorFilter = colorDraft ?: settings.colorFilter)
        .toOptionsState(fullscreen = fullscreen, isBookmarked = isBookmarked)
    fun update(next: DesktopReaderSettings) = controller.readerSettings(next)
    val callbacks = ComposeReaderOptionsCallbacks(
        onDismiss = onDismiss,
        onModeChanged = { update(settings.withReaderMode(it)) },
        onContinuousHorizontalReversedChanged = { update(settings.copy(continuousHorizontalReversed = it)) },
        onAnimationChanged = { update(settings.copy(animation = it)) },
        onZoomModeChanged = { update(settings.copy(fitMode = it)) },
        onPanBeforePageTurnChanged = { update(settings.copy(panBeforePageTurn = it)) },
        onDoublePageChanged = { update(settings.copy(mode = if (it) DesktopReaderMode.DOUBLE else DesktopReaderMode.SINGLE)) },
        onSmartZoomChanged = { update(settings.copy(smartZoom = it)) },
        onDoublePageCoverChanged = { update(settings.copy(doublePageCover = it)) },
        onFullscreenChanged = { if (it != fullscreen) onToggleFullscreen?.invoke() },
        onPageNumbersChanged = { update(settings.copy(pageNumbers = it)) },
        onChapterTitleAtBottomChanged = { update(settings.copy(chapterTitleAtBottom = it)) },
        onHideMenuBlurChanged = { update(settings.copy(hideMenuBlur = it)) },
        onPreloadReductionChanged = { update(settings.copy(reducePagePreloading = it)) },
        onCropPagesChanged = {
            update(if (settings.mode.isContinuous) settings.copy(cropContinuous = it) else settings.copy(cropPaged = it))
        },
        onSuperResolutionChanged = { enabled ->
            update(settings.copy(upscale = settings.upscale.copy(
                model = if (enabled) settings.upscale.model ?: DesktopUpscaleModel.entries.first() else null,
            )))
        },
        onBackgroundChanged = { update(settings.copy(background = DesktopReaderBackground.valueOf(it.name))) },
        onColorFilterChanged = { colorDraft = it.toDesktop() },
        onOpenSettings = onOpenSettings,
    )
    fun dismissAndRun(action: () -> Unit): () -> Unit = {
        onDismiss()
        action()
    }
    val pageSubtitle = remember(state.chapter, state.pageIndex, state.pages.size) {
        readerChapterPanelSubtitleText(
            listOf(
                state.chapter?.let(::desktopChapterTitle),
                if (state.pages.isNotEmpty()) "${state.pageIndex + 1}/${state.pages.size}" else null,
            ),
        )
    }

    ReaderDestinationOptionsSheet(
        state = options,
        callbacks = callbacks,
        strings = strings,
        destinationStrings = destinationStrings,
        features = features,
        colors = rememberMangaReaderPanelColors(settings.background.toShared()),
        surfaceMode = ReaderPanelSurfaceMode.Opaque,
        title = state.content?.title.orEmpty(),
        subtitle = pageSubtitle,
        primaryPageActions = {
            listOf(
                ReaderDestinationActionItem(
                    icon = if (isBookmarked) ReaderPanelIcons.BookmarkAdded else ReaderPanelIcons.Bookmark,
                    label = AndroidStrings[if (isBookmarked) "bookmark_remove" else "bookmark_add"],
                    active = isBookmarked,
                    testTag = "reader-page-action-bookmark",
                    onClick = dismissAndRun { controller.toggleBookmark() },
                ),
                ReaderDestinationActionItem(
                    icon = ReaderPanelIcons.Grid,
                    label = AndroidStrings["chapters_and_pages"],
                    testTag = "reader-page-action-chapters",
                    onClick = dismissAndRun(onOpenChapters),
                ),
                ReaderDestinationActionItem(
                    icon = ReaderPanelIcons.Timer,
                    label = AndroidStrings["automatic_scroll"],
                    active = autoScroll.active,
                    testTag = "reader-page-action-autoscroll",
                    onClick = dismissAndRun { autoScroll.active = !autoScroll.active },
                ),
            )
        },
        secondaryActions = { navigator ->
            listOf(
                ReaderDestinationActionItem(
                    icon = ReaderPanelIcons.Settings,
                    label = AndroidStrings["display_options"],
                    testTag = "reader-page-action-display",
                    onClick = navigator::openDisplay,
                ),
            )
        },
        extraSettingsTabs = listOfNotNull(
            translationOptions?.let {
                ReaderOptionsTab(AndroidStrings["novel_reader_translation_section"], content = it)
            },
        ),
        // A desktop window is a landscape tablet: the sheet opens expanded without requiring a drag.
        openExpanded = true,
    )
}

/** The desktop settings as Android's panel state. */
internal fun DesktopReaderSettings.toOptionsState(
    fullscreen: Boolean,
    isBookmarked: Boolean = false,
) = ComposeReaderOptionsState(
    visible = true,
    mode = readerMode,
    animation = animation,
    zoomMode = fitMode,
    panBeforePageTurn = panBeforePageTurn,
    doublePage = mode == DesktopReaderMode.DOUBLE,
    smartZoom = smartZoom,
    doublePageCover = doublePageCover,
    fullscreen = fullscreen,
    pageNumbers = pageNumbers,
    chapterTitleAtBottom = chapterTitleAtBottom,
    hideMenuBlur = hideMenuBlur,
    continuousHorizontalReversed = continuousHorizontalReversed,
    preloadReduction = reducePagePreloading,
    cropPages = cropActive,
    superResolution = upscale.model != null,
    colorFilter = colorFilter.toShared(),
    isBookmarked = isBookmarked,
    background = background.toShared(),
)

/** Android's reading mode of the desktop settings: the two continuous modes are the webtoon and the horizontal strip. */
internal val DesktopReaderSettings.readerMode: ReaderMode get() = when (mode) {
    DesktopReaderMode.CONTINUOUS_HORIZONTAL -> ReaderMode.CONTINUOUS_HORIZONTAL
    DesktopReaderMode.CONTINUOUS -> ReaderMode.WEBTOON
    else -> if (vertical) ReaderMode.VERTICAL else if (rightToLeft) ReaderMode.REVERSED else ReaderMode.STANDARD
}

internal fun DesktopReaderSettings.withReaderMode(target: ReaderMode): DesktopReaderSettings {
    val paged = if (mode.isContinuous) DesktopReaderMode.SINGLE else mode
    return when (target) {
        ReaderMode.STANDARD -> copy(mode = paged, rightToLeft = false, vertical = false)
        ReaderMode.REVERSED -> copy(mode = paged, rightToLeft = true, vertical = false)
        ReaderMode.VERTICAL -> copy(mode = paged, rightToLeft = false, vertical = true)
        ReaderMode.WEBTOON -> copy(mode = DesktopReaderMode.CONTINUOUS)
        ReaderMode.CONTINUOUS_HORIZONTAL -> copy(mode = DesktopReaderMode.CONTINUOUS_HORIZONTAL)
    }
}

internal fun DesktopReaderColorFilter.toShared(): ReaderColorFilter? =
    ReaderColorFilter(brightness, contrast, inverted, grayscale, book).takeUnless { it.isEmpty }

internal fun ReaderColorFilter?.toDesktop(): DesktopReaderColorFilter = this?.let {
    DesktopReaderColorFilter(it.brightness, it.contrast, it.isInverted, it.isGrayscale, it.isBookBackground)
} ?: DesktopReaderColorFilter()

internal fun DesktopReaderBackground.toShared() = org.skepsun.kototoro.core.prefs.ReaderBackground.valueOf(name)

internal fun desktopReaderDestinationSheetStrings() = ReaderDestinationSheetStrings(
    tabPage = AndroidStrings["reader_more_tab_page"],
    tabNavigate = AndroidStrings["reader_menu_tab_navigate"],
    tabNavigateA11y = AndroidStrings["reader_menu_tab_navigate_a11y"],
    tabOptions = AndroidStrings["options"],
    moreSettingsDescription = AndroidStrings["reader_settings"],
    sectionPageActions = AndroidStrings["reader_menu_section_page_actions"],
    sectionReading = AndroidStrings["reader_more_tab_reading"],
    sectionChapterActions = AndroidStrings["reader_menu_section_chapter_actions"],
    scopeNote = AndroidStrings["reader_options_scope_note"],
)

/** Android's text for the shared reader options. */
internal fun desktopReaderOptionsStrings() = ReaderOptionsStrings(
    modeStandard = AndroidStrings["standard"],
    modeRightToLeft = AndroidStrings["right_to_left"],
    modeVertical = AndroidStrings["vertical"],
    modeWebtoon = AndroidStrings["webtoon"],
    modeContinuousHorizontal = AndroidStrings["continuous_horizontal"],
    tabLayout = AndroidStrings["reader_more_tab_layout"],
    tabDisplay = AndroidStrings["reader_more_tab_display"],
    settings = AndroidStrings["settings"],
    continuousHorizontalReversed = AndroidStrings["continuous_horizontal_reversed"],
    pagesAnimation = AndroidStrings["pages_animation"],
    animations = AndroidStrings.array("reader_animation"),
    scaleMode = AndroidStrings["scale_mode"],
    zoomModes = AndroidStrings.array("zoom_modes"),
    panBeforePageTurn = AndroidStrings["reader_pan_before_page_turn"],
    sectionTwoPages = AndroidStrings["reader_panel_section_two_pages"],
    doublePageLandscape = AndroidStrings["double_page_landscape"],
    doublePageFoldable = AndroidStrings["double_page_foldable"],
    smartZoom = AndroidStrings["reader_smart_zoom"],
    smartZoomHint = AndroidStrings["reader_smart_zoom_model_hint"],
    doublePageCoverPage = AndroidStrings["double_page_cover_page"],
    cropPages = AndroidStrings["crop_pages"],
    splitDoublePages = AndroidStrings["split_double_pages"],
    fullscreenMode = AndroidStrings["fullscreen_mode"],
    showPagesNumbers = AndroidStrings["show_pages_numbers"],
    chapterTitleAtBottom = AndroidStrings["reader_chapter_title_at_bottom"],
    hideMenuBlur = AndroidStrings["reader_hide_menu_blur"],
    sectionRenderer = AndroidStrings["reader_panel_section_renderer"],
    sceneRendererWebtoon = AndroidStrings["reader_scene_renderer_webtoon"],
    sceneRendererPaged = AndroidStrings["reader_scene_renderer_paged"],
    sectionPerformance = AndroidStrings["reader_panel_section_performance"],
    optimize = AndroidStrings["reader_optimize"],
    reducePagePreloading = AndroidStrings["reader_reduce_page_preloading"],
    background = AndroidStrings["background"],
    backgrounds = AndroidStrings.array("reader_backgrounds"),
    save = AndroidStrings["save"],
    globally = AndroidStrings["globally"],
    thisManga = AndroidStrings["this_manga"],
    superResolution = AndroidStrings["reader_super_resolution"],
    imageServer = AndroidStrings["image_server"],
    automatic = AndroidStrings["automatic"],
    colorCorrection = ReaderColorCorrectionLabels(
        title = AndroidStrings["color_correction"],
        reset = AndroidStrings["reset"],
        invert = AndroidStrings["invert_colors"],
        grayscale = AndroidStrings["grayscale"],
        brightness = AndroidStrings["brightness"],
        contrast = AndroidStrings["contrast"],
        bookEffect = AndroidStrings["book_effect"],
    ),
    scopeThisTitle = AndroidStrings["reader_scope_this_title"],
    scopeDefault = AndroidStrings["reader_scope_default"],
)
