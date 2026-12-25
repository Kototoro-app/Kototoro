package org.skepsun.kototoro.reader.translate.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PageTranslationPromptTest {
    @Test
    fun `texts are split without changing their order`() {
        val texts = (1..30).map { "line $it" }
        val groups = PageTranslationPrompt.split(texts)
        assertEquals(listOf(12, 12, 6), groups.map { it.size })
        assertEquals(texts, groups.flatten())

        val long = listOf("a".repeat(1000), "b".repeat(1000), "c", "d".repeat(3000), "e")
        assertEquals(listOf(1, 2, 1, 1), PageTranslationPrompt.split(long).map { it.size })
        assertTrue(PageTranslationPrompt.split(emptyList()).isEmpty())
    }

    @Test
    fun `prompt names the languages and puts every text on one line`() {
        val prompt = PageTranslationPrompt.build(listOf("待て\nよ", "え?"), "ja", "zh-TW")
        assertTrue("2 numbered lines of Japanese text" in prompt)
        assertTrue("colloquial Traditional Chinese." in prompt)
        assertTrue(prompt.endsWith("\n\n1. 待てよ\n2. え?"))
        assertTrue("1. wait for me" in PageTranslationPrompt.build(listOf("wait\nfor me"), "en", "zh"))
        assertTrue("colloquial Simplified Chinese." in PageTranslationPrompt.build(listOf("x"), "en", "zh"))
    }

    @Test
    fun `answers are matched by number`() {
        assertEquals(listOf("一", "二", "三"), PageTranslationPrompt.parse("1. 一\n2．二\n\n3、三", 3))
        assertEquals(listOf("一", null, "三"), PageTranslationPrompt.parse("译文：\n1. 一\n3. 三\n4. 四\n1. 壹", 3))
        assertEquals(listOf("one still one", "two"), PageTranslationPrompt.parse("1. one\nstill one\n2. two", 2))
        assertEquals(listOf("first", null), PageTranslationPrompt.parse("1. first\n2.", 2))
    }

    @Test
    fun `a single text may be answered without a number`() {
        assertEquals(listOf("等等"), PageTranslationPrompt.parse(" 等等\n", 1))
        assertEquals(listOf<String?>(null), PageTranslationPrompt.parse("", 1))
    }
}
