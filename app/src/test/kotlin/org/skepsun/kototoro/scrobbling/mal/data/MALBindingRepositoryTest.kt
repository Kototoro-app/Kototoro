package org.skepsun.kototoro.scrobbling.mal.data

import android.content.Context
import androidx.room.withTransaction
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.scrobbling.common.data.ScrobblerStorage
import org.skepsun.kototoro.scrobbling.common.data.ScrobblingDao
import org.skepsun.kototoro.scrobbling.common.data.ScrobblingEntity
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerContent
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblingStatus
import org.skepsun.kototoro.scrobbling.mal.domain.MALScrobbler
import java.io.IOException
import java.util.concurrent.TimeUnit

class MALBindingRepositoryTest {
    private val serviceId = ScrobblerService.MAL.id
    private val dao = mockk<ScrobblingDao>(relaxed = true)
    private val db = mockk<MangaDatabase> { every { getScrobblingDao() } returns dao }
    private val storage = mockk<ScrobblerStorage> { every { accessToken } returns "fixture-token" }
    private val context = mockk<Context> { every { getString(any<Int>()) } returns "fixture-client" }
    private val content = ScrobblerContent(42, "Fixture", null, null, "https://myanimelist.net/manga/42", "manga")
    private val mangaStatus = """{"status":"on_hold","score":8,"num_chapters_read":13,"comments":"Keep this"}"""
    private val animeStatus = """{"status":"watching","score":9,"num_episodes_watched":7,"comments":"Keep this too"}"""

    @BeforeEach
    fun stubTransaction() {
        mockkStatic("androidx.room.RoomDatabaseKt")
        coEvery { db.withTransaction(any<suspend () -> Any?>()) } coAnswers {
            secondArg<suspend () -> Any?>().invoke()
        }
        coEvery { dao.findAllByTargetId(any(), any()) } returns emptyList()
        coEvery { dao.findByLocalMangaIds(any(), any()) } returns emptyList()
    }

    @AfterEach
    fun clearTransactionStub() {
        unmockkStatic("androidx.room.RoomDatabaseKt")
    }

    private fun scrobbler(server: MockWebServer): MALScrobbler {
        val client = OkHttpClient.Builder()
            .retryOnConnectionFailure(false)
            .callTimeout(5, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val request = chain.request()
                val localUrl = server.url("/").newBuilder()
                    .encodedPath(request.url.encodedPath)
                    .encodedQuery(request.url.encodedQuery)
                    .build()
                chain.proceed(request.newBuilder().url(localUrl).build())
            }
            .build()
        return MALScrobbler(MALRepository(context, client, storage, db, mockk(), mockk()), db, mockk())
    }

    @Test
    fun `linking an existing manga imports personal data and sends no PUT`() = runBlocking {
        MockWebServer().use { server ->
            val unboundManga = ScrobblingEntity(serviceId, 42, 0, 42, null, 0, null, 0f, "manga")
            val sameIdAnime = unboundManga.copy(mediaType = "anime")
            val otherOwner = unboundManga.copy(mangaId = 23)
            val oldBinding = sameIdAnime.copy(mangaId = 55)
            coEvery { dao.findByLocalMangaIds(serviceId, listOf(55L)) } returns listOf(oldBinding)
            coEvery { dao.findAllByTargetId(serviceId, 42) } returns listOf(unboundManga, sameIdAnime, otherOwner)
            server.enqueue(MockResponse().setBody(details(mangaStatus)))

            assertFalse(scrobbler(server).linkContent(55, content))

            assertEquals(1, server.requestCount)
            server.takeRequest().let { request ->
                assertEquals("GET", request.method)
                assertEquals("/v2/manga/42", request.requestUrl?.encodedPath)
                assertEquals("my_list_status", request.requestUrl?.queryParameter("fields"))
            }
            coVerify {
                dao.upsert(match {
                    it.id == 42 && it.mangaId == 55L && it.targetId == 42L && it.mediaType == "manga" &&
                        it.status == "on_hold" && it.chapter == 13 && it.rating == 0.8f && it.comment == "Keep this"
                })
                dao.upsert(sameIdAnime)
                dao.delete(oldBinding)
                dao.delete(unboundManga)
            }
            coVerify(exactly = 0) { dao.delete(sameIdAnime) }
            coVerify(exactly = 0) { dao.delete(otherOwner) }
        }
    }

    @Test
    fun `migrated anime URL selects the anime endpoint and imports watched episodes`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(details(animeStatus)))
            val anime = content.copy(mediaType = null, url = "https://myanimelist.net/anime/42/Fixture")

            assertFalse(scrobbler(server).linkContent(55, anime))

            assertEquals(1, server.requestCount)
            assertEquals("/v2/anime/42?fields=my_list_status", server.takeRequest().path)
            coVerify {
                dao.upsert(match {
                    it.mediaType == "anime" && it.status == "reading" && it.chapter == 7 &&
                        it.rating == 0.9f && it.comment == "Keep this too"
                })
            }
        }
    }

    @Test
    fun `valid details with omitted or null list status allow normal creation`() = runBlocking {
        for (missingStatus in listOf("""{"id":42,"title":"Fixture"}""", details("null"))) {
            MockWebServer().use { server ->
                server.enqueue(MockResponse().setBody(missingStatus))
                server.enqueue(MockResponse().setBody("""{"status":"reading","score":0,"num_chapters_read":0}"""))

                assertTrue(scrobbler(server).linkContent(55, content))

                assertEquals(2, server.requestCount)
                assertEquals("GET", server.takeRequest().method)
                val write = server.takeRequest()
                assertEquals("PUT", write.method)
                assertEquals("/v2/manga/42/my_list_status", write.path)
                assertEquals("status=reading", write.body.readUtf8())
                coVerify {
                    dao.upsert(match { it.mangaId == 55L && it.status == "reading" && it.chapter == 0 && it.rating == 0f })
                }
            }
        }
    }

    @Test
    fun `failed or invalid lookup never writes remotely or updates bindings`() {
        val failures = listOf(
            MockResponse().setResponseCode(401).setBody("""{"id":42,"title":"Fixture"}"""),
            MockResponse().setResponseCode(404),
            MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST),
            MockResponse().setBody("not JSON"),
            MockResponse().setBody("""{"title":"Fixture"}"""),
            MockResponse().setBody("""{"id":43,"title":"Wrong work"}"""),
            MockResponse().setBody(details("[]")),
            MockResponse().setBody(details("{}")),
        )
        for (failure in failures) {
            MockWebServer().use { server ->
                server.enqueue(failure)

                assertThrows(Exception::class.java) { runBlocking { scrobbler(server).linkContent(55, content) } }

                assertEquals(1, server.requestCount)
                assertEquals("GET", server.takeRequest().method)
                coVerify(exactly = 0) { dao.upsert(any<ScrobblingEntity>()) }
                coVerify(exactly = 0) { dao.delete(any<ScrobblingEntity>()) }
            }
        }
    }

    @Test
    fun `failed creation leaves local bindings untouched`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(details("null")))
            server.enqueue(MockResponse().setResponseCode(500).setBody(mangaStatus))

            assertThrows(IOException::class.java) { runBlocking { scrobbler(server).linkContent(55, content) } }

            assertEquals(2, server.requestCount)
            coVerify(exactly = 0) { dao.upsert(any<ScrobblingEntity>()) }
            coVerify(exactly = 0) { dao.delete(any<ScrobblingEntity>()) }
        }
    }

    @Test
    fun `explicit edits still PUT to the media type of the local binding`() = runBlocking {
        MockWebServer().use { server ->
            val manga = ScrobblingEntity(serviceId, 42, 23, 42, "reading", 13, null, 0.8f, "manga")
            val anime = manga.copy(mangaId = 55, mediaType = "anime")
            coEvery { dao.findByLocalManga(serviceId, 55) } returns anime
            coEvery { dao.findAllByTargetId(serviceId, 42) } returns listOf(manga, anime)
            server.enqueue(MockResponse().setBody(details(mangaStatus)))
            server.enqueue(MockResponse().setBody(animeStatus))
            server.enqueue(MockResponse().setBody(animeStatus))
            val scrobbler = scrobbler(server)
            scrobbler.linkContent(23, content)
            server.takeRequest()

            scrobbler.updateScrobblingInfo(55, 0.9f, ScrobblingStatus.READING, "Keep this too")
            scrobbler.updateProgress(55, 7)

            val infoWrite = server.takeRequest()
            assertEquals("PUT", infoWrite.method)
            assertEquals("/v2/anime/42/my_list_status", infoWrite.path)
            assertTrue(infoWrite.body.readUtf8().contains("status=watching"))
            val progressWrite = server.takeRequest()
            assertEquals("PUT", progressWrite.method)
            assertEquals("/v2/anime/42/my_list_status", progressWrite.path)
            assertEquals("num_watched_episodes=7", progressWrite.body.readUtf8())
            coVerify { dao.upsert(match { it.mangaId == 55L && it.mediaType == "anime" && it.chapter == 7 }) }
        }
    }

    @Test
    fun `account list sync stores labelled translations separately from canonical title and progress`() = runBlocking {
        coEvery { dao.findAllByScrobbler(serviceId) } returns emptyList()
        MockWebServer().use { server ->
            val node = """{"id":42,"title":"canonical","alternative_titles":{"en":"English title","ja":"原題","synonyms":["untagged"]}}"""
            server.enqueue(MockResponse().setBody("""{"data":[{"node":$node,"list_status":$animeStatus}],"paging":{}}"""))
            server.enqueue(MockResponse().setBody("""{"data":[],"paging":{}}"""))
            assertEquals(1, scrobbler(server).syncLibrary())
            assertTrue("alternative_titles" in server.takeRequest().requestUrl?.queryParameter("fields").orEmpty())
            coVerify {
                dao.upsert(match { row ->
                    row.remoteTitle == "canonical" && row.targetId == 42L && row.chapter == 7 &&
                        org.skepsun.kototoro.tracking.domain.decodeTrackerTitles(row.remoteTitleVariantsJson) ==
                        mapOf("en" to "English title", "ja" to "原題")
                })
            }
        }
    }

    @Test
    fun `incomplete remote lists never replace existing bindings`() {
        coEvery { dao.findAllByScrobbler(serviceId) } returns emptyList()
        for (failure in listOf(
            MockResponse().setResponseCode(503),
            MockResponse().setBody("""{"paging":{}}"""),
            MockResponse().setBody("""{"data":[],"paging":[]}"""),
            MockResponse().setBody("""{"data":[],"paging":{"next":42}}"""),
            MockResponse().setBody("""{"data":[],"paging":{"next":""}}"""),
            MockResponse().setBody("""{"data":[],"paging":{"next":"https://other.invalid/"}}"""),
            MockResponse().setBody("""{"data":[{"node":{"id":42}}],"paging":{}}"""),
        )) {
            MockWebServer().use { server ->
                server.enqueue(MockResponse().setBody(listPage(animeStatus)))
                server.enqueue(failure)
                assertThrows(Exception::class.java) { runBlocking { scrobbler(server).syncLibrary() } }
                assertEquals(2, server.requestCount)
                coVerify(exactly = 0) { dao.deleteByScrobbler(any()) }
                coVerify(exactly = 0) { dao.upsert(any<ScrobblingEntity>()) }
            }
        }
    }

    @Test
    fun `failed next page preserves bindings even after a successful first page`() {
        coEvery { dao.findAllByScrobbler(serviceId) } returns emptyList()
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(listPage(animeStatus, """{"next":"https://api.myanimelist.net/v2/users/@me/animelist?offset=1"}""")))
            server.enqueue(MockResponse().setResponseCode(429))
            assertThrows(IOException::class.java) { runBlocking { scrobbler(server).syncLibrary() } }
            assertEquals(2, server.requestCount)
            coVerify(exactly = 0) { dao.deleteByScrobbler(any()) }
            coVerify(exactly = 0) { dao.upsert(any<ScrobblingEntity>()) }
        }
    }

    @Test
    fun `complete lists keep same ID manga and anime bindings distinct`() = runBlocking {
        val manga = ScrobblingEntity(serviceId, 42, 23, 42, "reading", 1, null, 0f, "manga")
        val anime = manga.copy(mangaId = 55, mediaType = "anime")
        coEvery { dao.findAllByScrobbler(serviceId) } returns listOf(manga, anime)
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(listPage(animeStatus)))
            server.enqueue(MockResponse().setBody(listPage(mangaStatus)))
            assertEquals(2, scrobbler(server).syncLibrary())
            coVerify(exactly = 1) { dao.deleteByScrobbler(serviceId) }
            coVerify {
                dao.upsert(match { it.mangaId == 55L && it.mediaType == "anime" && it.chapter == 7 })
                dao.upsert(match { it.mangaId == 23L && it.mediaType == "manga" && it.chapter == 13 })
            }
        }
    }

    @Test
    fun `terminal lists with omitted or null paging commit both media together`() = runBlocking {
        coEvery { dao.findAllByScrobbler(serviceId) } returns emptyList()
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"data":[{"node":{"id":42},"list_status":$animeStatus}]}"""))
            server.enqueue(MockResponse().setBody(listPage(mangaStatus, "null")))
            assertEquals(2, scrobbler(server).syncLibrary())
            assertEquals(2, server.requestCount)
            coVerify(exactly = 1) { dao.deleteByScrobbler(serviceId) }
            coVerify {
                dao.upsert(match { it.mediaType == "anime" && it.chapter == 7 })
                dao.upsert(match { it.mediaType == "manga" && it.chapter == 13 })
            }
        }
    }

    @Test
    fun `valid empty lists are distinct from failed lists`() = runBlocking {
        coEvery { dao.findAllByScrobbler(serviceId) } returns emptyList()
        MockWebServer().use { server ->
            repeat(2) { server.enqueue(MockResponse().setBody("""{"data":[],"paging":{}}""")) }
            assertEquals(0, scrobbler(server).syncLibrary())
            assertEquals(2, server.requestCount)
            coVerify(exactly = 1) { dao.deleteByScrobbler(serviceId) }
            coVerify(exactly = 0) { dao.upsert(any<ScrobblingEntity>()) }
        }
    }

    private fun listPage(status: String, paging: String = "{}"): String =
        """{"data":[{"node":{"id":42},"list_status":$status}],"paging":$paging}"""

    private fun details(listStatus: String): String =
        """{"id":42,"title":"Fixture","my_list_status":$listStatus}"""
}
