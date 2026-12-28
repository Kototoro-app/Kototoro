package org.skepsun.kototoro.scrobbling.mangaupdates.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.network.cookies.PreferencesCookieJar
import org.skepsun.kototoro.scrobbling.common.data.ScrobblerStorage
import org.skepsun.kototoro.scrobbling.common.data.findScrobblingByManga
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerContent
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue

@RunWith(AndroidJUnit4::class)
class MangaUpdatesBindingTest {
    private lateinit var db: MangaDatabase
    private lateinit var repository: MangaUpdatesRepository
    private val responses = LinkedBlockingQueue<Pair<Int, String>>()
    private val requests = LinkedBlockingQueue<Request>()
    private val targetId = 7116013078L
    private val mangaId = 123L
    private val service = ScrobblerService.MANGAUPDATES
    private val content = ScrobblerContent(targetId, "Boruto: Two Blue Vortex", null, null, "https://www.mangaupdates.com")

    @Before fun setup() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        db = Room.inMemoryDatabaseBuilder(context, MangaDatabase::class.java).build()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requests.add(chain.request())
            val (code, json) = responses.poll() ?: throw IOException("Unexpected request: ${chain.request().url.encodedPath}")
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(code).message("Fixture").body(json.toResponseBody("application/json".toMediaType())).build()
        }.build()
        repository = MangaUpdatesRepository(client, PreferencesCookieJar(context), ScrobblerStorage(context, service), db)
    }

    @After fun tearDown() {
        db.close()
    }

    private fun enqueue(code: Int, json: String = "") {
        responses.add(code to json)
    }

    private fun request(method: String, path: String): Request {
        val request = requests.remove()
        assertEquals(method, request.method)
        assertEquals("/v1$path", request.url.encodedPath)
        return request
    }

    private fun listBody(req: Request) = JSONArray(Buffer().also { req.body!!.writeTo(it) }.readUtf8()).getJSONObject(0)
    private suspend fun entry() = db.findScrobblingByManga(service.id, mangaId)

    @Test fun existingEntryIsLinkedWithoutResettingRemoteProgress() = runBlocking {
        enqueue(200, """{"series":{"id":$targetId},"list_id":4,"status":{"chapter":37}}""")
        enqueue(200, """{"rating":8}""")
        assertFalse(repository.bindRate(mangaId, content))
        request("GET", "/lists/series/$targetId")
        request("GET", "/series/$targetId/rating")
        assertTrue(requests.isEmpty())
        val entry = entry()!!
        assertEquals(targetId, entry.targetId)
        assertEquals("4", entry.status)
        assertEquals(37, entry.chapter)
        assertEquals(0.8f, entry.rating, 0.0001f)
    }

    @Test fun missingEntryCreatesUsingFullIdAndMinimalBody() = runBlocking {
        enqueue(404, """{"status":"error","reason":"Not on list"}""")
        enqueue(200)
        assertTrue(repository.bindRate(mangaId, content))
        request("GET", "/lists/series/$targetId")
        val body = listBody(request("POST", "/lists/series"))
        assertEquals(targetId, body.getJSONObject("series").getLong("id"))
        assertEquals(0L, body.getLong("list_id"))
        assertFalse(body.has("status"))
        assertEquals(targetId, entry()!!.targetId)
    }

    @Test fun failedCreateReportsReasonAndDoesNotLink() = runBlocking {
        enqueue(404)
        enqueue(400, """{"status":"exception","reason":"Already in list"}""")
        val failure = runCatching { repository.createRate(mangaId, content) }.exceptionOrNull()
        assertTrue(failure is IOException)
        assertTrue(failure!!.message!!.contains("Already in list"))
        assertNull(entry())
    }

    @Test fun failedLookupDoesNotCreate() = runBlocking {
        enqueue(503, """{"status":"error","reason":"Unavailable"}""")
        assertTrue(runCatching { repository.createRate(mangaId, content) }.exceptionOrNull() is IOException)
        request("GET", "/lists/series/$targetId")
        assertTrue(requests.isEmpty())
        assertNull(entry())
    }

    @Test fun progressAndRatingUseFullIdAndFailedProgressLeavesDatabaseUnchanged() = runBlocking {
        enqueue(404)
        enqueue(200)
        repository.createRate(mangaId, content)
        requests.clear()
        val rateId = entry()!!.id
        enqueue(400, """{"status":"error","reason":"Invalid update"}""")
        assertTrue(runCatching { repository.updateRate(rateId, mangaId, 12) }.exceptionOrNull() is IOException)
        assertEquals(0, entry()!!.chapter)
        assertEquals(targetId, listBody(request("POST", "/lists/series/update")).getJSONObject("series").getLong("id"))
        enqueue(200)
        repository.updateRate(rateId, mangaId, 12)
        assertEquals(12, entry()!!.chapter)
        assertEquals(targetId, listBody(request("POST", "/lists/series/update")).getJSONObject("series").getLong("id"))
        enqueue(200)
        enqueue(200)
        repository.updateRate(rateId, mangaId, 0.7f, "4", null)
        assertEquals(targetId, listBody(request("POST", "/lists/series/update")).getJSONObject("series").getLong("id"))
        request("PUT", "/series/$targetId/rating")
        assertEquals(0.7f, entry()!!.rating, 0.0001f)
        enqueue(200)
        enqueue(404)
        repository.updateRate(rateId, mangaId, 0f, null, null)
        assertEquals(4L, listBody(request("POST", "/lists/series/update")).getLong("list_id"))
        request("DELETE", "/series/$targetId/rating")
        assertEquals("4", entry()!!.status)
        assertEquals(0f, entry()!!.rating, 0.0001f)
    }

    @Test fun errorEnvelopeOnSuccessfulHttpStatusDoesNotLink() = runBlocking {
        enqueue(404)
        enqueue(200, """{"status":"exception","reason":"Validation failed"}""")
        val failure = runCatching { repository.bindRate(mangaId, content) }.exceptionOrNull()
        assertTrue(failure is IOException)
        assertTrue(failure!!.message!!.contains("Validation failed"))
        assertNull(entry())
    }

    @Test fun mismatchedRemoteEntryDoesNotLinkOrOverwrite() = runBlocking {
        enqueue(200, """{"series":{"id":123},"list_id":4,"status":{"chapter":37}}""")
        assertTrue(runCatching { repository.bindRate(mangaId, content) }.exceptionOrNull() is IOException)
        request("GET", "/lists/series/$targetId")
        assertTrue(requests.isEmpty())
        assertNull(entry())
    }

    @Test fun partialListFailureKeepsLocalBindings() = runBlocking {
        enqueue(404)
        enqueue(200)
        repository.createRate(mangaId, content)
        val original = entry()
        enqueue(200, """[{"list_id":0,"type":"read"},{"list_id":1,"type":"wish"}]""")
        enqueue(200, """{"results":[],"total_hits":0,"per_page":100}""")
        enqueue(503, """{"status":"error","reason":"Unavailable"}""")
        assertEquals(-1, repository.syncLibraryFromRemote())
        assertEquals(original, entry())
    }
}