package org.skepsun.kototoro.backups.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.backups.data.model.CategoryBackup
import org.skepsun.kototoro.backups.data.model.ContentBackup
import org.skepsun.kototoro.backups.data.model.FavouriteBackup
import org.skepsun.kototoro.backups.data.model.HistoryBackup
import org.skepsun.kototoro.backups.domain.BackupSection
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.prefs.AppSettings
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.inject.Inject

/** A whole archive through [BackupRepository.restoreBackup], in whichever flavor the tests are built for. */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class CrossEditionRestoreFlowTest {

    @get:Rule
    var hiltRule = HiltAndroidRule(this)

    @Inject
    lateinit var repository: BackupRepository

    @Inject
    lateinit var database: MangaDatabase

    @Inject
    lateinit var settings: AppSettings

    private val json = Json { encodeDefaults = true; allowSpecialFloatingPointValues = true }

    @Before
    fun setUp() {
        hiltRule.inject()
        runBlocking { database.clearAllTables() }
    }

    @Test
    fun fullAppBackupBringsOnlyWhatThisEditionCanOpen() = runBlocking {
        restore(archive("org.skepsun.kototoro", MANGA, ANIME, NOVEL))

        val expected = if (EditionProfile.isPure) setOf(MANGA.id) else setOf(MANGA.id, ANIME.id, NOVEL.id)
        assertEquals(expected, activeFavourites())
        assertEquals(expected, database.getHistoryDao().findAllEntriesIncludingDeleted().map { it.mangaId }.toSet())
        assertEquals(EditionProfile.isPure, ANIME.id !in database.getMangaDao())
    }

    @Test
    fun mergingTheOtherEditionKeepsLocalWorksCategoriesAndSettings() = runBlocking {
        val ownId = if (EditionProfile.isPure) PURE_ID else FULL_ID
        val otherId = if (EditionProfile.isPure) FULL_ID else PURE_ID
        restore(archive(ownId, ANIME, LOCAL_MANGA, categoryTitle = "Mine", categoryCreatedAt = 1))
        val before = activeFavourites()
        val listMode = settings.getAllValues()[SETTING]

        // The same category number, but another category.
        restore(archive(otherId, MANGA, categoryTitle = "Theirs", categoryCreatedAt = 2, setting = "from the other app"))

        assertEquals(before + MANGA.id, activeFavourites())
        assertEquals(listMode, settings.getAllValues()[SETTING])
        val categories = database.getFavouriteCategoriesDao().findAll()
        assertEquals(setOf("Mine", "Theirs"), categories.map { it.title }.toSet())
        val theirs = categories.single { it.title == "Theirs" }.categoryId.toLong()
        assertEquals(theirs, database.getFavouritesDao().findAllActiveEntries().single { it.mangaId == MANGA.id }.categoryId)
    }

    @Test
    fun anotherEditionCanNeverReplaceTheLibrary() = runBlocking {
        val ownId = if (EditionProfile.isPure) PURE_ID else FULL_ID
        val otherId = if (EditionProfile.isPure) FULL_ID else PURE_ID
        restore(archive(ownId, LOCAL_MANGA))
        val failure = runCatching {
            restore(archive(otherId, MANGA), BackupRepository.RestoreMode.SNAPSHOT_REPLACE)
        }
        assertTrue(failure.exceptionOrNull() is IllegalStateException)
        assertEquals(setOf(LOCAL_MANGA.id), activeFavourites())
    }

    private suspend fun activeFavourites() =
        database.getFavouritesDao().findAllActiveEntries().map { it.mangaId }.toSet()

    private suspend fun restore(
        archive: ByteArray,
        mode: BackupRepository.RestoreMode = BackupRepository.RestoreMode.MERGE,
    ) {
        ZipInputStream(ByteArrayInputStream(archive)).use {
            repository.restoreBackup(it, BackupSection.entries.toSet() - BackupSection.AUTH, null, mode)
        }
    }

    private fun archive(
        appId: String,
        vararg works: ContentBackup,
        categoryTitle: String = "Reading",
        categoryCreatedAt: Long = 1,
        setting: String? = null,
    ): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            fun entry(section: BackupSection, items: List<String>) {
                zip.putNextEntry(ZipEntry(section.entryName))
                zip.write(items.joinToString(",", "[", "]").toByteArray())
                zip.closeEntry()
            }
            entry(BackupSection.INDEX, listOf(
                """{"app_id":"$appId","app_version":1,"transport_generation":3,"semantic_schema_version":4,"created_at":1}""",
            ))
            entry(BackupSection.CATEGORIES, listOf(json.encodeToString(CategoryBackup.serializer(),
                CategoryBackup(categoryId = 1, createdAt = categoryCreatedAt, sortKey = 1, title = categoryTitle))))
            entry(BackupSection.HISTORY, works.map {
                json.encodeToString(HistoryBackup.serializer(), HistoryBackup(mangaId = it.id, createdAt = 1,
                    updatedAt = 2, chapterId = 3, page = 0, scroll = 0f, manga = it))
            })
            entry(BackupSection.FAVOURITES, works.map {
                json.encodeToString(FavouriteBackup.serializer(), FavouriteBackup(mangaId = it.id, categoryId = 1,
                    createdAt = 1, updatedAt = 2, manga = it))
            })
            if (setting != null) entry(BackupSection.SETTINGS, listOf("""{"$SETTING":"$setting"}"""))
        }
        return output.toByteArray()
    }

    private companion object {
        const val FULL_ID = "org.skepsun.kototoro"
        const val PURE_ID = "org.skepsun.kototoro.pure"
        const val SETTING = "cross_edition_test_marker"

        val MANGA = work(101, "MIHON_1", "MANGA")
        val LOCAL_MANGA = work(102, "MIHON_1", "MANGA")
        val ANIME = work(103, "ANIYOMI_1", "VIDEO")
        val NOVEL = work(104, "JSON_LEGADO_1", "NOVEL")

        fun work(id: Long, source: String, type: String) = ContentBackup(
            id = id, title = "Work $id", url = "/work/$id", publicUrl = "https://example.org/$source/$id",
            coverUrl = "", source = source, contentType = type,
        )
    }
}
