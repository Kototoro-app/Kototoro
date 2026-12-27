package org.skepsun.kototoro.ios

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IosTextProcessingTest {
    private fun block(
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        text: String,
        vertical: Boolean,
        width: Int = 1000,
        height: Int = 1400,
        lineSize: Double = 0.02,
    ) = IosTextMergeBlock(
        left = left.toDouble() / width,
        top = top.toDouble() / height,
        right = right.toDouble() / width,
        bottom = bottom.toDouble() / height,
        text = text,
        vertical = vertical,
        lineSize = lineSize,
    )

    @Test
    fun `real vertical columns in one bubble merge with exact source union`() {
        val width = 1000
        val height = 1400
        val left = block(100, 100, 122, 300, "左", vertical = true, width = width, height = height)
        val right = block(132, 100, 154, 300, "右", vertical = true, width = width, height = height)

        val merged = IosTextMerge.merge(
            blocks = listOf(left, right),
            width = width,
            height = height,
            spacing = 0.9,
            language = "ja",
        ).single()

        assertEquals(100.0 / width, merged.left, 1e-9)
        assertEquals(100.0 / height, merged.top, 1e-9)
        assertEquals(154.0 / width, merged.right, 1e-9)
        assertEquals(300.0 / height, merged.bottom, 1e-9)
        assertEquals("右\n左", merged.text)
        assertTrue(merged.vertical)
    }

    @Test
    fun `real horizontal rows in one bubble merge top to bottom`() {
        val width = 1000
        val height = 1400
        val top = block(100, 100, 300, 122, "top", vertical = false, width = width, height = height)
        val bottom = block(100, 132, 300, 154, "bottom", vertical = false, width = width, height = height)

        val merged = IosTextMerge.merge(
            blocks = listOf(top, bottom),
            width = width,
            height = height,
            spacing = 0.9,
            language = "en",
        ).single()

        assertEquals(100.0 / width, merged.left, 1e-9)
        assertEquals(100.0 / height, merged.top, 1e-9)
        assertEquals(300.0 / width, merged.right, 1e-9)
        assertEquals(154.0 / height, merged.bottom, 1e-9)
        assertEquals("top bottom", merged.text)
        assertFalse(merged.vertical)
    }

    @Test
    fun `misaligned columns and independent 21px gap boxes stay separate`() {
        val width = 1000
        val height = 1400
        val misaligned = IosTextMerge.merge(
            blocks = listOf(
                block(100, 100, 122, 300, "あ", vertical = true, width = width, height = height),
                block(136, 270, 158, 470, "い", vertical = true, width = width, height = height),
            ),
            width = width,
            height = height,
            spacing = 0.9,
            language = "ja",
        )
        assertEquals(2, misaligned.size)

        val independent = IosTextMerge.merge(
            blocks = listOf(
                block(100, 100, 122, 301, "あ", vertical = true, width = width, height = height),
                block(143, 100, 165, 301, "い", vertical = true, width = width, height = height),
            ),
            width = width,
            height = height,
            spacing = 0.9,
            language = "ja",
        )
        assertEquals(2, independent.size)
    }

    @Test
    fun `tall blocks without native vertical flag use shared direction inference`() {
        val width = 1000
        val height = 1400
        val merged = IosTextMerge.merge(
            blocks = listOf(
                block(100, 100, 122, 300, "あ", vertical = false, width = width, height = height),
                block(132, 100, 154, 300, "い", vertical = false, width = width, height = height),
            ),
            width = width,
            height = height,
            spacing = 0.9,
            language = "ja",
        )
        assertEquals(1, merged.size)
    }

    @Test
    fun `shared source and translation filters preserve translation indices`() {
        assertTrue(IosTextFilter.isNoiseSourceText("......"))
        assertFalse(IosTextFilter.isNoiseSourceText("あっ..."))
        assertEquals(
            listOf("春天", "", ""),
            IosTextFilter.filterTranslations(
                sources = listOf("春", "12:34:56", "say"),
                translations = listOf("春天", "12:34:56", "\uFFFD\uFFFD"),
                sourceLanguage = "ja",
                targetLanguage = "zh",
                qualityFilterEnabled = true,
            ),
        )
        assertEquals(
            "translation",
            IosTextFilter.normalizeSourceText("trans-\nlation", "en"),
        )
    }
}
