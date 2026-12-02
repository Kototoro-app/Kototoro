package org.skepsun.kototoro.reader

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.core.net.toUri
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.dev.IdleProbeActivity
import org.skepsun.kototoro.core.prefs.ReaderMode
import org.skepsun.kototoro.details.ui.pager.chapters.compose.ChapterSelectionUiState
import org.skepsun.kototoro.reader.ui.compose.ComposeReaderOptionsCallbacks
import org.skepsun.kototoro.reader.ui.compose.ComposeReaderOptionsPanel
import org.skepsun.kototoro.reader.ui.compose.ComposeReaderOptionsState
import org.skepsun.kototoro.reader.ui.compose.ReaderChapterPanelCallbacks
import org.skepsun.kototoro.reader.ui.compose.ReaderChapterPanelUiState
import org.skepsun.kototoro.reader.ui.compose.ReaderMenuDestination
import org.skepsun.kototoro.reader.ui.compose.ReaderPageResolutionInfo
import org.skepsun.kototoro.reader.ui.compose.ReaderSettingsTab

/**
 * Verifies the tap-first Page / Navigate / Settings destination sheet:
 * - Opens on Page with destinations visible and readable without dragging.
 * - Tapping Settings expands the sheet to reserve most of the window for Layout / Display / Translation.
 * - Tapping Page returns to Page actions cleanly while keeping destinations visible.
 */
@RunWith(AndroidJUnit4::class)
class ReaderOptionsPanelSpaceTest {

    @Test
    fun expandedOptionsReserveMostOfTheWindowForSettings() = verifyOptionsSpace(eInk = true)

    @Test
    fun opaqueOptionsReserveSpaceAndReturnToPage() = verifyOptionsSpace(eInk = false)

    @Test
    fun backClosesChapterSearchAndSelectionBeforeDismissingSheet() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val searchToggles = AtomicInteger(0)
        val selectionClears = AtomicInteger(0)
        val dismissed = AtomicBoolean(false)
        var triggerSelection: (() -> Unit)? = null

        ActivityScenario.launch<IdleProbeActivity>(
            Intent(context, IdleProbeActivity::class.java).putExtra("scene_recovery", true),
        ).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    MaterialTheme {
                        var visible by remember { mutableStateOf(true) }
                        var searchVisible by remember { mutableStateOf(true) }
                        var selectionActive by remember { mutableStateOf(false) }
                        triggerSelection = { selectionActive = true }

                        ComposeReaderOptionsPanel(
                            state = ComposeReaderOptionsState(
                                visible = visible,
                                mode = ReaderMode.STANDARD,
                                initialDestination = ReaderMenuDestination.NAVIGATE,
                            ),
                            callbacks = ComposeReaderOptionsCallbacks(
                                onDismiss = {
                                    dismissed.set(true)
                                    visible = false
                                },
                            ),
                            title = "Reader UX Test Fixture",
                            subtitle = "Ch. 1/2 Pg. 1/6",
                            translationAvailable = false,
                            translationActive = false,
                            chapterPanelState = ReaderChapterPanelUiState(searchVisible = searchVisible),
                            chapterPanelCallbacks = ReaderChapterPanelCallbacks(
                                onSearchToggle = {
                                    searchToggles.incrementAndGet()
                                    searchVisible = !searchVisible
                                },
                            ),
                            chaptersPanelContent = { _, _, onSelectionChange, _ ->
                                val state = if (selectionActive) {
                                    ChapterSelectionUiState(
                                        selectedCount = 2,
                                        canSelectAll = true,
                                        canDownload = false,
                                        canDelete = false,
                                        canMarkCurrent = false,
                                        canBookmark = false,
                                        isBookmarkRemoveAction = false,
                                        onClearSelection = {
                                            selectionClears.incrementAndGet()
                                            selectionActive = false
                                        },
                                        onSelectAll = {},
                                        onDownload = {},
                                        onDelete = {},
                                        onMarkCurrent = {},
                                        onBookmark = {},
                                    )
                                } else {
                                    null
                                }
                                androidx.compose.runtime.LaunchedEffect(state) {
                                    onSelectionChange(state)
                                }
                            },
                            eInkMode = false,
                        )
                    }
                }
            }
            waitForStableBounds("Chapters")

            // 1. First Back with searchVisible=true closes search and keeps sheet open.
            instrumentation.uiAutomation.executeShellCommand("input keyevent KEYCODE_BACK").use { it.close() }
            SystemClock.sleep(400)
            assertEquals("First Back must close chapter search", 1, searchToggles.get())
            assertFalse("Sheet must remain open after closing search", dismissed.get())
            waitForBounds("Chapters")

            // 2. Activate chapter selection: Back clears selection and keeps sheet open.
            scenario.onActivity { triggerSelection?.invoke() }
            SystemClock.sleep(300)
            instrumentation.uiAutomation.executeShellCommand("input keyevent KEYCODE_BACK").use { it.close() }
            SystemClock.sleep(400)
            assertEquals("Back during multi-select must clear selection", 1, selectionClears.get())
            assertFalse("Sheet must remain open after clearing selection", dismissed.get())
            waitForBounds("Chapters")

            // 3. Final Back with neither search nor selection active dismisses the sheet.
            instrumentation.uiAutomation.executeShellCommand("input keyevent KEYCODE_BACK").use { it.close() }
            val deadline = SystemClock.uptimeMillis() + 3_000
            while (!dismissed.get() && SystemClock.uptimeMillis() < deadline) {
                SystemClock.sleep(50)
            }
            assertTrue("Final Back must dismiss the sheet", dismissed.get())
        }
    }

    @Test
    fun longTitleAndLargeFontScaleDoNotOverlapChapterTabs() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val longTitle = "That Time I Reincarnated Into a Collector Edition Omnibus With an Exceptionally Long Manga Title"
        val longSubtitle = "Volume 12 · Chapter 148: The Longest Subtitle In The Archive · Page 12/48"

        ActivityScenario.launch<IdleProbeActivity>(
            Intent(context, IdleProbeActivity::class.java).putExtra("scene_recovery", true),
        ).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    val baseDensity = LocalDensity.current
                    CompositionLocalProvider(
                        LocalDensity provides Density(density = baseDensity.density, fontScale = 1.4f),
                    ) {
                        MaterialTheme {
                            ComposeReaderOptionsPanel(
                                state = ComposeReaderOptionsState(
                                    visible = true,
                                    mode = ReaderMode.STANDARD,
                                    initialDestination = ReaderMenuDestination.NAVIGATE,
                                ),
                                callbacks = ComposeReaderOptionsCallbacks(),
                                title = longTitle,
                                subtitle = longSubtitle,
                                translationAvailable = false,
                                translationActive = false,
                                eInkMode = false,
                            )
                        }
                    }
                }
            }

            val titleBounds = waitForStableBounds(longTitle)
            val subtitleBounds = waitForStableBounds(longSubtitle)
            val chaptersTabBounds = waitForStableBounds("Chapters")
            assertTrue(
                "Title bottom (${titleBounds.bottom}) must sit above Chapters tab (${chaptersTabBounds.top}) at 1.4x fontScale",
                titleBounds.bottom <= chaptersTabBounds.top,
            )
            assertTrue(
                "Subtitle bottom (${subtitleBounds.bottom}) must sit above Chapters tab (${chaptersTabBounds.top}) at 1.4x fontScale",
                subtitleBounds.bottom <= chaptersTabBounds.top,
            )
        }
    }

    @Test
    fun delayedResolutionAndDisplayPreviewRecoverReactivelyWithoutReopeningSheet() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val previewFile = File(context.cacheDir, "reactive_preview_fixture.png")
        val bmp = Bitmap.createBitmap(200, 300, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(android.graphics.Color.LTGRAY)
        previewFile.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        val previewUri = previewFile.toUri().toString()

        var resolvePageMetrics: (() -> Unit)? = null
        var resolveDisplayPreview: (() -> Unit)? = null

        try {
            ActivityScenario.launch<IdleProbeActivity>(
                Intent(context, IdleProbeActivity::class.java).putExtra("scene_recovery", true),
            ).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        MaterialTheme {
                            var resolution by remember {
                                mutableStateOf(
                                    ReaderPageResolutionInfo(
                                        pageKey = 1L,
                                        originalWidthPx = null,
                                        originalHeightPx = null,
                                        displayedWidthPx = 1080,
                                        displayedHeightPx = 1550,
                                    ),
                                )
                            }
                            var previewOriginal by remember { mutableStateOf<String?>(null) }
                            var previewLoading by remember { mutableStateOf(true) }
                            resolvePageMetrics = {
                                resolution = resolution.copy(
                                    originalWidthPx = 1725,
                                    originalHeightPx = 2475,
                                )
                            }
                            resolveDisplayPreview = {
                                previewOriginal = previewUri
                                previewLoading = false
                            }

                            ComposeReaderOptionsPanel(
                                state = ComposeReaderOptionsState(
                                    visible = true,
                                    mode = ReaderMode.CONTINUOUS_HORIZONTAL,
                                    initialDestination = ReaderMenuDestination.PAGE,
                                    initialSettingsTab = ReaderSettingsTab.DISPLAY,
                                    pageResolution = resolution,
                                    appearancePreviewOriginalUri = previewOriginal,
                                    appearancePreviewProcessedUri = previewOriginal,
                                    appearancePreviewLoading = previewLoading,
                                ),
                                callbacks = ComposeReaderOptionsCallbacks(),
                                title = "Reactive Recovery Fixture",
                                subtitle = "Page 1/3",
                                translationAvailable = false,
                                translationActive = false,
                                eInkMode = false,
                            )
                        }
                    }
                }

                // 1. Before source dimensions arrive (e.g. cold renderer switch), Page tab shows Pending…
                waitForBounds("Pending…")
                waitForBounds("1080 × 1550 px")

                // 2. When source dimensions arrive reactively, Original and % populate WITHOUT reopening sheet.
                scenario.onActivity { resolvePageMetrics?.invoke() }
                waitForBounds("1725 × 2475 px")
                waitForBounds("1080 × 1550 px (63%)")

                // 3. Switch to Options (initialSettingsTab = DISPLAY): preview starts loading (post-recreation),
                // then populates live when the preview URI arrives WITHOUT dismissing or reopening the sheet.
                val optionsTab = waitForBounds(context.getString(R.string.options))
                instrumentation.uiAutomation.executeShellCommand(
                    "input tap ${optionsTab.centerX()} ${optionsTab.centerY()}",
                ).use { it.close() }
                waitForBounds("Display")

                scenario.onActivity { resolveDisplayPreview?.invoke() }
                waitForStableBounds("Inspect")
            }
        } finally {
            previewFile.delete()
        }
    }

    private fun verifyOptionsSpace(eInk: Boolean) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        ActivityScenario.launch<IdleProbeActivity>(
            Intent(context, IdleProbeActivity::class.java).putExtra("scene_recovery", true),
        ).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    MaterialTheme {
                        ComposeReaderOptionsPanel(
                            state = ComposeReaderOptionsState(visible = true, mode = ReaderMode.WEBTOON),
                            callbacks = ComposeReaderOptionsCallbacks(),
                            title = "Zom 100: Bucket List of the Dead — Long Collector Title",
                            subtitle = "Chapter 1 · Page 3/42",
                            translationAvailable = true,
                            translationActive = false,
                            eInkMode = eInk,
                        )
                    }
                }
            }
            waitForStableBounds("Page")
            waitForStableBounds("Webtoon")

            val optionsTab = waitForBounds("Options")
            instrumentation.uiAutomation.executeShellCommand(
                "input tap ${optionsTab.centerX()} ${optionsTab.centerY()}",
            ).use { it.close() }

            val layout = waitForStableBounds("Layout")
            val screenshot = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
            try {
                if (InstrumentationRegistry.getArguments().getString("panelEvidence") == "true") {
                    File(context.cacheDir, "reader-options-expanded.png").outputStream().use {
                        screenshot.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                }
                assertTrue(
                    "Expanded settings start at ${layout.top}/${screenshot.height}; expected top half of window",
                    layout.top < screenshot.height * 0.42f,
                )
            } finally {
                screenshot.recycle()
            }

            // Switch to Navigate and verify header and Chapters/Pages/Bookmarks tabs do not overlap.
            val navigateTab = waitForBounds("Navigate")
            instrumentation.uiAutomation.executeShellCommand(
                "input tap ${navigateTab.centerX()} ${navigateTab.centerY()}",
            ).use { it.close() }
            val titleBounds = waitForStableBounds("Zom 100: Bucket List of the Dead — Long Collector Title")
            val chaptersTabBounds = waitForStableBounds("Chapters")
            assertTrue(
                "Chapter header (${titleBounds.bottom}) must sit strictly above Chapters tab (${chaptersTabBounds.top})",
                titleBounds.bottom <= chaptersTabBounds.top,
            )

            // Return to Page with a tap and verify Page actions remain reachable.
            val pageTab = waitForBounds("Page")
            instrumentation.uiAutomation.executeShellCommand(
                "input tap ${pageTab.centerX()} ${pageTab.centerY()}",
            ).use { it.close() }
            waitForStableBounds("Webtoon")
        }
    }

    private fun waitForBounds(text: String): Rect {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline) {
            automation.rootInActiveWindow?.let { root ->
                find(root, text)?.let { node ->
                    return Rect().also { node.getBoundsInScreen(it) }
                }
            }
            SystemClock.sleep(50)
        }
        val visible = mutableListOf<String>()
        automation.rootInActiveWindow?.let { collectTexts(it, visible) }
        error("Visible control not found: $text (visible=${visible.joinToString(" | ")})")
    }

    private fun collectTexts(node: AccessibilityNodeInfo, out: MutableList<String>) {
        if (node.isVisibleToUser) {
            node.text?.toString()?.takeIf { it.isNotBlank() }?.let { out.add(it) }
        }
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { collectTexts(it, out) }
        }
    }

    private fun waitForStableBounds(text: String): Rect {
        var previous = waitForBounds(text)
        var unchanged = 0
        val deadline = SystemClock.uptimeMillis() + 5_000
        while (SystemClock.uptimeMillis() < deadline) {
            SystemClock.sleep(50)
            val current = waitForBounds(text)
            unchanged = if (current == previous) unchanged + 1 else 0
            if (unchanged >= 6) return current
            previous = current
        }
        error("Control did not settle: $text")
    }

    private fun find(node: AccessibilityNodeInfo, text: String): AccessibilityNodeInfo? {
        node.refresh()
        if (node.isVisibleToUser && node.text?.toString() == text) return node
        for (index in 0 until node.childCount) {
            node.getChild(index)?.let { child -> find(child, text)?.let { return it } }
        }
        return null
    }
}
