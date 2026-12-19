package org.skepsun.kototoro.desktop.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import org.skepsun.kototoro.core.prefs.ReaderMode
import org.skepsun.kototoro.reader.ui.compose.design.ReaderChromeTopBar
import org.skepsun.kototoro.reader.ui.compose.design.ReaderChapterTitleChip
import org.skepsun.kototoro.reader.ui.compose.design.ReaderInfoBarAlignment
import org.skepsun.kototoro.reader.ui.compose.design.ReaderInfoBarInsets
import org.skepsun.kototoro.reader.ui.compose.design.ReaderInfoBarRow
import org.skepsun.kototoro.reader.ui.compose.design.ReaderInfoBarText
import org.skepsun.kototoro.reader.ui.compose.design.ReaderFloatingControlButton
import org.skepsun.kototoro.reader.ui.compose.design.ReaderPanelIcons
import org.skepsun.kototoro.reader.ui.compose.design.ReaderProgressBar
import org.skepsun.kototoro.reader.ui.compose.design.ReaderProgressMinimumSideHeight
import org.skepsun.kototoro.reader.ui.compose.design.ReaderRulerInset

// Android's reader chrome geometry (ComposeReaderActivityScaffold).

/**
 * Android's reader chrome over the Windows reader, from the shared core-ui pieces: the top bar (back, title chip
 * opening the chapters, options), the progress dock (previous chapter, page slider, next chapter)
 * and the floating controls (bookmark — long press opens the bookmarks — and auto scroll). With the chrome hidden,
 * Android's info bar shows the chapter and page.
 */
@Composable
internal fun BoxWithConstraintsScope.DesktopReaderChrome(
    controller: DesktopController,
    state: DesktopAppState,
    controlsVisible: Boolean,
    enabled: Boolean,
    continuous: Boolean,
    layout: DesktopReaderLayout,
    autoScroll: DesktopReaderAutoScroll,
    onBack: () -> Unit,
    onChapters: () -> Unit,
    onOptions: () -> Unit,
    onBookmarks: () -> Unit,
    onInteraction: () -> Unit,
) {
    val dark = MaterialTheme.colorScheme.background.luminance() < .5f
    val chromeText = if (dark) Color.White else Color.Black
    AnimatedVisibility(controlsVisible, enter = slideInVertically { -it }, exit = slideOutVertically { -it },
        modifier = Modifier.align(Alignment.TopCenter)) {
        ReaderChromeTopBar(
            title = state.content?.title.orEmpty(),
            subtitle = state.chapter?.title.orEmpty(),
            chapterTitleAtBottom = state.readerSettings.chapterTitleAtBottom,
            backDescription = AndroidStrings["back"],
            optionsDescription = AndroidStrings["options"],
            onNavigateBack = onBack,
            onChapters = onChapters,
            onOptions = onOptions,
            contentColor = chromeText,
        )
    }
    val sideSpace = maxHeight - 152.dp
    val sideProgress = state.readerSettings.mode.isVerticalStrip && state.pages.size > 1 &&
        sideSpace >= ReaderProgressMinimumSideHeight
    val progress: @Composable (Modifier) -> Unit = { modifier ->
        val chapterId = state.chapter?.id
        var target by remember(chapterId) { mutableStateOf<Int?>(null) }
        var liveJob by remember(chapterId) { mutableStateOf<Job?>(null) }
        ReaderProgressBar(
            value = state.pageIndex.toFloat(),
            max = state.pages.lastIndex.toFloat(),
            onValueChange = { target = it.toInt().coerceIn(0, state.pages.lastIndex) },
            onValueChangeStarted = { liveJob = null },
            onLiveSeek = if (state.readerSettings.liveSeek && chapterId != null) {
                { page ->
                    if (enabled) {
                        val job = controller.seekPage(page, chapterId, live = true)
                        liveJob = job
                        job.join()
                    }
                }
            } else null,
            onValueChangeFinished = {
                if (chapterId != null && (enabled || liveJob != null)) {
                    target?.let { controller.seekPage(it, chapterId, live = false, after = liveJob) }
                }
                liveJob = null
                target = null
                onInteraction()
            },
            onPreviousChapter = { controller.changeChapter(false) },
            onNextChapter = { controller.changeChapter(true) },
            previousDescription = AndroidStrings["prev_chapter"],
            nextDescription = AndroidStrings["next_chapter"],
            previousEnabled = enabled && state.adjacentChapter(false) != null,
            nextEnabled = enabled && state.adjacentChapter(true) != null,
            pageRuler = true,
            vertical = sideProgress,
            rightToLeft = state.readerSettings.readerMode == ReaderMode.REVERSED,
            modifier = modifier,
        )
    }
    if (sideProgress) {
        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center),
        ) {
            val sideHeight = (maxHeight * 0.6f).coerceIn(ReaderProgressMinimumSideHeight, sideSpace)
            progress(Modifier.padding(horizontal = 12.dp).height(sideHeight))
        }
    }
    AnimatedVisibility(controlsVisible, enter = slideInVertically { it }, exit = slideOutVertically { it },
        modifier = Modifier.align(Alignment.BottomCenter)) {
        Box(Modifier.fillMaxWidth()) {
            val controlsInset = if (state.pages.size > 1 && !sideProgress) ReaderRulerInset else 62.dp
            if (state.readerSettings.chapterTitleAtBottom) {
                // Android's bottom title pill: it shares the floating controls' baseline (bottom inset), so the
                // chapter is reachable with the mouse where the dock is and never collides with it.
                ReaderChapterTitleChip(
                    title = state.content?.title.orEmpty(),
                    subtitle = state.chapter?.title.orEmpty(),
                    onClick = onChapters,
                    contentColor = chromeText,
                    modifier = Modifier.align(Alignment.BottomCenter)
                        .padding(horizontal = 12.dp)
                        .padding(bottom = if (sideProgress) 16.dp else controlsInset)
                        .testTag("reader-chapter-title-bottom"),
                )
            }
            if (state.pages.size > 1 && !sideProgress) {
                progress(Modifier.align(Alignment.BottomCenter).padding(horizontal = 16.dp, vertical = 4.dp))
            }
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = if (sideProgress) {
                    Modifier.align(AbsoluteAlignment.BottomLeft).padding(horizontal = 68.dp)
                        .padding(bottom = controlsInset)
                } else Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = controlsInset),
            ) {
                val bookmarked = state.bookmarks.any { it.chapterId == state.chapter?.id && it.page == state.pageIndex }
                val bookmarkLabel = AndroidStrings[if (bookmarked) "bookmark_remove" else "bookmark_add"]
                ReaderFloatingControlButton(
                    icon = rememberVectorPainter(if (bookmarked) ReaderPanelIcons.BookmarkAdded else ReaderPanelIcons.Bookmark),
                    contentDescription = bookmarkLabel,
                    label = bookmarkLabel,
                    active = bookmarked,
                    showLabel = false,
                    onClick = { if (enabled && (!continuous || state.readerScrollReady)) controller.toggleBookmark() },
                    onLongClick = onBookmarks,
                    modifier = Modifier.testTag("reader-bookmark-toggle"),
                )
                ReaderFloatingControlButton(
                    icon = rememberVectorPainter(if (autoScroll.active) ReaderPanelIcons.TimerRun else ReaderPanelIcons.Timer),
                    contentDescription = AndroidStrings["automatic_scroll"],
                    label = AndroidStrings["automatic_scroll"],
                    active = autoScroll.active,
                    showLabel = false,
                    onClick = { autoScroll.active = !autoScroll.active; onInteraction() },
                    modifier = Modifier.testTag("reader-autoscroll"),
                )
            }
        }
    }
    // Android's info bar while the chrome is hidden: the shared row with the chapter and the visible pages. The bar
    // keeps Android's outlined text, so the chapter stays readable over a light page as well as a dark one.
    AnimatedVisibility(!controlsVisible, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopCenter)) {
        val visible = if (continuous) (state.pageIndex..state.readerLastVisible).toList() else layout.indices
        val range = if (visible.size > 1) "${visible.first() + 1}–${visible.last() + 1}" else "${state.pageIndex + 1}"
        val color = LocalDesktopReaderPageStyle.current.text.copy(alpha = .78f)
        val style = TextStyle(color = color, fontSize = 12.sp, fontFeatureSettings = "tnum")
        val density = LocalDensity.current
        ReaderInfoBarRow(
            alignment = ReaderInfoBarAlignment.CENTERED,
            readingStatus = {
                ReaderInfoBarText(
                    text = state.chapter?.title.orEmpty(),
                    style = style,
                    outlineColor = Color.White,
                    drawOutline = true,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            progressStatus = {
                Text("$range / ${state.pages.size}", color = color, fontSize = 12.sp,
                    modifier = Modifier.testTag("reader-progress"))
            },
            // Android's info-bar paddings; the bar sits at the very top, so no corner or cutout moves it in.
            insets = {
                val density = density
                ReaderInfoBarInsets(
                    left = with(density) { 20.dp.roundToPx() },
                    right = with(density) { 20.dp.roundToPx() },
                    vertical = with(density) { 6.dp.roundToPx() },
                )
            },
            modifier = Modifier.testTag("reader-info-bar"),
        )
    }
}
