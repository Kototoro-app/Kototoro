package org.skepsun.kototoro.reader.translate.domain

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.dictionary.DictPair
import java.util.Locale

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
        assertTrue(
            prompt.endsWith(
                "\n\n1. 待てよ\n2. え?\n\nWrite the translations in Traditional Chinese only, never in Japanese.",
            ),
        )
        assertTrue(PageTranslationPrompt.build(listOf("x"), "auto", "zh").endsWith("in Simplified Chinese only."))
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

    @Test
    fun `earlier lines and matching terms come before the lines to translate`() {
        val prompt = PageTranslationPrompt.build(
            texts = listOf("私は山城恋"),
            sourceLang = "ja",
            targetLang = "zh",
            before = (1..20).map { "前$it" } + listOf("違\nう", " "),
            glossary = listOf(
                DictPair("山城恋", "山城恋"),
                DictPair("若雲", "若云"),
                DictPair("私", "我", excluded = true),
            ),
        )
        assertTrue("terms:\n山城恋 = 山城恋\n\nThe lines just before these" in prompt, prompt)
        assertTrue("again:\n前10\n前11\n" in prompt, prompt)
        assertTrue("前20\n違う\n\nLines to translate:\n1. 私は山城恋\n\nWrite" in prompt, prompt)

        val long = PageTranslationPrompt.build(listOf("x"), "en", "zh", before = listOf("a".repeat(300), "b".repeat(300)))
        assertTrue("b".repeat(300) in long && "aaa" !in long)
        assertTrue("context only" !in PageTranslationPrompt.build(listOf("x"), "en", "zh"))
    }

    @Test
    fun `only names that are in the text are taken from the answer`() {
        val texts = listOf("山城恋の\n能力か", "ベル！")
        val answer = "- 山城恋\n2. ベル = 贝尔\n若雲\n山城恋\nル"
        assertEquals(listOf("山城恋", "ベル"), PageTranslationPrompt.parseNames(answer, texts))
    }

    @Test
    fun `translations are taken for the names that were asked for`() {
        val answer = "シード=希德\n2. ベル = 贝尔\n若雲=若云\nアイリス="
        val names = listOf("シード", "ベル", "アイリス")
        assertEquals(mapOf("シード" to "希德", "ベル" to "贝尔"), PageTranslationPrompt.parseNameTranslations(answer, names))
        assertTrue("Simplified Chinese transliteration" in PageTranslationPrompt.buildNameTranslations(names, "zh"))
        assertTrue("Keep the Chinese characters" in PageTranslationPrompt.buildNameTranslations(listOf("さくら"), "zh"))
        assertTrue("usual English spelling" in PageTranslationPrompt.buildNameTranslations(names, "en"))
    }

    @Test
    fun `a long chapter is cut before it exceeds the context of the model`() {
        val prompt = PageTranslationPrompt.buildNames(List(500) { "台詞その$it です。これは長い行です。" })
        assertTrue(prompt.length < 3000)
        assertTrue("台詞その0 " in prompt)
    }

    @Test
    fun `languages have the names the platform gives them`() {
        for (tag in "ar bg bn ca cs da de el en es fi fr hi hr id it ja ko nl pl pt ro ru sk sv th tr uk vi".split(' ')) {
            val name = Locale.forLanguageTag(tag).getDisplayLanguage(Locale.ENGLISH)
            assertEquals(name.replace("Bengali", "Bangla"), PageTranslationPrompt.languageName(tag))
        }
        assertEquals("Japanese", PageTranslationPrompt.languageName("ja-Jpan-JP"))
        assertEquals("Traditional Chinese", PageTranslationPrompt.languageName("zh-Hant-HK"))
        assertEquals("xx", PageTranslationPrompt.languageName("xx"))
        assertTrue("1 numbered lines of foreign-language text" in PageTranslationPrompt.build(listOf("x"), "auto", "zh"))
    }

    @Test
    fun `a line that was skipped is asked for again alone`() = runBlocking {
        val prompts = mutableListOf<String>()
        val translator = PageTranslator { prompt ->
            prompts += prompt
            if (prompts.size == 1) "1. 一\n3. 三" else "二"
        }
        val result = translator.translate(PageTranslationRequest(listOf("one", "two", "three"), "en", "zh"))
        assertEquals(mapOf("one" to "一", "three" to "三", "two" to "二"), result)
        assertEquals(2, prompts.size)
        assertTrue("again:\none\n" in prompts[1] && "\n1. two\n" in prompts[1], prompts[1])
    }

    @Test
    fun `lines left in the original language are asked for again alone`() = runBlocking {
        val prompts = mutableListOf<String>()
        val translator = PageTranslator { prompt ->
            prompts += prompt
            when (prompts.size) {
                1 -> "1. 攻撃ですらないなんて\n2. 宿直室\n3. 这就是……"
                else -> "连攻击都算不上"
            }
        }
        val texts = listOf("攻撃ですらないとは", "宿直室", "これが…")
        val result = translator.translate(PageTranslationRequest(texts, "ja", "zh"))
        assertEquals(mapOf(texts[0] to "连攻击都算不上", texts[1] to "宿直室", texts[2] to "这就是……"), result)
        assertEquals(2, prompts.size)
        // Nothing is better than the original text presented as its translation.
        val copy = PageTranslator { "これが" }.translate(PageTranslationRequest(listOf("これが"), "ja", "zh"))
        assertTrue(copy.isEmpty())
    }
}
