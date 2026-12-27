package org.skepsun.kototoro.reader.translate.data

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.dictionary.BookDictionary
import org.skepsun.kototoro.core.dictionary.DictPair
import org.skepsun.kototoro.core.dictionary.GlossaryName
import org.skepsun.kototoro.core.dictionary.TranslationDictionaryRepository
import org.skepsun.kototoro.reader.translate.domain.OnnxReaderTranslationEngine
import org.skepsun.kototoro.reader.translate.domain.PageTextHistory

class BookNameFinderTest {
    private var pairs = emptyList<DictPair>()
    private val dictionary = mockk<TranslationDictionaryRepository> {
        coEvery { this@mockk.get("book") } answers { BookDictionary("book", pairs) }
    }
    private val engine = mockk<OnnxReaderTranslationEngine> {
        every { canFindNames() } returns true
        coEvery { findNames(any()) } returns listOf("シード", "アイリス", "カトレア", "魔王", "エルフ", "若雲")
        coEvery { guessNames(any(), "zh") } returns mapOf("シード" to "希德")
    }
    private val history = PageTextHistory()
    private val stored = HashMap<Pair<String, Boolean>, Map<String, String>>()
    private val finder = BookNameFinder(
        engine,
        history,
        dictionary,
        object : BookNameFinder.Store {
            override fun names(bookKey: String, isIgnored: Boolean) = stored[bookKey to isIgnored].orEmpty()
            override fun setNames(bookKey: String, isIgnored: Boolean, names: Map<String, String>) {
                stored[bookKey to isIgnored] = names
            }
        },
    )
    private val lines = listOf("シード!", "アイリス!", "カトレア", "魔王とエルフ", "若雲", "シードとアイリス", "魔王とエルフ", "若雲")

    private fun read(pages: LongRange) = pages.forEach { history.record(it, listOf(lines[((it - 1) % 8).toInt()])) }

    @Test
    fun `a chapter is looked through once, when enough of it was read`() = runTest {
        val pages = (1L..20L).toList()
        read(1L..7L)
        assertEquals(0, finder.check("book", 1, pages, "zh"))
        coVerify(exactly = 0) { engine.findNames(any()) }
        read(8L..8L)
        // One mention, built-in terms and names that keep their characters do not need the reader.
        assertEquals(2, finder.check("book", 1, pages, "zh"))
        assertEquals(0, finder.check("book", 1, pages, "zh"))
        coVerify(exactly = 1) { engine.findNames(any()) }
        val seed = GlossaryName("シード", "希德", isGuess = true)
        assertEquals(listOf(GlossaryName("アイリス", null, isGuess = true), seed), finder.waitingNames("book"))
        finder.onAdded("book", listOf("シード", "other"))
        assertEquals(listOf("アイリス"), finder.waitingNames("book").map(GlossaryName::original))
        assertEquals(null, stored["book" to true])
    }

    @Test
    fun `a waiting name is reported in each chapter until it is ignored, and removed names are not`() = runTest {
        read(1L..8L)
        read(11L..18L)
        pairs = listOf(DictPair("アイリス", "", excluded = true))
        assertEquals(1, finder.check("book", 1, (1L..8L).toList(), "zh"))
        assertEquals(1, finder.check("book", 2, (11L..18L).toList(), "zh"))
        assertEquals(listOf("希德"), finder.waitingNames("book").map(GlossaryName::translation))
        // The translation that was proposed before is kept.
        coVerify(exactly = 1) { engine.guessNames(listOf("シード"), "zh") }
        finder.ignore("book", listOf("シード", "other"))
        assertEquals(emptyList<GlossaryName>(), finder.waitingNames("book"))
        assertEquals(setOf("シード"), stored["book" to true]?.keys)
        read(21L..28L)
        assertEquals(0, finder.check("book", 3, (21L..28L).toList(), "zh"))
    }

    @Test
    fun `names that were found before get a proposal when the glossary is opened`() = runTest {
        stored["book" to false] = mapOf("シード" to "", "アイリス" to "", "さくら" to "", "ベル" to "贝尔")
        assertEquals(true, finder.canPropose("book", "zh"))
        finder.propose("book", "zh")
        coVerify(exactly = 1) { engine.guessNames(listOf("シード", "アイリス", "さくら"), "zh") }
        assertEquals(mapOf("シード" to "希德", "アイリス" to "", "さくら" to "", "ベル" to "贝尔"), stored["book" to false])
        // Without a usable answer a name is not asked for again.
        assertEquals(false, finder.canPropose("book", "zh"))
    }

    @Test
    fun `names are asked for again when the model did not answer`() = runTest {
        stored["book" to false] = mapOf("シード" to "")
        coEvery { engine.guessNames(any(), any()) } throws IllegalStateException()
        finder.propose("book", "zh")
        coEvery { engine.guessNames(any(), any()) } returns null
        finder.propose("book", "zh")
        assertEquals(true, finder.canPropose("book", "zh"))
        coEvery { engine.guessNames(any(), any()) } returns mapOf("シード" to "希德")
        finder.propose("book", "zh")
        assertEquals(mapOf("シード" to "希德"), stored["book" to false])
    }

    @Test
    fun `nothing is done without the model, and a short chapter only has to be read completely`() = runTest {
        history.record(1, listOf("シード!", "シード"))
        every { engine.canFindNames() } returns false
        assertEquals(0, finder.check("book", 1, listOf(1), "zh"))
        every { engine.canFindNames() } returns true
        coEvery { engine.guessNames(any(), any()) } throws IllegalStateException()
        assertEquals(1, finder.check("book", 1, listOf(1), "zh"))
        assertEquals(listOf(null), finder.waitingNames("book").map(GlossaryName::translation))
    }
}
