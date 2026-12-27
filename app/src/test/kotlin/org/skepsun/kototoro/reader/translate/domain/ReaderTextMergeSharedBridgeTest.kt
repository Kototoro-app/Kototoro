package org.skepsun.kototoro.reader.translate.domain

import android.graphics.Rect
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReaderTextMergeSharedBridgeTest {
    private val rules = ReaderTextMergeRules { 3 }

    @Test
    fun `android rules share the iOS default thresholds`() {
        val verticalA = TextFragment(rect(0, 0, 22, 200), "あ")
        val verticalB = TextFragment(rect(36, 170, 58, 370), "い")
        val independentA = TextFragment(rect(0, 0, 22, 201), "あ")
        val independentB = TextFragment(rect(43, 0, 65, 201), "い")

        assertFalse(rules.shouldMerge(verticalA, verticalB))
        assertFalse(rules.shouldMerge(independentA, independentB))
    }

    @Test
    fun `vertical columns and horizontal rows merge through the shared rules`() {
        val verticalLeft = TextFragment(rect(0, 100, 30, 300), "左")
        val verticalRight = TextFragment(rect(40, 100, 70, 300), "右")
        val rowTop = TextFragment(rect(100, 100, 300, 122), "top")
        val rowBottom = TextFragment(rect(100, 132, 300, 154), "bottom")
        val mixed = TextFragment(rect(30, 90, 230, 112), "mixed")

        assertTrue(rules.shouldMerge(verticalLeft, verticalRight))
        assertTrue(rules.shouldMerge(rowTop, rowBottom))
        assertFalse(rules.shouldMerge(verticalLeft, mixed))
    }

    @Test
    fun `spacing option scales non-default merge distance`() {
        val a = TextMergeFragment(
            rect = TextRect(0f, 100f, 30f, 300f),
            text = "あ",
        )
        val b = TextMergeFragment(
            rect = TextRect(50f, 100f, 80f, 300f),
            text = "い",
        )

        assertTrue(ReaderTextMerge.shouldMerge(a, b, ReaderTextMerge.iosOptions(0.9f)))
        assertFalse(ReaderTextMerge.shouldMerge(a, b, ReaderTextMerge.iosOptions(0.5f)))
        assertTrue(ReaderTextMerge.shouldMerge(a, b, ReaderTextMerge.iosOptions(1.5f)))
    }

    @Test
    fun `quality filter wrapper rejects garbled and unchanged noise`() {
        assertTrue(ReaderTextFilter.isNoiseSourceText("......"))
        assertFalse(ReaderTextFilter.isNoiseSourceText("あっ..."))
        assertEquals(
            listOf("春天", "", ""),
            ReaderTextFilter.filterTranslations(
                sources = listOf("春", "12:34:56", "say"),
                translations = listOf("春天", "12:34:56", "\uFFFD\uFFFD"),
                sourceLang = "ja",
                targetLang = "zh",
                qualityFilterEnabled = true,
            ),
        )
    }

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
