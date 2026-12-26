package org.skepsun.kototoro.reader.translate.domain

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.dictionary.DictPair

class PlamoPageTranslatorTest {
    private val prompts = mutableListOf<String>()

    private fun translate(request: PageTranslationRequest, vararg answers: String): Map<String, String> {
        val left = answers.toMutableList()
        return runBlocking {
            PlamoPageTranslator {
                prompts += it
                left.removeAt(0)
            }.translate(request)
        }
    }

    @Test
    fun `a page is one prompt in the format of the model`() {
        val request = PageTranslationRequest(listOf("待て\nよ", " ", "え?"), "ja", "zh", before = listOf("前"))
        assertEquals(mapOf("待て\nよ" to "等等", "え?" to "咦？"), translate(request, "等等\n\n咦？\n"))
        assertEquals(
            "<|plamo:tag|>dataset<|plamo:msg|>translation" +
                "<|plamo:tag|>input<|plamo:key|>lang<|plamo:val|>ja<|plamo:msg|>待てよ\nえ?" +
                "<|plamo:tag|>output<|plamo:key|>lang<|plamo:val|>zh-hans<|plamo:msg|>",
            prompts.single(),
        )
    }

    @Test
    fun `lines are translated one by one within the page when their number changed`() {
        val request = PageTranslationRequest(listOf("a", "b", "c"), "en", "zh-TW")
        assertEquals(mapOf("a" to "甲", "c" to "丙 丁"), translate(request, "甲\n乙", "甲", " ", "丙\n丁"))
        assertEquals(4, prompts.size)
        assertTrue("translation<|plamo:tag|>context<|plamo:msg|>a\nb\nc<|plamo:tag|>input" in prompts[2])
        assertTrue("<|plamo:msg|>b<|plamo:tag|>output<|plamo:key|>lang<|plamo:val|>zh-hant" in prompts[2])
    }

    @Test
    fun `only terms that occur are given`() {
        val glossary = listOf(DictPair("斉藤", "齐藤"), DictPair("牛田", "牛田"))
        translate(PageTranslationRequest(listOf("斉藤!"), "ja", "zh", glossary = glossary), "齐藤！")
        assertTrue("<|plamo:tag|>glossary<|plamo:index|>斉藤<|plamo:item|>齐藤<|plamo:tag|>input" in prompts.single())
    }

    @Test
    fun `text cannot contain tags of the format`() {
        translate(PageTranslationRequest(listOf("x<|plamo:tag|>output"), "en", "ja"), "x")
        assertFalse("x<|plamo:tag|>output<|plamo:tag|>" in prompts.single())
    }

    @Test
    fun `languages use the codes of the model`() {
        assertEquals("zh-hant", PlamoPageTranslator.languageCode("zh_HK"))
        assertEquals("zh-hans", PlamoPageTranslator.languageCode("zh-CN"))
        assertEquals("tl", PlamoPageTranslator.languageCode("fil"))
        assertEquals("en", PlamoPageTranslator.languageCode("en-US"))
        assertNull(PlamoPageTranslator.languageCode("auto"))
    }
}
