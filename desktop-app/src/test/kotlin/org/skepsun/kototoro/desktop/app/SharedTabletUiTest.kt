package org.skepsun.kototoro.desktop.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.ui.preview.*

class SharedTabletUiTest {
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `shared Android preview keeps actions reachable in short Windows windows`() {
        for (appearance in listOf(DesktopAppearance.LIGHT, DesktopAppearance.DARK)) {
            for (height in listOf(640, 300)) runDesktopComposeUiTest(width = 380, height = height) {
                var enabled by mutableStateOf(true)
                val actions = mutableListOf<String>()
                val data = TabletPreviewData(42, "作品标题", "作者", "来源", "简介".repeat(300),
                    (1..10).map { "标签 $it" }, "8.5", "10 章节", "连载中",
                    listOf(TabletPreviewSection("章节", listOf(TabletPreviewChapter(7, "第七章", "#7 · 作者")))))
                setContent {
                    DesktopTheme(appearance) {
                        TabletPreviewSurface {
                            TabletPreviewContent(data, TabletPreviewLabels("关闭", "阅读", "详情", "收藏", "失败", "重试"),
                                cover = { Box(it.background(Color.Blue)) }, icon = { ColorPainter(Color.White) },
                                onClose = { actions.add("close") }, onRead = { actions.add("read") },
                                onOpenDetails = { actions.add("details") }, onAddToFavorites = { actions.add("favourite") },
                                onOpenChapter = { actions.add("chapter:$it") }, controlsEnabled = enabled)
                        }
                    }
                }
                val header = onNodeWithTag("tablet-preview-header").fetchSemanticsNode().boundsInRoot
                assertEquals(if (height < 520) 132f else 200f, header.height)
                onNodeWithTag("details-close").performClick()
                onNodeWithTag("preview-read").performScrollTo().performClick()
                onNodeWithTag("details-expand").performScrollTo().performClick()
                onNodeWithTag("preview-favourite").performScrollTo().performClick()
                onNodeWithTag("preview-chapter:7").performScrollTo().performClick()
                assertEquals(listOf("close", "read", "details", "favourite", "chapter:7"), actions)
                if (appearance == DesktopAppearance.DARK) {
                    val heading = onNodeWithText("章节").performScrollTo().fetchSemanticsNode().boundsInRoot
                    val pixels = onRoot().captureToImage().toPixelMap()
                    assertTrue((heading.top.toInt() until heading.bottom.toInt()).any { y ->
                        (heading.left.toInt() until heading.right.toInt()).any { x ->
                            val pixel = pixels[x, y]
                            pixel.red + pixel.green + pixel.blue > 1.8f
                        }
                    }, "Dark preview chapter heading must contain a readable light foreground")
                }
                runOnIdle { enabled = false }
                onNodeWithTag("preview-read").performScrollTo().assertIsNotEnabled()
                onNodeWithTag("preview-favourite").assertIsNotEnabled()
            }
        }
    }

    /** Windows offers Android's session-only read from this card; Android's search preview leaves the slot empty. */
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `the shared preview offers the incognito action only when the host passes it`() {
        for (offered in listOf(false, true)) runDesktopComposeUiTest(width = 380, height = 640) {
            val actions = mutableListOf<String>()
            val data = TabletPreviewData(42, "作品标题", "作者", "来源", "简介",
                listOf("标签"), null, "10 章节", "连载中",
                listOf(TabletPreviewSection("章节", listOf(TabletPreviewChapter(7, "第七章", "#7 · 作者")))))
            val labels = TabletPreviewLabels("关闭", "阅读", "详情", "收藏", "失败", "重试", "无痕".takeIf { offered })
            setContent {
                DesktopTheme(DesktopAppearance.LIGHT) {
                    TabletPreviewSurface {
                        TabletPreviewContent(data, labels,
                            cover = { Box(it.background(Color.Blue)) }, icon = { ColorPainter(Color.White) },
                            onClose = { actions.add("close") }, onRead = { actions.add("read") },
                            onOpenDetails = { actions.add("details") }, onAddToFavorites = { actions.add("favourite") },
                            onOpenChapter = { actions.add("chapter:$it") },
                            onReadIncognito = if (offered) ({ actions.add("incognito") }) else null)
                    }
                }
            }
            if (offered) {
                onNodeWithText("无痕").assertExists()
                onNodeWithTag("preview-incognito").performScrollTo().performClick()
                assertEquals(listOf("incognito"), actions)
            } else {
                onNodeWithTag("preview-incognito").assertDoesNotExist()
                assertEquals(emptyList<String>(), actions)
            }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `showcase keeps Share, Favourite, Details and Close reachable across narrow widths, long labels and enlarged text`() {
        for (width in listOf(300, 360, 380)) {
            for (fontScale in listOf(1f, 1.6f)) {
                for (detailsLabel in listOf("Details", "Yksityiskohdat")) {
                    runDesktopComposeUiTest(width = width, height = 650) {
                        var shareClicks = 0
                        var favClicks = 0
                        var detailsClicks = 0
                        var closeClicks = 0
                        val data = TabletPreviewData(
                            1L, "Title", "Author", "Source", "Short.", emptyList(),
                            null, null, null, emptyList(),
                        )
                        val labels = TabletPreviewLabels(
                            close = "Close",
                            read = "Read",
                            details = detailsLabel,
                            addToFavorites = "Favourite",
                            unavailable = "Error",
                            retry = "Retry",
                            share = "Share",
                        )
                        setContent {
                            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
                                DesktopTheme(DesktopAppearance.DARK) {
                                    TabletPreviewSurface {
                                        TabletPreviewContent(
                                            data = data,
                                            labels = labels,
                                            cover = { Box(it.background(Color.Blue)) },
                                            icon = { ColorPainter(Color.White) },
                                            onClose = { closeClicks++ },
                                            onRead = {},
                                            onOpenDetails = { detailsClicks++ },
                                            onAddToFavorites = { favClicks++ },
                                            onOpenChapter = {},
                                            style = TabletPreviewCardStyle.APPLE_MUSIC,
                                            onShare = { shareClicks++ },
                                            shareIcon = { ColorPainter(Color.White) },
                                        )
                                    }
                                }
                            }
                        }
                        val shareBounds = onNodeWithTag("preview-share").fetchSemanticsNode().boundsInRoot
                        val favBounds = onNodeWithTag("preview-favourite").fetchSemanticsNode().boundsInRoot
                        val detailsBounds = onNodeWithTag("details-expand").fetchSemanticsNode().boundsInRoot
                        val closeBounds = onNodeWithTag("details-close").fetchSemanticsNode().boundsInRoot
                        assertTrue(shareBounds.width >= 32f, "Share width clipped at width=$width font=$fontScale details=$detailsLabel: $shareBounds")
                        assertTrue(favBounds.width >= 32f, "Favourite width clipped at width=$width font=$fontScale: $favBounds")
                        assertTrue(detailsBounds.width >= 60f, "Details width clipped at width=$width font=$fontScale: $detailsBounds")
                        assertTrue(closeBounds.width >= 32f, "Close width clipped at width=$width font=$fontScale: $closeBounds")

                        onNodeWithTag("preview-share").performTouchInput { click() }
                        onNodeWithTag("preview-favourite").performTouchInput { click() }
                        onNodeWithTag("details-expand").performTouchInput { click() }
                        onNodeWithTag("details-close").performTouchInput { click() }
                        runOnIdle {
                            assertEquals(1, shareClicks)
                            assertEquals(1, favClicks)
                            assertEquals(1, detailsClicks)
                            assertEquals(1, closeClicks)
                        }
                    }
                }
            }
        }

        // Omitting onShare removes the Share action cleanly while keeping Favourite, Details, and Close active.
        runDesktopComposeUiTest(width = 300, height = 650) {
            var favClicks = 0
            var detailsClicks = 0
            var closeClicks = 0
            val data = TabletPreviewData(1L, "Title", "Author", "Source", "Short.", emptyList(), null, null, null, emptyList())
            val labels = TabletPreviewLabels("Close", "Read", "Yksityiskohdat", "Favourite", "Error", "Retry", share = "Share")
            setContent {
                DesktopTheme(DesktopAppearance.DARK) {
                    TabletPreviewSurface {
                        TabletPreviewContent(
                            data = data,
                            labels = labels,
                            cover = { Box(it.background(Color.Blue)) },
                            icon = { ColorPainter(Color.White) },
                            onClose = { closeClicks++ },
                            onRead = {},
                            onOpenDetails = { detailsClicks++ },
                            onAddToFavorites = { favClicks++ },
                            onOpenChapter = {},
                            style = TabletPreviewCardStyle.APPLE_MUSIC,
                            onShare = null,
                            shareIcon = null,
                        )
                    }
                }
            }
            onNodeWithTag("preview-share").assertDoesNotExist()
            onNodeWithTag("preview-favourite").performTouchInput { click() }
            onNodeWithTag("details-expand").performTouchInput { click() }
            onNodeWithTag("details-close").performTouchInput { click() }
            runOnIdle {
                assertEquals(1, favClicks)
                assertEquals(1, detailsClicks)
                assertEquals(1, closeClicks)
            }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `tall previews keep Close pinned and clickable after scrolling to the last chapter`() {
        val chapters = (1..6).map { TabletPreviewChapter(it.toLong(), "Chapter $it", "metadata") }
        val data = TabletPreviewData(
            id = 34L,
            title = "Window",
            authors = "Author",
            sourceTitle = "Source",
            description = "Description ".repeat(40),
            tags = listOf("tag"),
            ratingText = "7.5",
            chapterCountText = "24 chapters",
            statusLabel = "Ongoing",
            chapterSections = listOf(
                TabletPreviewSection("Latest", chapters.take(3), "24 chapters"),
                TabletPreviewSection("First", chapters.drop(3)),
            ),
            chapterCountValue = "24",
            updatedText = "22 Nov 2026",
        )
        val labels = TabletPreviewLabels("Close", "Read", "Details", "Fav", "Error", "Retry")

        for (style in TabletPreviewCardStyle.entries) {
            runDesktopComposeUiTest(width = 360, height = 640) {
                var closeClicks = 0
                var lastChapterClicks = 0
                setContent {
                    DesktopTheme(DesktopAppearance.DARK) {
                        TabletPreviewSurface {
                            TabletPreviewContent(
                                data = data,
                                labels = labels,
                                cover = { Box(it.background(Color.Blue)) },
                                icon = { ColorPainter(Color.White) },
                                onClose = { closeClicks++ },
                                onRead = {},
                                onOpenDetails = {},
                                onAddToFavorites = {},
                                onOpenChapter = { if (it == 6L) lastChapterClicks++ },
                                style = style,
                            )
                        }
                    }
                }
                onNodeWithTag("details-close").performTouchInput { click() }
                runOnIdle { assertEquals(1, closeClicks) }

                onNodeWithTag("preview-chapter:6").performScrollTo().performTouchInput { click() }
                val closeBounds = onNodeWithTag("details-close").fetchSemanticsNode().boundsInRoot
                assertTrue(closeBounds.width >= 32f && closeBounds.height >= 32f, "Close disappeared for $style: $closeBounds")
                assertTrue(closeBounds.top >= 0f && closeBounds.bottom <= 640f, "Close offscreen for $style: $closeBounds")
                onNodeWithTag("details-close").performTouchInput { click() }
                runOnIdle {
                    assertEquals(1, lastChapterClicks)
                    assertEquals(2, closeClicks)
                }
            }
        }

        // Compact-height smoke check ensures the tall-layout fix does not strand compact controls.
        for (style in TabletPreviewCardStyle.entries) {
            runDesktopComposeUiTest(width = 380, height = 300) {
                val actions = mutableListOf<String>()
                val compactData = TabletPreviewData(
                    42L, "Title", "Author", "Source", "One line.", emptyList(),
                    null, null, null, listOf(TabletPreviewSection("Chapters", listOf(TabletPreviewChapter(1L, "First chapter", "")))),
                )
                setContent {
                    DesktopTheme(DesktopAppearance.LIGHT) {
                        TabletPreviewSurface {
                            TabletPreviewContent(
                                data = compactData,
                                labels = labels,
                                cover = { Box(it.background(Color.Blue)) },
                                icon = { ColorPainter(Color.White) },
                                onClose = { actions.add("close") },
                                onRead = { actions.add("read") },
                                onOpenDetails = { actions.add("details") },
                                onAddToFavorites = { actions.add("favourite") },
                                onOpenChapter = { actions.add("chapter:$it") },
                                style = style,
                            )
                        }
                    }
                }
                listOf("details-close", "preview-read", "details-expand", "preview-favourite", "preview-chapter:1")
                    .forEach { tag ->
                        val node = onNodeWithTag(tag)
                        if (hasAnyAncestor(hasScrollAction()).matches(node.fetchSemanticsNode())) {
                            node.performScrollTo()
                        }
                        node.assertIsDisplayed().performTouchInput { click() }
                    }
                runOnIdle {
                    assertEquals(listOf("close", "read", "details", "favourite", "chapter:1"), actions)
                }
            }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `inspector dock clears the last chapter with incognito and enlarged font`() {
        val chapters = (1..6).map { TabletPreviewChapter(it.toLong(), "Chapter $it", "metadata") }
        val data = TabletPreviewData(
            id = 55L,
            title = "Inspector Title",
            authors = "Author",
            sourceTitle = "Source",
            description = "Description ".repeat(24),
            tags = listOf("Action"),
            ratingText = "8.8",
            chapterCountText = "6 chapters",
            statusLabel = "Ongoing",
            chapterSections = listOf(TabletPreviewSection("Chapters", chapters)),
        )
        val labels = TabletPreviewLabels(
            close = "Close",
            read = "Read",
            details = "Details",
            addToFavorites = "Fav",
            unavailable = "Error",
            retry = "Retry",
            incognito = "Read incognito",
        )
        runDesktopComposeUiTest(width = 360, height = 640) {
            var chapterClicks = 0
            var incognitoClicks = 0
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(1f, 1.6f)) {
                    DesktopTheme(DesktopAppearance.DARK) {
                        TabletPreviewSurface {
                            TabletPreviewContent(
                                data = data,
                                labels = labels,
                                cover = { Box(it.background(Color.Blue)) },
                                icon = { ColorPainter(Color.White) },
                                onClose = {},
                                onRead = {},
                                onOpenDetails = {},
                                onAddToFavorites = {},
                                onOpenChapter = { if (it == 6L) chapterClicks++ },
                                onReadIncognito = { incognitoClicks++ },
                                style = TabletPreviewCardStyle.APPLE_TV,
                            )
                        }
                    }
                }
            }
            onNodeWithTag("preview-chapter:6").performScrollTo().performTouchInput { click() }
            onNodeWithTag("preview-incognito").performTouchInput { click() }
            runOnIdle {
                assertEquals(1, chapterClicks)
                assertEquals(1, incognitoClicks)
            }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `held touch on preview body keeps header stationary across all styles`() {
        val data = TabletPreviewData(1L, "Title", "Author", "Source", "Description", emptyList(), null, null, null, emptyList())
        val labels = TabletPreviewLabels("Close", "Read", "Details", "Fav", "Error", "Retry")
        for (style in TabletPreviewCardStyle.entries) {
            runDesktopComposeUiTest(width = 420, height = 680) {
                setContent {
                    DesktopTheme(DesktopAppearance.DARK) {
                        Box(Modifier.fillMaxSize()) {
                            TabletPreviewSurface {
                                TabletPreviewContent(
                                    data = data,
                                    labels = labels,
                                    cover = { Box(it.background(Color.Blue)) },
                                    icon = { ColorPainter(Color.White) },
                                    onClose = {},
                                    onRead = {},
                                    onOpenDetails = {},
                                    onAddToFavorites = {},
                                    onOpenChapter = {},
                                    style = style,
                                )
                            }
                        }
                    }
                }
                val content = onNodeWithTag("tablet-preview-content")
                val close = onNodeWithTag("details-close")
                val before = close.fetchSemanticsNode().boundsInRoot
                content.performTouchInput { down(bottomCenter.copy(y = bottomCenter.y - 135f)) }
                mainClock.advanceTimeBy(400)
                waitForIdle()
                val during = close.fetchSemanticsNode().boundsInRoot
                content.performTouchInput { up() }
                assertEquals(before, during, "Held touch moved header for $style")
            }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `showcase and inspector keep content rating readable across narrow widths, enlarged text and layout directions`() {
        val data = TabletPreviewData(
            id = 1L,
            title = "Chainsaw Man",
            authors = "Tatsuki Fujimoto",
            sourceTitle = "Toonkotsu",
            description = "One line.",
            tags = emptyList(),
            ratingText = null,
            chapterCountText = null,
            statusLabel = null,
            chapterSections = emptyList(),
            altTitle = "Chainsaw Man alternative",
            contentRatingLabel = "Suggestive",
        )
        val labels = TabletPreviewLabels("Close", "Read", "Yksityiskohdat", "Favourite", "Unavailable", "Retry")
        for (width in listOf(300, 360)) {
            for (fontScale in listOf(1.0f, 1.6f, 2.0f)) {
                for (style in listOf(
                    TabletPreviewCardStyle.APPLE_BOOKS,
                    TabletPreviewCardStyle.APPLE_TV,
                    TabletPreviewCardStyle.APPLE_MUSIC,
                )) {
                    for (direction in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
                        runDesktopComposeUiTest(width = width, height = 640) {
                            setContent {
                                CompositionLocalProvider(
                                    LocalDensity provides Density(1f, fontScale),
                                    LocalLayoutDirection provides direction,
                                ) {
                                    DesktopTheme(DesktopAppearance.LIGHT) {
                                        TabletPreviewSurface {
                                            TabletPreviewContent(
                                                data = data,
                                                labels = labels,
                                                cover = { Box(it.background(Color.White)) },
                                                icon = { ColorPainter(Color.Black) },
                                                onClose = {},
                                                onRead = {},
                                                onOpenDetails = {},
                                                onAddToFavorites = {},
                                                onOpenChapter = {},
                                                style = style,
                                                onShare = {},
                                                shareIcon = { ColorPainter(Color.Blue) },
                                            )
                                        }
                                    }
                                }
                            }
                            val ratingNode = onNodeWithText("Suggestive", useUnmergedTree = true)
                            val ratingBounds = ratingNode.fetchSemanticsNode().boundsInRoot
                            val textLayouts = mutableListOf<TextLayoutResult>()
                            ratingNode.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(textLayouts) }
                            val textLayout = textLayouts.single()
                            val sourceBounds = onNodeWithText("Toonkotsu", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                            val closeBounds = onNodeWithTag("details-close").fetchSemanticsNode().boundsInRoot

                            assertTrue(
                                textLayout.size.width > 0 &&
                                    !textLayout.isLineEllipsized(0) &&
                                    textLayout.getLineEnd(0, visibleEnd = true) == "Suggestive".length,
                                "Rating clipped/ellipsized for style=$style dir=$direction width=$width font=$fontScale: " +
                                    "width=${textLayout.size.width}, visibleEnd=${textLayout.getLineEnd(0, visibleEnd = true)}",
                            )
                            assertTrue(
                                ratingBounds.width > 0f &&
                                    ratingBounds.height > 0f &&
                                    ratingBounds.left >= 0f &&
                                    ratingBounds.right <= width.toFloat(),
                                "Rating out of bounds for style=$style dir=$direction width=$width font=$fontScale: $ratingBounds",
                            )
                            assertTrue(
                                sourceBounds.width > 0f &&
                                    sourceBounds.height > 0f &&
                                    sourceBounds.left >= 0f &&
                                    sourceBounds.right <= width.toFloat(),
                                "Source out of bounds for style=$style dir=$direction width=$width font=$fontScale: $sourceBounds",
                            )
                            assertTrue(
                                closeBounds.width > 0f && closeBounds.height > 0f && !ratingBounds.overlaps(closeBounds),
                                "Rating overlaps Close for style=$style dir=$direction width=$width font=$fontScale: rating=$ratingBounds close=$closeBounds",
                            )
                        }
                    }
                }
            }
        }
        for (style in listOf(TabletPreviewCardStyle.APPLE_TV, TabletPreviewCardStyle.APPLE_MUSIC)) {
            for (direction in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
                runDesktopComposeUiTest(width = 300, height = 640) {
                    setContent {
                        CompositionLocalProvider(
                            LocalDensity provides Density(1f, 1.6f),
                            LocalLayoutDirection provides direction,
                        ) {
                            DesktopTheme(DesktopAppearance.LIGHT) {
                                TabletPreviewSurface {
                                    TabletPreviewContent(
                                        data = data.copy(sourceTitle = "Long Extension Source Name"),
                                        labels = labels,
                                        cover = { Box(it.background(Color.White)) },
                                        icon = { ColorPainter(Color.Black) },
                                        onClose = {},
                                        onRead = {},
                                        onOpenDetails = {},
                                        onAddToFavorites = {},
                                        onOpenChapter = {},
                                        style = style,
                                        onShare = {},
                                        shareIcon = { ColorPainter(Color.Blue) },
                                    )
                                }
                            }
                        }
                    }
                    val ratingNode = onNodeWithText("Suggestive", useUnmergedTree = true)
                    val ratingBounds = ratingNode.fetchSemanticsNode().boundsInRoot
                    val textLayouts = mutableListOf<TextLayoutResult>()
                    ratingNode.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(textLayouts) }
                    val textLayout = textLayouts.single()
                    val closeBounds = onNodeWithTag("details-close").fetchSemanticsNode().boundsInRoot

                    assertTrue(
                        textLayout.size.width > 0 &&
                            !textLayout.isLineEllipsized(0) &&
                            textLayout.getLineEnd(0, visibleEnd = true) == "Suggestive".length,
                        "Long-source rating clipped for style=$style dir=$direction",
                    )
                    assertTrue(
                        ratingBounds.width > 0f &&
                            ratingBounds.height > 0f &&
                            ratingBounds.left >= 0f &&
                            ratingBounds.right <= 300f &&
                            closeBounds.width > 0f &&
                            !ratingBounds.overlaps(closeBounds),
                        "Long-source rating invalid bounds=$ratingBounds close=$closeBounds",
                    )
                }
            }
        }
    }
}
