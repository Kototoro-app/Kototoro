package org.skepsun.kototoro.reader.translate.domain

import android.graphics.Rect
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReaderTextMergeCoordinatorTest {

    private val rules = ReaderTextMergeRules { it.toInt() }
    private val coordinator = ReaderTextMergeCoordinator(
        shouldMergeFragments = rules::shouldMerge,
        mergeRects = { rects ->
            rect(rects.minOf { it.left }, rects.minOf { it.top }, rects.maxOf { it.right }, rects.maxOf { it.bottom })
        },
        composeMergedText = { group, _ -> group.sortedByDescending { it.rect.left }.joinToString("") { it.text } },
    )

    // Two vertical bubbles, two columns each, then a caption far below.
    private val lines = listOf(
        rect(140, 100, 170, 300),
        rect(100, 100, 130, 280),
        rect(440, 110, 470, 320),
        rect(400, 110, 430, 300),
        rect(100, 900, 400, 930),
    )

    @Test
    fun `lines are grouped into one region per bubble`() {
        val blocks = coordinator.mergeRegions(lines.map { TextRegion(it, confidence = 0.8f, detectorId = "dbnet") })

        assertEquals(
            listOf(listOf(100, 100, 170, 300), listOf(400, 110, 470, 320), listOf(100, 900, 400, 930)),
            blocks.map { it.rect.edges() },
        )
        assertTrue(blocks.all { it.detectorId == "text_block:dbnet" })
        assertEquals(TextDirectionHint.VERTICAL, blocks[0].directionHint)
        assertEquals(0.8f, blocks[0].confidence, 1e-4f)
    }

    @Test
    fun `grouping before and after recognition gives the same blocks`() {
        val before = coordinator.mergeRegions(lines.map { TextRegion(it) }).map { it.rect.edges() }
        val after = coordinator.merge(lines.mapIndexed { i, r -> TextFragment(r, "$i") }, "ja")

        assertEquals(before.toSet(), after.map { it.rect.edges() }.toSet())
        assertEquals(setOf("01", "23", "4"), after.map { it.text }.toSet())
    }

    @Test
    fun `uneven gaps between touching columns do not split a block`() {
        // Column gaps of 1, 4 and 1 px: the middle one is over the pruning ratio but still tiny.
        val columns = listOf(
            rect(200, 100, 230, 300), rect(169, 100, 199, 300), rect(135, 100, 165, 300), rect(104, 100, 134, 300),
        )

        assertEquals(1, coordinator.mergeRegions(columns.map { TextRegion(it) }).size)
        // Line recognizers keep their existing grouping.
        assertEquals(2, coordinator.merge(columns.map { TextFragment(it, "x") }, "ja").size)
    }

    @Test
    fun `lines are merged by the detected block they lie in`() {
        val blocks = listOf(
            // One block for both bubbles, which the distance rules would keep apart.
            TextRegion(rect(95, 95, 475, 325), detectorId = "bubble_detector:rtdetr:1"),
            TextRegion(rect(100, 1500, 300, 1600), detectorId = "bubble_detector:rtdetr:2"),
        )

        val assigned = assignLinesToBlocks(lines.map { TextRegion(it, detectorId = "dbnet") }, blocks)
        val merged = coordinator.merge(
            assigned.mapIndexed { i, line -> TextFragment(line.rect, "$i", detectorId = line.detectorId) },
            "ja",
        ).single()

        // The caption lies in no block.
        assertEquals(4, assigned.size)
        assertEquals("2301", merged.text)
        assertEquals("bubble_detector:rtdetr:1", merged.detectorId)
        assertTrue(assignLinesToBlocks(assigned, emptyList()).isEmpty())
    }

    @Test
    fun `a single rotated line keeps its quad`() {
        val quad = TextQuad(listOf(10f to 0f, 40f to 5f, 30f to 90f, 0f to 85f))
        val region = TextRegion(rect(0, 0, 40, 90), detectorId = "dbnet", isAxisAligned = false, quadPoints = quad)

        val block = coordinator.mergeRegions(listOf(region)).single()

        assertEquals(quad, block.quadPoints)
        assertFalse(block.isAxisAligned)
        assertTrue(coordinator.mergeRegions(emptyList()).isEmpty())
    }

    @Test
    fun `merging blocks a second time would join neighbouring bubbles`() {
        // The columns are too far apart to join, but the wider blocks are not.
        val bubbles = listOf(
            rect(100, 100, 130, 300), rect(140, 100, 170, 300),
            rect(215, 100, 245, 300), rect(255, 100, 285, 300),
        )
        val blocks = coordinator.mergeRegions(bubbles.map { TextRegion(it, detectorId = "dbnet") })

        assertEquals(2, blocks.size)
        assertEquals(1, coordinator.mergeRegions(blocks).size)
        assertTrue(blocks.all { isWholeBlockDetectorId(it.detectorId) })
    }

    @Test
    fun `only grouped and bubble regions skip the later merge`() {
        assertTrue(isWholeBlockDetectorId("bubble_detector:model:1"))
        assertFalse(isWholeBlockDetectorId("mlkit_block"))
        assertFalse(isWholeBlockDetectorId(""))
    }

    private fun Rect.edges() = listOf(left, top, right, bottom)

    // android.graphics.Rect is a stub in JVM tests.
    private fun rect(l: Int, t: Int, r: Int, b: Int): Rect = mockk<Rect> {
        every { width() } returns r - l
        every { height() } returns b - t
        every { centerX() } returns (l + r) / 2
        every { centerY() } returns (t + b) / 2
    }.apply {
        left = l
        top = t
        right = r
        bottom = b
    }
}
