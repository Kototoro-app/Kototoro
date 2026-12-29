package org.skepsun.kototoro.core.db

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.community.data.CommunityOutboxEntity
import org.skepsun.kototoro.community.data.CommunityRatingEntity
import org.skepsun.kototoro.community.data.CommunityResolutionEntity
import org.skepsun.kototoro.core.db.migrations.sharedDatabaseMigrations
import org.skepsun.kototoro.sourcescore.data.SourceProbeEntity
import org.skepsun.kototoro.sourcescore.data.SourceScoreEntity
import org.skepsun.kototoro.suggestions.data.SuggestionEntity
import org.skepsun.kototoro.tracker.data.TrackScheduleEntity
import java.io.File

/**
 * Upgrades a real v84 database file on the bundled driver, the way Windows and iOS open an existing library.
 * The v84 tables come from the exported schema, so this fails if a shared migration and the entities disagree.
 */
class SharedMigrationTest {

    @Test
    fun `bundled driver upgrades a v84 library and keeps its rows`(@TempDir dir: File) = runBlocking {
        val path = File(dir, "library.db").absolutePath
        createVersion84(path)

        val db = Room.databaseBuilder<MangaDatabase>(name = path)
            .setDriver(BundledSQLiteDriver())
            .addMigrations(*sharedDatabaseMigrations())
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
        try {
            // Opening validates the full upgrade chain against the current entities.
            val log = db.getTrackLogsDao().dump().single()
            assertEquals("Chapter 1", log.chapters)
            assertEquals("", log.chapterMetadata, "old reading state remains unknown")
            assertTrue(log.isUnread)
            val prefs = db.getPreferencesDao().find(MANGA_ID)
            assertEquals(2, prefs?.mode)
            assertFalse(prefs!!.isChaptersReversed)
            assertEquals(null, prefs.modeOrigin)

            db.getPreferencesDao().upsert(prefs.copy(isChaptersReversed = true))
            assertTrue(db.getPreferencesDao().find(MANGA_ID)!!.isChaptersReversed)

            // v95: old cache rows have no typed titles; new account previews retain the canonical title and progress.
            val account = org.skepsun.kototoro.scrobbling.common.data.ScrobblingEntity(
                2, 42, 0L, 42L, "CURRENT", 12, null, 0f, "manga", remoteTitle = "canonical",
            )
            val accountDao = db.getScrobblingDao()
            accountDao.upsert(account)
            assertEquals(null, accountDao.findAllByTargetId(2, 42L).single().remoteTitleVariantsJson)
            val bilingual = account.copy(remoteTitleVariantsJson = """{"en":"English title"}""")
            accountDao.upsert(bilingual)
            assertEquals(bilingual, accountDao.findAllByTargetId(2, 42L).single())

            // v93: an explicit unlink has durable state without changing any of the old library rows.
            val tracking = db.getTrackingSiteDao()
            assertTrue(tracking.findUnlinks().isEmpty())
            tracking.forgetBinding(2, MANGA_ID, 111)
            assertEquals(111L, tracking.findUnlink(2, MANGA_ID)?.removedAt)

            // v87: the schedule table exists and keeps a row for the work.
            val schedule = TrackScheduleEntity(MANGA_ID, fetchInterval = 3, nextCheckTime = 456, failCount = 1)
            db.getTrackScheduleDao().upsert(schedule)
            assertEquals(schedule, db.getTrackScheduleDao().find(MANGA_ID))

            // v88: the furthest read chapter starts at the chapter the history already pointed at.
            val history = db.getHistoryDao().find(MANGA_ID)!!
            assertEquals(HISTORY_CHAPTER_ID, history.furthestChapterId)
            // Reading an earlier chapter keeps it, and a writer that does not know it (0) leaves it alone.
            db.getHistoryDao().upsert(history.copy(chapterId = 5L, furthestChapterId = 0L, updatedAt = 3))
            assertEquals(5L, db.getHistoryDao().find(MANGA_ID)!!.chapterId)
            assertEquals(HISTORY_CHAPTER_ID, db.getHistoryDao().find(MANGA_ID)!!.furthestChapterId)

            // v89: a suggestion says why it is one; what was stored before says nothing.
            val stored = db.getSuggestionDao().findAll().single()
            assertEquals("", stored.direction)
            assertEquals(null, stored.reason)
            assertEquals(9L, stored.createdAt)
            assertEquals(1, db.getSuggestionDao().observeAll(20, emptyList(), direction = "TASTE").first().size)
            assertTrue(db.getSuggestionDao().observeAll(20, emptyList(), direction = "NEW").first().isEmpty())
            db.getSuggestionDao().upsert(SuggestionEntity(MANGA_ID, 1f, 9L, "EXPLORE", "genre.horror"))
            val replaced = db.getSuggestionDao().findAll().single()
            assertEquals("EXPLORE", replaced.direction)
            assertEquals("genre.horror", replaced.reason)
            assertEquals(1, db.getSuggestionDao().observeAll(20, emptyList(), direction = "EXPLORE").first().size)
            assertTrue(db.getSuggestionDao().observeAll(20, emptyList(), direction = "TASTE").first().isEmpty())

            // v90: community rating, outbox and tracker id search tables start empty and take rows.
            val community = db.getCommunityDao()
            assertEquals(null, community.findRating(MANGA_ID))
            val rating = CommunityRatingEntity(MANGA_ID, stars = 8, address = "comic:x", eventId = "e1", createdAt = 10)
            community.upsertRating(rating)
            assertEquals(rating, community.observeRating(MANGA_ID).first())
            community.upsertOutbox(CommunityOutboxEntity("e1", "{}", 34259, 10, attempts = 0, nextAttemptAt = 5, lastError = null))
            assertEquals(listOf("e1"), community.findDueOutbox(now = 5, limit = 10).map { it.eventId })
            assertTrue(community.findDueOutbox(now = 4, limit = 10).isEmpty())
            // v91: an event a relay accepted leaves the pending count and waits for confirmation instead.
            val outbox = community.findOutbox("e1")!!
            assertEquals(0L, outbox.publishedAt)
            community.upsertOutbox(outbox.copy(publishedAt = 6, acceptedRelays = "wss://a", nextAttemptAt = 9))
            assertEquals(0, community.countOutbox())
            assertEquals(1, community.countUnconfirmed())
            assertTrue(community.findDueOutbox(now = 100, limit = 10).isEmpty())
            assertEquals(listOf("e1"), community.findDueUnconfirmed(now = 9, limit = 10).map { it.eventId })
            val resolution = CommunityResolutionEntity(MANGA_ID, "ANILIST", "BOUND", remoteId = 7, checkedAt = 1, failures = 0)
            community.upsertResolution(resolution)
            community.upsertResolution(resolution.copy(service = "BANGUMI", status = "FAILED", remoteId = null, failures = 1))
            assertEquals(2, community.findResolutions(MANGA_ID).size)

            // v92: a favourite starts outside any folder; folders are per category and rename/ungroup in one update.
            val favourites = db.getFavouritesDao()
            assertEquals(null, favourites.find(MANGA_ID, CATEGORY_ID)!!.folder)
            favourites.setFolder(CATEGORY_ID, listOf(MANGA_ID), "Series", updatedAt = 11)
            assertEquals("Series", favourites.find(MANGA_ID, CATEGORY_ID)!!.folder)
            assertEquals(listOf("Series"), favourites.findFolders(CATEGORY_ID))
            assertEquals("Series", db.getFavouriteLibraryReadDao().observeFavouriteMembershipRows().first().single().folder)
            favourites.renameFolder(CATEGORY_ID, "Series", "Volumes", updatedAt = 12)
            assertEquals("Volumes", favourites.find(MANGA_ID, CATEGORY_ID)!!.folder)
            favourites.renameFolder(CATEGORY_ID, "Volumes", null, updatedAt = 13)
            assertEquals(null, favourites.find(MANGA_ID, CATEGORY_ID)!!.folder)
            assertTrue(favourites.findFolders(CATEGORY_ID).isEmpty())

            // Source scores: both tables start empty and take rows.
            val probe = SourceProbeEntity(20_000, "MIHON_-1", "manga", "details", false, 3, 1, 1, 0, "0,3")
            db.getSourceProbeDao().accumulate(listOf(probe))
            assertEquals(listOf(probe), db.getSourceProbeDao().findSince(0))
            val score = SourceScoreEntity("MIHON_-1", "manga", "CN", 0.8, 0.5, 12.0, null, 0.0, 1_798_416_000)
            assertEquals(0, db.getSourceScoreDao().count())
            db.getSourceScoreDao().replaceAll(listOf(score))
            assertEquals(listOf(score), db.getSourceScoreDao().findAll())
        } finally {
            db.close()
        }
    }

    @Test
    fun `version 95 stores nullable ComicK identity and exact progress without changing prior records`(@TempDir dir: File) = runBlocking {
        val path = File(dir, "library95.db").absolutePath
        val schema = Json.parseToJsonElement(File(SCHEMA_DIR, "95.json").readText()).jsonObject.getValue("database").jsonObject
        BundledSQLiteDriver().open(path).use { connection ->
            for (entity in schema.getValue("entities").jsonArray) {
                val table = entity.jsonObject.getValue("tableName").jsonPrimitive.content
                connection.execSQL(entity.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                entity.jsonObject["indices"]?.jsonArray?.forEach { index ->
                    connection.execSQL(index.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                }
            }
            schema.getValue("setupQueries").jsonArray.forEach { connection.execSQL(it.jsonPrimitive.content) }
            connection.execSQL("INSERT INTO scrobblings (scrobbler, id, manga_id, target_id, status, chapter, rating, media_type) " +
                "VALUES (2, 42, 0, 42, 'READING', 12, 8.5, 'manga')")
            connection.execSQL("PRAGMA user_version = 95")
        }
        val db = Room.databaseBuilder<MangaDatabase>(name = path).setDriver(BundledSQLiteDriver())
            .addMigrations(*sharedDatabaseMigrations()).setQueryCoroutineContext(Dispatchers.IO).build()
        try {
            val dao = db.getScrobblingDao()
            val original = dao.findAllByTargetId(2, 42L).single()
            assertEquals(12, original.chapter)
            assertEquals(8.5f, original.rating)
            assertEquals(null, original.remoteHid)
            assertEquals(null, original.rawProgress)
            assertEquals(null, original.rawVolume)
            val comic = original.copy(scrobbler = 11, id = 43, targetId = 1001,
                chapter = 0, remoteHid = "A8b_C0d-", rawProgress = "12.5", rawVolume = "Volume 2")
            dao.upsert(comic)
            assertEquals(comic, dao.findAllByTargetId(11, 1001L).single())
            assertEquals(original, dao.findAllByTargetId(2, 42L).single())
            dao.upsert(comic.copy(rawProgress = null, rawVolume = null))
            assertEquals(null, dao.findAllByTargetId(11, 1001L).single().rawProgress)
            dao.upsert(comic.copy(rawProgress = "0"))
            assertEquals("0", dao.findAllByTargetId(11, 1001L).single().rawProgress)
        } finally { db.close() }
    }

    @Test
    @Timeout(60)
    fun `version 96 reading modes stay as they are with an unknown origin`(@TempDir dir: File) = runBlocking {
        val path = File(dir, "library96.db").absolutePath
        val schema = Json.parseToJsonElement(File(SCHEMA_DIR, "96.json").readText()).jsonObject.getValue("database").jsonObject
        BundledSQLiteDriver().open(path).use { connection ->
            for (entity in schema.getValue("entities").jsonArray) {
                val table = entity.jsonObject.getValue("tableName").jsonPrimitive.content
                connection.execSQL(entity.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                entity.jsonObject["indices"]?.jsonArray?.forEach { index ->
                    connection.execSQL(index.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                }
            }
            schema.getValue("setupQueries").jsonArray.forEach { connection.execSQL(it.jsonPrimitive.content) }
            for ((id, mode) in listOf(1 to 2, 2 to -1)) {
                connection.execSQL(
                    "INSERT INTO manga (manga_id, title, url, public_url, rating, nsfw, cover_url, source) " +
                        "VALUES ($id, 't', 'u$id', 'p$id', 0, 0, 'c', 's')",
                )
                connection.execSQL(
                    "INSERT INTO preferences (manga_id, mode, cf_brightness, cf_contrast, cf_invert, cf_grayscale, " +
                        "cf_book, title_override, chapters_reversed) VALUES ($id, $mode, 0.5, 0, 0, 1, 0, 'Mine', 1)",
                )
            }
            connection.execSQL("PRAGMA user_version = 96")
        }
        val db = Room.databaseBuilder<MangaDatabase>(name = path).setDriver(BundledSQLiteDriver())
            .addMigrations(*sharedDatabaseMigrations()).setQueryCoroutineContext(Dispatchers.IO).build()
        try {
            val dao = db.getPreferencesDao()
            val webtoon = dao.find(1)!!
            assertEquals(2, webtoon.mode)
            assertEquals(null, webtoon.modeOrigin)
            assertEquals(0.5f, webtoon.cfBrightness)
            assertTrue(webtoon.cfGrayscale)
            assertEquals("Mine", webtoon.titleOverride)
            assertTrue(webtoon.isChaptersReversed)
            // A row that only holds a filter or an override still has no mode.
            assertEquals(-1, dao.find(2)!!.mode)
            assertEquals(null, dao.find(2)!!.modeOrigin)
            dao.upsert(webtoon.copy(modeOrigin = 2))
            assertEquals(webtoon.copy(modeOrigin = 2), dao.find(1))
        } finally { db.close() }
    }

    @Test
    @Timeout(60)
    fun `version 97 adds empty source score tables and keeps the recorded reading mode origin`(@TempDir dir: File) = runBlocking {
        val path = File(dir, "library97.db").absolutePath
        val schema = Json.parseToJsonElement(File(SCHEMA_DIR, "97.json").readText()).jsonObject.getValue("database").jsonObject
        BundledSQLiteDriver().open(path).use { connection ->
            for (entity in schema.getValue("entities").jsonArray) {
                val table = entity.jsonObject.getValue("tableName").jsonPrimitive.content
                connection.execSQL(entity.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                entity.jsonObject["indices"]?.jsonArray?.forEach { index ->
                    connection.execSQL(index.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                }
            }
            schema.getValue("setupQueries").jsonArray.forEach { connection.execSQL(it.jsonPrimitive.content) }
            connection.execSQL(
                "INSERT INTO manga (manga_id, title, url, public_url, rating, nsfw, cover_url, source) " +
                    "VALUES (1, 't', 'u1', 'p1', 0, 0, 'c', 's')",
            )
            connection.execSQL(
                "INSERT INTO preferences (manga_id, mode, cf_brightness, cf_contrast, cf_invert, cf_grayscale, " +
                    "cf_book, title_override, chapters_reversed, mode_origin) VALUES (1, 2, 0.5, 0, 0, 1, 0, 'Mine', 1, 2)",
            )
            connection.execSQL("PRAGMA user_version = 97")
        }
        val db = Room.databaseBuilder<MangaDatabase>(name = path).setDriver(BundledSQLiteDriver())
            .addMigrations(*sharedDatabaseMigrations()).setQueryCoroutineContext(Dispatchers.IO).build()
        try {
            val prefs = db.getPreferencesDao().find(1)!!
            assertEquals(2, prefs.mode)
            assertEquals(2, prefs.modeOrigin)
            assertEquals("Mine", prefs.titleOverride)
            assertTrue(prefs.isChaptersReversed)

            val probe = SourceProbeEntity(20_001, "MIHON_-1", "manga", "details", false, 1, 0, 0, 0, "0,1")
            db.getSourceProbeDao().accumulate(listOf(probe))
            assertEquals(listOf(probe), db.getSourceProbeDao().findSince(0))
            val score = SourceScoreEntity("MIHON_-1", "manga", "CN", 0.8, 0.5, 12.0, null, 0.0, 1_798_416_000)
            db.getSourceScoreDao().replaceAll(listOf(score))
            assertEquals(listOf(score), db.getSourceScoreDao().findAll())
        } finally { db.close() }
    }

    private fun createVersion84(path: String) {
        val schema = File(SCHEMA_DIR, "84.json").readText()
        val database = Json.parseToJsonElement(schema).jsonObject.getValue("database").jsonObject
        val statements = database.getValue("entities").jsonArray.flatMap { entity ->
            val table = entity.jsonObject.getValue("tableName").jsonPrimitive.content
            buildList {
                add(entity.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                entity.jsonObject["indices"]?.jsonArray?.forEach { index ->
                    add(index.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                }
            }
        } + database.getValue("setupQueries").jsonArray.map { it.jsonPrimitive.content }
        BundledSQLiteDriver().open(path).use { connection ->
            statements.forEach(connection::execSQL)
            connection.execSQL(
                "INSERT INTO manga (manga_id, title, url, public_url, rating, nsfw, cover_url, source) " +
                    "VALUES ($MANGA_ID, 't', 'u', 'p', 0, 0, 'c', 's')",
            )
            connection.execSQL(
                "INSERT INTO preferences (manga_id, mode, cf_brightness, cf_contrast, cf_invert, cf_grayscale, cf_book) " +
                    "VALUES ($MANGA_ID, 2, 0, 0, 0, 0, 0)",
            )
            connection.execSQL("INSERT INTO track_logs(manga_id, chapters, created_at, unread) VALUES ($MANGA_ID, 'Chapter 1', 123, 1)")
            connection.execSQL(
                "INSERT INTO history(manga_id, created_at, updated_at, chapter_id, page, scroll, percent, deleted_at, chapters) " +
                    "VALUES ($MANGA_ID, 1, 2, $HISTORY_CHAPTER_ID, 3, 0, 0.5, 0, 20)",
            )
            connection.execSQL("INSERT INTO suggestions(manga_id, relevance, created_at) VALUES ($MANGA_ID, 0.5, 9)")
            connection.execSQL(
                "INSERT INTO favourite_categories(category_id, created_at, sort_key, title, `order`, track, show_in_lib, deleted_at) " +
                    "VALUES ($CATEGORY_ID, 1, 0, 'c', 'NEWEST', 1, 1, 0)",
            )
            connection.execSQL(
                "INSERT INTO favourites(manga_id, category_id, sort_key, pinned, created_at, deleted_at, updated_at) " +
                    "VALUES ($MANGA_ID, $CATEGORY_ID, 0, 0, 1, 0, 1)",
            )
            connection.execSQL("PRAGMA user_version = 84")
        }
    }

    private companion object {
        const val MANGA_ID = 7L
        const val HISTORY_CHAPTER_ID = 20L
        const val CATEGORY_ID = 3L
        val SCHEMA_DIR = File("../app/schemas/org.skepsun.kototoro.core.db.MangaDatabase")
    }
}
