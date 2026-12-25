package org.skepsun.kototoro.core.dictionary

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PresetGlossaryTest {
    @Test
    fun `terms exist for Japanese and Korean into Chinese only`() {
        assertEquals(32, PresetGlossary.terms("ja", "zh").size)
        assertEquals(28, PresetGlossary.terms("ko", "zh-Hans").size)
        assertEquals(PresetGlossary.size, PresetGlossary.terms("auto", "zh").map { it.original }.distinct().size)
        assertTrue(PresetGlossary.terms("ja", "en").isEmpty())
        assertTrue(PresetGlossary.terms("en", "zh").isEmpty())
        assertTrue(DictPair("討伐", "討伐") in PresetGlossary.terms("ja", "zh-TW"))
        assertTrue((PresetGlossary.terms("auto", "zh") + PresetGlossary.terms("auto", "zh-TW")).all { it in PresetGlossary })
    }

    @Test
    fun `a term within another word is not the term`() {
        assertTrue(PresetGlossary.occursAsWord("オーク", "オークが三体"))
        assertFalse(PresetGlossary.occursAsWord("オーク", "オークションで売れた"))
        assertTrue(PresetGlossary.occursAsWord("オーク", "オークションにオークが来た"))
        assertFalse(PresetGlossary.occursAsWord("メイド", "ハンドメイドなの"))
        assertTrue(PresetGlossary.occursAsWord("후배", "제 후배예요"))
        assertFalse(PresetGlossary.occursAsWord("집사", "모집사항"))
    }

    @Test
    fun `what the reader decided wins`() {
        val book = listOf(DictPair("勇者", "英雄"), DictPair("メイド", "女仆", excluded = true))
        val terms = PresetGlossary.extend(book, "ja", "zh")

        assertEquals(book, terms.take(2))
        assertEquals(32, terms.size)
    }

    @Test
    fun `words of the genre are not taken for names`() {
        for (word in listOf("エルフ", "スライム", "길드", "モンスター")) assertTrue(PresetGlossary.isCommonWord(word), word)
        for (word in listOf("シード", "アイリス", "")) assertEquals(false, PresetGlossary.isCommonWord(word), word)
    }
}
