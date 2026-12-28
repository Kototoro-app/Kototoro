package org.skepsun.kototoro.core.dictionary

import org.skepsun.kototoro.core.text.ChineseScript

/**
 * A name that was found, with its translation where that is known.
 *
 * @property isGuess whether [translation] comes from a model instead of a source that knows the work.
 */
data class GlossaryName(val original: String, val translation: String? = null, val isGuess: Boolean = false)

/**
 * An entry the reader can add to the glossary of a book.
 *
 * @property translation empty when the reader has to enter it.
 * @property isRecommended whether adding it without a closer look is reasonable.
 * @property isGuess whether a model proposed [translation], so that the reader should check it.
 */
data class GlossarySuggestion(
    val original: String,
    val translation: String,
    val isRecommended: Boolean,
    val isGuess: Boolean = false,
)

/** Turns names of characters into glossary entries. */
object GlossarySuggestions {
    private const val MIN_PART = 2
    private const val HAN = """[\u3400-\u9fff\uf900-\ufaff々〆〇]"""
    private const val KATAKANA = """[ァ-ヺー]"""
    private val han = Regex("$HAN+")
    private val katakana = Regex("$KATAKANA+")
    private val japanese = Regex("""[\u3400-\u9fff\uf900-\ufaff々〆〇ぁ-ゖァ-ヺー]""")
    private val familyAndKanaName = Regex("($HAN+)([ぁ-ゖァ-ヺー]{2,})")
    private val nameSeparator = Regex("""[\s\u3000]*[・･·•=＝][\s\u3000]*""")
    private val repeated = Regex("(.)々")
    private val latin = Regex("""[A-Za-zÀ-ɏ][A-Za-zÀ-ɏ' .-]{1,30}""")
    private val space = Regex("""[\s\u3000]+""")
    private val words = Regex("$HAN{2,}|$KATAKANA{2,}")

    /**
     * Entries for [names], without those that [known] already has. Speech mostly uses a part of a name, so the parts
     * whose translation is certain are offered as well.
     */
    fun of(names: List<GlossaryName>, targetLang: String, known: List<DictPair>): List<GlossarySuggestion> {
        val active = known.filterNot(DictPair::excluded).mapTo(HashSet()) { key(it.original) }
        val removed = known.filter(DictPair::excluded).mapTo(HashSet()) { key(it.original) }
        val result = LinkedHashMap<String, GlossarySuggestion>()
        fun add(original: String, translation: String, isRecommended: Boolean, isGuess: Boolean) {
            val key = key(original)
            if (key.isEmpty() || key in active || original == translation && !isChinese(targetLang)) return
            val previous = result[key]
            val isBetter = previous == null || translation.isNotEmpty() &&
                (previous.translation.isEmpty() || previous.isGuess && !isGuess)
            if (!isBetter) return
            result[key] = GlossarySuggestion(
                original = original,
                translation = translation,
                isRecommended = isRecommended && !isGuess && translation.isNotEmpty() && original.length > 1 && key !in removed,
                isGuess = isGuess,
            )
        }
        for (name in names) {
            val spaced = name.original.trim()
            val original = if (japanese.containsMatchIn(spaced)) spaced.replace(space, "") else spaced
            val given = name.translation?.trim()?.takeIf(String::isNotEmpty)
            val translation = given?.let { inScript(it, targetLang) }
                ?: result[key(original)]?.translation?.takeIf(String::isNotEmpty)
                ?: defaultTranslation(original, targetLang)
            val isGuess = name.isGuess && given != null
            add(original, translation, isRecommended = true, isGuess)
            if (translation.isEmpty()) continue
            for ((part, partTranslation) in parts(spaced, original, translation, targetLang)) {
                // Short hiragana names also occur inside ordinary words.
                add(part, partTranslation, isRecommended = katakana.matches(part), isGuess)
            }
        }
        return result.values.toList()
    }

    /**
     * The [names] a model found in [texts] that occur more than once there, which leaves out credits and most mistakes.
     * Speech in vertical text has no separators, so a name in katakana is taken out of what it was written with: a
     * title in front of it, or another name that also occurs alone.
     */
    fun recurringNames(names: List<String>, texts: List<String>): List<String> {
        fun count(name: String) = texts.sumOf { it.windowed(name.length).count(name::equals) }
        val alone = texts.flatMapTo(HashSet()) { text -> katakana.findAll(text).map { it.value } }
        fun nameIn(text: String): String {
            val run = katakana.findAll(text).lastOrNull()?.value ?: return text
            val hasTitle = run.length >= MIN_PART && text.endsWith(run) && han.matches(text.removeSuffix(run))
            return if (hasTitle && count(run) > count(text)) run else text
        }
        fun split(name: String): List<String> {
            if (!katakana.matches(name) || count(name) > 1) return listOf(name)
            val part = alone.filter { it.length >= MIN_PART && name.length - it.length >= MIN_PART }
                .filter { name.startsWith(it) || name.endsWith(it) }
                .maxByOrNull(String::length) ?: return listOf(name)
            return if (name.startsWith(part)) {
                listOf(part, name.removePrefix(part))
            } else {
                listOf(name.removeSuffix(part), part)
            }
        }
        return names.flatMap { split(nameIn(it)) }.distinct().filter { it.isNotEmpty() && count(it) > 1 }
    }

    /**
     * Whether a model can be asked how to write [name]. In Chinese that is every name that does not simply keep its
     * characters, in English every name in another script.
     */
    fun canGuess(name: String, targetLang: String): Boolean = when {
        isChinese(targetLang) -> name.any(Char::isLetter) && defaultTranslation(name, targetLang).isEmpty()
        isEnglish(targetLang) -> name.any(Char::isLetter) && !latin.matches(name)
        else -> false
    }

    /** Whether [name] is written by its sound alone; other names may keep or get Chinese characters with a meaning. */
    fun isKatakana(name: String): Boolean = katakana.matches(name)

    /** Leaves out a [guess] that is in the wrong script, or that is the meaning of the word instead of its sound. */
    fun isPlausibleGuess(name: String, guess: String, targetLang: String): Boolean = if (isChinese(targetLang)) {
        guess.split(nameSeparator).all(han::matches) && guess.length <= name.length + 1 &&
            (guess.length > 1 || name.length <= MIN_PART || !isKatakana(name))
    } else {
        latin.matches(guess)
    }

    /** The words of [text] that may be names, for choosing one instead of typing it. */
    fun wordsIn(text: String): List<String> = words.findAll(text).map { it.value }.distinct().toList()

    /** Names in Chinese characters keep them in Chinese; other names have to be translated. */
    fun defaultTranslation(original: String, targetLang: String): String {
        val name = original.replace(space, "").replace(repeated, "$1$1")
        if (!isChinese(targetLang) || !han.matches(name)) return ""
        return inScript(name.map { japaneseForms[it] ?: it }.joinToString(""), targetLang)
    }

    /**
     * The start and the end of the name [pair] that occur in [text] without the rest of it, such as only the given
     * name. Limited to names in Chinese characters that keep them in the translation, where each character of the
     * translation belongs to one of the original.
     */
    fun shortenedIn(text: String, pair: DictPair): List<DictPair> {
        val original = pair.original
        val translation = pair.translation
        val length = original.length
        if (length <= MIN_PART || translation.length != length || original in text) return emptyList()
        if (!han.matches(original) || !han.matches(translation)) return emptyList()
        val sizes = length - 1 downTo MIN_PART
        val start = sizes.firstOrNull { original.take(it) in text }
        val end = sizes.firstOrNull { original.takeLast(it) in text }
        if (start == null && end == null || !keepsCharacters(original, translation)) return emptyList()
        return listOfNotNull(
            start?.let { DictPair(original.take(it), translation.take(it)) },
            end?.let { DictPair(original.takeLast(it), translation.takeLast(it)) },
        )
    }

    /** A few characters may differ, since sites do not always convert all of them. */
    private fun keepsCharacters(original: String, translation: String): Boolean {
        val simplified = defaultTranslation(original, "zh")
        val traditional = defaultTranslation(original, "zh-Hant")
        val kept = translation.indices.count {
            translation[it] == original[it] || translation[it] == simplified.getOrNull(it) ||
                translation[it] == traditional.getOrNull(it)
        }
        return kept * 2 > translation.length
    }

    private fun parts(
        spaced: String,
        original: String,
        translation: String,
        targetLang: String,
    ): List<Pair<String, String>> {
        val originalParts = original.split(nameSeparator)
        val translationParts = translation.split(nameSeparator)
        if (originalParts.size > 1) {
            return if (originalParts.size == translationParts.size) originalParts.zip(translationParts) else emptyList()
        }
        val spacedParts = spaced.split(space)
        val (family, name) = if (spacedParts.size == 2) {
            spacedParts
        } else {
            familyAndKanaName.matchEntire(original)?.destructured?.toList() ?: return emptyList()
        }
        // The family name in Chinese shows where the given name starts.
        val familyTranslation = defaultTranslation(family, targetLang).ifEmpty { return emptyList() }
        val nameTranslation = translation.removePrefix(familyTranslation)
        if (nameTranslation == translation || nameTranslation.isEmpty()) return emptyList()
        return listOf(name to nameTranslation)
    }

    private fun inScript(text: String, targetLang: String): String = when {
        !isChinese(targetLang) -> text
        isTraditional(targetLang) -> ChineseScript.toTraditional(text)
        else -> ChineseScript.toSimplified(text)
    }

    private fun isChinese(lang: String) = lang.substringBefore('-').substringBefore('_').lowercase() == "zh"

    private fun isEnglish(lang: String) = lang.substringBefore('-').substringBefore('_').lowercase() == "en"

    private fun isTraditional(lang: String) =
        listOf("hant", "tw", "hk", "mo").any { it in lang.lowercase().split('-', '_') }

    private fun key(original: String) = original.trim().lowercase()

    /** Characters that Japanese simplified in its own way; the others are covered by [ChineseScript]. */
    private val japaneseForms: Map<Char, Char> = (
        "亜亞悪惡圧壓囲圍壱壹隠隱栄榮営營駅驛円圓塩鹽縁緣応應桜櫻仮假価價画畫壊壞懐懷絵繪拡擴覚覺楽樂渇渴巻卷関關歓歡観觀" +
            "帰歸亀龜犠犧戯戲拠據挙擧暁曉駆驅勲勳径徑恵惠渓溪経經継繼茎莖蛍螢軽輕鶏鷄芸藝撃擊県縣倹儉剣劍険險圏圈検檢献獻" +
            "権權顕顯験驗厳嚴広廣効效恒恆黄黃鉱鑛砕碎済濟斎齋剤劑桟棧参參蚕蠶惨慘賛贊残殘歯齒児兒辞辭湿濕実實写寫釈釋寿壽" +
            "収收従從渋澁獣獸縦縱粛肅処處焼燒奨獎将將称稱証證乗乘剰剩浄淨畳疊縄繩壌壤嬢孃譲讓醸釀触觸嘱囑真眞寝寢慎愼尽盡" +
            "図圖粋粹酔醉穂穗随隨髄髓枢樞数數瀬瀨声聲斉齊静靜窃竊摂攝専專浅淺戦戰践踐銭錢潜潛繊纖禅禪双雙壮壯捜搜挿插荘莊" +
            "総總聡聰騒騷蔵藏臓臟即卽属屬続續堕墮対對体體帯帶滞滯台臺滝瀧択擇沢澤担擔胆膽団團弾彈断斷遅遲昼晝虫蟲鋳鑄庁廳" +
            "聴聽鎮鎭逓遞鉄鐵転轉点點伝傳灯燈当當党黨盗盜稲稻闘鬪徳德独獨読讀届屆縄繩弐貳悩惱脳腦覇霸拝拜廃廢売賣麦麥発發" +
            "髪髮抜拔蛮蠻浜濱払拂仏佛並竝変變辺邊宝寶豊豐褒襃翻飜満滿黙默訳譯薬藥与與誉譽揺搖様樣謡謠来來頼賴乱亂" +
            "覧覽竜龍両兩猟獵緑綠塁壘涙淚励勵礼禮隷隸霊靈齢齡暦曆歴歷恋戀練練錬鍊炉爐労勞郎郞楼樓湾灣桧檜黒黑銭錢峡峽"
        ).chunked(2).associate { it[0] to it[1] }
}
