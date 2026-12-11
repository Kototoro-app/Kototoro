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
        return MALScrobbler(MALRepository(context, client, storage, db, mockk()), db, mockk())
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

    private fun details(listStatus: String): String =
        """{"id":42,"title":"Fixture","my_list_status":$listStatus}"""
}
