package org.skepsun.kototoro.backups.data

import android.content.Context
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.BuildConfig
import org.skepsun.kototoro.backups.data.model.BookmarkBackup
import org.skepsun.kototoro.backups.data.model.CategoryBackup
import org.skepsun.kototoro.backups.data.model.ContentBackup
import org.skepsun.kototoro.backups.data.model.ScrobblingBackup
import org.skepsun.kototoro.backups.data.model.TrackBackup
import org.skepsun.kototoro.backups.domain.BackupSection
import org.skepsun.kototoro.bookmarks.data.BookmarkEntity
import org.skepsun.kototoro.bookmarks.data.BookmarksDao
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.dao.ChaptersDao
import org.skepsun.kototoro.core.db.dao.MangaDao
import org.skepsun.kototoro.core.db.dao.TagsDao
import org.skepsun.kototoro.core.db.dao.TrackLogsDao
import org.skepsun.kototoro.core.db.dao.TrackingSiteDao
import org.skepsun.kototoro.core.db.entity.MangaEntity
import org.skepsun.kototoro.core.db.entity.MangaWithTags
import org.skepsun.kototoro.core.db.entity.RestoreCheckpointDao
import org.skepsun.kototoro.core.db.entity.RestoreCheckpointEntity
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.explore.data.ContentSourcesRepository
import org.skepsun.kototoro.favourites.data.FavouriteCategoriesDao
import org.skepsun.kototoro.favourites.data.FavouriteCategoryEntity
import org.skepsun.kototoro.filter.data.SavedFiltersRepository
import org.skepsun.kototoro.reader.data.TapGridSettings
import org.skepsun.kototoro.scrobbling.common.data.ScrobblingDao
import org.skepsun.kototoro.scrobbling.common.data.ScrobblingEntity
import org.skepsun.kototoro.sync.google.domain.SourceStateModifiedStore
import org.skepsun.kototoro.tracker.data.TrackEntity
import org.skepsun.kototoro.tracker.data.TracksDao
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class BackupMergeRemapTest {

	private val json = Json { encodeDefaults = true }

	@Test
	fun `merge restore defers scrobbling after contents and remaps tracker link to local extension work ID`() = runTest {
		val source = "MIHON_9001"
		val url = "https://komga.example/api/v1/series/0S5MR89VZZ00P"
		val localId = 777_001L
		val backupId = 123_456L

		val env = createEnvironment(localWork = mangaEntity(id = localId, source = source, url = url))
		val zipBytes = buildZip(
			// Deliberately put SCROBBLING before CONTENTS in the archive to verify deferral order.
			BackupSection.SCROBBLING to json.encodeToString(
				listOf(
					ScrobblingBackup(
						scrobbler = 1,
						id = 10,
						mangaId = backupId,
						targetId = 9999L,
						status = "READING",
						chapter = 18,
						comment = null,
						rating = 0.8f,
					),
				),
			),
			BackupSection.CONTENTS to json.encodeToString(
				listOf(
					ContentBackup(
						id = backupId,
						title = "Quintessential Quintuplets",
						url = url,
						publicUrl = url,
						coverUrl = "",
						source = source,
					),
				),
			),
		)

		mockkStatic("androidx.room.RoomDatabaseKt")
		try {
			coEvery { env.db.withTransaction(any<suspend () -> Any?>()) } coAnswers {
				secondArg<suspend () -> Any?>().invoke()
			}
			val outcome = env.repository.restoreBackup(
				input = ZipInputStream(ByteArrayInputStream(zipBytes)),
				sections = setOf(BackupSection.CONTENTS, BackupSection.SCROBBLING),
				progress = null,
				restoreMode = BackupRepository.RestoreMode.MERGE,
			)

			assertTrue(outcome.result.failures.isEmpty())
			val savedManga = slot<MangaEntity>()
			coVerify(exactly = 1) { env.mangaDao.upsert(capture(savedManga), any()) }
			assertEquals(localId, savedManga.captured.id)

			val savedScrobbling = slot<ScrobblingEntity>()
			coVerify(exactly = 1) { env.scrobblingDao.upsert(capture(savedScrobbling)) }
			assertEquals(localId, savedScrobbling.captured.mangaId)
			assertEquals(9999L, savedScrobbling.captured.targetId)
		} finally {
			unmockkStatic("androidx.room.RoomDatabaseKt")
		}
	}

	@Test
	fun `checkpoint resume restores content ID mapping for scrobbling and tracks`() = runTest {
		val source = "MIHON_9001"
		val url = "https://komga.example/api/v1/series/0S5MR89VZZ00P"
		val localId = 888_002L
		val backupId = 222_333L

		val env = createEnvironment(localWork = mangaEntity(id = localId, source = source, url = url))
		val checkpoints = mutableListOf<RestoreCheckpointEntity>()
		var activeCheckpoint: RestoreCheckpointEntity? = null
		coEvery { env.checkpointDao.findById(any()) } answers { activeCheckpoint }
		coEvery { env.checkpointDao.upsert(any()) } answers {
			val entity = firstArg<RestoreCheckpointEntity>()
			checkpoints += entity
			activeCheckpoint = entity
		}
		coEvery { env.checkpointDao.deleteById(any()) } answers { activeCheckpoint = null }

		val sections = setOf(BackupSection.CONTENTS, BackupSection.SCROBBLING, BackupSection.TRACKS)
		val zipBytes = buildZip(
			BackupSection.CONTENTS to json.encodeToString(
				listOf(
					ContentBackup(
						id = backupId,
						title = "Quintessential Quintuplets",
						url = url,
						publicUrl = url,
						coverUrl = "",
						source = source,
					),
				),
			),
			BackupSection.SCROBBLING to json.encodeToString(
				listOf(
					ScrobblingBackup(
						scrobbler = 2,
						id = 20,
						mangaId = backupId,
						targetId = 4444L,
						status = "READING",
						chapter = 25,
						comment = null,
						rating = 0.9f,
					),
				),
			),
			BackupSection.TRACKS to json.encodeToString(
				listOf(
					TrackBackup(
						ownerId = backupId,
						mangaId = backupId,
						lastChapterId = 555L,
						newChapters = 0,
						lastCheckTime = 1_000L,
						lastChapterDate = 900L,
						lastResult = 0,
						lastError = null,
					),
				),
			),
		)

		mockkStatic("androidx.room.RoomDatabaseKt")
		try {
			coEvery { env.db.withTransaction(any<suspend () -> Any?>()) } coAnswers {
				secondArg<suspend () -> Any?>().invoke()
			}
			// Run 1: abort cleanly on SCROBBLING via CancellationException right after CONTENTS saves its checkpoint.
			coEvery { env.scrobblingDao.upsert(any()) } throws kotlinx.coroutines.CancellationException("Simulated stop")
			val aborted = runCatching {
				env.repository.restoreBackup(
					input = ZipInputStream(ByteArrayInputStream(zipBytes)),
					sections = sections,
					progress = null,
					restoreMode = BackupRepository.RestoreMode.MERGE,
					checkpointId = "resume-1",
				)
			}
			assertTrue(aborted.exceptionOrNull() is kotlinx.coroutines.CancellationException)
			assertEquals(1, checkpoints.size)
			assertTrue(checkpoints.single().mappingJson.orEmpty().contains("\"$backupId\":$localId"))

			// Run 2: resume from the persisted checkpoint with a fresh restoreBackup call.
			val savedScrobbling = slot<ScrobblingEntity>()
			val savedTrack = slot<TrackEntity>()
			coEvery { env.scrobblingDao.upsert(capture(savedScrobbling)) } returns Unit
			coEvery { env.tracksDao.upsert(capture(savedTrack)) } returns Unit

			val resumed = env.repository.restoreBackup(
				input = ZipInputStream(ByteArrayInputStream(zipBytes)),
				sections = sections,
				progress = null,
				restoreMode = BackupRepository.RestoreMode.MERGE,
				checkpointId = "resume-1",
			)

			assertTrue(resumed.result.failures.isEmpty())
			assertEquals(1, resumed.resumedSections)
			assertEquals(localId, savedScrobbling.captured.mangaId)
			assertEquals(localId, savedTrack.captured.mangaId)
		} finally {
			unmockkStatic("androidx.room.RoomDatabaseKt")
		}
	}

	@Test
	fun `statistics of a work that is gone are skipped while a conflicting work is a failure`() = runTest {
		val localId = 5L
		val env = createEnvironment(localWork = mangaEntity(id = localId, source = "MIHON_1", url = "/local"))
		coEvery { env.db.getTrackingSiteDao().hasManualTrackingLink(localId) } returns true
		val statistic = """[{"manga_id":404,"started_at":1,"duration":2,"pages":3}]"""
		val conflicting = ContentBackup(
			id = localId, title = "Other", url = "/other", publicUrl = "/other", coverUrl = "", source = "MIHON_1",
		)
		mockkStatic("androidx.room.RoomDatabaseKt")
		try {
			coEvery { env.db.withTransaction(any<suspend () -> Any?>()) } coAnswers {
				secondArg<suspend () -> Any?>().invoke()
			}
			suspend fun failures(vararg entries: Pair<BackupSection, String>) = env.repository.restoreBackup(
				input = ZipInputStream(ByteArrayInputStream(buildZip(*entries))),
				sections = setOf(BackupSection.CONTENTS, BackupSection.STATS),
				progress = null,
			).result.failures.size

			assertEquals(0, failures(BackupSection.STATS to statistic))
			assertEquals(1, failures(BackupSection.CONTENTS to json.encodeToString(listOf(conflicting))))
		} finally {
			unmockkStatic("androidx.room.RoomDatabaseKt")
		}
	}

	@Test
	fun `skipped statistics do not hide that their work could not be stored`() = runTest {
		val env = createEnvironment(localWork = mangaEntity(id = 5L, source = "MIHON_1", url = "/local"))
		coEvery { env.mangaDao.upsert(any(), any()) } throws IllegalStateException("disk full")
		val work = ContentBackup(
			id = 404L, title = "New", url = "/new", publicUrl = "/new", coverUrl = "", source = "MIHON_1",
		)
		mockkStatic("androidx.room.RoomDatabaseKt")
		try {
			coEvery { env.db.withTransaction(any<suspend () -> Any?>()) } coAnswers {
				secondArg<suspend () -> Any?>().invoke()
			}
			val result = env.repository.restoreBackup(
				input = ZipInputStream(
					ByteArrayInputStream(
						buildZip(
							BackupSection.CONTENTS to json.encodeToString(listOf(work)),
							BackupSection.STATS to """[{"manga_id":404,"started_at":1,"duration":2,"pages":3}]""",
						),
					),
				),
				sections = setOf(BackupSection.CONTENTS, BackupSection.STATS),
				progress = null,
			).result

			assertEquals(listOf("disk full"), result.failures.map { it.message })
		} finally {
			unmockkStatic("androidx.room.RoomDatabaseKt")
		}
	}

	@Test
	fun `a backup that is not the newest only adds categories and bookmarks`() = runTest {
		val work = mangaEntity(id = 5L, source = "MIHON_1", url = "/local")
		val env = createEnvironment(localWork = work)
		val categories = mockk<FavouriteCategoriesDao>(relaxed = true)
		val bookmarks = mockk<BookmarksDao>(relaxed = true)
		every { env.db.getFavouriteCategoriesDao() } returns categories
		every { env.db.getBookmarksDao() } returns bookmarks
		val old = FavouriteCategoryEntity(1, 1L, 1, "Old name", "NEWEST", true, true, 0L)
		coEvery { categories.findIncludingDeleted(any()) } returns null
		coEvery { categories.findIncludingDeleted(1L) } returns old.copy(title = "New name")
		coEvery { categories.findIncludingDeleted(2L) } returns old.copy(categoryId = 2, deletedAt = 9L)
		coEvery { bookmarks.find(5L, any()) } returns null
		coEvery { bookmarks.find(5L, 50L) } returns BookmarkEntity(5L, 50L, 7L, 0, 0, "new.png", 2L, 0.5f)
		val zip = buildZip(
			BackupSection.INDEX to
				"""[{"app_id":"${BuildConfig.APPLICATION_ID}","app_version":1,"semantic_schema_version":4,"created_at":1}]""",
			BackupSection.CATEGORIES to
				json.encodeToString((1..3).map { CategoryBackup(old.copy(categoryId = it)) }),
			BackupSection.BOOKMARKS to json.encodeToString(
				listOf(
					BookmarkBackup(
						MangaWithTags(work, emptyList()),
						listOf(50L, 51L).map { BookmarkEntity(5L, it, 7L, 0, 0, "old.png", 1L, 0.1f) },
					),
				),
			),
		)
		mockkStatic("androidx.room.RoomDatabaseKt")
		try {
			coEvery { env.db.withTransaction(any<suspend () -> Any?>()) } coAnswers {
				secondArg<suspend () -> Any?>().invoke()
			}
			for (keepsLocal in listOf(true, false)) {
				val stored = ArrayList<Int>()
				val pages = ArrayList<Long>()
				coEvery { categories.upsert(any()) } answers { stored += firstArg<FavouriteCategoryEntity>().categoryId }
				coEvery { bookmarks.upsert(any()) } answers {
					firstArg<Collection<BookmarkEntity>>().mapTo(pages) { it.pageId }
				}
				val result = env.repository.restoreBackup(
					input = ZipInputStream(ByteArrayInputStream(zip)),
					sections = setOf(BackupSection.CATEGORIES, BackupSection.BOOKMARKS),
					progress = null,
					olderBackups = if (keepsLocal) OlderBackupsMerge() else null,
				).result
				assertEquals(emptyList<Throwable>(), result.failures)
				// The deleted category comes back with the favourites that are in it.
				assertEquals(if (keepsLocal) listOf(2, 3) else listOf(1, 2, 3), stored)
				assertEquals(if (keepsLocal) listOf(51L) else listOf(50L, 51L), pages)
			}
		} finally {
			unmockkStatic("androidx.room.RoomDatabaseKt")
		}
	}

	private data class TestEnv(
		val db: MangaDatabase,
		val mangaDao: MangaDao,
		val scrobblingDao: ScrobblingDao,
		val tracksDao: TracksDao,
		val checkpointDao: RestoreCheckpointDao,
		val repository: BackupRepository,
	)

	private fun createEnvironment(localWork: MangaEntity): TestEnv {
		val sqliteDb = mockk<SupportSQLiteDatabase>(relaxed = true)
		val openHelper = mockk<SupportSQLiteOpenHelper> {
			every { writableDatabase } returns sqliteDb
		}
		val mangaDao = mockk<MangaDao>(relaxed = true)
		val tagsDao = mockk<TagsDao>(relaxed = true)
		val trackingSiteDao = mockk<TrackingSiteDao>(relaxed = true)
		val scrobblingDao = mockk<ScrobblingDao>(relaxed = true)
		coEvery { scrobblingDao.findByLocalManga(any(), any()) } returns null
		coEvery { scrobblingDao.bind(any()) } coAnswers { callOriginal() }
		coEvery { scrobblingDao.saveEntry(any()) } coAnswers { callOriginal() }
		val tracksDao = mockk<TracksDao>(relaxed = true)
		val trackLogsDao = mockk<TrackLogsDao>(relaxed = true)
		val chaptersDao = mockk<ChaptersDao>(relaxed = true)
		val checkpointDao = mockk<RestoreCheckpointDao>(relaxed = true)

		coEvery { mangaDao.find(localWork.id) } returns MangaWithTags(localWork, emptyList())
		coEvery { mangaDao.find(neq(localWork.id)) } returns null
		// Only the local id exists: Pure looks up the remapped id before it stores tracks and statistics.
		coEvery { mangaDao.contains(localWork.id) } returns true
		coEvery { mangaDao.contains(neq(localWork.id)) } returns false
		coEvery { mangaDao.findBySourceAndUrl(localWork.source, localWork.url) } returns MangaWithTags(
			localWork,
			emptyList(),
		)
		coEvery { trackingSiteDao.hasManualTrackingLink(any()) } returns false
		coEvery { tracksDao.find(any()) } returns null
		coEvery { trackLogsDao.findByOwner(any()) } returns emptyList()
		coEvery { chaptersDao.findAll(any()) } returns emptyList()

		val db = mockk<MangaDatabase>(relaxed = true) {
			every { this@mockk.openHelper } returns openHelper
			every { getMangaDao() } returns mangaDao
			every { getTagsDao() } returns tagsDao
			every { getTrackingSiteDao() } returns trackingSiteDao
			every { getScrobblingDao() } returns scrobblingDao
			every { getTracksDao() } returns tracksDao
			every { getTrackLogsDao() } returns trackLogsDao
			every { getChaptersDao() } returns chaptersDao
			every { getRestoreCheckpointDao() } returns checkpointDao
		}

		val repository = BackupRepository(
			appContext = mockk<Context>(relaxed = true),
			database = db,
			settings = mockk<AppSettings>(relaxed = true),
			tapGridSettings = mockk<TapGridSettings>(relaxed = true),
			mangaSourcesRepository = mockk<ContentSourcesRepository>(relaxed = true),
			savedFiltersRepository = mockk<SavedFiltersRepository>(relaxed = true),
			sourceStateModifiedStore = mockk<SourceStateModifiedStore>(relaxed = true),
		)

		return TestEnv(db, mangaDao, scrobblingDao, tracksDao, checkpointDao, repository)
	}

	private fun buildZip(vararg entries: Pair<BackupSection, String>): ByteArray {
		val out = ByteArrayOutputStream()
		ZipOutputStream(out).use { zos ->
			entries.forEach { (section, payload) ->
				zos.putNextEntry(ZipEntry(section.entryName))
				zos.write(payload.toByteArray(Charsets.UTF_8))
				zos.closeEntry()
			}
		}
		return out.toByteArray()
	}

	private fun mangaEntity(id: Long, source: String, url: String) = MangaEntity(
		id = id,
		title = "Quintessential Quintuplets",
		altTitles = null,
		url = url,
		publicUrl = url,
		rating = -1f,
		isNsfw = false,
		contentRating = null,
		coverUrl = "",
		largeCoverUrl = null,
		state = null,
		authors = null,
		source = source,
	)
}
