package org.skepsun.kototoro.core.dictionary

import org.skepsun.kototoro.core.text.ChineseScript

/**
 * Common terms of Japanese and Korean comics with their usual Chinese translation.
 *
 * Only terms that Gemma 4 E2B got wrong or translated differently from page to page are listed. Terms that also occur
 * in ordinary speech with another meaning are left out, because the model then follows the glossary and spoils the line.
 */
object PresetGlossary {
    private val japanese = parse(
        """
        勇者=勇者
        ギルドマスター=公会会长
        受付嬢=前台小姐
        討伐=讨伐
        無詠唱=无咏唱
        ダークエルフ=黑暗精灵
        オーク=半兽人
        スライム=史莱姆
        ワイバーン=飞龙
        ミノタウロス=牛头人
        サキュバス=魅魔
        ボス部屋=Boss房间
        階層主=层主
        ユニークスキル=固有技能
        悪役令嬢=恶役千金
        賢者=贤者
        婚約破棄=解除婚约
        執事=管家
        メイド=女仆
        坊ちゃん=少爷
        奥義=奥义
        式神=式神
        幼馴染=青梅竹马
        合宿=集训
        インターハイ=全国大赛
        極道=黑道
        厨二病=中二病
        陰キャ=阴角
        陽キャ=阳角
        リア充=现充
        義妹=义妹
        縁側=檐廊
        """,
    )
    private val korean = parse(
        """
        던전=地下城
        던전 브레이크=地下城崩溃
        길드장=公会会长
        헌터 협회=猎人协会
        랭커=排名者
        스탯=属性
        히든 피스=隐藏要素
        빙의=附身
        네크로맨서=死灵法师
        천마=天魔
        사파=邪派
        장문인=掌门人
        화산파=华山派
        소가주=少家主
        주화입마=走火入魔
        절정고수=绝顶高手
        영약=灵药
        황태자=皇太子
        계약결혼=契约婚姻
        집사=管家
        마탑=魔塔
        소드마스터=剑圣
        도련님=少爷
        후배=后辈
        대표님=代表
        본부장님=本部长
        실장님=室长
        수능=高考
        """,
    )
    private val simplified = japanese + korean
    private val traditional = simplified.map { it.copy(translation = ChineseScript.toTraditional(it.translation)) }
    private val all = (simplified + traditional).toHashSet()

    val size: Int get() = simplified.size

    fun isAvailableFor(targetLang: String): Boolean = language(targetLang) == "zh"

    /** The terms for a text in [sourceLang]; both languages when it is not known yet. */
    fun terms(sourceLang: String, targetLang: String): List<DictPair> {
        if (!isAvailableFor(targetLang)) return emptyList()
        val terms = when (language(sourceLang)) {
            "ja" -> japanese
            "ko" -> korean
            "", "auto" -> simplified
            else -> return emptyList()
        }
        val isTraditional = targetLang.lowercase().split('-', '_').any { it in setOf("hant", "tw", "hk", "mo") }
        return if (isTraditional) terms.map { it.copy(translation = ChineseScript.toTraditional(it.translation)) } else terms
    }

    /** [glossary] with the preset terms for which the reader has not decided anything. */
    fun extend(glossary: List<DictPair>, sourceLang: String, targetLang: String): List<DictPair> {
        val presets = terms(sourceLang, targetLang).ifEmpty { return glossary }
        val decided = glossary.mapTo(HashSet()) { it.original.trim().lowercase() }
        return glossary + presets.filterNot { it.original.lowercase() in decided }
    }

    operator fun contains(pair: DictPair): Boolean = pair in all

    /** Whether [word] is an ordinary word of the genre, which a model may take for a name. */
    fun isCommonWord(word: String): Boolean = word in commonWords || all.any { it.original == word }

    /** Whether [term] occurs in [text] as a word of its own, and not within another one such as オーク in オークション. */
    fun occursAsWord(term: String, text: String): Boolean {
        var index = text.indexOf(term)
        while (index >= 0) {
            val before = text.getOrNull(index - 1)
            val after = text.getOrNull(index + term.length)
            val isPart = isKatakana(term.first()) && before != null && isKatakana(before) ||
                isKatakana(term.last()) && after != null && isKatakana(after) ||
                // Korean particles follow a word directly, so only its start can be told.
                isHangul(term.first()) && before != null && isHangul(before)
            if (!isPart) return true
            index = text.indexOf(term, index + 1)
        }
        return false
    }

    private fun isKatakana(char: Char) = char in 'ァ'..'ヺ' || char == 'ー'

    private fun isHangul(char: Char) = char in '가'..'힣'

    private fun language(tag: String) = tag.trim().lowercase().substringBefore('-').substringBefore('_')

    /** Words that need no fixed translation, since models get them right. */
    private val commonWords = """
        エルフ ドワーフ ゴブリン ドラゴン ゴーレム リッチ ヴァンパイア ダンジョン ステータス スキル チート レベルアップ ツンデレ
        モンスター レベル マスター クラス ボス アイテム パーティ パーティー クエスト モブ スケルトン ゾンビ グリフォン オーガ トロール
        サーバー ポーション ヒーラー タンク ランク バカ ダメ ヤバイ オレ ボク アンタ オマエ コイツ アイツ ソイツ 헌터 각성자 각성
        재각성 게이트 길드 레이드 탱커 딜러 힐러 서포터 마나 마정석 마력 마수 몬스터 아이템 인벤토리 상태창 스킬 퀘스트 칭호 버프
        튜토리얼 회귀자 회귀 환생 악녀 성좌 시스템 소환수 암살자 마왕 마교 무림 무림맹 무림맹주 강호 정파 문파 소림사 개방
        남궁세가 가주 사부 사형 사제 사매 제자 내공 단전 심법 비급 경공 고수 객잔 대공 북부대공 공작 공녀 영애 황녀 황제
        정략결혼 시녀 마탑주 기사단장 오빠 언니 누나 아저씨 아가씨 선배 회장님 재벌 팀장님 일진 빵셔틀 전학생 원룸
    """.split(Regex("""\s+""")).filterTo(HashSet(), String::isNotEmpty)

    private fun parse(lines: String): List<DictPair> = lines.lines().map(String::trim).filter(String::isNotEmpty)
        .map { DictPair(it.substringBefore('='), it.substringAfter('=')) }
}
