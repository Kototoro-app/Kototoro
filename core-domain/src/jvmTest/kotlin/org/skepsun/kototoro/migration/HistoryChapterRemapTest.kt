package org.skepsun.kototoro.migration

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.db.entity.ChapterEntity
import org.skepsun.kototoro.history.data.HistoryEntity
import org.skepsun.kototoro.migration.domain.HistoryChapterRemap

class HistoryChapterRemapTest {

    private fun chapter(id: Long, number: Float, volume: Int = 0, branch: String? = null) = ChapterEntity(
        chapterId = id,
        mangaId = 2,
        title = "Chapter $number",
        number = number,
        volume = volume,
        url = "/$id",
        scanlator = null,
        uploadDate = 0,
        branch = branch,
        source = "NEW",
        index = number.toInt(),
    )

    private val history = HistoryEntity(
        mangaId = 2,
        createdAt = 10,
        updatedAt = 50,
        chapterId = 202,
        page = 3,
        scroll = 12.5f,
        percent = 0.75f,
        deletedAt = 0,
        chaptersCount = 3,
        parentChapterId = null,
        furthestChapterId = 203,
    )

    @Test
    fun `stale chapter references follow the old target list into the new target list`() {
        val old = listOf(chapter(201, 1f), chapter(202, 2f), chapter(203, 3f))
        val new = listOf(chapter(301, 1f), chapter(302, 2f), chapter(303, 3f))

        val remapped = HistoryChapterRemap.remap(history, old, new)

        assertEquals(history.copy(chapterId = 302, furthestChapterId = 303), remapped)
        assertEquals(history.updatedAt, remapped.updatedAt)
        assertEquals(history.createdAt, remapped.createdAt)
    }

    @Test
    fun `references already present in the new list stay unchanged`() {
        val old = listOf(chapter(201, 1f), chapter(202, 2f))
        val new = listOf(chapter(201, 1f), chapter(202, 2f))

        assertEquals(history, HistoryChapterRemap.remap(history, old, new))
    }

    @Test
    fun `epub internal chapter with a valid parent chapter is not rewritten`() {
        val old = listOf(chapter(201, 1f), chapter(202, 2f))
        val new = listOf(chapter(301, 1f), chapter(202, 2f))
        val epub = history.copy(chapterId = 9000, parentChapterId = 202, furthestChapterId = 202)

        assertEquals(epub, HistoryChapterRemap.remap(epub, old, new))
    }

    @Test
    fun `parent chapter is remapped when neither reference exists in the new list`() {
        val old = listOf(chapter(201, 1f), chapter(202, 2f))
        val new = listOf(chapter(301, 1f), chapter(302, 2f))
        val epub = history.copy(chapterId = 9000, parentChapterId = 202, furthestChapterId = 0)

        val remapped = HistoryChapterRemap.remap(epub, old, new)

        assertEquals(9000L, remapped.chapterId)
        assertEquals(302L, remapped.parentChapterId)
        assertEquals(0L, remapped.furthestChapterId)
    }

    @Test
    fun `unknown references absent from the old list are kept instead of guessed`() {
        val old = listOf(chapter(201, 1f))
        val new = listOf(chapter(301, 1f), chapter(302, 2f))
        val stale = history.copy(chapterId = 999, parentChapterId = 998, furthestChapterId = 997)

        assertEquals(stale, HistoryChapterRemap.remap(stale, old, new))
    }

    @Test
    fun `strict match is preferred while positional fallback maps remaining chapters`() {
        val old = listOf(chapter(201, 1f, volume = 1), chapter(202, 2f, volume = 1))
        val new = listOf(chapter(301, 1f, volume = 1), chapter(302, 9f, volume = 1))
        val targetHistory = history.copy(chapterId = 201, furthestChapterId = 202)

        val remapped = HistoryChapterRemap.remap(targetHistory, old, new)

        assertEquals(301L, remapped.chapterId)
        assertEquals(302L, remapped.furthestChapterId)
    }

    @Test
    fun `furthest chapter is remapped independently of a still valid current chapter`() {
        val old = listOf(chapter(201, 1f), chapter(202, 2f))
        val new = listOf(chapter(201, 1f), chapter(302, 2f))
        val targetHistory = history.copy(chapterId = 201, furthestChapterId = 202)

        val remapped = HistoryChapterRemap.remap(targetHistory, old, new)

        assertEquals(201L, remapped.chapterId)
        assertEquals(302L, remapped.furthestChapterId)
    }
}
