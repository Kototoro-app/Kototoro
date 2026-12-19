package org.skepsun.kototoro.reader.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.model.LocalMangaSource
import org.skepsun.kototoro.reader.ui.pager.ReaderPage

class ReaderProgressSeekTest {
    private val origin = ReaderState(7L, 1, 234)
    private val pages = List(6) { index ->
        ReaderPage(index.toLong(), "file+zip:///book.cbz#$index", null, null, 7L, index, LocalMangaSource)
    }
    private var seek = ReaderProgressSeek(origin, pages)
    private val positions = mutableListOf<Int>()
    private val jumps = mutableListOf<Pair<ReaderState, ReaderState>>()

    private fun move(page: Int, commit: Boolean = false, window: List<ReaderPage> = pages) {
        seek.seek(page, commit, window, { from, destination -> jumps.add(from to destination) }, { positions.add(it) })
    }

    @Test
    fun releaseRecordsOriginalScrollEvenWhenLiveSeekAlreadyReachedDestination() {
        move(2)
        move(4)
        assertTrue(jumps.isEmpty())
        val previous = listOf(pages[4].copy(chapterId = 6L), ReaderPage.chapterBreak(6L, LocalMangaSource))
        move(4, commit = true, window = previous + pages)
        assertEquals(listOf(2, 4, 6), positions)
        assertEquals(listOf(origin to ReaderState(7L, 4, 0)), jumps)
    }

    @Test
    fun returningToStartOrLosingTheChapterCreatesNoJump() {
        move(3)
        move(1, commit = true)
        move(4, commit = true, window = pages.map { it.copy(chapterId = 8L) })
        assertEquals(listOf(3, 1), positions)
        assertTrue(jumps.isEmpty())
    }

    @Test
    fun onlineAndOpaquePagesOnlyNavigateOnRelease() {
        val online = pages.map { it.copy(url = "https://example.org/page/${it.index}") }.toMutableList()
        online[2] = online[2].copy(url = "opaque:2")
        online[3] = pages[3] // A single local page does not make this chapter offline.
        seek = ReaderProgressSeek(origin, online)
        for (page in online.indices) move(page, window = online)
        assertTrue(positions.isEmpty())
        move(5, commit = true, window = online)
        assertEquals(listOf(5), positions)
        assertEquals(listOf(origin to ReaderState(7L, 5, 0)), jumps)
    }
}
