package org.skepsun.kototoro.migration

import androidx.room.withTransaction
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.alternatives.domain.MigrateUseCase
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.dao.ChaptersDao
import org.skepsun.kototoro.core.db.dao.PreferencesDao
import org.skepsun.kototoro.core.db.dao.TrackingSiteDao
import org.skepsun.kototoro.core.db.entity.ChapterEntity
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.core.parser.ContentRepository
import org.skepsun.kototoro.details.domain.ProgressUpdateUseCase
import org.skepsun.kototoro.favourites.data.FavouriteEntity
import org.skepsun.kototoro.favourites.data.FavouritesDao
import org.skepsun.kototoro.history.data.HistoryDao
import org.skepsun.kototoro.history.data.HistoryEntity
import org.skepsun.kototoro.migration.data.MigrationDao
import org.skepsun.kototoro.migration.domain.MigrationDataFlag
import org.skepsun.kototoro.migration.domain.MigrationMode
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.stats.data.StatsDao
import org.skepsun.kototoro.tracker.data.TracksDao

class MigrateUseCaseSwitchTest {

    private data class Source(override val name: String, override val contentType: ContentType) : ContentSource {
        override val locale = "en"
    }

    private val oldSource = Source("OLD", ContentType.MANGA)
    private val targetSource = Source("NEW", ContentType.MANGA)

    private fun work(id: Long, source: ContentSource, chapterId: Long): Content = Content(
        id = id,
        title = "Work $id",
        altTitles = emptySet(),
        url = "/${source.name}/$id",
        publicUrl = "https://fixture.invalid/${source.name}/$id",
        rating = 0f,
        contentRating = null,
        coverUrl = null,
        tags = emptySet(),
        state = null,
        authors = emptySet(),
        chapters = listOf(ContentChapter(chapterId, "Chapter 1", 1f, 0, "/${source.name}/$id/$chapterId", null, 0, null, source)),
        source = source,
    )

    private fun chapterEntity(chapterId: Long, mangaId: Long, source: String) = ChapterEntity(
        chapterId = chapterId,
        mangaId = mangaId,
        title = "Chapter 1",
        number = 1f,
        volume = 0,
        url = "/$source/$mangaId/$chapterId",
        scanlator = null,
        uploadDate = 0,
        branch = null,
        source = source,
        index = 0,
    )

    @AfterEach
    fun tearDown() {
        runCatching { unmockkStatic("androidx.room.RoomDatabaseKt") }
    }

    private fun stubTransaction(database: MangaDatabase) {
        mockkStatic("androidx.room.RoomDatabaseKt")
        coEvery { database.withTransaction(any<suspend () -> Any?>()) } coAnswers {
            secondArg<suspend () -> Any?>().invoke()
        }
    }

    @Test
    fun `empty source direct switch stores and returns the persisted target without touching user data`() = runBlocking {
        val old = work(1, oldSource, 101)
        val target = work(2, targetSource, 201)
        val persisted = target.copy(id = 202, title = "Persisted")
        val factory = mockk<ContentRepository.Factory>(relaxed = true)
        val storage = mockk<ContentDataRepository>()
        val database = mockk<MangaDatabase>()
        val chaptersDao = mockk<ChaptersDao>()
        val progress = mockk<ProgressUpdateUseCase>()
        coEvery { storage.findContentById(old.id, withChapters = true) } returns null
        coEvery { storage.resolveStoredContent(old) } returns old
        coEvery { storage.findContentById(old.id, withChapters = false) } returns null
        coEvery { storage.storeContentAndReturn(target, replaceExisting = true) } returns persisted
        coEvery { storage.findContentById(persisted.id, withChapters = true) } returns persisted
        every { database.getChaptersDao() } returns chaptersDao
        coEvery { chaptersDao.findAll(persisted.id) } returns listOf(chapterEntity(201, persisted.id, "NEW"))
        stubTransaction(database)
        val migrate = MigrateUseCase(factory, storage, database, progress, emptySet())

        val result = migrate(old, target, allowEmptySource = true)

        assertEquals(persisted, result)
        coVerify(exactly = 1) { storage.storeContentAndReturn(target, replaceExisting = true) }
        coVerify(exactly = 0) { progress(any()) }
        verify(exactly = 0) { factory.create(any()) }
        verify(exactly = 0) { database.getFavouritesDao() }
        verify(exactly = 0) { database.getHistoryDao() }
        verify(exactly = 0) { database.getMigrationDao() }
    }

    @Test
    fun `empty source direct switch is rejected when empty sources are not allowed`() = runBlocking {
        val old = work(1, oldSource, 101)
        val target = work(2, targetSource, 201)
        val factory = mockk<ContentRepository.Factory>(relaxed = true)
        val storage = mockk<ContentDataRepository>()
        val database = mockk<MangaDatabase>()
        coEvery { storage.findContentById(old.id, withChapters = true) } returns null
        coEvery { storage.resolveStoredContent(old) } returns old
        val migrate = MigrateUseCase(factory, storage, database, mockk(), emptySet())

        val error = assertThrows(IllegalStateException::class.java) {
            runBlocking { migrate(old, target, allowEmptySource = false) }
        }

        assertTrue(error.message?.contains("no longer in the library") == true)
        coVerify(exactly = 0) { storage.storeContentAndReturn(any(), any()) }
        verify(exactly = 0) { factory.create(any()) }
        verify(exactly = 0) { database.getChaptersDao() }
    }

    @Test
    fun `empty source direct switch rejects when the origin appears inside the transaction`() = runBlocking {
        val old = work(1, oldSource, 101)
        val target = work(2, targetSource, 201)
        val factory = mockk<ContentRepository.Factory>(relaxed = true)
        val storage = mockk<ContentDataRepository>()
        val database = mockk<MangaDatabase>()
        coEvery { storage.findContentById(old.id, withChapters = true) } returns null
        coEvery { storage.resolveStoredContent(old) } returns old
        coEvery { storage.findContentById(old.id, withChapters = false) } returns old
        stubTransaction(database)
        val migrate = MigrateUseCase(factory, storage, database, mockk(), emptySet())

        val error = assertThrows(IllegalStateException::class.java) {
            runBlocking { migrate(old, target, allowEmptySource = true) }
        }

        assertTrue(error.message?.contains("now in the library") == true)
        assertTrue(error.message?.contains("Retry") == true)
        coVerify(exactly = 0) { storage.storeContentAndReturn(any(), any()) }
    }

    @Test
    fun `origin stored under a canonical id migrates that row using its persisted id`() = runBlocking {
        val old = work(1, oldSource, 101)
        val storedOld = work(99, oldSource, 901).copy(
            url = old.url,
            publicUrl = old.publicUrl,
        )
        val target = work(2, targetSource, 201)
        val storedTarget = target.copy(title = "Stored target")
        val factory = mockk<ContentRepository.Factory>(relaxed = true)
        val storage = mockk<ContentDataRepository>()
        val database = mockk<MangaDatabase>()
        val favouritesDao = mockk<FavouritesDao>()
        val historyDao = mockk<HistoryDao>()
        val prefsDao = mockk<PreferencesDao>(relaxed = true)
        val trackingDao = mockk<TrackingSiteDao>(relaxed = true)
        val tracksDao = mockk<TracksDao>(relaxed = true)
        val migrationDao = mockk<MigrationDao>(relaxed = true)
        val statsDao = mockk<StatsDao>(relaxed = true)
        val chaptersDao = mockk<ChaptersDao>()
        val progress = mockk<ProgressUpdateUseCase>()

        coEvery { storage.findContentById(old.id, withChapters = true) } returns null
        coEvery { storage.resolveStoredContent(old) } returns old.copy(id = storedOld.id)
        coEvery { storage.findContentById(storedOld.id, withChapters = true) } returns storedOld
        coEvery { storage.findContentById(storedOld.id, withChapters = false) } returns storedOld
        coEvery { storage.resolveStoredContent(target) } returns target
        coEvery { storage.storeContentAndReturn(target, replaceExisting = true) } returns storedTarget
        coEvery { storage.findContentById(storedTarget.id, withChapters = true) } returns storedTarget

        every { database.getFavouritesDao() } returns favouritesDao
        every { database.getHistoryDao() } returns historyDao
        every { database.getPreferencesDao() } returns prefsDao
        every { database.getTrackingSiteDao() } returns trackingDao
        every { database.getTracksDao() } returns tracksDao
        every { database.getMigrationDao() } returns migrationDao
        every { database.getStatsDao() } returns statsDao
        every { database.getChaptersDao() } returns chaptersDao
        coEvery { chaptersDao.findAll(target.id) } returns listOf(chapterEntity(201, target.id, "NEW"))

        val favourite = FavouriteEntity(
            mangaId = storedOld.id, categoryId = 7, sortKey = 0, isPinned = false,
            createdAt = 1, deletedAt = 0, updatedAt = 1,
        )
        coEvery { favouritesDao.findActiveByMangaId(storedOld.id) } returns listOf(favourite)
        coEvery { favouritesDao.find(storedTarget.id, 7) } returns null
        coEvery { favouritesDao.delete(any<Long>()) } returns Unit
        coEvery { favouritesDao.upsert(any<FavouriteEntity>()) } returns Unit

        val oldHistory = HistoryEntity(storedOld.id, 1, 10, 901, 1, 0f, 0.5f, 0, 1, furthestChapterId = 901)
        coEvery { historyDao.find(storedOld.id) } returns oldHistory
        coEvery { historyDao.find(storedTarget.id) } returns null
        coEvery { historyDao.delete(any<Long>()) } returns Unit
        coEvery { historyDao.upsert(any<HistoryEntity>()) } returns false
        coEvery { progress(storedTarget) } returns 0f

        stubTransaction(database)
        val migrate = MigrateUseCase(factory, storage, database, progress, emptySet())

        val result = migrate(old, target, mode = MigrationMode.REPLACE, flags = MigrationDataFlag.ALL, allowEmptySource = true)

        assertEquals(storedTarget, result)
        coVerify(exactly = 1) { favouritesDao.findActiveByMangaId(storedOld.id) }
        coVerify(exactly = 1) { favouritesDao.delete(storedOld.id) }
        coVerify(exactly = 0) { favouritesDao.delete(old.id) }
        coVerify(exactly = 1) { historyDao.find(storedOld.id) }
        coVerify(exactly = 1) { historyDao.delete(storedOld.id) }
        coVerify(exactly = 0) { historyDao.delete(old.id) }
        coVerify(exactly = 1) { historyDao.upsert(match<HistoryEntity> { it.mangaId == storedTarget.id && it.chapterId == 201L }) }
        coVerify(exactly = 1) { migrationDao.moveStats(storedOld.id, storedTarget.id) }
        coVerify(exactly = 0) { storage.storeContentAndReturn(any(), eq(false)) }
        coVerify(exactly = 0) { storage.findContentById(old.id, withChapters = false) }
    }
}
