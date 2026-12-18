package org.skepsun.kototoro.scrobbling.anilist.data

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.entity.ChapterEntity
import org.skepsun.kototoro.core.db.entity.MangaEntity
import org.skepsun.kototoro.core.db.entity.TrackingSiteLinkEntity
import org.skepsun.kototoro.core.library.AniListProgressBinding
import org.skepsun.kototoro.core.library.RoomAniListProgressStore
import org.skepsun.kototoro.history.data.HistoryEntity

@RunWith(AndroidJUnit4::class)
class AndroidAniListProgressStoreTest {
    @Test
    fun androidRoomDriverImportsCompletionWithoutChangingResume() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, MangaDatabase::class.java).build()
        try {
            db.getMangaDao().upsert(MangaEntity(
                id = 42, title = "Fixture", altTitles = null, url = "/fixture",
                publicUrl = "https://example.org/fixture", rating = 0f,
                isNsfw = false, contentRating = null, coverUrl = "", largeCoverUrl = null,
                state = null, authors = null, source = "FIXTURE", contentType = "MANGA",
            ))
            db.getChaptersDao().replaceAll(42, List(3) { i ->
                ChapterEntity(100L + i, 42, "Chapter " + (i + 1), (i + 1f), 0,
                    "/chapters/" + i, null, 0, null, "FIXTURE", i)
            })
            db.getTrackingSiteDao().upsertLink(TrackingSiteLinkEntity(2, 99, 42, "FIXTURE", 1f, true, 5, 5))
            val resume = HistoryEntity(42, 3, 8, 100, 4, 0.25f, 0.2f, 0, 3)
            db.getHistoryDao().upsert(resume)

            val store = RoomAniListProgressStore(db, null) { 1 }
            val binding = AniListProgressBinding(42, 1, 99, store.mappingScope)
            val observed = requireNotNull(store.observe(binding))
            assertEquals(0, observed.count)
            assertTrue(store.importCompletion(binding, observed, 2))
            assertEquals(2, requireNotNull(store.importedCompletion(binding)))
            assertEquals(resume, db.getHistoryDao().find(42))
        } finally {
            db.close()
        }
    }
}
