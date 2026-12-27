package org.skepsun.kototoro.reader.translate.domain

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.dictionary.DictPair

class UntranslatedTextTest {

    private fun check(source: String, translation: String, target: String, vararg terms: DictPair) =
        UntranslatedText.isUntranslated(source, translation, target, terms.toList())

    @Test
    fun `copies and other words of the same language are untranslated`() {
        assertTrue(check("攻撃ですらないとは", "攻撃ですらないとは", "zh"))
        assertTrue(check("雷や隆起はこの姿が巻き起こす自然現象に過ぎぬ", "雷とか隆起なんて、この姿が引き起こす自然現象に過ぎないんだ", "zh"))
        assertTrue(check("自然現象…だと", "自然現象…だと", "en"))
        assertTrue(check("어디 가?", "어디 가는 거야?", "zh-CN"))
        assertTrue(check("你要去哪里", "你要去哪里", "en"))
        assertTrue(check("Where are you going?", "where are you going", "zh"))
    }

    @Test
    fun `translations may share words, characters and names with the original`() {
        assertFalse(check("宿直室", "宿直室", "zh"))
        assertFalse(check("カトレアは教会の聖女よ", "卡特丽亚是教会の圣女", "zh"))
        assertFalse(check("Mr. Smith!", "Mr. Smith!", "de"))
        assertFalse(check("OK!", "OK!", "zh"))
        assertFalse(check("待て", "待って", "ja"))
        assertFalse(check("…!?", "…!?", "zh"))
        assertFalse(check("うおー", "呜哦ー", "zh"))
        assertFalse(check("ベル!", "ベル!", "zh", DictPair("ベル", "ベル")))
    }
}
