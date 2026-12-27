package org.skepsun.kototoro.reader.translate.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReaderTextFilterTest {
    @Test
    fun `source noise filter keeps short and meaningful dialogue`() {
        listOf("今", "あっ...", "えー・・・", "卒......", "......か......", "ええええー!?")
            .forEach { assertFalse(ReaderTextFilter.isNoiseSourceText(it), it) }
        listOf("", "......", "・・・", "!?", "……!?", "ああああああ", "ハハハハハ……")
            .forEach { assertTrue(ReaderTextFilter.isNoiseSourceText(it), it) }
    }

    @Test
    fun `garbled and unchanged translations are rejected only when quality filter is on`() {
        assertEquals(true, ReaderTextFilter.isAcceptableTranslation("春", "spring", "ja", "en", true))
        assertEquals(true, ReaderTextFilter.isAcceptableTranslation("春", "春", "ja", "en", true))
        assertEquals(false, ReaderTextFilter.isAcceptableTranslation("12:34:56", "12:34:56", "en", "zh", true))
        assertEquals(true, ReaderTextFilter.isAcceptableTranslation("12:34:56", "12:34:56", "en", "zh", false))
        assertEquals(false, ReaderTextFilter.isAcceptableTranslation("春", "...", "ja", "en", false))
        assertEquals(false, ReaderTextFilter.isAcceptableTranslation("春", "…", "ja", "en", true))
    }

    @Test
    fun `render quality filter drops garbled text and preserves indices`() {
        val sources = listOf("春", "12:34:56", "say", "long")
        val translations = listOf("春天", "12:34:56", "\uFFFD\uFFFD", "这是一个很长的正常译文。")

        assertEquals(
            listOf("春天", "", "", "这是一个很长的正常译文。"),
            ReaderTextFilter.filterTranslations(sources, translations, "ja", "zh", qualityFilterEnabled = true),
        )
        assertEquals(
            listOf("春天", "12:34:56", "\uFFFD\uFFFD", "这是一个很长的正常译文。"),
            ReaderTextFilter.filterTranslations(sources, translations, "ja", "zh", qualityFilterEnabled = false),
        )
        assertTrue(ReaderTextFilter.isLikelyGarbledText("\uFFFD\uFFFD"))
        assertFalse(ReaderTextFilter.isLikelyGarbledText("这是一个很长的正常译文。"))
    }

    @Test
    fun `source normalization joins hyphenated lines without changing Japanese`() {
        assertEquals("translation", ReaderTextMerge.normalizeSourceText("trans-\nlation", "en"))
        assertEquals("a  b", ReaderTextMerge.normalizeSourceText("  a  b  ", "ja"))
        assertEquals("日本語", ReaderTextMerge.normalizeSourceText("  日本語  ", "ja"))
    }
}
