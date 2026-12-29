package org.skepsun.kototoro.backups.data

import androidx.room.withTransaction
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.BuildConfig
import org.skepsun.kototoro.backups.data.BackupRepository.RestoreMode
import org.skepsun.kototoro.backups.data.model.ContentBackup
import org.skepsun.kototoro.backups.data.model.FavouriteBackup
import org.skepsun.kototoro.backups.data.model.HistoryBackup
import org.skepsun.kototoro.backups.data.model.TagBackup
import org.skepsun.kototoro.backups.domain.BackupSection
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.dao.MangaDao
import org.skepsun.kototoro.core.db.dao.TagsDao
import org.skepsun.kototoro.core.db.dao.TrackingSiteDao
import org.skepsun.kototoro.core.db.entity.MangaEntity
import org.skepsun.kototoro.core.db.entity.MangaWithTags
import org.skepsun.kototoro.core.db.entity.TagEntity
import org.skepsun.kototoro.favourites.data.FavouriteEntity
import org.skepsun.kototoro.favourites.data.FavouritesDao
import org.skepsun.kototoro.history.data.HistoryDao
import org.skepsun.kototoro.history.data.HistoryEntity
import org.skepsun.kototoro.sync.google.data.model.SyncContent
import org.skepsun.kototoro.sync.google.data.model.SyncTrackingBinding
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** What a merged backup may change of the works, favourites and history that are here already. */
class BackupMergeLocalRowsTest {

    private val works = HashMap<Long, MangaEntity>()
    private val workTags = HashMap<Long, Set<Long>>()
    private val tags = HashMap<Long, TagEntity>()
    private val favourites = HashMap<Pair<Long, Long>, FavouriteEntity>()
    private val history = HashMap<Long, HistoryEntity>()

    private val mangaDao = mockk<MangaDao>(relaxed = true) {
        fun find(predicate: (MangaEntity) -> Boolean) =
            works.values.find(predicate)?.let { MangaWithTags(it, workTags[it.id].orEmpty().map(tags::getValue)) }
        coEvery { find(any<Long>()) } answers { find { it.id == firstArg<Long>() } }
        coEvery { contains(any()) } answers { firstArg<Long>() in works }
        coEvery { findBySourceAndUrl(any(), any()) } answers {
            find { it.source == firstArg<String>() && it.url == secondArg<String>() }
        }
        coEvery { findBySourceAndPublicUrl(any(), any()) } returns null
        coEvery { upsert(any(), any()) } answers {
            val work = firstArg<MangaEntity>()
            works[work.id] = work
            secondArg<Iterable<TagEntity>?>()?.let { new -> workTags[work.id] = new.mapTo(HashSet()) { it.id } }
        }
    }
    private val tagsDao = mockk<TagsDao>(relaxed = true) {
        coEvery { findByIds(any()) } answers { firstArg<Collection<Long>>().mapNotNull(tags::get) }
        coEvery { upsert(any()) } answers { firstArg<Iterable<TagEntity>>().forEach { tags[it.id] = it } }
    }
    private val favouritesDao = mockk<FavouritesDao>(relaxed = true) {
        coEvery { find(any(), any()) } answers { favourites[firstArg<Long>() to secondArg<Long>()] }
        coEvery { upsert(any<FavouriteEntity>()) } answers {
            firstArg<FavouriteEntity>().let { favourites[it.mangaId to it.categoryId] = it }
        }
    }
    private val historyDao = mockk<HistoryDao>(relaxed = true) {
        coEvery { find(any()) } answers { history[firstArg()]?.takeIf { it.deletedAt == 0L } }
        coEvery { findIncludingDeleted(any()) } answers { history[firstArg()] }
        coEvery { upsertSync(any()) } answers {
            firstArg<HistoryEntity>().let { history[it.mangaId] = it }
            true
        }
    }
    private val trackingDao = mockk<TrackingSiteDao>(relaxed = true) {
        coEvery { hasManualTrackingLink(any()) } returns false
        coEvery { findUnlink(any(), any<Long>()) } returns null
        coEvery { findUnlink(any(), any(), any(), any()) } returns null
        coEvery { findItem(any(), any()) } returns null
        coEvery { findLinksByManga(any(), any()) } returns emptyList()
    }
    private val db = mockk<MangaDatabase>(relaxed = true) {
        every { getMangaDao() } returns mangaDao
        every { getTagsDao() } returns tagsDao
        every { getFavouritesDao() } returns favouritesDao
        every { getHistoryDao() } returns historyDao
        every { getTrackingSiteDao() } returns trackingDao
        coEvery { getPreferencesDao().find(any<Long>()) } returns null
        coEvery { getChaptersDao().findAll(any()) } returns emptyList()
    }
    private val repository = BackupRepository(
        appContext = mockk(relaxed = true),
        database = db,
        settings = mockk(relaxed = true),
        tapGridSettings = mockk(relaxed = true),
        mangaSourcesRepository = mockk(relaxed = true),
        savedFiltersRepository = mockk(relaxed = true),
        sourceStateModifiedStore = mockk(relaxed = true),
    )

    @BeforeEach
    fun setUp() {
        mockkStatic("androidx.room.RoomDatabaseKt")
        coEvery { db.withTransaction(any<suspend () -> Any?>()) } coAnswers {
            secondArg<suspend () -> Any?>().invoke()
        }
        val local = work(WORK, "New title").toEntity()
        works[WORK] = local.copy(coverUrl = "new.png", description = "Local description", sourceData = "local data")
        tags[1L] = TagBackup(1L, "New tag title", "one", SOURCE).toEntity()
        tags[2L] = TagBackup(2L, "Two", "two", SOURCE).toEntity()
        workTags[WORK] = setOf(1L, 2L)
        favourites[WORK to 1L] = favourite(work(WORK, ""), isPinned = true, updatedAt = 10L).toEntity()
        history[WORK] = read(work(WORK, ""), page = 7, updatedAt = 10L).toEntity()
    }

    @AfterEach
    fun tearDown() = unmockkStatic("androidx.room.RoomDatabaseKt")

    @Test
    fun `merging keeps the description and the source data that a backup does not have`() = runTest {
        merge(favourite(work(WORK, "Backup title"), isPinned = false, updatedAt = 20L))
        assertEquals("Backup title", works.getValue(WORK).title)
        assertEquals("Local description", works.getValue(WORK).description)
        assertEquals("local data", works.getValue(WORK).sourceData)
    }

    @Test
    fun `replacing the library takes a work as the backup has it`() = runTest {
        merge(favourite(work(WORK, "Backup title"), false, 20L), mode = RestoreMode.SNAPSHOT_REPLACE)
        assertNull(works.getValue(WORK).description)
    }

    @Test
    fun `an older backup leaves the works and tags that are here alone`() = runTest {
        val before = works.getValue(WORK)
        // The favourite itself is newer in the backup, its work still is not.
        merge(favourite(work(WORK, "Old title", 1L), isPinned = false, updatedAt = 20L), older = OlderBackupsMerge())
        assertEquals(before, works.getValue(WORK))
        assertEquals(setOf(1L, 2L), workTags[WORK])
        assertEquals("New tag title", tags.getValue(1L).title)
        assertEquals(false, favourites.getValue(WORK to 1L).isPinned)
    }

    @Test
    fun `an older backup does not win a tie against what is here`() = runTest {
        val old = work(WORK, "Old title")
        merge(favourite(old, isPinned = false, updatedAt = 10L), read(old, 3, 10L), older = OlderBackupsMerge())
        assertEquals(true, favourites.getValue(WORK to 1L).isPinned)
        assertEquals(7, history.getValue(WORK).page)

        merge(read(old, 9, 11L), older = OlderBackupsMerge())
        assertEquals(9, history.getValue(WORK).page)
    }

    @Test
    fun `an old format does not win a tie either`() = runTest {
        for (older in listOf(OlderBackupsMerge(), null)) {
            restore(
                older,
                BackupSection.WORK_FAVOURITES to """[{"entity_id":1,"category_id":1,"anchor_manga_id":$WORK,
                    "sort_key":0,"pinned":false,"created_at":1,"deleted_at":0,"updated_at":10}]""",
                BackupSection.WORK_HISTORY to """[{"entity_id":1,"anchor_manga_id":$WORK,"created_at":1,"updated_at":10,
                    "chapter_id":5,"page":3,"scroll":0.0,"percent":0.5,"deleted_at":0,"chapters":1}]""",
            )
            assertEquals(older != null, favourites.getValue(WORK to 1L).isPinned)
            assertEquals(if (older != null) 7 else 3, history.getValue(WORK).page)
        }
    }

    @Test
    fun `the newest backup wins a tie`() = runTest {
        val remote = work(WORK, "Backup title")
        merge(favourite(remote, isPinned = false, updatedAt = 10L), read(remote, 3, 10L))
        assertEquals(false, favourites.getValue(WORK to 1L).isPinned)
        assertEquals(3, history.getValue(WORK).page)
    }

    @Test
    fun `of several older backups the latest one tells about a work that is missing here`() = runTest {
        val round = OlderBackupsMerge()
        for ((title, tagTitle) in listOf("Oldest" to "Oldest tag", "Older" to "Older tag")) {
            val missing = work(MISSING, title, 3L, tagTitle = tagTitle)
            val isLast = title == "Older"
            merge(favourite(missing, isLast, 5L), read(missing, if (isLast) 2 else 1, 5L), older = round)
        }
        assertEquals("Older", works.getValue(MISSING).title)
        assertEquals("Older tag", tags.getValue(3L).title)
        assertEquals(setOf(3L), workTags[MISSING])
        assertEquals(true, favourites.getValue(MISSING to 1L).isPinned)
        assertEquals(2, history.getValue(MISSING).page)
    }

    @Test
    fun `an older backup still maps works to the number they have here`() = runTest {
        merge(favourite(work(MISSING, "Old title", url = "/$WORK"), false, 5L, category = 2L), older = OlderBackupsMerge())
        assertEquals(setOf(WORK), works.keys)
        assertEquals(setOf(WORK to 1L, WORK to 2L), favourites.keys)
    }

    @Test
    fun `an older backup is still checked against tracked works`() = runTest {
        coEvery { trackingDao.hasManualTrackingLink(WORK) } returns true
        val result = restore(
            OlderBackupsMerge(),
            BackupSection.CONTENTS to json.encodeToString(listOf(work(WORK, "Other", url = "/other"))),
        )
        assertEquals(1, result.failures.size)
    }

    @Test
    fun `a work that the tracking links brought first still gets the rest of its backup`() = runTest {
        val round = OlderBackupsMerge()
        for ((title, tag) in listOf("Oldest" to 3L, "Older" to 4L)) {
            mergeTracked(work(MISSING, title, tag), round)
            assertEquals(title, works.getValue(MISSING).title)
            assertEquals(setOf(tag), workTags[MISSING])
        }
        coVerify(exactly = 2) { trackingDao.upsertLink(match { it.mangaId == MISSING }) }
    }

    @Test
    fun `tracking links do not open a work that was here to older backups`() = runTest {
        val before = works.getValue(WORK)
        val round = OlderBackupsMerge()
        for ((title, tag) in listOf("Oldest" to 3L, "Older" to 4L)) mergeTracked(work(WORK, title, tag), round)
        assertEquals(before, works.getValue(WORK))
        assertEquals(setOf(1L, 2L), workTags[WORK])
        coVerify(exactly = 2) { trackingDao.upsertLink(match { it.mangaId == WORK }) }
    }

    @Test
    fun `what a failed transaction did not store is not open to later backups`() = runTest {
        val failures = listOf<suspend (suspend () -> Any?) -> Any?>(
            { block ->
                block()
                throw IOException("disk full")
            },
            // One record fails and its transaction does not take effect, which Room does not report.
            { block ->
                coEvery { mangaDao.upsert(match { it.id == BROKEN }, any()) } throws IOException("disk full")
                block()
            },
        )
        for (failure in failures) {
            works -= setOf(MISSING, BROKEN)
            favourites -= MISSING to 1L
            tags -= 3L
            val round = OlderBackupsMerge()
            coEvery { db.withTransaction(any<suspend () -> Any?>()) } coAnswers { failure(secondArg()) }
            val rows = listOf(MISSING, BROKEN).map { favourite(work(it, "Oldest", 3L), false, 5L) }
            runCatching {
                restore(round, BackupSection.FAVOURITES to json.encodeToString(rows))
            }
            // The rolled back rows, then the ones the user adds before the next backup is merged.
            tags[3L] = TagBackup(3L, "Local tag", "key3", SOURCE).toEntity()
            works[MISSING] = work(MISSING, "Local").toEntity()
            workTags[MISSING] = setOf(3L)
            favourites[MISSING to 1L] = favourite(work(MISSING, ""), true, 5L).toEntity()
            coEvery { db.withTransaction(any<suspend () -> Any?>()) } coAnswers {
                secondArg<suspend () -> Any?>().invoke()
            }

            merge(favourite(work(MISSING, "Older", 3L), false, 5L), older = round)

            assertEquals("Local", works.getValue(MISSING).title)
            assertEquals("Local tag", tags.getValue(3L).title)
            assertEquals(true, favourites.getValue(MISSING to 1L).isPinned)
        }
    }

    @Test
    fun `history deleted here stays deleted unless it was read later elsewhere`() = runTest {
        assertOnlyLaterReadingRestores(history.getValue(WORK).copy(updatedAt = 20L, deletedAt = 20L))
    }

    /** App versions before 1.3.14 left the time of the last reading, which their backups have as well. */
    @Test
    fun `history deleted by an old app version stays deleted too`() = runTest {
        assertOnlyLaterReadingRestores(history.getValue(WORK).copy(updatedAt = 10L, deletedAt = 20L))
    }

    @Test
    fun `a deletion in an old format only removes history that was not read since`() = runTest {
        val read = history.getValue(WORK)
        for (isOlder in listOf(false, true)) {
            history[WORK] = read
            mergeOldFormat(updatedAt = 9L, deletedAt = 9L, older = OlderBackupsMerge().takeIf { isOlder })
            assertEquals(read, history[WORK])
            mergeOldFormat(updatedAt = 11L, deletedAt = 11L, older = OlderBackupsMerge().takeIf { isOlder })
            assertEquals(11L, history.getValue(WORK).deletedAt)
        }
    }

    @Test
    fun `replacing the library brings back history that was deleted here`() = runTest {
        history[WORK] = history.getValue(WORK).copy(updatedAt = 20L, deletedAt = 20L)
        merge(read(work(WORK, ""), 3, 10L), mode = RestoreMode.SNAPSHOT_REPLACE)
        assertEquals(0L, history.getValue(WORK).deletedAt)
    }

    private suspend fun assertOnlyLaterReadingRestores(deleted: HistoryEntity) {
        for (isOlder in listOf(false, true)) for (isOldFormat in listOf(false, true)) {
            for (time in listOf(9L, 10L, 15L, 20L, 21L)) {
                history[WORK] = deleted
                val older = OlderBackupsMerge().takeIf { isOlder }
                if (isOldFormat) mergeOldFormat(time, older) else merge(read(work(WORK, ""), 3, time), older = older)
                val expected = if (time > 20L) deleted.copy(updatedAt = time, deletedAt = 0L, page = 3) else deleted
                assertEquals(expected, history.getValue(WORK).copy(chaptersCount = deleted.chaptersCount))
            }
        }
    }

    private suspend fun mergeOldFormat(updatedAt: Long, older: OlderBackupsMerge?, deletedAt: Long = 0L) {
        val result = restore(
            older,
            BackupSection.WORK_HISTORY to """[{"entity_id":1,"anchor_manga_id":$WORK,"created_at":1,
                "updated_at":$updatedAt,"chapter_id":5,"page":3,"scroll":0.0,"percent":0.5,
                "deleted_at":$deletedAt,"chapters":1}]""",
        )
        assertEquals(emptyList<Throwable>(), result.failures)
    }

    private suspend fun mergeTracked(work: ContentBackup, older: OlderBackupsMerge) {
        val binding = SyncTrackingBinding(
            owner = SyncContent(work.toEntity()), service = 1, remoteId = 9L, createdAt = 1L, updatedAt = 2L,
        )
        val result = restore(
            older,
            BackupSection.TRACKING_BINDINGS to json.encodeToString(listOf(binding)),
            BackupSection.CONTENTS to json.encodeToString(listOf(work)),
            BackupSection.FAVOURITES to json.encodeToString(listOf(favourite(work, false, 5L))),
        )
        assertEquals(emptyList<Throwable>(), result.failures)
    }

    private suspend fun merge(
        vararg rows: Any,
        older: OlderBackupsMerge? = null,
        mode: RestoreMode = RestoreMode.MERGE,
    ) {
        val result = restore(
            older,
            BackupSection.FAVOURITES to json.encodeToString(rows.filterIsInstance<FavouriteBackup>()),
            BackupSection.HISTORY to json.encodeToString(rows.filterIsInstance<HistoryBackup>()),
            mode = mode,
        )
        assertEquals(emptyList<Throwable>(), result.failures)
    }

    private suspend fun restore(
        older: OlderBackupsMerge?,
        vararg entries: Pair<BackupSection, String>,
        mode: RestoreMode = RestoreMode.MERGE,
    ) = repository.restoreBackup(
        input = ZipInputStream(ByteArrayInputStream(zip(BackupSection.INDEX to INDEX, *entries))),
        sections = entries.mapTo(HashSet()) { it.first },
        progress = null,
        restoreMode = mode,
        olderBackups = older,
    ).result

    private fun zip(vararg entries: Pair<BackupSection, String>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            for ((section, text) in entries) {
                zip.putNextEntry(ZipEntry(section.entryName))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
        }
    }.toByteArray()

    private fun work(
        id: Long,
        title: String,
        vararg tagIds: Long,
        url: String = "/$id",
        tagTitle: String = "Old tag title",
    ) = ContentBackup(
        id = id, title = title, url = url, publicUrl = "", coverUrl = "old.png", source = SOURCE, contentType = "MANGA",
        tags = tagIds.mapTo(HashSet()) { TagBackup(it, tagTitle, "key$it", SOURCE) },
    )

    private fun favourite(work: ContentBackup, isPinned: Boolean, updatedAt: Long, category: Long = 1L) =
        FavouriteBackup(work.id, category, isPinned = isPinned, createdAt = 1L, updatedAt = updatedAt, manga = work)

    private fun read(work: ContentBackup, page: Int, updatedAt: Long) =
        HistoryBackup(work.id, 1L, updatedAt, chapterId = 5L, page = page, scroll = 0f, percent = 0.5f, manga = work)

    private companion object {
        const val WORK = 5L
        const val MISSING = 6L
        const val BROKEN = 7L
        const val SOURCE = "MIHON_1"
        const val INDEX =
            """[{"app_id":"${BuildConfig.APPLICATION_ID}","app_version":1,"semantic_schema_version":4,"created_at":1}]"""
        val json = Json { encodeDefaults = true }
    }
}
