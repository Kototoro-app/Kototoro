package org.skepsun.kototoro.tracker.domain

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.bookmarks.data.BookmarkEntity
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.entity.ChapterEntity
import org.skepsun.kototoro.core.db.entity.EpubChapterMappingEntity
import org.skepsun.kototoro.core.db.entity.MangaEntity
import org.skepsun.kototoro.core.db.entity.TrackerProgressEntity
import org.skepsun.kototoro.core.source.MihonModelRules
import org.skepsun.kototoro.history.data.HistoryEntity
import org.skepsun.kototoro.notes.data.MediaNoteEntity
import org.skepsun.kototoro.reader.novel.annotation.NovelMarkingEntity
import org.skepsun.kototoro.readingrecord.data.ReadingJumpPointEntity
import org.skepsun.kototoro.readingrecord.data.ReadingRecordEntity
import org.skepsun.kototoro.tracker.data.TrackEntity

class ChapterSnapshotTest {

    private val day = 86_400_000L
    private val now = 1_000 * day

    private fun newDb(): MangaDatabase = Room.inMemoryDatabaseBuilder<MangaDatabase>()
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        .build()

    private fun chapter(
        number: Float,
        id: Long = (number * 10).toLong(),
        url: String = "/c/$id",
        branch: String? = null,
        title: String = "Chapter ${number.toString().removeSuffix(".0")}",
        uploadDate: Long = now - day,
    ) = ChapterEntity(id, 1, title, number, 0, url, null, uploadDate, branch, "REMOTE", 0)

    private fun List<ChapterEntity>.indexed() = mapIndexed { index, chapter -> chapter.copy(index = index) }

    private suspend fun MangaDatabase.work(tracked: Boolean = true) {
        getMangaDao().upsert(MangaEntity(
            id = 1, title = "Work", altTitles = null, url = "/w", publicUrl = "https://example.org/w",
            rating = 0f, isNsfw = false, contentRating = null, coverUrl = "", largeCoverUrl = null,
            state = null, authors = null, source = "REMOTE",
        ))
        if (tracked) {
            getTracksDao().upsert(TrackEntity(1, 0, 0, 0, 0, TrackEntity.RESULT_NONE, null))
        }
    }

    private suspend fun MangaDatabase.read(chapterId: Long) = getHistoryDao().upsert(HistoryEntity(
        mangaId = 1, createdAt = 1, updatedAt = 1, chapterId = chapterId, page = 0, scroll = 0f, percent = 0.5f,
        chaptersCount = 0, deletedAt = 0, parentChapterId = null,
    ))

    private suspend fun MangaDatabase.store(chapters: List<ChapterEntity>, markDuplicatesRead: Boolean = false) =
        storeChapterSnapshot(1, "Work", chapters.indexed(), now, markDuplicatesRead = markDuplicatesRead)

    private fun withDb(block: suspend (MangaDatabase) -> Unit) = runBlocking {
        val db = newDb()
        try {
            block(db)
        } finally {
            db.close()
        }
    }

    private fun ChapterSnapshotResult.reportedIds() = (this as ChapterSnapshotResult.Updated).reported.map { it.chapterId }

    @Test
    fun `an untracked work and a tracked work's first list are only stored`() = withDb { db ->
        db.work(tracked = false)
        assertEquals(ChapterSnapshotResult.Stored, db.store(listOf(chapter(1f))))
        assertEquals(ChapterSnapshotResult.Stored, db.store(listOf(chapter(1f), chapter(2f))))
        assertEquals(2, db.getChaptersDao().findAll(1).size)

        db.getTracksDao().upsert(TrackEntity(1, 0, 0, 0, 0, TrackEntity.RESULT_NONE, null))
        db.getChaptersDao().deleteAll(1)
        assertEquals(ChapterSnapshotResult.Stored, db.store(listOf(chapter(1f))))
    }

    @Test
    fun `track cleanup retains a work explicitly enabled for automatic downloads`() = withDb { db ->
        db.work()
        db.getTracksDao().gc(protectedIds = listOf(1L))
        assertEquals(listOf(1L), db.getTracksDao().findAllIds().toList())

        db.getTracksDao().gc()
        assertEquals(emptyList<Long>(), db.getTracksDao().findAllIds().toList())
    }

    @Test
    fun `appended and inserted chapters are recorded and move the track to the end`() = withDb { db ->
        db.work()
        db.store((1..5).map { chapter(it.toFloat()) })

        val result = db.store((1..5).map { chapter(it.toFloat()) } + chapter(2.5f) + chapter(6f))

        assertEquals(listOf(25L, 60L), result.reportedIds())
        assertEquals(2, db.getTracksDao().find(1)?.newChapters)
        assertEquals(60L, db.getTracksDao().find(1)?.lastChapterId)
        assertEquals(1, db.getTrackLogsDao().findByOwner(1).size)
        // Storing the same list again finds nothing new.
        assertEquals(emptyList<Long>(), db.store((1..5).map { chapter(it.toFloat()) } + chapter(2.5f) + chapter(6f))
            .reportedIds())
    }

    @Test
    fun `chapters that moved to new urls keep their update and are not reported again`() = withDb { db ->
        db.work()
        db.store((1..5).map { chapter(it.toFloat()) })
        db.store((1..6).map { chapter(it.toFloat()) })
        assertEquals(1, db.getTracksDao().find(1)?.newChapters)

        // The source moved every chapter: new urls and ids, same numbers, and chapter 7 is new.
        val moved = (1..7).map { chapter(it.toFloat(), id = 100L + it, url = "/new/$it") }
        assertEquals(listOf(107L), db.store(moved).reportedIds())

        val recorded = db.getTrackLogsDao().findByOwner(1).flatMap { decodeUpdateChapters(it.chapterMetadata) }
        assertEquals(setOf(106L, 107L), recorded.mapTo(HashSet()) { it.chapterId })
        assertEquals(2, db.getTracksDao().find(1)?.newChapters, "chapter 6 is still pending under its new identity")
    }

    @Test
    fun `a list cut short is not stored and an unnumbered rebuild is not reported`() = withDb { db ->
        db.work()
        db.store((1..20).map { chapter(it.toFloat()) })

        assertEquals(ChapterSnapshotResult.Incomplete, db.store((1..5).map { chapter(it.toFloat()) }))
        assertEquals(20, db.getChaptersDao().findAll(1).size)

        val rebuilt = (1..21).map { chapter(it.toFloat(), id = 500L + it, url = "/x/$it", title = "Part") }
            .map { it.copy(number = 0f) }
        assertEquals(ChapterSnapshotResult.Stored, db.store(rebuilt))
        assertEquals(0, db.getTracksDao().find(1)?.newChapters)
    }

    @Test
    fun `only the branch being read counts and read or stale chapters are skipped`() = withDb { db ->
        db.work()
        db.store(listOf(chapter(1f, branch = "A"), chapter(1f, id = 11, url = "/b/1", branch = "B")))
        db.read(chapterId = 10)

        val result = db.store(listOf(
            chapter(1f, branch = "A"),
            chapter(2f, branch = "A", uploadDate = now - 200 * day),
            chapter(3f, branch = "A"),
            chapter(1f, id = 11, url = "/b/1", branch = "B"),
            chapter(2f, id = 21, url = "/b/2", branch = "B"),
        ))

        assertEquals(listOf(30L), result.reportedIds(), "stale chapter 2 and branch B are left out")
    }

    @Test
    fun `a finished work is rescaled onto the longer list so it no longer reads as completed`() = withDb { db ->
        db.work()
        db.store((1..3).map { chapter(it.toFloat()) })
        db.store((1..4).map { chapter(it.toFloat()) })
        assertEquals(1, db.getTracksDao().find(1)?.newChapters)
        db.getHistoryDao().upsert(HistoryEntity(
            mangaId = 1, createdAt = 1, updatedAt = 7, chapterId = 40, page = 3, scroll = 0f, percent = 1f,
            chaptersCount = 4, deletedAt = 0, parentChapterId = null,
        ))

        db.completeUpdateChapter(1, chapterId = 40, now = now + 1)
        assertEquals(0, db.getTracksDao().find(1)?.newChapters)

        val appended = db.store((1..6).map { chapter(it.toFloat()) })
        assertEquals(listOf(50L, 60L), appended.reportedIds())
        assertEquals(2, db.getTracksDao().find(1)?.newChapters)
        val logs = db.getTrackLogsDao().findByOwner(1).flatMap { decodeUpdateChapters(it.chapterMetadata) }
        assertEquals(listOf(40L), logs.filter { it.readAt > 0 }.map { it.chapterId })

        val history = db.getHistoryDao().find(1)!!
        assertEquals(4f / 6f, history.percent, 0.0001f)
        assertEquals(6, history.chaptersCount)
        assertEquals(40L, history.chapterId, "the reading position stays")
        assertEquals(7L, history.updatedAt, "the history entry is not bumped")
    }

    @Test
    fun `a work that is not finished keeps its stored progress when chapters arrive`() = withDb { db ->
        db.work()
        db.store((1..4).map { chapter(it.toFloat()) })
        db.read(chapterId = 20)

        db.store((1..6).map { chapter(it.toFloat()) })

        assertEquals(0.5f, db.getHistoryDao().find(1)!!.percent)
    }

    @Test
    fun `a new chapter repeating a read number can be recorded as read`() = withDb { db ->
        db.work()
        db.store((1..3).map { chapter(it.toFloat()) })
        db.read(chapterId = 30)

        val reupload = chapter(3f, id = 31, url = "/other/3")
        val result = db.store((1..3).map { chapter(it.toFloat()) } + reupload + chapter(4f), markDuplicatesRead = true)

        assertEquals(listOf(31L, 40L), result.reportedIds())
        assertEquals(1, db.getTracksDao().find(1)?.newChapters, "the duplicate of read chapter 3 does not count")
        assertTrue(db.getTrackLogsDao().findByOwner(1).flatMap { decodeUpdateChapters(it.chapterMetadata) }
            .single { it.chapterId == 31L }.readAt > 0)
    }

    @Test
    fun `a restored track without a stored list reports the chapters after its last chapter`() = withDb { db ->
        // A backup restores the track with its last chapter, but no chapter list.
        db.work(tracked = false)
        db.getTracksDao().upsert(TrackEntity(1, 30, 0, 0, now - 40 * day, TrackEntity.RESULT_NO_UPDATE, null))

        val result = db.store((1..5).map { chapter(it.toFloat()) })

        assertEquals(listOf(40L, 50L), result.reportedIds())
        assertEquals(2, db.getTracksDao().find(1)?.newChapters)
        assertEquals(50L, db.getTracksDao().find(1)?.lastChapterId)
    }

    @Test
    fun `a restored track whose last chapter is gone falls back to its date`() = withDb { db ->
        db.work(tracked = false)
        db.getTracksDao().upsert(TrackEntity(1, 999, 0, 0, now - 10 * day, TrackEntity.RESULT_NO_UPDATE, null))

        val chapters = (1..9).map { chapter(it.toFloat(), uploadDate = now - 30 * day) } + chapter(10f)
        assertEquals(listOf(100L), db.store(chapters).reportedIds())
    }

    @Test
    fun `migrating extension chapter IDs by URL rekeys all tables and still reports new releases`() = withDb { db ->
        val sourceName = "MIHON_6903152116398407246"
        val seriesUrl = "https://komga.example/api/v1/series/0S5MR89VZZ4XE"
        val url1 = "https://komga.example/api/v1/books/0S5MR89VZZ001"
        val urlRecovered = "https://komga.example/api/v1/books/0S5MR89VZZ00P"
        val url2 = "https://komga.example/api/v1/books/0S5MR89VZZ011"
        val url3 = "https://komga.example/api/v1/books/0S5MR89VZZ012"
        val url4 = "https://komga.example/api/v1/books/0S5MR89VZZ013"
        val old1Id = MihonModelRules.legacyChapterId(url1, sourceName, seriesUrl)
        val old2Id = MihonModelRules.legacyChapterId(url2, sourceName, seriesUrl)
        val old3Id = MihonModelRules.legacyChapterId(url3, sourceName, seriesUrl)
        // Confirm urlRecovered collided with url2 under legacy base-31 hashing.
        assertEquals(old2Id, MihonModelRules.legacyChapterId(urlRecovered, sourceName, seriesUrl))

        db.getMangaDao().upsert(
            MangaEntity(
                id = 1, title = "Work", altTitles = null, url = seriesUrl, publicUrl = seriesUrl,
                rating = 0f, isNsfw = false, contentRating = null, coverUrl = "", largeCoverUrl = null,
                state = null, authors = null, source = sourceName,
            ),
        )
        db.getTracksDao().upsert(TrackEntity(1, 0, 0, 0, 0, TrackEntity.RESULT_NONE, null))

        fun extChapter(number: Float, id: Long, url: String) = ChapterEntity(
            id, 1, "Chapter ${number.toString().removeSuffix(".0")}", number, 0, url, null, now - day,
            null, sourceName, 0,
        )

        val old1 = extChapter(1f, old1Id, url1)
        val old2 = extChapter(2f, old2Id, url2)
        val old3 = extChapter(3f, old3Id, url3)
        db.store(listOf(old1, old2))
        assertEquals(listOf(old3Id), db.store(listOf(old1, old2, old3)).reportedIds())

        db.getHistoryDao().upsert(
            HistoryEntity(
                mangaId = 1, createdAt = 10L, updatedAt = 20L, chapterId = old2Id, page = 5, scroll = 12f,
                percent = 0.6f, chaptersCount = 3, deletedAt = 0L, parentChapterId = old1Id,
                furthestChapterId = old3Id,
            ),
        )
        db.getBookmarksDao().insert(BookmarkEntity(1, 90001L, old2Id, 5, 0, "img", 100L, 0.5f))
        db.getBookmarksDao().insert(BookmarkEntity(1, old2Id, old2Id, 0, 0, "cover", 101L, 0f))
        db.getTrackerProgressDao().upsert(
            TrackerProgressEntity(1, "MAL", importedCount = 2, importedChapterId = old2Id),
        )
        db.getMediaNoteDao().insert(
            MediaNoteEntity(
                mangaId = 1, chapterId = old2Id, chapterIndex = 1, mediaType = 0, createdAt = 1L, updatedAt = 1L,
            ),
        )
        db.getNovelMarkingDao().insert(
            NovelMarkingEntity(
                mangaId = 1, chapterId = old2Id, chapterIndex = 1, startOffset = 0, endOffset = 5,
                selectedText = "hi", createdAt = 1L, updatedAt = 1L,
            ),
        )
        db.getReadingRecordDao().insertSession(
            ReadingRecordEntity(
                mangaId = 1, startAt = 1L, endAt = 10L, startChapterId = old1Id, startPage = 0, startScroll = 0,
                endChapterId = old2Id, endPage = 5, endScroll = 0, startPercent = 0.1f, endPercent = 0.6f,
            ),
        )
        db.getReadingRecordDao().insertJumpPoint(
            ReadingJumpPointEntity(
                mangaId = 1, createdAt = 1L, fromChapterId = old1Id, fromPage = 0, fromScroll = 0,
                fromPercent = 0.1f, toChapterId = old3Id, toPage = 0, toScroll = 0, toPercent = 0.9f, source = "TOC",
            ),
        )
        db.getEpubChapterMappingDao().insert(
            EpubChapterMappingEntity(
                internalChapterId = old1Id + 1_000_001L,
                parentChapterId = old1Id,
                epubFilePath = "/data/files/epub/1/chapter_$old1Id.epub",
                epubFileName = "Vol 1",
                chapterIndex = 0,
                chapterTitle = "Inner 1",
                createdAt = 1L,
            ),
        )

        val new1Id = MihonModelRules.chapterId(url1, sourceName, seriesUrl)
        val recoveredId = MihonModelRules.chapterId(urlRecovered, sourceName, seriesUrl)
        val new2Id = MihonModelRules.chapterId(url2, sourceName, seriesUrl)
        val new3Id = MihonModelRules.chapterId(url3, sourceName, seriesUrl)
        val new4Id = MihonModelRules.chapterId(url4, sourceName, seriesUrl)
        val new1 = extChapter(1f, new1Id, url1)
        val recovered = extChapter(1.5f, recoveredId, urlRecovered)
        val new2 = extChapter(2f, new2Id, url2)
        val new3 = extChapter(3f, new3Id, url3)
        val new4 = extChapter(4f, new4Id, url4)

        // Migration recovers the collided chapter silently while STILL reporting the brand-new chapter 4.
        val migrationResult = db.store(listOf(new1, recovered, new2, new3, new4))
        assertEquals(listOf(new4Id), migrationResult.reportedIds())
        assertEquals(5, db.getChaptersDao().findAll(1).size)

        val history = db.getHistoryDao().find(1)!!
        assertEquals(new2Id, history.chapterId)
        assertEquals(new1Id, history.parentChapterId)
        assertEquals(new3Id, history.furthestChapterId)
        assertEquals(20L, history.updatedAt)
        assertEquals(new4Id, db.getTracksDao().find(1)?.lastChapterId)
        assertEquals(2, db.getTracksDao().find(1)?.newChapters)
        val logChapters = db.getTrackLogsDao().findByOwner(1).flatMap { decodeUpdateChapters(it.chapterMetadata) }
        assertEquals(setOf(new3Id, new4Id), logChapters.mapTo(HashSet()) { it.chapterId })
        val bookmarks = db.getBookmarksDao().findByMangaId(1).associateBy { it.pageId }
        assertEquals(new2Id, bookmarks[90001L]?.chapterId)
        assertEquals(new2Id, bookmarks[new2Id]?.chapterId)
        assertEquals(new2Id, db.getTrackerProgressDao().find(1, "MAL")?.importedChapterId)
        assertEquals(new2Id, db.getMediaNoteDao().findAll(1).single().chapterId)
        assertEquals(new2Id, db.getNovelMarkingDao().findAll(1).single().chapterId)
        val session = db.getReadingRecordDao().findSessions(1).single()
        assertEquals(new1Id, session.startChapterId)
        assertEquals(new2Id, session.endChapterId)
        val jump = db.getReadingRecordDao().findAllJumpPoints(1).single()
        assertEquals(new1Id, jump.fromChapterId)
        assertEquals(new3Id, jump.toChapterId)
        assertEquals(new1Id, db.getEpubChapterMappingDao().findByContentId(1).single().parentChapterId)

        // A stale in-memory legacy 32-bit list saved after migration must be ignored and never undo the upgrade.
        assertEquals(ChapterSnapshotResult.Stored, db.store(listOf(old1, old2, old3)))
        assertEquals(5, db.getChaptersDao().findAll(1).size)
        assertEquals(new2Id, db.getHistoryDao().find(1)?.chapterId)
    }

    @Test
    fun `position-based non-extension sources still report every new release when IDs shift`() = withDb { db ->
        db.getMangaDao().upsert(
            MangaEntity(
                id = 1, title = "LN", altTitles = null, url = "/ln/1", publicUrl = "https://ln.example/1",
                rating = 0f, isNsfw = false, contentRating = null, coverUrl = "", largeCoverUrl = null,
                state = null, authors = null, source = "LNREADER_1",
            ),
        )
        db.getTracksDao().upsert(TrackEntity(1, 0, 0, 0, 0, TrackEntity.RESULT_NONE, null))

        fun posChapter(number: Float, posId: Long, url: String) = ChapterEntity(
            posId, 1, "Chapter ${number.toString().removeSuffix(".0")}", number, 0, url, null, now - day,
            null, "LNREADER_1", 0,
        )

        db.store(listOf(posChapter(1f, 100L, "/c/1"), posChapter(2f, 101L, "/c/2")))

        // New chapter arrives at the top, shifting position-hashed IDs of chapters 1 and 2 while URLs stay identical.
        val shifted = listOf(
            posChapter(1f, 200L, "/c/1"),
            posChapter(2f, 201L, "/c/2"),
            posChapter(3f, 202L, "/c/3"),
        )
        assertEquals(listOf(202L), db.store(shifted).reportedIds())
    }

    @Test
    fun `local offline rekey upgrades stored legacy extension chapters and one-time recovery skips only collisions`() =
        withDb { db ->
            val sourceName = "MIHON_6903152116398407246"
            val seriesUrl = "https://komga.example/komga/api/v1/series/0S5MR89VZZ4XE"
            val url1 = "https://komga.example/komga/api/v1/books/0S5MR89VZZ011"
            val urlCollided = "https://komga.example/komga/api/v1/books/0S5MR89VZZ00P"
            val urlFuture = "https://komga.example/komga/api/v1/books/0S5MR89VZZ021"
            val urlFutureCollided = "https://komga.example/komga/api/v1/books/0S5MR89VZZ01P"
            // Reverse-proxy stripped legacy parent URL form (/api/v1/...) must also be recognized.
            val legacyProxy1Id = MihonModelRules.legacyChapterId(
                url1, sourceName, "/api/v1/series/0S5MR89VZZ4XE",
            )
            val new1Id = MihonModelRules.chapterId(url1, sourceName, seriesUrl)
            val collidedId = MihonModelRules.chapterId(urlCollided, sourceName, seriesUrl)
            val futureId = MihonModelRules.chapterId(urlFuture, sourceName, seriesUrl)
            val futureCollidedId = MihonModelRules.chapterId(urlFutureCollided, sourceName, seriesUrl)

            db.getMangaDao().upsert(
                MangaEntity(
                    id = 1, title = "QQ", altTitles = null, url = seriesUrl, publicUrl = seriesUrl,
                    rating = 0f, isNsfw = false, contentRating = null, coverUrl = "", largeCoverUrl = null,
                    state = null, authors = null, source = sourceName,
                ),
            )
            db.getTracksDao().upsert(
                TrackEntity(1, legacyProxy1Id, 0, 0, now - day, TrackEntity.RESULT_NO_UPDATE, null),
            )
            db.getChaptersDao().replaceAll(
                1,
                listOf(ChapterEntity(legacyProxy1Id, 1, "Ch 2", 2f, 0, url1, null, now - day, null, sourceName, 0)),
            )
            db.getHistoryDao().upsert(
                HistoryEntity(
                    mangaId = 1, createdAt = 1, updatedAt = 5, chapterId = legacyProxy1Id, page = 2,
                    scroll = 0f, percent = 0.5f, chaptersCount = 1, deletedAt = 0, parentChapterId = null,
                ),
            )

            assertTrue(db.rekeyLegacyExtensionWorkInTransaction(1))
            assertFalse(db.rekeyLegacyExtensionWorkInTransaction(1))
            assertEquals(listOf(new1Id), db.getChaptersDao().findAll(1).map { it.chapterId })
            assertEquals(new1Id, db.getHistoryDao().find(1)?.chapterId)
            assertEquals(new1Id, db.getTracksDao().find(1)?.lastChapterId)

            val chCollided = ChapterEntity(
                collidedId, 1, "Ch 1", 1f, 0, urlCollided, null, now - day, null, sourceName, 0,
            )
            val ch1 = ChapterEntity(new1Id, 1, "Ch 2", 2f, 0, url1, null, now - day, null, sourceName, 1)
            val chFuture = ChapterEntity(futureId, 1, "Ch 3", 3f, 0, urlFuture, null, now - day, null, sourceName, 2)
            val recovery = db.storeChapterSnapshot(
                mangaId = 1,
                workTitle = "QQ",
                chapters = listOf(chCollided, ch1, chFuture),
                now = now,
                suppressRecoveredLegacyCollisions = true,
            )
            // Recovery suppresses urlCollided (whose legacy hash matched url1) while reporting real new chFuture!
            assertEquals(listOf(futureId), recovery.reportedIds())

            // On a normal subsequent check, a brand-new chapter whose legacy hash happens to collide with chFuture
            // must NOT be suppressed.
            val chFutureCollided = ChapterEntity(
                futureCollidedId, 1, "Ch 4", 4f, 0, urlFutureCollided, null, now - day, null, sourceName, 3,
            )
            val later = db.store(listOf(chCollided, ch1, chFuture, chFutureCollided))
            assertEquals(listOf(futureCollidedId), later.reportedIds())
        }

    @Test
    fun `restored backup with legacy 32-bit Mihon chapter ID rekeys all tables on first load`() = withDb { db ->
        val sourceName = "MIHON_6903152116398407246"
        val seriesUrl = "https://komga.example/api/v1/series/0S5MR89VZZ4XE"
        db.getMangaDao().upsert(
            MangaEntity(
                id = 1, title = "QQ", altTitles = null, url = seriesUrl, publicUrl = seriesUrl,
                rating = 0f, isNsfw = false, contentRating = null, coverUrl = "", largeCoverUrl = null,
                state = null, authors = null, source = sourceName,
            ),
        )
        val ch1Url = "https://komga.example/api/v1/books/0S5MR89VZZ001"
        val ch2Url = "https://komga.example/api/v1/books/0S5MR89VZZ002"
        val legacyCh1Id = MihonModelRules.legacyChapterId(ch1Url, sourceName, seriesUrl)
        val legacyCh2Id = MihonModelRules.legacyChapterId(ch2Url, sourceName, seriesUrl)
        val newCh1Id = MihonModelRules.chapterId(ch1Url, sourceName, seriesUrl)
        val newCh2Id = MihonModelRules.chapterId(ch2Url, sourceName, seriesUrl)
        db.getTracksDao().upsert(TrackEntity(1, legacyCh1Id, 0, 0, now - 5 * day, TrackEntity.RESULT_NO_UPDATE, null))
        db.getHistoryDao().upsert(
            HistoryEntity(
                mangaId = 1, createdAt = 1, updatedAt = 1, chapterId = legacyCh1Id, page = 3,
                scroll = 0f, percent = 0.5f, chaptersCount = 1, deletedAt = 0, parentChapterId = null,
            ),
        )
        // A note referencing ch2's legacy ID (not in history/tracks/bookmarks) must ALSO be rekeyed.
        db.getMediaNoteDao().insert(
            MediaNoteEntity(
                mangaId = 1, chapterId = legacyCh2Id, chapterIndex = 1, mediaType = 0, createdAt = 1L, updatedAt = 1L,
            ),
        )

        val ch1 = ChapterEntity(newCh1Id, 1, "Ch 1", 1f, 0, ch1Url, null, now - 5 * day, null, sourceName, 0)
        val ch2 = ChapterEntity(newCh2Id, 1, "Ch 2", 2f, 0, ch2Url, null, now - day, null, sourceName, 1)
        val result = db.store(listOf(ch1, ch2))

        assertEquals(listOf(newCh2Id), result.reportedIds())
        assertEquals(newCh1Id, db.getHistoryDao().find(1)?.chapterId)
        assertEquals(newCh2Id, db.getTracksDao().find(1)?.lastChapterId)
        assertEquals(newCh2Id, db.getMediaNoteDao().findAll(1).single().chapterId)
    }

    @Test
    fun `switching extension parent URL between absolute and stripped rekeys references without orphaning`() =
        withDb { db ->
            val sourceName = "MIHON_6903152116398407246"
            val absoluteParent = "https://example.org/manga/42"
            val strippedParent = "/manga/42"
            val chUrl = "https://example.org/manga/42/ch1"
            val absoluteChId = MihonModelRules.chapterId(chUrl, sourceName, absoluteParent)
            val strippedChId = MihonModelRules.chapterId(chUrl, sourceName, strippedParent)

            db.getMangaDao().upsert(
                MangaEntity(
                    id = 1, title = "Work", altTitles = null, url = absoluteParent, publicUrl = absoluteParent,
                    rating = 0f, isNsfw = false, contentRating = null, coverUrl = "", largeCoverUrl = null,
                    state = null, authors = null, source = sourceName,
                ),
            )
            db.getTracksDao().upsert(TrackEntity(1, 0, 0, 0, 0, TrackEntity.RESULT_NONE, null))
            db.store(
                listOf(ChapterEntity(absoluteChId, 1, "Ch 1", 1f, 0, chUrl, null, now - day, null, sourceName, 0)),
            )
            db.getHistoryDao().upsert(
                HistoryEntity(
                    mangaId = 1, createdAt = 1, updatedAt = 10, chapterId = absoluteChId, page = 4,
                    scroll = 0f, percent = 0.5f, chaptersCount = 1, deletedAt = 0, parentChapterId = null,
                ),
            )

            val result = db.store(
                listOf(ChapterEntity(strippedChId, 1, "Ch 1", 1f, 0, chUrl, null, now - day, null, sourceName, 0)),
            )

            assertEquals(emptyList<Long>(), result.reportedIds())
            assertEquals(strippedChId, db.getHistoryDao().find(1)?.chapterId)
            assertEquals(strippedChId, db.getTracksDao().find(1)?.lastChapterId)
        }

    private suspend fun MangaDatabase.extensionWork(url: String, readChapterId: Long) {
        getMangaDao().upsert(MangaEntity(
            id = 1, title = "Work", altTitles = null, url = url, publicUrl = url, rating = 0f, isNsfw = false,
            contentRating = null, coverUrl = "", largeCoverUrl = null, state = null, authors = null, source = "MIHON_1",
        ))
        read(readChapterId)
    }

    private fun extensionChapters(id: (String) -> Long) = (1..5).map { number ->
        chapter(number.toFloat(), id = id("/c/$number"), url = "/c/$number").copy(source = "MIHON_1")
    }.indexed()

    @Test
    fun `progress follows chapters hashed under a baseUrl that ends in a path`() {
        val url = "https://site.example/en/manga/x"
        val old = extensionChapters { MihonModelRules.legacyChapterId(it, "MIHON_1", "/manga/x") }
        val new = extensionChapters { MihonModelRules.chapterId(it, "MIHON_1", url) }
        withDb { db ->
            db.extensionWork(url, old[2].chapterId)
            db.getChaptersDao().replaceAll(1, old)
            assertTrue(db.rekeyLegacyExtensionWorkInTransaction(1))
            assertEquals(new[2].chapterId, db.getHistoryDao().find(1)?.chapterId)
        }
        // A restored backup has the position but no chapter list.
        withDb { db ->
            db.extensionWork(url, old[2].chapterId)
            db.store(new)
            assertEquals(new[2].chapterId, db.getHistoryDao().find(1)?.chapterId)
        }
    }

    @Test
    fun `progress follows stored chapters whose old parent URL is no longer known`() {
        val url = "https://new.example/manga/x"
        val old = extensionChapters { MihonModelRules.legacyChapterId(it, "MIHON_1", "https://old.example/manga/x") }
        val new = extensionChapters { MihonModelRules.chapterId(it, "MIHON_1", url) }
        withDb { db ->
            db.extensionWork(url, old[2].chapterId)
            db.getChaptersDao().replaceAll(1, old)
            assertEquals(new[2].chapterId, db.remapLegacyExtensionChapterId(1, old[2].chapterId))
            assertTrue(db.rekeyLegacyExtensionWorkInTransaction(1))
            assertEquals(new.map { it.chapterId }, db.getChaptersDao().findAll(1).map { it.chapterId })
            assertEquals(new[2].chapterId, db.getHistoryDao().find(1)?.chapterId)
        }
        withDb { db ->
            db.extensionWork(url, old[2].chapterId)
            db.getChaptersDao().replaceAll(1, old)
            db.store(new)
            assertEquals(new[2].chapterId, db.getHistoryDao().find(1)?.chapterId)
        }
    }
}
