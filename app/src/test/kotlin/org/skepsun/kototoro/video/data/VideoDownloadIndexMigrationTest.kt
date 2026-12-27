package org.skepsun.kototoro.video.data

import android.content.Context
import android.content.SharedPreferences
import androidx.room.withTransaction
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.entity.ChapterEntity
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.core.source.MihonModelRules
import org.skepsun.kototoro.tracker.domain.rekeyLegacyExtensionWorkInTransaction

class VideoDownloadIndexMigrationTest {

    private val source = "ANIYOMI_42"
    private val parentUrl = "/anime/1"
    private val stored = LinkedHashMap<String, String>()
    private val index = VideoDownloadIndex(
        mockk<Context> { every { getSharedPreferences(any(), any()) } returns preferences(stored) },
    )

    @Test
    fun `videos move to the upgraded episode IDs once the chapters are rekeyed`() = runTest {
        val oldId = MihonModelRules.legacyAniyomiEpisodeId("/ep/1", source)
        val episode = episode("/ep/1")
        stored["7:$oldId"] = "content://video/1"
        stored["8:$oldId"] = "content://other-work"
        val db = mockk<MangaDatabase> {
            coEvery { getMangaDao().find(7)?.manga } returns mockk {
                every { source } returns this@VideoDownloadIndexMigrationTest.source
                every { url } returns parentUrl
            }
            coEvery { getChaptersDao().findAll(7) } returns listOf(episode)
        }
        val repository = ContentDataRepository(
            db, mockk(), mockk(), mockk(), mockk(), mockk(relaxed = true), index,
        )
        mockkStatic("androidx.room.RoomDatabaseKt", "org.skepsun.kototoro.tracker.domain.ChapterSnapshotKt")
        try {
            coEvery { db.withTransaction(any<suspend () -> Boolean>()) } coAnswers {
                secondArg<suspend () -> Boolean>().invoke()
            }
            coEvery { db.rekeyLegacyExtensionWorkInTransaction(7) } returns true

            assertTrue(repository.rekeyLegacyExtensionWorkIfNeeded(7))
        } finally {
            unmockkStatic("androidx.room.RoomDatabaseKt", "org.skepsun.kototoro.tracker.domain.ChapterSnapshotKt")
        }

        assertEquals(
            mapOf("7:${episode.chapterId}" to "content://video/1", "8:$oldId" to "content://other-work"),
            stored,
        )
        assertEquals(emptySet<Long>(), index.getLegacyChapterIds(7))
    }

    @Test
    fun `a video downloaded again under the new ID is kept`() {
        stored["7:1"] = "content://old"
        stored["7:9000000000"] = "content://new"

        index.moveChapters(7, mapOf(1L to 9_000_000_000L))

        assertEquals(mapOf("7:9000000000" to "content://new"), stored)
    }

    @Test
    fun `an old ID shared by two episodes is not given to either`() {
        // 'P' - '1' == 31, so both URLs had the same 32-bit hash.
        val episodes = listOf(episode("/ep/0P"), episode("/ep/11"))
        val sharedId = MihonModelRules.legacyAniyomiEpisodeId("/ep/0P", source)
        assertEquals(sharedId, MihonModelRules.legacyAniyomiEpisodeId("/ep/11", source))

        assertEquals(emptyMap<Long, Long>(), legacyVideoDownloadMoves(setOf(sharedId), episodes, parentUrl))
    }

    @Test
    fun `videos stay put while the stored chapters still carry old IDs`() {
        val oldId = MihonModelRules.legacyAniyomiEpisodeId("/ep/1", source)
        val chapters = listOf(episode("/ep/1").copy(chapterId = oldId))

        assertEquals(emptyMap<Long, Long>(), legacyVideoDownloadMoves(setOf(oldId), chapters, parentUrl))
    }

    private fun episode(url: String) = ChapterEntity(
        chapterId = MihonModelRules.chapterId(url, source, parentUrl), mangaId = 7, title = url, number = 1f,
        volume = 0, url = url, scanlator = null, uploadDate = 0, branch = null, source = source, index = 0,
    )

    private fun preferences(values: MutableMap<String, String>): SharedPreferences {
        val editor = mockk<SharedPreferences.Editor>()
        every { editor.putString(any(), any()) } answers {
            values[firstArg()] = secondArg()
            editor
        }
        every { editor.remove(any()) } answers {
            values.remove(firstArg<String>())
            editor
        }
        every { editor.apply() } returns Unit
        return mockk {
            every { all } answers { LinkedHashMap<String, Any?>(values) }
            every { getString(any(), any()) } answers { values[firstArg()] ?: secondArg() }
            every { edit() } returns editor
        }
    }
}
