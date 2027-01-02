package org.skepsun.kototoro.core.db

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.scrobbling.common.data.ScrobblingDao
import org.skepsun.kototoro.scrobbling.common.data.ScrobblingEntity

/** Which entry a title is linked to, on the real table. Its key allows several rows for one title. */
class ScrobblingLinkTest {

    private val edited = ScrobblingEntity(1, 10, WORK, 70, "CURRENT", 5, "Keep", .8f)
    private val synced = edited.copy(
        chapter = 3, comment = null, mediaType = "MANGA", remoteTitle = "Fixture", remoteTitleVariantsJson = "[]",
        remoteCoverUrl = "cover", remoteUrl = "page",
    )
    private val other = edited.copy(id = 9, targetId = 69, mediaType = "MANGA")

    @Test
    fun `copies of one entry are one link and the last one added is used everywhere`() = withDao {
        for ((first, last) in listOf(synced to edited, edited to synced)) {
            deleteAll()
            upsert(first)
            upsert(last)

            assertEquals(last, findByLocalManga(1, WORK))
            assertEquals(last, observeByLocalManga(1, WORK).first())
            val binding = progressBindings(WORK).single()
            assertEquals(last.mediaType, binding.entry.mediaType)
            assertEquals(last.chapter, binding.entry.chapter)
            assertTrue(updateCachedChapter(last, 9, null, binding.revision))
            assertEquals(9, findByLocalManga(1, WORK)?.chapter)
        }
    }

    @Test
    fun `different entries or media kinds are not reported`() = withDao {
        upsert(edited)
        upsert(edited.copy(scrobbler = 2))
        upsert(other)
        assertEquals(listOf(2), progressBindings(WORK).map { it.entry.scrobbler })

        deleteAll()
        upsert(synced)
        upsert(edited)
        upsert(edited.copy(mediaType = "ANIME"))
        assertEquals(emptyList<Any>(), progressBindings(WORK))
    }

    @Test
    fun `an edit replaces the copy of a library sync and keeps its media kind and preview`() = withDao {
        upsert(synced)
        val expected = synced.copy(chapter = 5, comment = "Keep")

        assertEquals(expected, bind(edited))

        assertEquals(listOf(expected), findAllByScrobbler(1))
    }

    @Test
    fun `a new link takes the entry from the account list and puts the old one back`() = withDao {
        upsert(other)
        upsert(synced.copy(mangaId = 0))
        upsert(other.copy(mangaId = 43))

        val linked = bind(edited)

        assertEquals("Fixture", linked.remoteTitle)
        assertEquals(setOf(linked, other.copy(mangaId = 0), other.copy(mangaId = 43)), findAllByScrobbler(1).toSet())
        assertEquals(70, progressBindings(WORK).single().entry.targetId)
    }

    @Test
    fun `the same number of another media kind is another entry`() = withDao {
        upsert(synced.copy(mangaId = 0, mediaType = "ANIME"))
        upsert(synced)

        val linked = bind(synced.copy(id = 11, mediaType = "manga"))

        assertEquals(setOf(linked, synced.copy(mangaId = 0, mediaType = "ANIME")), findAllByScrobbler(1).toSet())
    }

    @Test
    fun `a library sync merges copies but does not choose between two links`() = withDao {
        upsert(edited)
        upsert(other)

        saveEntry(synced)

        assertEquals(setOf(synced, other), findAllByScrobbler(1).toSet())
    }

    @Test
    fun `a download does not bring a second link to a title that has one`() = withDao {
        val download = 41L
        upsert(edited)
        upsert(other.copy(mangaId = download))
        upsert(other.copy(scrobbler = 2, mangaId = download))

        moveDownloadBindings(download, WORK)

        assertEquals(edited, findByLocalManga(1, WORK))
        assertEquals(other.copy(scrobbler = 2), findByLocalManga(2, WORK))
        assertEquals(setOf(1, 2), progressBindings(WORK).map { it.entry.scrobbler }.toSet())
    }

    @Test
    fun `linking again ends the reports for the earlier link`() = withDao {
        upsert(other)
        val revision = progressBindings(WORK).single().revision

        bind(edited)

        assertFalse(revision.isActive)
    }

    private fun withDao(block: suspend ScrobblingDao.() -> Unit) = runBlocking {
        val db = Room.inMemoryDatabaseBuilder<MangaDatabase>()
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
        try {
            db.getScrobblingDao().block()
        } finally {
            db.close()
        }
    }

    private companion object {
        const val WORK = 42L
    }
}
