package org.skepsun.kototoro.tracking.discovery

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class BangumiEpisodeProgressApiTest {
    @Test fun sendsExactlyTheNewlyWatchedEpisodeIdsAndVerifiesFromServer() = runTest {
        Fixture().use { f ->
            val snapshot = requireNotNull(f.read())
            assertEquals(1, snapshot.progress)
            assertEquals(4, snapshot.completedSeriesEpisodes)
            assertEquals(listOf(81, 102, 23, 37), snapshot.catalogEpisodeIds)
            assertTrue(f.push(snapshot, 3))
            assertEquals(1, f.writes)
            assertEquals(3, f.read()?.progress)
        }
    }

    @Test fun laterWatchedEpisodeDoesNotPretendSkippedEpisodesWereWatched() = runTest {
        Fixture().use { f ->
            f.states[2] = 2
            val snapshot = requireNotNull(f.read())
            assertEquals(1, snapshot.progress)
            assertFalse(f.push(snapshot, 3))
            assertEquals(0, f.writes)
        }
    }

    @Test fun finalEpisodeAndDroppedEpisodesAreNeverChanged() = runTest {
        Fixture().use { f ->
            assertFalse(f.push(requireNotNull(f.read()), 4))
            f.states[1] = 3
            assertFalse(f.push(requireNotNull(f.read()), 2))
            assertEquals(0, f.writes)
        }
    }

    @Test fun invalidatesConsentOnChangedIdentityEvenWithSameCountAndTimestamp() = runTest {
        Fixture().use { f ->
            val snapshot = requireNotNull(f.read())
            f.ids[2] = 600
            assertFalse(f.push(snapshot, 3))
            assertEquals(0, f.writes)
        }
    }

    @Test fun requiresVerifiedAccountExistingCollectionAndFullyMappedTvSeason() = runTest {
        Fixture().use { f ->
            f.viewer = 2
            assertNull(f.read())
            f.viewer = 1
            f.exists = false
            assertNull(f.read())
            f.exists = true
            f.metadataEpisodes = 6
            assertNull(f.read())
            f.metadataEpisodes = 4
            f.platform = "OVA"
            assertNull(f.read())
            f.platform = "TV"
            f.special = true
            assertNull(f.read())
            f.special = false
            f.ids[2] = f.ids[1]
            assertNull(f.read())
            assertNull(f.api.readTrackerProgress(f.session, 42, "MANGA"))
            assertEquals(0, f.writes)
        }
    }

    @Test fun doesNotReportSuccessIfProviderDiscardsThePatch() = runTest {
        Fixture().use { f ->
            val snapshot = requireNotNull(f.read())
            f.ignorePatch = true
            assertFalse(f.push(snapshot, 3))
            assertEquals(1, f.writes)
        }
    }

    private class Fixture : AutoCloseable {
        val session = TrackingSession(5, "test-token", userId = "1")
        val ids = mutableListOf(81, 102, 23, 37)
        val states = mutableListOf(2, 0, 1, 0)
        var exists = true
        var viewer = 1
        var metadataEpisodes = 4
        var platform = "TV"
        var special = false
        var ignorePatch = false
        var writes = 0
        private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")
        private val client = HttpClient(MockEngine { req ->
            assertEquals("api.bgm.tv", req.url.host)
            val path = req.url.encodedPath
            if (path != "/v0/subjects/42") assertEquals("Bearer test-token", req.headers[HttpHeaders.Authorization])
            if (req.method == HttpMethod.Patch) {
                assertEquals("/v0/users/-/collections/42/episodes", path)
                assertEquals(Json.parseToJsonElement("""{"episode_id":[102,23],"type":2}"""),
                    Json.parseToJsonElement(req.body.toByteArray().decodeToString()))
                writes++
                if (!ignorePatch) {
                    states[1] = 2
                    states[2] = 2
                }
                respond("", HttpStatusCode.NoContent)
            } else when (path) {
                "/v0/me" -> respond("""{"id":$viewer,"username":"owned"}""", headers = jsonHeaders)
                "/v0/users/owned/collections/42" -> if (!exists) respond("", HttpStatusCode.NotFound)
                    else respond("""{"subject_id":42,"subject_type":2,"type":3,"updated_at":"2026-12-17T13:00:00Z","ep_status":99}""",
                        headers = jsonHeaders)
                "/v0/subjects/42" -> {
                    assertNull(req.headers[HttpHeaders.Authorization])
                    respond("""{"id":42,"type":2,"platform":"$platform","eps":$metadataEpisodes}""", headers = jsonHeaders)
                }
                "/v0/users/-/collections/42/episodes" -> {
                    assertEquals("0", req.url.parameters["episode_type"])
                    val rows = ids.indices.reversed().joinToString(",") { i ->
                        """{"episode":{"id":${ids[i]},"type":${if (special && i == 2) 1 else 0},
                        "sort":${i+1},"ep":${i+1},"airdate":"2020-01-01"},
                        "type":${states[i]},"updated_at":123456}"""
                    }
                    respond("""{"total":4,"offset":0,"limit":1000,"data":[$rows]}""", headers = jsonHeaders)
                }
                else -> error("unexpected request: $path")
            }
        })
        val api = TrackingAccountApi(client, emptyMap())
        suspend fun read() = api.readTrackerProgress(session, 42, "VIDEO")
        suspend fun push(expected: TrackingAccountApi.TrackerProgressSnapshot, to: Int) =
            api.advanceTrackerProgress(session, 42, "VIDEO", expected, to) { true }
        override fun close() = client.close()
    }
}
