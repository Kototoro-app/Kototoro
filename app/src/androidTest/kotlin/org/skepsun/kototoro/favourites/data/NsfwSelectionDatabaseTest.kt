package org.skepsun.kototoro.favourites.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.core.parser.StoredContentIdentityResolver
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.ui.model.ContentOverride
import org.skepsun.kototoro.parsers.model.ContentRating
import org.skepsun.kototoro.video.data.VideoDownloadIndex
import javax.inject.Provider

@RunWith(AndroidJUnit4::class)
class NsfwSelectionDatabaseTest {

    @Test
    fun marksOnlyWhatChangesAndUndoRestoresIt() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, MangaDatabase::class.java).build()
        try {
            val repository = ContentDataRepository(
                db,
                Provider { error("Link resolution is outside this test") },
                Provider { error("Shortcuts are outside this test") },
                Provider { error("Downloads are outside this test") },
                StoredContentIdentityResolver(db),
                AppSettings(context),
                VideoDownloadIndex(context),
            )
            val ids = listOf(1L, 2L, 3L)
            for (id in ids) FavouriteLibrarySeed.insertManga(db.openHelper.writableDatabase, id, "Book $id")
            val dao = db.getMangaDao()
            dao.updateContentRating(3, true, "ADULT")
            // A title of the user's own must survive both the mark and the undo.
            repository.setOverride(
                requireNotNull(repository.findContentById(2, withChapters = false)),
                ContentOverride(coverUrl = null, title = "My title", contentRating = null),
            )
            suspend fun rows() = ids.map { id -> dao.find(id)!!.manga.let { it.isNsfw to it.contentRating } }
            suspend fun overrides() = ids.map { repository.getOverride(it) }
            val rows = rows()
            val overrides = overrides()

            val (count, undo) = repository.setNsfw(ids + 1L + 99L, isNsfw = true)
            assertEquals(2, count)
            assertEquals(List(3) { true to "ADULT" }, rows())
            assertEquals(listOf(ContentRating.ADULT, ContentRating.ADULT, null), overrides().map { it?.contentRating })
            assertEquals("My title", overrides()[1]?.title)
            assertEquals(0, repository.setNsfw(ids, isNsfw = true).first)

            undo.reverse()
            assertEquals(rows, rows())
            assertEquals(overrides, overrides())

            val (safeCount, undoSafe) = repository.setNsfw(ids, isNsfw = false)
            assertEquals(1, safeCount)
            assertEquals(false to "SAFE", rows()[2])
            // Marked again before the undo: the later choice stays.
            repository.setNsfw(listOf(3L), isNsfw = true)
            undoSafe.reverse()
            assertEquals(true to "ADULT", rows()[2])
            assertEquals(ContentRating.ADULT, overrides()[2]?.contentRating)
        } finally {
            db.close()
        }
    }
}
