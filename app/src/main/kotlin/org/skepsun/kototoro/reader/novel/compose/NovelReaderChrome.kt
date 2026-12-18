package org.skepsun.kototoro.reader.novel.compose

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import org.skepsun.kototoro.reader.ui.compose.design.ReaderProgressDock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.prefs.ReaderControl
import org.skepsun.kototoro.core.replace.ReplaceRule
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.core.ui.buttons.FilledIconButton
import org.skepsun.kototoro.core.ui.buttons.FilledTonalButton
import org.skepsun.kototoro.core.ui.buttons.IconButton
import org.skepsun.kototoro.core.ui.buttons.TextButton
import org.skepsun.kototoro.core.ui.compose.TvModalBottomSheet
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyle
import org.skepsun.kototoro.reader.novel.NovelReaderSettings
import org.skepsun.kototoro.reader.novel.NovelReaderThemePreset
import org.skepsun.kototoro.reader.novel.ReadingMode
import org.skepsun.kototoro.reader.novel.annotation.NovelMarkingEntity
import org.skepsun.kototoro.reader.novel.novelReaderPalette
import org.skepsun.kototoro.reader.novel.tts.TtsState
import org.skepsun.kototoro.reader.ui.compose.ReaderAutoScrollCallbacks
import org.skepsun.kototoro.reader.ui.compose.ReaderAutoScrollPanel
import org.skepsun.kototoro.reader.ui.compose.design.ReaderFloatingControlButton

internal data class NovelReaderChromeCallbacks(
    val onNavigateBack: () -> Unit = {},
    val onProgressSelected: (Int) -> Unit = {},
    val onPreviousChapter: () -> Unit = {},
    val onNextChapter: () -> Unit = {},
    val onSettingsChanged: (NovelReaderSettings) -> Unit = {},
    val onChapterSelected: (Int) -> Unit = {},
    val onSearchResultSelected: (NovelMarkingTarget) -> Unit = {},
    val onDismissSettings: () -> Unit = {},
    val onDismissChapters: () -> Unit = {},
    val onDismissTools: () -> Unit = {},
    val onShowSettings: () -> Unit = {},
    val onShowChapters: () -> Unit = {},
    val onShowReplaceRules: () -> Unit = {},
    val onShowMarkings: () -> Unit = {},
    val onDismissMarkings: () -> Unit = {},
    val onEditMarkingNote: (NovelMarkingEntity) -> Unit = {},
    val onDeleteMarking: (NovelMarkingEntity) -> Unit = {},
    val onJumpToMarking: (NovelMarkingEntity) -> Unit = {},
    val onOpenBookmark: (org.skepsun.kototoro.bookmarks.domain.Bookmark) -> Unit = {},
    val onDeleteBookmark: (org.skepsun.kototoro.bookmarks.domain.Bookmark) -> Unit = {},
    val onToggleTranslation: () -> Unit = {},
    val onToggleReplaceRules: () -> Unit = {},
    val onDismissReplaceRules: () -> Unit = {},
    val onReplaceRuleToggle: (ReplaceRule, Boolean) -> Unit = { _, _ -> },
    val onBookmark: () -> Unit = {},
    val onAutoScroll: () -> Unit = {},
    val onAutoScrollLongClick: () -> Unit = {},
    val autoScroll: ReaderAutoScrollCallbacks = ReaderAutoScrollCallbacks(),
    val onTts: () -> Unit = {},
    val onClearTranslationCache: () -> Unit = {},
    val onTtsPrevious: () -> Unit = {},
    val onTtsPlayPause: () -> Unit = {},
    val onTtsNext: () -> Unit = {},
    val onTtsSpeedChange: (Float) -> Unit = {},
    val onTtsVoice: () -> Unit = {},
    val onTtsClose: () -> Unit = {},
    val onShowTtsControls: () -> Unit = {},
    val onJumpToTts: () -> Unit = {},
    val onHideTtsControls: () -> Unit = {},
)

@Composable
private fun NovelFloatingControlsContent(
    state: NovelComposeReaderUiState,
    controls: List<ReaderControl>,
    showLabels: Boolean,
    callbacks: NovelReaderChromeCallbacks,
) {
    NovelReaderFloatingControls(showLabels) {
        controls.forEach { control ->
            NovelFloatingControlButton(control, state, callbacks, showLabels)
        }
    }
}

@Composable
private fun NovelFloatingControlButton(
    control: ReaderControl,
    state: NovelComposeReaderUiState,
    callbacks: NovelReaderChromeCallbacks,
    showLabel: Boolean,
) {
    val icon = when (control) {
        ReaderControl.TIMER -> if (state.autoScroll.active) R.drawable.ic_timer_run else R.drawable.ic_timer
        ReaderControl.BOOKMARK -> if (state.isCurrentPageBookmarked) {
            R.drawable.ic_bookmark_added
        } else R.drawable.ic_bookmark
        ReaderControl.TRANSLATE -> R.drawable.ic_translate
        ReaderControl.TTS -> R.drawable.ic_voice_input
        else -> return
    }
    val label = when (control) {
        ReaderControl.TIMER -> R.string.automatic_scroll
        ReaderControl.BOOKMARK -> if (state.isCurrentPageBookmarked) R.string.bookmark_remove else R.string.bookmark_add
        ReaderControl.TRANSLATE -> R.string.novel_translate
        ReaderControl.TTS -> R.string.novel_read_aloud
        else -> return
    }
    val onClick = when (control) {
        ReaderControl.TIMER -> callbacks.onAutoScroll
        ReaderControl.BOOKMARK -> callbacks.onBookmark
        ReaderControl.TRANSLATE -> callbacks.onToggleTranslation
        ReaderControl.TTS -> callbacks.onTts
        else -> return
    }
    val onLongClick: (() -> Unit)? = when (control) {
        ReaderControl.TIMER -> callbacks.onAutoScrollLongClick
        else -> null
    }
    val active = when (control) {
        ReaderControl.TIMER -> state.autoScroll.active
        ReaderControl.TRANSLATE -> state.settings?.isTranslationEnabled == true
        ReaderControl.TTS -> state.ttsState != TtsState.IDLE
        else -> false
    }
    ReaderFloatingControlButton(
        icon = painterResource(icon),
        contentDescription = stringResource(label),
        label = stringResource(label),
        active = active,
        showLabel = showLabel,
        onClick = onClick,
        onLongClick = onLongClick,
        contentColor = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
    )
}

@Composable
internal fun NovelReaderTopChrome(
    state: NovelComposeReaderUiState,
    callbacks: NovelReaderChromeCallbacks,
    animationsEnabled: Boolean = true,
) {
    NovelReaderTopChromeContent(
        state = state.chromeState(),
        colors = chromeColors(state),
        labels = chromeLabels(),
        actions = callbacks.chromeActions(),
        animationsEnabled = animationsEnabled,
    )
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun NovelReaderBottomChrome(
    state: NovelComposeReaderUiState,
    callbacks: NovelReaderChromeCallbacks,
    controls: Set<ReaderControl>,
    showFloatingControlLabels: Boolean,
    animationsEnabled: Boolean = true,
) {
    val toolsPanelVisible = state.toolsSheetVisible
    val panelVisible = state.chromePanelVisible(includeTtsControls = false)
    val floatingControls = ReaderControl.NOVEL_FLOATING
        .filter { it in controls && (!state.hasTtsSession || it != ReaderControl.TTS) }
        .take(ReaderControl.MAX_FLOATING_CONTROLS)
    // Settings and chapters handle back in their own sheet hosts.
    BackHandler(enabled = panelVisible && !state.settingsSheetVisible && !state.chaptersSheetVisible) {
        when {
            state.autoScroll.visible -> callbacks.autoScroll.onClose()
            state.replaceRulesSheetVisible -> callbacks.onDismissReplaceRules()
            state.markingsSheetVisible -> callbacks.onDismissMarkings()
            toolsPanelVisible -> callbacks.onDismissTools()
        }
    }
    val floatingContent: (@Composable () -> Unit)? = if (floatingControls.isEmpty()) null else {
        { NovelFloatingControlsContent(state, floatingControls, showFloatingControlLabels, callbacks) }
    }
    NovelReaderBottomChromeContent(
        state = state.chromeState(),
        colors = chromeColors(state),
        labels = chromeLabels(),
        actions = callbacks.chromeActions(),
        isIosStyle = LocalInterfaceStyle.current == InterfaceStyle.IOS,
        animationsEnabled = animationsEnabled,
        floatingControls = floatingContent,
        floatingControlsHeight = if (floatingControls.isEmpty()) 0.dp else
            (floatingControls.size * 44 + (floatingControls.size - 1) * 8).dp,
        auxiliaryDock = if (state.hasTtsSession) {
            { NovelSpeechTheme(state) { NovelTtsMiniDock(state, callbacks) } }
        } else null,
        navigationBarBottomInset = WindowInsets.navigationBarsIgnoringVisibility
            .asPaddingValues().calculateBottomPadding(),
    )

    if (state.hasTtsSession && state.ttsControlsVisible) {
        NovelSpeechTheme(state) {
            TvModalBottomSheet(
                onDismissRequest = callbacks.onHideTtsControls,
                // Keep modal dismissal/focus, but preserve the text the user is listening to.
                scrimColor = MaterialTheme.colorScheme.scrim.copy(alpha = 0.10f),
            ) {
                NovelTtsPanel(state, callbacks)
            }
        }
    }
    if (state.replaceRulesSheetVisible) {
        ComposeNovelReplaceRulesSheet(
            rules = state.replaceRules,
            disabledRuleIds = state.disabledReplaceRuleIds,
            scopeName = state.workTitle,
            origin = state.replaceRulesOrigin,
            onDismiss = callbacks.onDismissReplaceRules,
            onToggle = callbacks.onReplaceRuleToggle,
        )
    }
    if (state.markingsSheetVisible) {
        ComposeNovelMarkingsSheet(
            bookmarks = state.novelBookmarks,
            markings = state.novelMarkings,
            chapters = state.chapters,
            bookTitle = state.workTitle,
            themePreset = state.settings?.themePreset ?: NovelReaderThemePreset.PAPER,
            onDismiss = callbacks.onDismissMarkings,
            onEditNote = callbacks.onEditMarkingNote,
            onDelete = callbacks.onDeleteMarking,
            onDeleteBookmark = callbacks.onDeleteBookmark,
            onOpenBookmark = callbacks.onOpenBookmark,
            onJumpToMarking = callbacks.onJumpToMarking,
        )
    }
    if (toolsPanelVisible) {
        TvModalBottomSheet(onDismissRequest = callbacks.onDismissTools) {
            NovelToolsPanel(state, callbacks)
        }
    }
    if (state.autoScroll.visible) {
        TvModalBottomSheet(onDismissRequest = callbacks.autoScroll.onClose) {
            ReaderAutoScrollPanel(state.autoScroll, callbacks.autoScroll)
        }
    }
}

private fun NovelComposeReaderUiState.chromePanelVisible(includeTtsControls: Boolean = true): Boolean =
    settingsSheetVisible || replaceRulesSheetVisible || markingsSheetVisible || chaptersSheetVisible ||
        toolsSheetVisible || (includeTtsControls && ttsControlsVisible) || autoScroll.visible

private fun NovelComposeReaderUiState.chromeState() = NovelReaderChromeState(
    workTitle = workTitle,
    chapterTitle = chapterTitle,
    controlsVisible = controlsVisible,
    progressValue = progressValue,
    progressMax = progressMax,
    progressLabel = progressLabel,
    previousEnabled = currentChapterIndex > 0,
    nextEnabled = currentChapterIndex < chapters.lastIndex,
    chapterTitleAtBottom = settings?.chapterTitleAtBottom == true,
    panelVisible = chromePanelVisible(includeTtsControls = false),
    showReadingStatus = settings?.showReadingStatus == true && settings.readingMode != ReadingMode.PAGED,
    transparentReadingStatus = settings?.isReadingStatusTransparent == true,
    statusHorizontalPadding = (settings?.marginHorizontal ?: 0).dp,
)

private fun NovelReaderChromeCallbacks.chromeActions() = NovelReaderChromeActions(
    onBack = onNavigateBack,
    onChapters = onShowChapters,
    onOptions = onShowSettings,
    onProgressSelected = onProgressSelected,
    onPreviousChapter = onPreviousChapter,
    onNextChapter = onNextChapter,
)

@Composable
private fun chromeColors(state: NovelComposeReaderUiState) = novelReaderPalette(
    state.settings?.themePreset ?: NovelReaderThemePreset.PAPER,
    isSystemInDarkTheme(),
).chromeColors()

@Composable
private fun chromeLabels() = NovelReaderChromeLabels(
    back = stringResource(R.string.back),
    options = stringResource(R.string.options),
    previous = stringResource(R.string.prev_chapter),
    next = stringResource(R.string.next_chapter),
)

@Composable
private fun NovelToolsPanel(
    state: NovelComposeReaderUiState,
    callbacks: NovelReaderChromeCallbacks,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            NovelToolButton(R.drawable.ic_translate, R.string.reader_translation_action, callbacks.onToggleTranslation)
            NovelToolButton(R.drawable.ic_bookmark, R.string.bookmark_add, callbacks.onBookmark)
            NovelToolButton(R.drawable.ic_voice_input, R.string.tts_settings_title, callbacks.onTts)
            NovelToolButton(R.drawable.ic_delete, R.string.clear_translation_cache, callbacks.onClearTranslationCache)
        }

    }
}

/** Speech uses the book's paper/dark palette even when the outer dock uses glass. */
@Composable
private fun NovelSpeechTheme(state: NovelComposeReaderUiState, content: @Composable () -> Unit) {
    val palette = novelReaderPalette(state.settings?.themePreset ?: NovelReaderThemePreset.PAPER, isSystemInDarkTheme())
    val base = MaterialTheme.colorScheme
    val scheme = remember(base, palette) {
        novelChromeColorScheme(base, palette).copy(
            primary = Color(palette.chromeTextColor),
            onPrimary = Color(palette.chromeBackgroundColor),
            secondaryContainer = Color(palette.textColor).copy(alpha = 0.10f),
            onSecondaryContainer = Color(palette.chromeTextColor),
        )
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

@Composable
private fun NovelTtsMiniDock(state: NovelComposeReaderUiState, callbacks: NovelReaderChromeCallbacks) {
    ReaderProgressDock(
        isIosStyle = LocalInterfaceStyle.current == InterfaceStyle.IOS,
        modifier = Modifier.testTag("novel-tts-mini-dock"),
        contentColor = chromeColors(state).content,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            TextButton(
                onClick = callbacks.onShowTtsControls,
                modifier = Modifier.weight(1f).testTag("novel-tts-expand"),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp),
            ) {
                Icon(painterResource(R.drawable.ic_voice_input), null, Modifier.size(17.dp))
                Text(
                    stringResource(state.ttsStatusLabel()), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
                Icon(painterResource(R.drawable.ic_expand_more), null, Modifier.size(16.dp))
            }
            NovelTtsPlayPause(state, callbacks)
            NovelTtsIcon(
                R.drawable.ic_novel_tts_stop, R.string.novel_reader_tts_stop,
                callbacks.onTtsClose, Modifier.testTag("novel-tts-stop"),
            )
        }
    }
}

@Composable
private fun NovelTtsPanel(state: NovelComposeReaderUiState, callbacks: NovelReaderChromeCallbacks) {
    val isTv = LocalUiPresentationConfig.current.isTv
    val playPauseFocus = remember { FocusRequester() }
    LaunchedEffect(isTv) {
        if (!isTv) return@LaunchedEffect
        repeat(TtsRowFocusAttempts) {
            withFrameNanos { }
            if (runCatching { playPauseFocus.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
        }
    }
    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, bottom = 16.dp).testTag("novel-tts-panel"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.novel_reader_tts_controls), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(state.ttsStatusLabel()), style = MaterialTheme.typography.labelMedium)
            }
            NovelTtsIcon(R.drawable.ic_tts_close, R.string.close, callbacks.onHideTtsControls)
        }
        Row(
            modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TtsPanelAction(R.string.novel_reader_tts_previous_short) {
                NovelTtsIcon(R.drawable.ic_prev, R.string.novel_reader_tts_previous_segment, callbacks.onTtsPrevious)
            }
            TtsPanelAction(if (state.ttsState == TtsState.PLAYING) R.string.pause else R.string.play) {
                NovelTtsPlayPause(state, callbacks, if (isTv) Modifier.focusRequester(playPauseFocus) else Modifier)
            }
            TtsPanelAction(R.string.novel_reader_tts_next_short) {
                NovelTtsIcon(R.drawable.ic_next, R.string.novel_reader_tts_next_segment, callbacks.onTtsNext)
            }
            TtsPanelAction(R.string.novel_reader_tts_stop_short) {
                NovelTtsIcon(R.drawable.ic_novel_tts_stop, R.string.novel_reader_tts_stop, callbacks.onTtsClose)
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            TtsSpeedButton(
                state.ttsSpeed, callbacks.onTtsSpeedChange, showTitle = true, modifier = Modifier.weight(1f),
            )
            FilledTonalButton(onClick = callbacks.onTtsVoice, modifier = Modifier.weight(1f)) {
                Icon(painterResource(R.drawable.ic_voice_input), null, Modifier.size(16.dp))
                Text(stringResource(R.string.novel_reader_tts_voice), Modifier.padding(start = 5.dp), maxLines = 1)
            }
        }
        FilledTonalButton(
            onClick = callbacks.onJumpToTts, enabled = state.ttsHighlightRange != null,
            modifier = Modifier.fillMaxWidth().testTag("novel-tts-jump"),
        ) { Text(stringResource(R.string.novel_reader_tts_jump)) }
    }
}

@Composable
private fun TtsPanelAction(label: Int, content: @Composable () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.widthIn(min = 48.dp)) {
        content()
        Text(stringResource(label), style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}

private fun NovelComposeReaderUiState.ttsStatusLabel(): Int = when (ttsState) {
    TtsState.PAUSED -> R.string.novel_reader_tts_paused
    TtsState.BUFFERING, TtsState.SEEKING, TtsState.COMPLETED -> R.string.novel_reader_tts_preparing
    else -> R.string.novel_reader_tts_playing
}

@Composable
private fun NovelTtsPlayPause(
    state: NovelComposeReaderUiState,
    callbacks: NovelReaderChromeCallbacks,
    modifier: Modifier = Modifier,
) {
    val playing = state.ttsState == TtsState.PLAYING
    FilledIconButton(
        onClick = callbacks.onTtsPlayPause,
        enabled = playing || state.ttsState == TtsState.PAUSED,
        modifier = modifier.testTag("novel-tts-play-pause")
            .tvFocusable(shape = CircleShape, addFocusTarget = false),
    ) {
        Icon(
            painterResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play),
            stringResource(if (playing) R.string.pause else R.string.play),
        )
    }
}

@Composable
private fun NovelTtsIcon(
    icon: Int, label: Int, action: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
) {
    IconButton(
        onClick = action, enabled = enabled,
        modifier = modifier.tvFocusable(shape = CircleShape, addFocusTarget = false),
    ) { Icon(painterResource(icon), stringResource(label)) }
}

@Composable
private fun RowScope.NovelToolButton(icon: Int, label: Int, onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp),
        modifier = Modifier.weight(1f),
    ) {
        Icon(painterResource(icon), contentDescription = stringResource(label), modifier = Modifier.size(18.dp))
    }
}

private const val TtsRowFocusAttempts = 20
