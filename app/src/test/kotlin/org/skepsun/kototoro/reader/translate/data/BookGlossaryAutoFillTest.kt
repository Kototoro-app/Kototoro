package org.skepsun.kototoro.reader.translate.data

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.dictionary.BookDictionary
import org.skepsun.kototoro.core.dictionary.DictPair
import org.skepsun.kototoro.core.dictionary.GlossaryName
import org.skepsun.kototoro.core.dictionary.TranslationDictionaryPolicy
import org.skepsun.kototoro.core.dictionary.TranslationDictionaryRepository
import org.skepsun.kototoro.core.library.CharacterNamesLink
import org.skepsun.kototoro.core.library.GlossaryNameFill
import org.skepsun.kototoro.tracking.discovery.CharacterNamesSource
import org.skepsun.kototoro.tracking.discovery.PublicTrackingSite
import java.io.IOException

class BookGlossaryAutoFillTest {
    private var pairs = emptyList<DictPair>()
    private val dictionary = mockk<TranslationDictionaryRepository> {
        coEvery { this@mockk.get("book") } answers { BookDictionary("book", pairs) }
        coEvery { mergeDiscoveredPairs("book", any()) } answers {
            pairs = TranslationDictionaryPolicy.mergeDiscovered(pairs, secondArg())
            BookDictionary("book", pairs)
        }
    }
    private val bangumi = link(PublicTrackingSite.BANGUMI)
    private val shikimori = link(PublicTrackingSite.SHIKIMORI)
    private val names = mockk<BookCharacterNames>()
    private val stored = HashMap<String, Set<String>>()

    private fun link(site: PublicTrackingSite) = CharacterNamesLink(CharacterNamesSource(site, 1), isVideo = false)

    private fun filler() = BookGlossaryAutoFill(
        dictionary,
        names,
        object : GlossaryNameFill.DoneLinks {
            override fun get(bookKey: String) = stored[bookKey].orEmpty()
            override fun set(bookKey: String, links: Set<String>) {
                stored[bookKey] = links
            }
        },
    )

    @Test
    fun `each link is read once and a new link is read later`() = runTest {
        coEvery { names.links(7) } returns listOf(bangumi)
        coEvery { names.load(listOf(bangumi), "zh") } returns listOf(GlossaryName("ベル", "贝儿"), GlossaryName("アクラ"))
        coEvery { names.load(listOf(shikimori), "zh") } returns listOf(GlossaryName("ベル"), GlossaryName("若 雲"))

        assertEquals(1, filler().fill("book", 7, "zh"))
        assertEquals(0, filler().fill("book", 7, "zh"))
        coEvery { names.links(7) } returns listOf(bangumi, shikimori)
        assertEquals(1, filler().fill("book", 7, "zh"))

        assertEquals(listOf("ベル" to "贝儿", "若雲" to "若云"), pairs.map { it.original to it.translation })
        coVerify(exactly = 1) { names.load(listOf(bangumi), "zh") }
    }

    @Test
    fun `terms the reader changed or removed stay as they are`() = runTest {
        pairs = listOf(DictPair("ベル", "贝尔"), DictPair("若雲", "若云", excluded = true))
        coEvery { names.links(7) } returns listOf(bangumi)
        coEvery { names.load(any(), "zh") } returns listOf(GlossaryName("ベル", "贝儿"), GlossaryName("若雲", "若云"))

        assertEquals(0, filler().fill("book", 7, "zh"))
        assertEquals(listOf(DictPair("ベル", "贝尔"), DictPair("若雲", "若云", excluded = true)), pairs)
    }

    @Test
    fun `a site that cannot be reached is tried again and does not stop the others`() = runTest {
        val filler = filler()
        coEvery { names.links(7) } returns listOf(bangumi, shikimori)
        coEvery { names.load(listOf(bangumi), "zh") } throws IOException()
        coEvery { names.load(listOf(shikimori), "zh") } returns listOf(GlossaryName("若 雲"))
        assertEquals(1, filler.fill("book", 7, "zh"))

        coEvery { names.load(listOf(bangumi), "zh") } returns listOf(GlossaryName("ベル", "贝儿"))
        assertEquals(1, filler.fill("book", 7, "zh"))
        coVerify(exactly = 1) { names.load(listOf(shikimori), "zh") }
    }

    @Test
    fun `a work is without names when no linked site has any that can be added`() = runTest {
        val filler = filler()
        coEvery { names.links(7) } returns emptyList()
        filler.fill("book", 7, "zh")
        assertEquals(false, filler.isWithoutNames(7, "zh"))

        coEvery { names.links(7) } returns listOf(bangumi)
        coEvery { names.load(listOf(bangumi), "zh") } throws IOException()
        filler.fill("book", 7, "zh")
        assertEquals(false, filler.isWithoutNames(7, "zh"))

        coEvery { names.load(listOf(bangumi), "zh") } returns emptyList()
        filler.fill("book", 7, "zh")
        assertEquals(true, filler.isWithoutNames(7, "zh"))

        coEvery { names.links(7) } returns listOf(bangumi, shikimori)
        coEvery { names.load(listOf(shikimori), "zh") } returns listOf(GlossaryName("アクラ"))
        filler.fill("book", 7, "zh")
        assertEquals(true, filler.isWithoutNames(7, "zh"))
        assertEquals(emptyMap<String, Set<String>>(), stored)
    }
}
