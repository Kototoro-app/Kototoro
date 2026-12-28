package org.skepsun.kototoro.reader.ui.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.ReaderMode
import org.skepsun.kototoro.core.prefs.ReaderOcrMode
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.edition.LocalUiEditionPolicy
import org.skepsun.kototoro.details.ui.compose.DETAILS_TAB_BOOKMARKS
import org.skepsun.kototoro.details.ui.compose.DETAILS_TAB_CHAPTERS
import org.skepsun.kototoro.details.ui.compose.DETAILS_TAB_PAGES
import org.skepsun.kototoro.details.ui.pager.chapters.compose.ChapterSelectionBar
import org.skepsun.kototoro.details.ui.pager.chapters.compose.ChapterSelectionUiState
import org.skepsun.kototoro.reader.image.ReaderScalingConfig
import org.skepsun.kototoro.reader.ui.colorfilter.ReaderImageComparisonPreview
import org.skepsun.kototoro.reader.ui.colorfilter.rememberReaderColorCorrectionLabels
import org.skepsun.kototoro.reader.ui.config.resolveSceneReaderEnabled
import org.skepsun.kototoro.reader.ui.compose.design.ReaderChapterPanelHeader
import org.skepsun.kototoro.reader.ui.compose.design.ReaderChoiceChips
import org.skepsun.kototoro.reader.ui.compose.design.ReaderOptionDivider
import org.skepsun.kototoro.reader.ui.compose.design.ReaderOptionGroup
import org.skepsun.kototoro.reader.ui.compose.design.ReaderOptionSection
import org.skepsun.kototoro.reader.ui.compose.design.ReaderOptionSwitchRow
import org.skepsun.kototoro.reader.ui.compose.design.ReaderOptionValueRow
import org.skepsun.kototoro.reader.ui.compose.design.ReaderPanelIcons
import org.skepsun.kototoro.reader.ui.compose.design.ReaderPanelTabBar
import org.skepsun.kototoro.reader.ui.compose.design.currentReaderPanelColors
import org.skepsun.kototoro.reader.ui.compose.design.forEInk
import org.skepsun.kototoro.reader.ui.compose.design.mangaReaderPanelColors
import org.skepsun.kototoro.reader.ui.compose.design.readerChapterPanelSubtitle
import org.skepsun.kototoro.reader.ui.compose.panel.rememberReaderPanelSurfaceMode

// The destination sheet structure, Page / Options content, layout / display pages and action cards
// live in core-ui (`ReaderDestinationOptionsSheet.kt` / `ComposeReaderOptions.kt`) and are shared
// with desktop; Android supplies its chapters directory, translation tab, preview and resources.

private val NavigateTabs = listOf(
    DETAILS_TAB_CHAPTERS to R.string.chapters,
    DETAILS_TAB_PAGES to R.string.pages,
    DETAILS_TAB_BOOKMARKS to R.string.bookmarks,
)

@Composable
internal fun ComposeReaderOptionsPanel(
    state: ComposeReaderOptionsState,
    callbacks: ComposeReaderOptionsCallbacks,
    title: String = "",
    subtitle: String = "",
    infoBarText: String = "",
    infoBarProgressText: String = "",
    isBookmarked: Boolean = state.isBookmarked,
    translationAvailable: Boolean,
    translationActive: Boolean,
    eInkMode: Boolean,
    isDoublePage: Boolean = false,
    chapterPanelTabId: Int = DETAILS_TAB_CHAPTERS,
    chapterPanelState: ReaderChapterPanelUiState = ReaderChapterPanelUiState(),
    chapterPanelCallbacks: ReaderChapterPanelCallbacks = ReaderChapterPanelCallbacks(),
    chaptersPanelContent: @Composable (
        Int,
        ReaderChapterPanelUiState,
        (ChapterSelectionUiState?) -> Unit,
        Modifier,
    ) -> Unit = { _, _, _, _ -> },
    translationTaskPanelContent: @Composable () -> Unit = {},
    onDestinationChanged: (ReaderMenuDestination) -> Unit = {},
    onSettingsTabChanged: (ReaderSettingsTab) -> Unit = {},
    onCropSave: (() -> Unit)? = null,
    isPureAutoModeSelected: Boolean? = null,
    onPureAutoModeSelectedChanged: ((Boolean) -> Unit)? = null,
) {
    if (!state.visible) return
    if (LocalUiEditionPolicy.current.simplifiedFourControlReader) {
        val context = LocalContext.current
        val defaultMode = remember(context) { AppSettings(context.applicationContext).defaultReaderMode }
        var localAutoMode by remember { mutableStateOf(true) }
        val effectiveAutoMode = isPureAutoModeSelected ?: localAutoMode
        val setAutoMode: (Boolean) -> Unit = { selected ->
            localAutoMode = selected
            onPureAutoModeSelectedChanged?.invoke(selected)
        }
        PureReaderModeModalSheet(
            visible = state.visible,
            currentMode = state.mode,
            selectedChoice = resolvePureReaderModeChoice(
                currentMode = state.mode,
                isAutoModeSelected = effectiveAutoMode,
            ),
            doublePageEnabled = isPureDoublePageEnabled(
                landscapeEnabled = state.doublePage,
                foldableEnabled = state.doublePageFoldable,
            ),
            eInkMode = eInkMode,
            onSelectChoice = { choice ->
                when (choice) {
                    PureReaderModeChoice.AUTO -> {
                        setAutoMode(true)
                        callbacks.onModeChanged(
                            resolvePureReaderAutoTargetMode(
                                currentMode = state.mode,
                                defaultMode = defaultMode,
                            ),
                        )
                    }
                    PureReaderModeChoice.WEBTOON -> {
                        setAutoMode(false)
                        callbacks.onModeChanged(ReaderMode.WEBTOON)
                    }
                    PureReaderModeChoice.RTL -> {
                        setAutoMode(false)
                        callbacks.onModeChanged(ReaderMode.REVERSED)
                    }
                    PureReaderModeChoice.LTR -> {
                        setAutoMode(false)
                        callbacks.onModeChanged(ReaderMode.STANDARD)
                    }
                }
            },
            onDoublePageChanged = { enabled ->
                callbacks.onDoublePageChanged(enabled)
                callbacks.onDoublePageFoldableChanged(enabled)
            },
            onDismiss = callbacks.onDismiss,
        )
        return
    }
    val colors = mangaReaderPanelColors(state.background, isSystemInDarkTheme(), MaterialTheme.colorScheme)
    val strings = rememberReaderOptionsStrings()
    val destinationStrings = rememberReaderDestinationSheetStrings()
    val isTv = LocalUiPresentationConfig.current.isTv
    var chapterSelectionState by remember { mutableStateOf<ChapterSelectionUiState?>(null) }
    val headerSubtitle = remember(subtitle, infoBarText, infoBarProgressText) {
        readerChapterPanelSubtitle(listOf(subtitle, infoBarText, infoBarProgressText))
    }

    fun dismissAndRun(action: () -> Unit): () -> Unit = {
        callbacks.onDismiss()
        action()
    }

    val bookmarkLabel = stringResource(if (isBookmarked) R.string.bookmark_remove else R.string.bookmark_add)
    val savePageLabel = stringResource(R.string.save_page)
    val cropNoteLabel = stringResource(R.string.crop_and_annotate)
    val cropSaveLabel = stringResource(R.string.crop_and_save_page)
    val chaptersAndPagesLabel = stringResource(R.string.chapters_and_pages)
    val downloadChapterLabel = stringResource(R.string.reader_menu_download_chapter)
    val openBrowserLabel = stringResource(R.string.reader_menu_open_chapter_browser)
    val autoScrollLabel = stringResource(R.string.automatic_scroll)
    val rotateScreenLabel = stringResource(R.string.rotate_screen)
    val translationActionLabel = stringResource(R.string.reader_translation_action)
    val displayOptionsLabel = stringResource(R.string.display_options)
    val translationTabLabel = stringResource(R.string.reader_more_tab_translation)

    val sceneScalingActive = (!isDoublePage && state.mode == ReaderMode.CONTINUOUS_HORIZONTAL) ||
        resolveSceneReaderEnabled(
            mode = state.mode,
            isDoublePage = isDoublePage,
            webtoonSceneReader = state.webtoonSceneReader,
            pagedSceneReader = state.pagedSceneReader,
        )
    val optionsFeatures = remember(sceneScalingActive) {
        ReaderOptionsFeatures(
            pageNumbers = false,
            chaptersReversed = true,
            imageScaling = sceneScalingActive,
        )
    }

    ReaderDestinationOptionsSheet(
        state = state,
        callbacks = callbacks,
        strings = strings,
        destinationStrings = destinationStrings,
        features = optionsFeatures,
        colors = if (eInkMode) colors.forEInk() else colors,
        surfaceMode = rememberReaderPanelSurfaceMode(eInkMode),
        title = title,
        subtitle = headerSubtitle,
        primaryPageActions = {
            buildList {
                add(
                    ReaderDestinationActionItem(
                        icon = if (isBookmarked) ReaderPanelIcons.BookmarkAdded else ReaderPanelIcons.Bookmark,
                        label = bookmarkLabel,
                        active = isBookmarked,
                        testTag = "reader-page-action-bookmark",
                        onClick = dismissAndRun(callbacks.onBookmark),
                    ),
                )
                add(
                    ReaderDestinationActionItem(
                        icon = ReaderPanelIcons.Save,
                        label = savePageLabel,
                        testTag = "reader-page-action-save",
                        onClick = dismissAndRun(callbacks.onSavePage),
                    ),
                )
                if (onCropSave != null) {
                    add(
                        ReaderDestinationActionItem(
                            icon = ReaderPanelIcons.Crop,
                            label = cropSaveLabel,
                            testTag = "reader-page-action-crop-save",
                            onClick = dismissAndRun(onCropSave),
                        ),
                    )
                }
                add(
                    ReaderDestinationActionItem(
                        icon = ReaderPanelIcons.Crop,
                        label = cropNoteLabel,
                        testTag = "reader-page-action-crop",
                        onClick = dismissAndRun(callbacks.onCropNote),
                    ),
                )
            }
        },
        secondaryActions = { navigator ->
            buildList {
                add(
                    ReaderDestinationActionItem(
                        icon = ReaderPanelIcons.Grid,
                        label = chaptersAndPagesLabel,
                        onClick = navigator::openNavigate,
                    ),
                )
                if (state.canDownloadChapter) {
                    add(
                        ReaderDestinationActionItem(
                            icon = ReaderPanelIcons.Download,
                            label = downloadChapterLabel,
                            onClick = dismissAndRun(callbacks.onDownload),
                        ),
                    )
                }
                add(
                    ReaderDestinationActionItem(
                        icon = ReaderPanelIcons.Web,
                        label = openBrowserLabel,
                        onClick = dismissAndRun(callbacks.onOpenBrowser),
                    ),
                )
                add(
                    ReaderDestinationActionItem(
                        icon = ReaderPanelIcons.Timer,
                        label = autoScrollLabel,
                        onClick = dismissAndRun(callbacks.onAutoScroll),
                    ),
                )
                if (!isTv) {
                    add(
                        ReaderDestinationActionItem(
                            icon = ReaderPanelIcons.ScreenRotation,
                            label = rotateScreenLabel,
                            onClick = dismissAndRun(callbacks.onRotate),
                        ),
                    )
                }
                if (translationAvailable) {
                    add(
                        ReaderDestinationActionItem(
                            icon = ReaderPanelIcons.Translate,
                            label = translationActionLabel,
                            active = translationActive,
                            onClick = dismissAndRun(callbacks.onTranslation),
                        ),
                    )
                }
                add(
                    ReaderDestinationActionItem(
                        icon = ReaderPanelIcons.Settings,
                        label = displayOptionsLabel,
                        onClick = navigator::openDisplay,
                    ),
                )
            }
        },
        pageInfoContent = state.pageResolution?.let { resolution ->
            {
                ReaderPageResolutionCard(
                    info = resolution,
                    strings = strings,
                )
            }
        },
        navigateContent = { dragModifier ->
            ReaderNavigateDestinationContent(
                title = title,
                subtitle = headerSubtitle,
                chapterPanelTabId = chapterPanelTabId,
                chapterPanelState = chapterPanelState,
                chapterPanelCallbacks = chapterPanelCallbacks,
                chapterSelectionState = chapterSelectionState,
                onChapterSelectionStateChange = { chapterSelectionState = it },
                chaptersPanelContent = chaptersPanelContent,
                dragModifier = dragModifier,
            )
        },
        displayPreview = {
            val origSize = state.pageResolution?.let { res ->
                val w = res.originalWidthPx
                val h = res.originalHeightPx
                if (w != null && h != null && w > 0 && h > 0) {
                    androidx.compose.ui.unit.IntSize(w, h)
                } else {
                    null
                }
            }
            ReaderImageComparisonPreview(
                originalPreviewModel = state.appearancePreviewOriginalUri,
                processedPreviewModel = state.appearancePreviewProcessedUri,
                colorFilter = state.colorFilter,
                isLoading = state.appearancePreviewLoading,
                comparisonMode = state.comparisonMode,
                onComparisonModeChanged = callbacks.onComparisonModeChanged,
                scalingConfig = ReaderScalingConfig(
                    upsampling = state.upsamplingMode,
                    downsampling = state.downsamplingMode,
                ),
                authoritativeSourceSize = origSize,
                modifier = Modifier.padding(10.dp),
            )
        },
        extraSettingsTabs = listOf(
            ReaderOptionsTab(translationTabLabel) {
                ReaderTranslationOptionsPage(state, callbacks, translationTaskPanelContent)
            },
        ),
        onBackOverride = { destination ->
            destination == ReaderMenuDestination.NAVIGATE && handleChapterPanelBackOverride(
                chapterPanelTabId = chapterPanelTabId,
                chapterSelectionState = chapterSelectionState,
                searchVisible = chapterPanelState.searchVisible,
                onSearchToggle = chapterPanelCallbacks.onSearchToggle,
            )
        },
        onDestinationChanged = onDestinationChanged,
        onSettingsTabChanged = onSettingsTabChanged,
    )
}

@Composable
private fun ReaderNavigateDestinationContent(
    title: String,
    subtitle: String,
    chapterPanelTabId: Int,
    chapterPanelState: ReaderChapterPanelUiState,
    chapterPanelCallbacks: ReaderChapterPanelCallbacks,
    chapterSelectionState: ChapterSelectionUiState?,
    onChapterSelectionStateChange: (ChapterSelectionUiState?) -> Unit,
    chaptersPanelContent: @Composable (
        Int,
        ReaderChapterPanelUiState,
        (ChapterSelectionUiState?) -> Unit,
        Modifier,
    ) -> Unit,
    dragModifier: Modifier,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("reader-navigate-destination"),
    ) {
        // Separately measured header row + tab row: never stacked in a shared Box.
        if (chapterPanelTabId == DETAILS_TAB_CHAPTERS && chapterSelectionState != null) {
            ChapterSelectionBar(
                state = chapterSelectionState,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .testTag("reader-navigate-selection-bar"),
            )
        } else {
            ReaderChapterPanelHeader(
                title = title,
                subtitle = subtitle,
                modifier = Modifier
                    .then(dragModifier)
                    .testTag("reader-navigate-header"),
                actions = {
                    if (chapterPanelTabId == DETAILS_TAB_CHAPTERS) {
                        ReaderChapterPanelActions(chapterPanelState, chapterPanelCallbacks)
                    }
                },
            )
            ReaderPanelTabBar(
                labels = NavigateTabs.map { stringResource(it.second) },
                selectedIndex = NavigateTabs.indexOfFirst { it.first == chapterPanelTabId }.coerceAtLeast(0),
                onSelected = { index ->
                    chapterPanelCallbacks.onTabSelected(NavigateTabs[index].first)
                },
                guardLastTabRight = true,
                modifier = Modifier
                    .then(dragModifier)
                    .testTag("reader-navigate-tabs"),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            chaptersPanelContent(
                chapterPanelTabId,
                chapterPanelState,
                onChapterSelectionStateChange,
                dragModifier,
            )
        }
    }
}

@Composable
private fun rememberReaderDestinationSheetStrings() = ReaderDestinationSheetStrings(
    tabPage = stringResource(R.string.reader_more_tab_page),
    tabNavigate = stringResource(R.string.reader_menu_tab_navigate),
    tabNavigateA11y = stringResource(R.string.reader_menu_tab_navigate_a11y),
    tabOptions = stringResource(R.string.options),
    moreSettingsDescription = stringResource(R.string.reader_settings),
    sectionPageActions = stringResource(R.string.reader_menu_section_page_actions),
    sectionReading = stringResource(R.string.reader_more_tab_reading),
    sectionChapterActions = stringResource(R.string.reader_menu_section_chapter_actions),
    scopeNote = stringResource(R.string.reader_options_scope_note),
)

/** Android's resources for the shared reader options. */
@Composable
internal fun rememberReaderOptionsStrings() = ReaderOptionsStrings(
    modeStandard = stringResource(R.string.standard),
    modeRightToLeft = stringResource(R.string.right_to_left),
    modeVertical = stringResource(R.string.vertical),
    modeWebtoon = stringResource(R.string.webtoon),
    modeContinuousHorizontal = stringResource(R.string.continuous_horizontal),
    tabLayout = stringResource(R.string.reader_more_tab_layout),
    tabDisplay = stringResource(R.string.reader_more_tab_display),
    settings = stringResource(R.string.settings),
    continuousHorizontalReversed = stringResource(R.string.continuous_horizontal_reversed),
    pagesAnimation = stringResource(R.string.pages_animation),
    animations = stringArrayResource(R.array.reader_animation).toList(),
    scaleMode = stringResource(R.string.scale_mode),
    zoomModes = stringArrayResource(R.array.zoom_modes).toList(),
    panBeforePageTurn = stringResource(R.string.reader_pan_before_page_turn),
    sectionTwoPages = stringResource(R.string.reader_panel_section_two_pages),
    doublePageLandscape = stringResource(R.string.double_page_landscape),
    doublePageFoldable = stringResource(R.string.double_page_foldable),
    doublePageCoverPage = stringResource(R.string.double_page_cover_page),
    cropPages = stringResource(R.string.crop_pages),
    splitDoublePages = stringResource(R.string.split_double_pages),
    fullscreenMode = stringResource(R.string.fullscreen_mode),
    showPagesNumbers = stringResource(R.string.show_pages_numbers),
    chapterTitleAtBottom = stringResource(R.string.reader_chapter_title_at_bottom),
    hideMenuBlur = stringResource(R.string.reader_hide_menu_blur),
    sectionRenderer = stringResource(R.string.reader_panel_section_renderer),
    sceneRendererWebtoon = stringResource(R.string.reader_scene_renderer_webtoon),
    sceneRendererPaged = stringResource(R.string.reader_scene_renderer_paged),
    sectionPerformance = stringResource(R.string.reader_panel_section_performance),
    optimize = stringResource(R.string.reader_optimize),
    reducePagePreloading = stringResource(R.string.reader_reduce_page_preloading),
    background = stringResource(R.string.background),
    backgrounds = stringArrayResource(R.array.reader_backgrounds).toList(),
    save = stringResource(R.string.save),
    globally = stringResource(R.string.globally),
    thisManga = stringResource(R.string.this_manga),
    superResolution = stringResource(R.string.reader_super_resolution),
    imageServer = stringResource(R.string.image_server),
    automatic = stringResource(R.string.automatic),
    colorCorrection = rememberReaderColorCorrectionLabels(),
    chaptersReversed = stringResource(R.string.reader_chapters_reversed),
    scopeThisTitle = stringResource(R.string.reader_scope_this_title),
    scopeDefault = stringResource(R.string.reader_scope_default),
    pageInfoTitle = stringResource(R.string.reader_page_info_title),
    pageInfoOriginal = stringResource(R.string.reader_page_info_original),
    pageInfoDisplayed = stringResource(R.string.reader_page_info_displayed),
    pageInfoCroppedRegion = stringResource(R.string.reader_page_info_cropped_region),
    pageInfoSplitRegion = stringResource(R.string.reader_page_info_split_region),
    pageInfoPending = stringResource(R.string.reader_page_info_pending),
    pageInfoUnavailable = stringResource(R.string.reader_page_info_unavailable),
    pageInfoLeft = stringResource(R.string.reader_page_info_left),
    pageInfoRight = stringResource(R.string.reader_page_info_right),
    sectionScaling = stringResource(R.string.reader_scaling_section),
    upsamplingLabel = stringResource(R.string.reader_scaling_upsampling),
    upsamplingOptions = listOf(
        stringResource(R.string.reader_scaling_mode_default),
        stringResource(R.string.reader_scaling_mode_bilinear),
        stringResource(R.string.reader_scaling_mode_bicubic_ar),
        stringResource(R.string.reader_scaling_mode_nearest),
    ),
    downsamplingLabel = stringResource(R.string.reader_scaling_downsampling),
    downsamplingOptions = listOf(
        stringResource(R.string.reader_scaling_mode_default),
        stringResource(R.string.reader_scaling_mode_area),
        stringResource(R.string.reader_scaling_mode_ewa_robidoux),
        stringResource(R.string.reader_scaling_mode_lanczos3),
    ),
)

private enum class TranslationPageTab {
    SETTINGS,
    LOGS,
}

@Composable
private fun ReaderTranslationOptionsPage(
    state: ComposeReaderOptionsState,
    callbacks: ComposeReaderOptionsCallbacks,
    translationTaskPanelContent: @Composable () -> Unit,
) {
    var selectedTab by rememberSaveable { mutableStateOf(TranslationPageTab.SETTINGS) }

    Column(
        modifier = Modifier.fillMaxSize(),
    ) {
        ReaderChoiceChips(
            options = listOf(
                stringResource(R.string.reader_translation_tab_settings),
                stringResource(R.string.reader_translation_tab_logs),
            ),
            selectedIndex = selectedTab.ordinal,
            onSelected = { selectedTab = TranslationPageTab.entries[it] },
            height = 40.dp,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        )

        when (selectedTab) {
            TranslationPageTab.SETTINGS -> {
                ReaderTranslationSettingsContent(
                    state = state,
                    callbacks = callbacks,
                    onViewLogs = { selectedTab = TranslationPageTab.LOGS },
                )
            }
            TranslationPageTab.LOGS -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) {
                    translationTaskPanelContent()
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReaderTranslationSettingsContent(
    state: ComposeReaderOptionsState,
    callbacks: ComposeReaderOptionsCallbacks,
    onViewLogs: () -> Unit,
) {
    fun dismissThen(action: () -> Unit): () -> Unit = {
        callbacks.onDismiss()
        action()
    }
    val sourceLabels = stringArrayResource(R.array.reader_translation_source_languages)
    val sourceValues = stringArrayResource(R.array.values_reader_translation_source_languages)
    val targetLabels = stringArrayResource(R.array.reader_translation_target_languages)
    val targetValues = stringArrayResource(R.array.values_reader_translation_target_languages)
    fun selectedLabel(values: Array<String>, labels: Array<String>, selected: String): String {
        val index = values.indexOf(selected)
        return labels.getOrElse(index) { selected }
    }

    ReaderOptionsPageList {
        item {
            ReaderOptionGroup {
                ReaderOptionSwitchRow(
                    label = stringResource(R.string.reader_translation_show_translated),
                    checked = state.translationEnabled && state.translationShowTranslated,
                    enabled = state.translationEnabled,
                    onCheckedChange = callbacks.onTranslationShowTranslatedChanged,
                )
                ReaderOptionDivider()
                ReaderOptionValueRow(
                    label = stringResource(R.string.reader_translation_source_lang),
                    value = selectedLabel(sourceValues, sourceLabels, state.translationSourceLanguage),
                    onClick = callbacks.onTranslationLanguageActions,
                )
                ReaderOptionDivider()
                ReaderOptionValueRow(
                    label = stringResource(R.string.reader_translation_target_lang),
                    value = selectedLabel(targetValues, targetLabels, state.translationTargetLanguage),
                    onClick = callbacks.onTranslationLanguageActions,
                )
                ReaderOptionDivider()
                ReaderOptionSection(
                    title = stringResource(R.string.reader_translation_ocr_mode),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    ReaderChoiceChips(
                        options = listOf(
                            stringResource(R.string.reader_translation_ocr_mode_basic),
                            stringResource(R.string.reader_translation_ocr_mode_advanced),
                        ),
                        selectedIndex = ReaderOcrMode.entries.indexOf(state.translationOcrMode),
                        onSelected = { callbacks.onTranslationOcrModeChanged(ReaderOcrMode.entries[it]) },
                        height = 44.dp,
                        // Chips sit inside a card here, so unselected chips take the panel colour.
                        unselectedColor = currentReaderPanelColors().container,
                    )
                }
            }
        }
        item {
            ReaderOptionsActionGrid {
                OptionAction(R.drawable.ic_translate, R.string.reader_translation_action, dismissThen(callbacks.onTranslation))
                OptionAction(R.drawable.ic_language, R.string.reader_translation_quick_actions, callbacks.onTranslationLanguageActions)
                OptionAction(R.drawable.ic_retry, R.string.reader_translation_retranslate_current_page, callbacks.onRetranslatePage)
                OptionAction(R.drawable.ic_retry, R.string.reader_translation_retry_failed_pages, callbacks.onRetryFailedTranslations)
                OptionAction(R.drawable.ic_retry, R.string.reader_translation_retranslate_current_chapter, callbacks.onRetranslateChapter)
                OptionAction(R.drawable.ic_settings, R.string.reader_translation_action_settings, dismissThen(callbacks.onTranslationSettings))
            }
        }
        item {
            ReaderOptionDivider()
        }
        item {
            LocalReviewDisplay.current?.let { display ->
                NameReviewEntry(display) { open ->
                    TranslationPageLink(
                        icon = R.drawable.ic_translate,
                        title = R.string.name_review_title,
                        summary = stringResource(R.string.name_review_read_only),
                        onClick = open,
                    )
                }
            }
        }
        item {
            TranslationPageLink(
                icon = R.drawable.ic_book_page,
                title = R.string.book_glossary_title,
                summary = if (state.glossaryWaitingNames > 0) {
                    stringResource(R.string.book_glossary_names_waiting, state.glossaryWaitingNames)
                } else {
                    stringResource(R.string.book_glossary_open_summary)
                },
                onClick = dismissThen(callbacks.onTranslationGlossary),
            )
        }
        item {
            TranslationPageLink(
                icon = R.drawable.ic_list_detailed,
                title = R.string.reader_translation_task_panel_title,
                summary = stringResource(R.string.reader_translation_view_logs_summary),
                onClick = onViewLogs,
            )
        }
    }
}

/** A row that leads to another page of the translation options. */
@Composable
private fun TranslationPageLink(icon: Int, title: Int, summary: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 12.dp),
            ) {
                Text(
                    text = stringResource(title),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                painter = painterResource(R.drawable.ic_arrow_forward),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun FlowRowScope.OptionAction(
    icon: Int,
    label: Int,
    onClick: () -> Unit,
    active: Boolean = false,
) {
    val colors = currentReaderPanelColors()
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        color = if (active) colors.selectedContainer else colors.card,
        border = if (active) BorderStroke(1.dp, colors.accent) else null,
        modifier = Modifier
            .weight(1f)
            .heightIn(min = 52.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(icon),
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(20.dp),
            )
            Text(
                stringResource(label),
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = colors.content,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 10.dp),
            )
        }
    }
}
