package org.skepsun.kototoro.tracking.discovery

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class CatalogTrackerProgressApiTest {
    @Test fun kitsuFinishedTvUsesExistingJsonApiEntry() = runTest {
        Fixture(kitsu = true).use { f ->
            val snapshot = requireNotNull(f.read())
            assertEquals(26, snapshot.completedSeriesEpisodes)
            assertTrue(f.advance(snapshot, 13))
            assertEquals(1, f.writes)
        }
    }

    @Test fun shikimoriNovelOnlyWritesChapters() = runTest {
        Fixture(kitsu = false, kind = "NOVEL").use { f ->
            val snapshot = requireNotNull(f.read())
            assertNull(snapshot.completedSeriesEpisodes)
            assertTrue(f.advance(snapshot, 13))
            assertEquals(1, f.writes)
        }
    }

    @Test fun kitsuOtherStatusCanPullButCannotUpload() = runTest {
        Fixture(kitsu = true, status = "planned").use { f ->
            val snapshot = requireNotNull(f.read())
            assertEquals(12, snapshot.progress)
            assertFalse(snapshot.canAdvanceTo(13))
            assertFalse(f.advance(snapshot, 13))
            assertEquals(0, f.writes)
        }
    }

    @Test fun shikimoriDoesNotAutoCompleteOrFillVolumes() = runTest {
        Fixture(kitsu = false, kind = "NOVEL").use { f ->
            val snapshot = requireNotNull(f.read())
            assertFalse(f.advance(snapshot, 26))
            assertFalse(f.advance(snapshot, 27))
            assertEquals(0, f.writes)
        }
    }

    @Test fun shikimoriZeroCanBeReadButNeverTriggersAutomaticWatching() = runTest {
        Fixture(kitsu = false, progress = "0").use { f ->
            val snapshot = requireNotNull(f.read())
            assertEquals(0, snapshot.progress)
            assertFalse(f.advance(snapshot, 1))
            assertEquals(0, f.writes)
        }
    }

    @Test fun rejectsNonExactAccountOwnerTargetAndProgress() = runTest {
        for (kitsu in listOf(true, false)) {
            Fixture(kitsu, owner = 7).use { assertNull(it.read()) }
            Fixture(kitsu, viewer = 7).use { assertNull(it.read()) }
            Fixture(kitsu, target = 43).use { assertNull(it.read()) }
            Fixture(kitsu, progress = "null").use { assertNull(it.read()) }
            Fixture(kitsu, listSize = 0).use { assertNull(it.read()) }
            Fixture(kitsu, listSize = 2).use { assertNull(it.read()) }
        }
    }

    @Test fun rejectsWrongMediaKindAndUnfinishedTv() = runTest {
        Fixture(kitsu = true, mediaStatus = "current").use { assertNull(it.read()) }
        Fixture(kitsu = false, kind = "NOVEL", mediaFormat = "manga").use { assertNull(it.read()) }
    }

    @Test fun validPreviewDoesNotAuthorizeChangedRevisionOrChangedLocalState() = runTest {
        for (kitsu in listOf(true, false)) {
            Fixture(kitsu).use { f ->
                val snapshot = requireNotNull(f.read())
                assertFalse(f.advance(snapshot, 13, stillCurrent = false))
                f.revision = "2026-12-17T19:04:07Z"
                assertFalse(f.advance(snapshot, 13))
                assertEquals(0, f.writes)
            }
        }
    }

    @Test fun legacyReportsDoNotUndoImportedProgress() = runTest {
        for (kitsu in listOf(true, false)) {
            Fixture(kitsu, mediaStatus = "current").use { f ->
                assertFalse(f.api.reportCatalogTrackerChapter(f.session, 42, 90, true, 8) { true })
                assertFalse(f.api.reportCatalogTrackerChapter(f.session, 42, 90, true, 12) { true })
                assertFalse(f.api.reportCatalogTrackerChapter(f.session, 42, 91, true, 13) { true })
                assertTrue(f.api.reportCatalogTrackerChapter(f.session, 42, 90, true, 13) { true })
                assertEquals(1, f.writes)
            }
        }
    }

    private class Fixture(
        val kitsu: Boolean,
        val kind: String = "VIDEO",
        val status: String = if (kitsu) "current" else "watching",
        val progress: String = "12",
        val mediaStatus: String = if (kitsu) "finished" else "released",
        val mediaFormat: String = if (kind == "VIDEO") if (kitsu) "TV" else "tv"
            else if (kitsu) "novel" else "light_novel",
        val owner: Int = 1,
        val viewer: Int = 1,
        val target: Int = 42,
        val listSize: Int = 1,
    ) : AutoCloseable {
        val anime = kind == "VIDEO"
        val media = if (anime) "anime" else "manga"
        val field = if (anime) "episodes" else "chapters"
        val session = TrackingSession(if (kitsu) 4 else 1, "fixture", userId = "1")
        var revision = "2026-12-17T19:04:06Z"
        var writes = 0
        val client = HttpClient(MockEngine { request ->
            val path = request.url.encodedPath
            val token = request.headers[HttpHeaders.Authorization]
            val body = if (request.method == HttpMethod.Patch) {
                assertEquals("Bearer fixture", token)
                writes++
                val actual = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
                if (kitsu) {
                    assertEquals("/api/edge/library-entries/90", path)
                    assertEquals("user,media", request.url.parameters["include"])
                    assertEquals(Json.parseToJsonElement("""{"data":{"id":"90","type":"libraryEntries","attributes":{"progress":13}}}"""), actual)
                    """{"data":${row("13")}}"""
                } else {
                    assertEquals("/api/v2/user_rates/90", path)
                    assertEquals(Json.parseToJsonElement("""{"user_rate":{"$field":13}}"""), actual)
                    row("13")
                }
            } else when (path) {
                "/api/edge/users" -> {
                    assertEquals("true", request.url.parameters["filter[self]"])
                    assertEquals("Bearer fixture", token)
                    """{"data":[{"id":"$viewer","type":"users"}]}"""
                }
                "/api/users/whoami" -> {
                    assertEquals("Bearer fixture", token)
                    """{"id":$viewer}"""
                }
                "/api/edge/library-entries" -> {
                    assertEquals("1", request.url.parameters["filter[userId]"])
                    assertEquals("42", request.url.parameters["filter[${media}Id]"])
                    assertEquals("user,media", request.url.parameters["include"])
                    """{"data":${List(listSize) { row(progress) }.joinToString(",", "[", "]")}}"""
                }
                "/api/v2/user_rates" -> {
                    assertEquals("1", request.url.parameters["user_id"])
                    assertEquals("42", request.url.parameters["target_id"])
                    List(listSize) { row(progress) }.joinToString(",", "[", "]")
                }
                "/api/edge/$media/42" -> {
                    assertNull(token)
                    """{"data":{"id":"42","type":"$media","attributes":{"subtype":"$mediaFormat","status":"$mediaStatus","episodeCount":26,"chapterCount":26}}}"""
                }
                "/api/animes/42", "/api/ranobe/42" -> {
                    assertNull(token)
                    """{"id":42,"kind":"$mediaFormat","status":"$mediaStatus","$field":26}"""
                }
                else -> error("Unexpected request: $path")
            }
            respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        })
        val api = TrackingAccountApi(client, emptyMap())

        private fun row(count: String): String = if (kitsu) """
            {"id":"90","type":"libraryEntries","attributes":{"progress":$count,"status":"$status","updatedAt":"$revision"},
            "relationships":{"user":{"data":{"type":"users","id":"$owner"}},"media":{"data":{"type":"$media","id":"$target"}}}}
        """.trimIndent() else """
            {"id":90,"user_id":$owner,"target_id":$target,"target_type":"${if (anime) "Anime" else "Manga"}",
            "$field":$count,"status":"$status","updated_at":"$revision"}
        """.trimIndent()

        suspend fun read() = api.readTrackerProgress(session, 42, kind)
        suspend fun advance(snapshot: TrackingAccountApi.TrackerProgressSnapshot, target: Int, stillCurrent: Boolean = true) =
            api.advanceTrackerProgress(session, 42, kind, snapshot, target) { stillCurrent }

        override fun close() = client.close()
    }
}
