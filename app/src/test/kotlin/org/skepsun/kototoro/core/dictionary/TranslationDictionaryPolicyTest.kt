package org.skepsun.kototoro.core.dictionary

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class TranslationDictionaryPolicyTest {

    @Test
    fun `parses optional ai dictionary and result sections`() {
        val parsed = AiTranslationOutputParser.parse(
            """
            [dictionary]
            Doctor Smith -> 史密斯医生
            [result]
            史密斯医生走进房间。
            """.trimIndent(),
        )

        assertEquals("史密斯医生走进房间。", parsed.translatedText)
        assertEquals(listOf(DictPair("Doctor Smith", "史密斯医生")), parsed.discoveredPairs)
    }

    @Test
    fun `names of sections are never the translation`() {
        fun parse(raw: String) = AiTranslationOutputParser.parse(raw).translatedText

        assertEquals("", parse("[result]"))
        assertEquals("", parse("[/result]"))
        assertEquals("停下。", parse("[result]\n停下。\n[/result]"))
        assertEquals("停下。", parse("停下。\n[result]"))
        assertEquals("[停下]", parse("[停下]"))
    }

    @Test
    fun `selects exact and contained terms from a source paragraph`() {
        val pairs = listOf(
            DictPair("Doctor Smith", "史密斯医生"),
            DictPair("Smith", "史密斯"),
            DictPair("Alice", "爱丽丝"),
        )

        assertEquals(
            listOf(DictPair("Doctor Smith", "史密斯医生"), DictPair("Smith", "史密斯")),
            TranslationDictionaryPolicy.selectRelevant("Doctor Smith arrived", pairs),
        )
    }

    @Test
    fun `merges discovered pairs without blank or duplicate originals`() {
        val merged = TranslationDictionaryPolicy.mergeDiscovered(
            existing = listOf(DictPair("Alice", "爱丽丝")),
            discovered = listOf(
                DictPair(" Alice ", "爱丽丝"),
                DictPair("Bob", "鲍勃"),
                DictPair("", "无效"),
                DictPair("Carol", ""),
            ),
        )

        assertEquals(
            listOf(DictPair("Alice", "爱丽丝"), DictPair("Bob", "鲍勃")),
            merged,
        )
    }
    @Test
    fun `manual replacements win and removed terms stay out of future prompts`() {
        val existing = listOf(DictPair("Alice", "爱丽丝"), DictPair("Bob", "鲍勃"))
        val edited = TranslationDictionaryPolicy.applyManualEdits(existing, listOf(DictPair("Alice", "艾莉丝")))
        val afterDiscovery = TranslationDictionaryPolicy.mergeDiscovered(edited, existing)

        assertEquals(
            listOf(DictPair("Alice", "艾莉丝")),
            TranslationDictionaryPolicy.selectRelevant("Alice and Bob", afterDiscovery),
        )
    }

    @Test
    fun `a name is recognized by its first or last characters`() {
        val pairs = listOf(
            DictPair("和倉優希", "和仓优希"),
            DictPair("和倉青羽", "和仓青羽"),
            DictPair("東風舞希", "东风舞希"),
            DictPair("東八千穂", "东八千穂"),
        )
        fun select(text: String) = TranslationDictionaryPolicy.selectRelevant(text, pairs)

        assertEquals(listOf(DictPair("優希", "优希")), select("優希…っ"))
        assertEquals(listOf(DictPair("和倉", "和仓")), select("和倉さん"))
        assertEquals(listOf(DictPair("風舞希", "风舞希")), select("風舞希さん"))
        assertEquals(listOf(DictPair("八千穂", "八千穂")), select("母様!八千穂!"))
        assertEquals(listOf(DictPair("和倉優希", "和仓优希")), select("ルールは簡単よ和倉優希"))
        assertEquals(emptyList<DictPair>(), select("東の空"))
    }

    @Test
    fun `parts of other terms are not guessed`() {
        fun select(text: String, vararg pairs: DictPair) = TranslationDictionaryPolicy.selectRelevant(text, pairs.toList())

        assertEquals(emptyList<DictPair>(), select("組長が来た", DictPair("総組長", "总指挥")))
        assertEquals(emptyList<DictPair>(), select("めぐみ", DictPair("座覇めぐみ", "座霸惠美")))
        assertEquals(emptyList<DictPair>(), select("Smith arrived", DictPair("Doctor Smith", "史密斯医生")))
        assertEquals(
            emptyList<DictPair>(),
            select("優希…", DictPair("和倉優希", "和仓优希"), DictPair("優希", "优希", excluded = true)),
        )
    }

    @Test
    fun `a large glossary does not fill the prompt`() {
        val pairs = List(5_000) { DictPair("term$it.", "译$it") }

        assertEquals(
            listOf(DictPair("term7.", "译7")),
            TranslationDictionaryPolicy.selectForPrompt(listOf("a term7. here", "again term7."), pairs),
        )
        assertEquals(
            TranslationDictionaryPolicy.MAX_PROMPT_TERMS,
            TranslationDictionaryPolicy.selectForPrompt(pairs.map(DictPair::original), pairs.take(200)).size,
        )
    }

    @Test
    fun `built-in terms are used as whole words and never in part`() {
        val pairs = PresetGlossary.extend(listOf(DictPair("サハラ", "佐原")), "ja", "zh")
        fun select(text: String) = TranslationDictionaryPolicy.selectRelevant(text, pairs).map { it.translation }

        assertEquals(listOf("恶役千金", "佐原"), select("サハラは悪役令嬢だ"))
        assertEquals(emptyList<String>(), select("オークションの令嬢"))
        assertEquals(emptyList<String>(), select("詠唱を始めろ"))
    }
}
