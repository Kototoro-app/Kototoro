package org.skepsun.kototoro.core.dictionary

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class GlossarySuggestionsTest {
    private fun suggest(vararg names: GlossaryName, lang: String = "zh", known: List<DictPair> = emptyList()) =
        GlossarySuggestions.of(names.toList(), lang, known).associate { it.original to it.translation }

    @Test
    fun `the given name is offered where its translation is certain`() {
        assertEquals(
            mapOf("月夜野ベル" to "月夜野贝儿", "ベル" to "贝儿"),
            suggest(GlossaryName("月夜野ベル", "月夜野贝儿")),
        )
        assertEquals(
            mapOf("駿河朱々" to "骏河朱朱", "朱々" to "朱朱"),
            suggest(GlossaryName("駿河 朱々", "骏河朱朱")),
        )
        assertEquals(
            mapOf("ワルワラ・ピリペンコ" to "瓦尔瓦拉·皮里派克", "ワルワラ" to "瓦尔瓦拉", "ピリペンコ" to "皮里派克"),
            suggest(GlossaryName("ワルワラ・ピリペンコ", "瓦尔瓦拉·皮里派克")),
        )
        // The translation does not start with the family name, so its parts are unknown.
        assertEquals(mapOf("東ココ" to "可可"), suggest(GlossaryName("東ココ", "可可")))
    }

    @Test
    fun `names in Chinese characters have a default translation only in Chinese`() {
        assertEquals("山城恋", GlossarySuggestions.defaultTranslation("山城 恋", "zh"))
        assertEquals("若云", GlossarySuggestions.defaultTranslation("若雲", "zh"))
        assertEquals("朱朱", GlossarySuggestions.defaultTranslation("朱々", "zh"))
        assertEquals("壤龙", GlossarySuggestions.defaultTranslation("壌竜", "zh"))
        assertEquals("東亞", GlossarySuggestions.defaultTranslation("東亜", "zh-TW"))
        assertEquals("", GlossarySuggestions.defaultTranslation("アクラ", "zh"))
        assertEquals("", GlossarySuggestions.defaultTranslation("山城恋", "en"))
    }

    @Test
    fun `entries that need a closer look are not recommended`() {
        val suggestions = GlossarySuggestions.of(
            listOf(GlossaryName("冥加りう", "冥加理雨"), GlossaryName("アクラ"), GlossaryName("恋", "恋"), GlossaryName("雷煉", "雷炼")),
            "zh",
            listOf(DictPair("雷煉", "雷炼", excluded = true)),
        ).associate { it.original to it.isRecommended }
        assertEquals(mapOf("冥加りう" to true, "りう" to false, "アクラ" to false, "恋" to false, "雷煉" to false), suggestions)
    }

    @Test
    fun `known entries are not offered again and a second source fills in a missing translation`() {
        assertTrue(suggest(GlossaryName("若雲", "若云"), known = listOf(DictPair("若雲", "若云"))).isEmpty())
        assertEquals(mapOf("アクラ" to "阿库拉"), suggest(GlossaryName("アクラ"), GlossaryName("アクラ", "阿库拉")))
    }

    @Test
    fun `a proposed translation is marked, not recommended and gives way to a known one`() {
        val guess = GlossaryName("シード", "西德", isGuess = true)
        val offered = GlossarySuggestions.of(listOf(guess), "zh", emptyList()).single()
        assertEquals(GlossarySuggestion("シード", "西德", isRecommended = false, isGuess = true), offered)
        val known = GlossarySuggestions.of(listOf(guess, GlossaryName("シード", "希德")), "zh", emptyList()).single()
        assertEquals(GlossarySuggestion("シード", "希德", isRecommended = true), known)
    }

    @Test
    fun `every name that does not keep its characters can get a proposal`() {
        listOf("シード", "さくら", "月夜野ベル", "Bell", "민수").forEach {
            assertTrue(GlossarySuggestions.canGuess(it, "zh"), it)
        }
        assertTrue(GlossarySuggestions.canGuess("山城恋", "en"))
        assertTrue(GlossarySuggestions.isPlausibleGuess("さくら", "樱", "zh"))
        assertTrue(GlossarySuggestions.isPlausibleGuess("月夜野ベル", "月夜野贝尔", "zh"))
        assertTrue(GlossarySuggestions.isPlausibleGuess("アイリス・ベル", "艾莉丝·贝尔", "zh"))
        assertTrue(listOf("さくら" to "さくら", "月夜野ベル" to "月夜野ベル", "Bell" to "Bell").none {
            GlossarySuggestions.isPlausibleGuess(it.first, it.second, "zh")
        })
    }

    @Test
    fun `only the sound of a katakana name is accepted as a proposal`() {
        assertTrue(GlossarySuggestions.canGuess("シード", "zh"))
        assertTrue(listOf("若雲" to "zh", "Bell" to "en", "シード" to "fr").none { GlossarySuggestions.canGuess(it.first, it.second) })
        assertTrue(GlossarySuggestions.isPlausibleGuess("シード", "希德", "zh"))
        assertTrue(GlossarySuggestions.isPlausibleGuess("メイ", "梅", "zh"))
        val wrong = listOf("スノウ" to "雪", "シャドウ" to "섀도우", "シャドウ" to "沙ドウ", "ミスト" to "米斯特, ソフィア=索菲亚")
        assertTrue(wrong.none { GlossarySuggestions.isPlausibleGuess(it.first, it.second, "zh") })
        assertTrue(GlossarySuggestions.isPlausibleGuess("ベロニカ", "Veronica", "en"))
    }

    @Test
    fun `words that may be names are found in a line`() {
        assertEquals(listOf("月夜野", "ベル", "山城恋"), GlossarySuggestions.wordsIn("月夜野ベルと山城恋だ！ベル…"))
    }

    @Test
    fun `names a model found are kept when they recur, apart from what they were written with`() {
        val texts = listOf(
            "ベロニカアイリスは挟み込め!", "カトレアは下がれ", "このシード様を忘れてもらったら困るぜ!!", "覚えておけ賢者シード",
            "原作/岸本和葉漫画/蛍幻飛鳥", "ナイスだ!アイリスベロニカ!", "奴ももう限界よ!アイリス!", "シード!",
        )
        assertEquals(
            listOf("ベロニカ", "アイリス", "シード"),
            GlossarySuggestions.recurringNames(listOf("ベロニカアイリス", "カトレア", "賢者シード", "岸本和葉漫画"), texts),
        )
    }

    @Test
    fun `a recurring name that contains another word stays whole`() {
        val texts = listOf("アイスマンだ", "アイスマン!", "アイスを食べる", "山城恋と", "山城恋!", "Mr. Bell", "Bell?")
        assertEquals(
            listOf("アイスマン", "山城恋", "Bell"),
            GlossarySuggestions.recurringNames(listOf("アイスマン", "山城恋", "Bell"), texts),
        )
    }
}
