package org.skepsun.kototoro.desktop.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.reader.ui.compose.design.ReaderChapterPanelHeader
import org.skepsun.kototoro.reader.ui.compose.design.ReaderPanelTabBar
import org.skepsun.kototoro.reader.ui.compose.panel.ReaderPanelHost
import org.skepsun.kototoro.reader.ui.compose.panel.ReaderPanelSurfaceMode
import org.skepsun.kototoro.reader.ui.compose.rememberMangaReaderPanelColors

/**
 * Verifies actual measured bounds inside [ReaderPanelHost] so the chapter title/subtitle row and
 * the Chapters / Pages / Bookmarks tab bar never overlap on narrow cover screens or at large text.
 */
@OptIn(ExperimentalTestApi::class)
class ReaderChapterHeaderBoundsTest {

    @Test
    fun `chapter header and tabs occupy non-intersecting vertical rows on cover width`() =
        runDesktopComposeUiTest(width = 411, height = 840) {
            setContent {
                DesktopTheme {
                    ReaderPanelHost(
                        colors = rememberMangaReaderPanelColors(DesktopReaderBackground.DARK.toShared()),
                        surfaceMode = ReaderPanelSurfaceMode.Opaque,
                        onDismissRequest = {},
                        openExpanded = true,
                        header = {
                            ReaderChapterPanelHeader(
                                title = "Zom 100: Bucket List of the Dead — Collector's Edition Very Long Title",
                                subtitle = "1 - Zom 100 - Bucket List of the Dead v01 (2021) · Ch. 1/24 Pg. 3/42",
                                modifier = Modifier.testTag("chapter-header-row"),
                            )
                            ReaderPanelTabBar(
                                labels = listOf("Chapters", "Pages", "Bookmarks"),
                                selectedIndex = 0,
                                onSelected = {},
                                modifier = Modifier.testTag("chapter-tabs-row"),
                            )
                        },
                    ) {
                        Box(Modifier.fillMaxSize()) { Text("Chapters body") }
                    }
                }
            }
            waitForIdle()
            val headerBounds = onNodeWithTag("chapter-header-row")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val tabsBounds = onNodeWithTag("chapter-tabs-row")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                headerBounds.bottom <= tabsBounds.top,
                "Expected header bottom (${headerBounds.bottom}) <= tabs top (${tabsBounds.top})",
            )
        }

    @Test
    fun `chapter header and tabs remain non-overlapping at 1_4x font scale on cover width`() =
        runDesktopComposeUiTest(width = 380, height = 840) {
            setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(baseDensity.density, fontScale = 1.4f),
                ) {
                    DesktopTheme {
                        ReaderPanelHost(
                            colors = rememberMangaReaderPanelColors(DesktopReaderBackground.DARK.toShared()),
                            surfaceMode = ReaderPanelSurfaceMode.Opaque,
                            onDismissRequest = {},
                            openExpanded = true,
                            header = {
                                ReaderChapterPanelHeader(
                                    title = "Very Long Manga Title That Wraps Or Ellipsizes Under Large Font Scale",
                                    subtitle = "Chapter 104 · Page 18/32 · 56%",
                                    modifier = Modifier.testTag("chapter-header-row"),
                                )
                                ReaderPanelTabBar(
                                    labels = listOf("Chapters", "Pages", "Bookmarks"),
                                    selectedIndex = 0,
                                    onSelected = {},
                                    modifier = Modifier.testTag("chapter-tabs-row"),
                                )
                            },
                        ) {
                            Box(Modifier.fillMaxSize()) { Text("Chapters body") }
                        }
                    }
                }
            }
            waitForIdle()
            val headerBounds = onNodeWithTag("chapter-header-row")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val tabsBounds = onNodeWithTag("chapter-tabs-row")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                headerBounds.bottom <= tabsBounds.top,
                "Expected header bottom (${headerBounds.bottom}) <= tabs top (${tabsBounds.top}) at 1.4x fontScale",
            )
        }
}
