package org.skepsun.kototoro.core.library

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.entity.ChapterEntity
import org.skepsun.kototoro.core.db.entity.MangaEntity
import org.skepsun.kototoro.core.db.entity.TrackingSiteItemEntity
import org.skepsun.kototoro.core.db.entity.TrackingSiteLinkEntity
import org.skepsun.kototoro.core.source.SourceContent
import org.skepsun.kototoro.core.source.SourceRef
import org.skepsun.kototoro.core.db.migrations.sharedDatabaseMigrations
import org.skepsun.kototoro.history.data.HistoryEntity
import org.skepsun.kototoro.tracking.discovery.TrackingAccountApi
import org.skepsun.kototoro.tracking.discovery.TrackingSession
import org.skepsun.kototoro.tracking.domain.TrackingProgressDirection
import kotlin.test.*

class RoomAniListProgressStoreTest {
    @Test fun aNewManualLinkKeepsExistingMetadataAndNeverReplacesAnExistingLink() = fixture { f ->
        val source = SourceContent(42, "Fixture", emptySet(), "/fixture", "https://example.org/fixture",
            0f, null, null, emptySet(), null, emptySet(), SourceRef("FIXTURE", "en", "MANGA"))
        val item = TrackingSiteItemEntity(2, 99, "AniList work", null, null, null, null, null, null, "Cached synopsis",
            null, null, null, null, null, null, null, null, "https://anilist.co/manga/99", 15, 15)
        val dao = f.db.getTrackingSiteDao()
        val tracking = SourceTracking(f.db, clock = { 20 })
        assertFalse(tracking.bindIfUnbound(source, item.copy(remoteId = 101)))
        assertNull(dao.findItem(2, 101))
        assertEquals(99L, dao.findLinksByManga(2, 42).single().remoteId)

        dao.forgetBinding(2, 42, 16)
        dao.upsertItem(item)
        assertTrue(tracking.bindIfUnbound(source, item.copy(summary = null)))
        assertTrue(dao.findLinksByManga(2, 42).single().isManual)
        assertEquals("Cached synopsis", dao.findItem(2, 99)?.summary)
        assertNull(f.db.getPreferencesDao().find(42))
        assertNull(f.db.getHistoryDao().findIncludingDeleted(42))
    }

    @Test fun sameAccountAndRemoteNumbersAcrossSitesDoNotShareLocalState() = fixture { f ->
        val dao = f.db.getTrackingSiteDao()
        dao.upsertLink(TrackingSiteLinkEntity(3, 99, 42, "FIXTURE", 1f, true, 5, 5))
        val malStore = RoomAniListProgressStore(f.db, null, service = 3) { f.account }
        val mal = f.binding.copy(service = 3, mappingScope = malStore.mappingScope)
        val local = assertNotNull(malStore.observe(mal))
        assertTrue(malStore.importCompletion(mal, local, 3))
        val malBaseline = AniListProgressBaselineKey(mal, 99)
        malStore.saveBaseline(malBaseline, 3)
        assertEquals(3, malStore.readBaseline(malBaseline))
        assertNull(f.store.readBaseline(AniListProgressBaselineKey(f.binding, 99)))
        assertEquals(0, f.store.observe(f.binding)?.count)
        assertNull(f.store.observe(mal))
        assertNull(malStore.observe(mal.copy(mediaKind = "NOVEL")))
        assertNull(f.db.getHistoryDao().find(42))
    }

    @Test fun episodeMappingIsSeparateAndRejectsSingleOrMisnumberedLists() = fixture { f ->
        val work = assertNotNull(f.db.getMangaDao().find(42)?.manga)
        f.db.getMangaDao().upsert(work.copy(contentType = "VIDEO"))
        val videoStore = RoomAniListProgressStore(f.db, null, episodes = true) { f.account }
        val videoBinding = f.binding.copy(mappingScope = videoStore.mappingScope)
        val original = f.history(0.5f)
        f.db.getHistoryDao().upsert(original)
        val observed = assertNotNull(videoStore.observe(videoBinding))
        assertEquals(4, observed.episodeCount)
        assertEquals(2, observed.count)
        assertNull(f.store.observe(f.binding))
        assertTrue(videoStore.importCompletion(videoBinding, observed, 3))
        assertEquals(original, f.db.getHistoryDao().find(42))
        f.chapters(listOf(1f))
        assertNull(videoStore.observe(videoBinding))
        f.chapters(listOf(13f, 14f, 15f, 16f))
        assertNull(videoStore.observe(videoBinding))
    }

    @Test fun importingCompletionDoesNotMoveResumeOrChangeHistoryTimestamp() = fixture { f ->
        val original = f.history(0.4f)
        f.db.getHistoryDao().upsert(original)
        val local = assertNotNull(f.store.observe(f.binding))
        assertEquals(1, local.count)
        assertTrue(f.store.importCompletion(f.binding, local, 3))
        assertEquals(3, f.store.importedCompletion(f.binding))
        assertEquals(3, f.store.observe(f.binding)?.count)
        assertEquals(original, f.db.getHistoryDao().find(42))
        assertFalse(f.store.importCompletion(f.binding, local, 4))
    }

    @Test fun noHistoryRowIsCreatedByImport() = fixture { f ->
        val local = assertNotNull(f.store.observe(f.binding))
        assertEquals(0, local.count)
        assertTrue(f.store.importCompletion(f.binding, local, 1))
        assertNull(f.db.getHistoryDao().findIncludingDeleted(42))
        assertEquals(1, f.store.importedCompletion(f.binding))
    }

    @Test fun accountBindingAndEntryChangesDoNotReuseState() = fixture { f ->
        val key = AniListProgressBaselineKey(f.binding, 71)
        assertTrue(f.store.importCompletion(f.binding, assertNotNull(f.store.observe(f.binding)), 1))
        f.store.saveBaseline(key, 1)
        assertEquals(1, f.store.readBaseline(key))
        assertNull(f.store.readBaseline(key.copy(listEntryId = 72)))
        f.account = 2
        assertNull(f.store.observe(f.binding))
        f.account = 1
        f.bind(created = 19)
        assertNull(f.store.readBaseline(key))
        assertEquals(0, f.store.observe(f.binding)?.count)
    }

    @Test fun duplicateNumberOrUnverifiedScopeCannotBeImported() = fixture { f ->
        val original = assertNotNull(f.store.observe(f.binding))
        f.chapters(listOf(1f, 2f, 2f, 4f))
        assertNull(f.store.observe(f.binding))
        assertFalse(f.store.importCompletion(f.binding, original, 2))
        f.chapters()
        assertNull(f.store.observe(f.binding.copy(mappingScope = "wrong")))
    }

    @Test fun concurrentResumeOrDeletionStopsStaleImport() = fixture { f ->
        val original = assertNotNull(f.store.observe(f.binding))
        val newHistory = f.history(0.75f)
        f.db.getHistoryDao().upsert(newHistory)
        assertFalse(f.store.importCompletion(f.binding, original, 4))
        assertEquals(3, f.store.observe(f.binding)?.count)
        f.db.getHistoryDao().upsertSync(newHistory.copy(deletedAt = 30))
        assertNull(f.store.observe(f.binding))
        assertEquals(30L, f.db.getHistoryDao().findIncludingDeleted(42)?.deletedAt)
    }

    @Test fun coordinatorPullsAndPushesUsingTheRoomAdapter() = fixture { f ->
        val original = f.history(0.4f)
        f.db.getHistoryDao().upsert(original)
        var remote = 3
        var uploads = 0
        val client = HttpClient(MockEngine { request ->
            val query = Json.parseToJsonElement((request.body as TextContent).text).jsonObject.getValue("query").jsonPrimitive.content
            val payload = if (query.startsWith("mutation")) {
                assertTrue(query.contains("SaveMediaListEntry(id: 71, progress: 4)"))
                remote = 4
                uploads++
                """"SaveMediaListEntry":{"id":71,"userId":1,"mediaId":99,"progress":$remote,"updatedAt":8}"""
            } else {
                """"Viewer":{"id":1},"MediaList":{"id":71,"userId":1,"mediaId":99,"progress":$remote,"updatedAt":7}"""
            }
            respond("""{"data":{$payload}}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
        })
        try {
            val engine = AniListProgressSync(TrackingAccountApi(client, emptyMap()), f.store)
            val session = TrackingSession(2, "test-token", userId = "1")
            val choice = assertNotNull(assertIs<AniListSyncResult.Held>(engine.sync(f.binding, session)).proposal)
            assertEquals(AniListSyncResult.Advanced(TrackingProgressDirection.TO_LOCAL, 3), engine.confirmAdvance(choice, session))
            assertEquals(0, uploads)
            assertEquals(original, f.db.getHistoryDao().find(42))
            val completed = original.copy(chapterId = 103, page = 12, percent = 1f, updatedAt = 12)
            f.db.getHistoryDao().upsert(completed)
            assertEquals(AniListSyncResult.Advanced(TrackingProgressDirection.TO_TRACKER, 4), engine.sync(f.binding, session))
            assertEquals(1, uploads)
            assertEquals(completed, f.db.getHistoryDao().find(42))
        } finally {
            client.close()
        }
    }

    @Test fun migrationFrom93KeepsExistingHistoryAndCreatesEmptyProgressStorage() = runBlocking {
        val root = Files.createTempDirectory("tracker-progress-room-test")
        val file = root.resolve("v93.sqlite")
        try {
            val schemaFile = File("../app/schemas/org.skepsun.kototoro.core.db.MangaDatabase/93.json")
            val schema = Json.parseToJsonElement(schemaFile.readText()).jsonObject.getValue("database").jsonObject
            BundledSQLiteDriver().open(file.toString()).use { conn ->
                schema.getValue("entities").jsonArray.forEach { entity ->
                    val row = entity.jsonObject
                    conn.execSQL(row.getValue("createSql").jsonPrimitive.content.replace(
                        "$" + "{TABLE_NAME}", row.getValue("tableName").jsonPrimitive.content,
                    ))
                    row["indices"]?.jsonArray?.forEach { index ->
                        conn.execSQL(index.jsonObject.getValue("createSql").jsonPrimitive.content.replace(
                            "$" + "{TABLE_NAME}", row.getValue("tableName").jsonPrimitive.content,
                        ))
                    }
                }
                schema["views"]?.jsonArray?.forEach { view ->
                    val row = view.jsonObject
                    conn.execSQL(row.getValue("createSql").jsonPrimitive.content.replace(
                        "$" + "{VIEW_NAME}", row.getValue("viewName").jsonPrimitive.content,
                    ))
                }
                schema.getValue("setupQueries").jsonArray.forEach { conn.execSQL(it.jsonPrimitive.content) }
                conn.execSQL("INSERT INTO manga (manga_id,title,url,public_url,rating,nsfw,cover_url,source) VALUES (42,'Fixture','/local','https://example.org/local',0,0,'','FIXTURE')")
                conn.execSQL("INSERT INTO history (manga_id,created_at,updated_at,chapter_id,page,scroll,percent,deleted_at,chapters) VALUES (42,3,8,101,4,0.25,0.4,0,4)")
                conn.execSQL("PRAGMA user_version = 93")
            }
            val db = Room.databaseBuilder<MangaDatabase>(file.toString()).setDriver(BundledSQLiteDriver())
                .setQueryCoroutineContext(Dispatchers.IO).addMigrations(*sharedDatabaseMigrations()).build()
            try {
                assertEquals(4, db.getHistoryDao().find(42)?.page)
                assertNull(db.getTrackerProgressDao().find(42, "unused"))
            } finally {
                db.close()
            }
        } finally {
            Files.list(root).use { paths ->
                paths.filter { it.fileName.toString().startsWith("v93.sqlite") && Files.isRegularFile(it) }
                    .forEach { Files.deleteIfExists(it) }
            }
            Files.deleteIfExists(root)
        }
    }

    private fun fixture(block: suspend (Fixture) -> Unit) = runBlocking {
        val db = Room.inMemoryDatabaseBuilder<MangaDatabase>().setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
        try {
            val f = Fixture(db)
            db.getMangaDao().upsert(MangaEntity(id = 42, title = "Fixture", altTitles = null, url = "/fixture",
                publicUrl = "https://example.org/fixture", rating = 0f, isNsfw = false, contentRating = null,
                coverUrl = "", largeCoverUrl = null, state = null, authors = null, source = "FIXTURE", contentType = "MANGA"))
            f.chapters()
            f.bind()
            block(f)
        } finally {
            db.close()
        }
    }

    private class Fixture(val db: MangaDatabase) {
        var account: Int? = 1
        val store = RoomAniListProgressStore(db, null) { account }
        val binding = AniListProgressBinding(42, 1, 99, store.mappingScope)
        suspend fun bind(created: Long = 5) = db.getTrackingSiteDao().upsertLink(
            TrackingSiteLinkEntity(2, 99, 42, "FIXTURE", 1f, true, created, created),
        )
        suspend fun chapters(numbers: List<Float> = listOf(1f, 2f, 3f, 4f)) =
            db.getChaptersDao().replaceAll(42, numbers.mapIndexed { i, n ->
                ChapterEntity(100L + i, 42, "Chapter $n", n, 0, "/chapter/$i", null, 0, null, "FIXTURE", i)
            })
        fun history(percent: Float) = HistoryEntity(42, 3, 8, if (percent == 0.75f) 102 else 101, 4, 0.25f, percent, 0, 4)
    }
}
