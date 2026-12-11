package org.skepsun.kototoro.reader.novel.compose

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.reader.novel.tts.TtsState

class NovelTtsScrollHelperTest {

    @Test
    fun `resolveFirstVisibleNovelTextAnchor skips image blocks and finds first visible line in long paragraph`() {
        val visibleItems = listOf(
            VisibleNovelTextBlockSnapshot(
                windowIndex = 0,
                chapterId = 101L,
                chapterIndex = 0,
                isTextBlock = false,
                sourceRange = 0..10,
                originalLength = 10,
                indentLength = 0,
                itemOffsetPx = -20,
                itemSizePx = 300,
            ),
            VisibleNovelTextBlockSnapshot(
                windowIndex = 1,
                chapterId = 101L,
                chapterIndex = 0,
                isTextBlock = true,
                sourceRange = 20..119,
                originalLength = 100,
                indentLength = 2,
                itemOffsetPx = -120,
                itemSizePx = 400,
                textTopInItemPx = 0f,
                textHeightPx = 380f,
                firstVisibleRenderedOffset = { localY ->
                    // Simulated wrapped paragraph scrolled 120px past top -> rendered offset 34 (2 indent + 32 chars)
                    if (localY >= 100f) 34 else 0
                },
            ),
        )

        val anchor = resolveFirstVisibleNovelTextAnchor(visibleItems, viewportTopPx = 0)
        assertEquals(NovelTtsVisibleAnchor(chapterId = 101L, chapterIndex = 0, sourceOffset = 52), anchor)
    }

    @Test
    fun `resolveFirstVisibleNovelTextAnchor skips item whose text is scrolled past top and only spacing remains`() {
        val visibleItems = listOf(
            VisibleNovelTextBlockSnapshot(
                windowIndex = 0,
                chapterId = 101L,
                chapterIndex = 0,
                isTextBlock = true,
                sourceRange = 0..49,
                originalLength = 50,
                indentLength = 2,
                itemOffsetPx = -190,
                itemSizePx = 210,
                textTopInItemPx = 0f,
                textHeightPx = 180f,
                firstVisibleRenderedOffset = { 48 },
            ),
            VisibleNovelTextBlockSnapshot(
                windowIndex = 1,
                chapterId = 102L,
                chapterIndex = 1,
                isTextBlock = true,
                sourceRange = 0..39,
                originalLength = 40,
                indentLength = 2,
                itemOffsetPx = 30,
                itemSizePx = 180,
                textTopInItemPx = 60f,
                textHeightPx = 120f,
                firstVisibleRenderedOffset = { 0 },
            ),
        )

        val anchor = resolveFirstVisibleNovelTextAnchor(visibleItems, viewportTopPx = 0)
        assertEquals(NovelTtsVisibleAnchor(chapterId = 102L, chapterIndex = 1, sourceOffset = 0), anchor)
    }

    @Test
    fun `resolveFirstVisibleNovelTextAnchor skips a table cell above the viewport in the same item`() {
        val firstCell = VisibleNovelTextBlockSnapshot(
            windowIndex = 0,
            chapterId = 101L,
            chapterIndex = 0,
            isTextBlock = true,
            sourceRange = 20..29,
            originalLength = 10,
            indentLength = 0,
            itemOffsetPx = -55,
            itemSizePx = 120,
            textTopInItemPx = 10f,
            textHeightPx = 30f,
        )
        val visibleCell = firstCell.copy(
            sourceRange = 40..49,
            textTopInItemPx = 45f,
            firstVisibleRenderedOffset = { localY -> if (localY >= 10f) 4 else 0 },
        )

        assertEquals(
            NovelTtsVisibleAnchor(chapterId = 101L, chapterIndex = 0, sourceOffset = 44),
            resolveFirstVisibleNovelTextAnchor(listOf(firstCell, visibleCell)),
        )
    }

    @Test
    fun `computeNovelTtsLocalHighlightRange accounts for paragraph indent`() {
        val local = computeNovelTtsLocalHighlightRange(
            sourceRange = 100..109,
            highlightRange = 100..109,
            textLength = 12,
            indentDelta = 2,
        )
        assertEquals(2 until 12, local)
        assertNull(
            computeNovelTtsLocalHighlightRange(
                sourceRange = 100..109,
                highlightRange = 120..130,
                textLength = 12,
                indentDelta = 2,
            ),
        )
    }

    @Test
    fun `findNovelTtsTargetBlockIndex isolates overlapping ranges by chapterId`() {
        val blocks = listOf(
            101L to (0..50),
            101L to (51..100),
            102L to (0..50),
            102L to (51..100),
        )

        assertEquals(2, findNovelTtsTargetBlockIndex(blocks, chapterId = 102L, highlightRange = 10..25))
        assertEquals(1, findNovelTtsTargetBlockIndex(blocks, chapterId = 101L, highlightRange = 60..75))
    }

    @Test
    fun `resolveNovelTtsViewportFollow only scrolls when spoken block or line leaves viewport`() {
        assertEquals(
            NovelTtsViewportFollowDecision.InViewport,
            resolveNovelTtsViewportFollow(
                targetBlockIndex = 3,
                visibleItemOffsetPx = 200,
                visibleItemSizePx = 120,
                viewportTopPx = 0,
                viewportBottomPx = 1000,
                spokenLineTopInTextPx = 20f,
                spokenLineBottomInTextPx = 60f,
            ),
        )

        assertEquals(
            NovelTtsViewportFollowDecision.ScrollToBlock(blockIndex = 4, scrollOffsetPx = 0),
            resolveNovelTtsViewportFollow(
                targetBlockIndex = 4,
                visibleItemOffsetPx = null,
                visibleItemSizePx = null,
                viewportTopPx = 0,
                viewportBottomPx = 1000,
            ),
        )

        assertEquals(
            NovelTtsViewportFollowDecision.ScrollToBlock(blockIndex = 3, scrollOffsetPx = 900),
            resolveNovelTtsViewportFollow(
                targetBlockIndex = 3,
                visibleItemOffsetPx = 150,
                visibleItemSizePx = 1200,
                viewportTopPx = 0,
                viewportBottomPx = 1000,
                textTopInItemPx = 0f,
                spokenLineTopInTextPx = 900f,
                spokenLineBottomInTextPx = 950f,
            ),
        )
    }

    @Test
    fun `viewModel tracks ttsHighlightChapterId and visible anchor provider`() {
        val viewModel = NovelComposeReaderViewModel()
        viewModel.publishTtsState(TtsState.PLAYING)
        viewModel.publishTtsHighlight(10..20, chapterId = 99L)
        assertEquals(99L, viewModel.uiState.value.ttsHighlightChapterId)
        assertEquals(10..20, viewModel.uiState.value.ttsHighlightRange)

        viewModel.publishTtsState(TtsState.IDLE)
        assertNull(viewModel.uiState.value.ttsHighlightChapterId)
        assertNull(viewModel.uiState.value.ttsHighlightRange)

        val expectedAnchor = NovelTtsVisibleAnchor(chapterId = 99L, chapterIndex = 2, sourceOffset = 345)
        viewModel.bindVisibleTtsAnchorProvider { expectedAnchor }
        assertEquals(expectedAnchor, viewModel.resolveVisibleTtsAnchor())
        viewModel.bindVisibleTtsAnchorProvider(null)
        assertNull(viewModel.resolveVisibleTtsAnchor())
    }
}
