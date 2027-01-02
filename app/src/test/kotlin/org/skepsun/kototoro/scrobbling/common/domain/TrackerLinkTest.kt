package org.skepsun.kototoro.scrobbling.common.domain

import android.content.Context
import android.content.SharedPreferences
import androidx.room.withTransaction
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Authenticator
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.model.TestContentSource
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.scrobbling.anilist.data.AniListDetailsProgressGateway
import org.skepsun.kototoro.scrobbling.anilist.data.AniListRepository
import org.skepsun.kototoro.scrobbling.anilist.domain.AniListScrobbler
import org.skepsun.kototoro.scrobbling.bangumi.data.BangumiAuthenticator
import org.skepsun.kototoro.scrobbling.bangumi.data.BangumiInterceptor
import org.skepsun.kototoro.scrobbling.bangumi.data.BangumiRepository
import org.skepsun.kototoro.scrobbling.bangumi.domain.BangumiScrobbler
import org.skepsun.kototoro.scrobbling.common.data.ScrobblerStorage
import org.skepsun.kototoro.scrobbling.common.data.ScrobblingEntity
import org.skepsun.kototoro.scrobbling.common.data.restoreScrobbling
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerContent
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerUser
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblingStatus
import org.skepsun.kototoro.scrobbling.kitsu.data.KitsuAuthenticator
import org.skepsun.kototoro.scrobbling.kitsu.data.KitsuInterceptor
import org.skepsun.kototoro.scrobbling.kitsu.data.KitsuRepository
import org.skepsun.kototoro.scrobbling.kitsu.domain.KitsuScrobbler
import org.skepsun.kototoro.scrobbling.mangabaka.data.MangaBakaApi
import org.skepsun.kototoro.scrobbling.mangabaka.data.MangaBakaAuth
import org.skepsun.kototoro.scrobbling.mangabaka.data.MangaBakaRepository
import org.skepsun.kototoro.scrobbling.mangabaka.domain.MangaBakaScrobbler
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.inject.Provider

/** Reading, editing and linking with the real tracker code, against a local server and a table with the real key. */
class TrackerLinkTest {
    private val table = ScrobblingTable()
    private val db = mockk<MangaDatabase> {
        every { getScrobblingDao() } returns table.dao
        coEvery { getMangaDao().find(any()) } returns null
    }
    private val context = mockk<Context>(relaxed = true)
    private val sent = CopyOnWriteArrayList<String>()

    @Test
    fun `reading is reported after a library sync and an edit in the app`() = server { _, body ->
        val entry = """"id":10,"mediaId":70,"status":"CURRENT","notes":"","score":80,"progress":3"""
        MockResponse().setBody(when {
            "mediaList(" in body && "type: MANGA" in body -> """{"data":{"Page":{"pageInfo":{"hasNextPage":false},
                "mediaList":[{$entry,"media":{"type":"MANGA","siteUrl":"https://anilist.co/manga/70","title":{"userPreferred":"Fixture"}}}]}}}"""
            "mediaList(" in body -> """{"data":{"Page":{"pageInfo":{"hasNextPage":false},"mediaList":[]}}}"""
            "SaveMediaListEntry" in body -> """{"data":{"SaveMediaListEntry":{$entry}}}"""
            else -> """{"data":{"Viewer":{"id":1}}}"""
        })
    }.use { server ->
        mockkStatic("androidx.room.RoomDatabaseKt")
        try {
            coEvery { db.withTransaction(any<suspend () -> Any?>()) } coAnswers { secondArg<suspend () -> Any?>().invoke() }
            val storage = storageFor(ScrobblerService.ANILIST)
            val client = server.client()
            val repository = AniListRepository(context, client, storage, db, gateway(client, anilist = storage))
            val tracker = AniListScrobbler(repository, db, mockk())
            table.put(row(ScrobblerService.ANILIST).copy(id = 10))

            runBlocking {
                repository.syncLibraryFromRemote()
                tracker.updateScrobblingInfo(42, .9f, ScrobblingStatus.READING, "note")
            }

            val link = table.rows.single()
            assertEquals("MANGA", link.mediaType)
            assertEquals("Fixture", link.remoteTitle)
            sent.clear()
            report(tracker, 6)
            assertTrue(sent.isNotEmpty())
        } finally {
            unmockkStatic("androidx.room.RoomDatabaseKt")
        }
    }

    @Test
    fun `linking a title to another Kitsu entry replaces its link`() = server { request, _ ->
        MockResponse().setBody(if ("library-entries" in request.path!!) {
            """{"data":[{"id":"12","attributes":{"progress":8,"status":"current"}}]}"""
        } else {
            """{"data":{"id":"71","attributes":{"canonicalTitle":"New","slug":"new"}}}"""
        })
    }.use { server ->
        val storage = storageFor(ScrobblerService.KITSU)
        val client = server.client(KitsuInterceptor(storage))
        val old = row(ScrobblerService.KITSU, type = "manga").copy(remoteTitle = "Old")
        table.put(old)

        runBlocking { KitsuRepository(context, client, storage, db, gateway(client)).createRate(42, content(71)) }

        val link = table.linkedTo(ScrobblerService.KITSU.id, 42).single()
        assertEquals(listOf<Any?>(12, 71L, 8, "New"), listOf(link.id, link.targetId, link.chapter, link.remoteTitle))
        assertEquals(listOf(old.copy(mangaId = 0)), table.rows - link)
    }

    @Test
    fun `a title keeps its Bangumi link when the site refuses the new one`() =
        server { _, _ -> MockResponse().setResponseCode(500) }.use { server ->
            val link = row(ScrobblerService.BANGUMI)
            val listed = link.copy(targetId = 71, id = 71, mangaId = 0, chapter = 9)
            table.put(link)
            table.put(listed)

            assertThrows<Exception> { runBlocking { server.bangumi().linkContent(42, content(71)) } }

            assertEquals(setOf(link, listed), table.rows.toSet())
        }

    @Test
    fun `a backup fills in a link but never changes it to another entry`() = runBlocking {
        val current = row(ScrobblerService.ANILIST, type = "MANGA")
        table.put(current)

        val restored = HashSet<Pair<Int, Long>>()
        db.restoreScrobbling(current.copy(id = 9, targetId = 69), restored)
        assertEquals(listOf(current), table.rows)

        db.restoreScrobbling(current.copy(chapter = 8, mediaType = ""), restored)
        assertEquals(listOf(current.copy(chapter = 8)), table.rows)

        // The backup of an older version can hold an earlier link of the same title too.
        db.restoreScrobbling(current.copy(id = 9, targetId = 69, mangaId = 43), restored)
        db.restoreScrobbling(current.copy(mangaId = 43), restored)
        assertEquals(listOf(current.copy(mangaId = 43)), table.linkedTo(ScrobblerService.ANILIST.id, 43))
    }

    @Test
    fun `quick edits are all saved while another title is reported`() {
        val entered = CountDownLatch(1)
        val resume = CountDownLatch(1)
        server { request, _ ->
            if ("/143" in request.path!!) {
                entered.countDown()
                resume.await(10, TimeUnit.SECONDS)
            }
            MockResponse().setBody("{}")
        }.use { server ->
            table.put(row(ScrobblerService.BANGUMI))
            table.put(row(ScrobblerService.BANGUMI, type = "1"))
            table.put(row(ScrobblerService.BANGUMI, target = 143, work = 43))
            val tracker = server.bangumi()
            runBlocking {
                val other = launch(Dispatchers.IO) { tracker.tryScrobble(work(43), 6) }
                assertTrue(entered.await(10, TimeUnit.SECONDS))
                // Both read the link and then wait for the report.
                val edits = listOf(5, 4).map { async(start = CoroutineStart.UNDISPATCHED) { tracker.updateProgress(42, it) } }
                resume.countDown()
                edits.awaitAll()
                other.join()
            }
            assertEquals(4, table.linkedTo(ScrobblerService.BANGUMI.id, 42).last().chapter)
            assertEquals(6, table.linkedTo(ScrobblerService.BANGUMI.id, 43).single().chapter)
        }
    }

    @Test
    fun `an edit that waited is not sent for an entry the title was linked to meanwhile`() {
        val entered = CountDownLatch(1)
        val resume = CountDownLatch(1)
        server { _, _ ->
            entered.countDown()
            resume.await(10, TimeUnit.SECONDS)
            MockResponse().setBody("{}")
        }.use { server ->
            table.put(row(ScrobblerService.BANGUMI))
            table.put(row(ScrobblerService.BANGUMI, target = 143, work = 43))
            val tracker = server.bangumi()
            runBlocking {
                val other = launch(Dispatchers.IO) { tracker.tryScrobble(work(43), 6) }
                assertTrue(entered.await(10, TimeUnit.SECONDS))
                val edit = async(start = CoroutineStart.UNDISPATCHED) { runCatching { tracker.updateProgress(42, 5) } }
                table.dao.bind(row(ScrobblerService.BANGUMI, target = 71))
                resume.countDown()
                assertTrue(edit.await().exceptionOrNull() is IllegalStateException)
                other.join()
            }
            assertEquals(1, sent.size)
        }
    }

    @Test
    fun `an expired login is renewed once and the chapter is still reported`() {
        for (service in listOf(ScrobblerService.BANGUMI, ScrobblerService.MANGABAKA, ScrobblerService.KITSU)) {
            sent.clear()
            server(::renewable).use { server ->
                table.put(row(service, type = if (service == ScrobblerService.KITSU) "manga" else "").copy(id = 10))
                val tracker = server.tracker(service)

                report(tracker, 6)
                assertEquals(6, table.linkedTo(service.id, 42).single().chapter, sent.joinToString("\n"))
                report(tracker, 7)
                assertEquals(7, table.linkedTo(service.id, 42).single().chapter, sent.joinToString("\n"))
                assertEquals(1, sent.count { "/oauth" in it }, sent.joinToString("\n"))
            }
        }
    }

    @Test
    fun `a login that cannot be renewed is not asked for over and over`() {
        for (service in listOf(ScrobblerService.BANGUMI, ScrobblerService.MANGABAKA)) {
            server { request, _ ->
                when {
                    "/oauth" in request.path!! -> MockResponse().setResponseCode(400)
                    // Only the setup asks with this token, for the account ID.
                    request.getHeader("Authorization") == "Bearer new" -> renewable(request, "")
                    else -> MockResponse().setResponseCode(401)
                }
            }.use { server ->
                table.put(row(service))
                val tracker = server.tracker(service)
                sent.clear()

                report(tracker, 6)
                assertEquals(3, sent.size, sent.joinToString("\n"))
                report(tracker, 7)
                assertEquals(4, sent.size, sent.joinToString("\n"))
                assertEquals(3, table.linkedTo(service.id, 42).single().chapter)
            }
        }
    }

    @Test
    fun `a report refused for one account is not sent for the next one`() {
        lateinit var storage: ScrobblerStorage
        server { request, body ->
            if (request.path!!.endsWith("/v0/me")) {
                storage.clear()
                storage.accessToken = "new"
                storage.user = ScrobblerUser(2, "Other", null, ScrobblerService.BANGUMI)
            }
            renewable(request, body)
        }.use { server ->
            storage = storageFor(ScrobblerService.BANGUMI)
            table.put(row(ScrobblerService.BANGUMI))
            report(server.bangumi(storage), 6)
            assertEquals(3, table.rows.single().chapter)
            assertTrue(sent.none { "collections" in it && "Bearer new" in it }, sent.joinToString("\n"))
        }
    }

    private fun renewable(request: RecordedRequest, body: String): MockResponse {
        val path = request.path!!
        val relations = """"relationships":{"user":{"data":{"type":"users","id":"1"}},"media":{"data":{"type":"manga","id":"70"}}}"""
        fun entry(progress: Int) = """{"type":"libraryEntries","id":"10",$relations,
            "attributes":{"progress":$progress,"status":"current","updatedAt":"now"}}"""
        return when {
            "/oauth" in path -> MockResponse().setBody("""{"access_token":"new","refresh_token":"next","token_type":"Bearer"}""")
            request.getHeader("Authorization") != "Bearer new" -> MockResponse().setResponseCode(401)
            "/v0/me" in path -> MockResponse().setBody("""{"id":1,"nickname":"Fixture","avatar":{}}""")
            "my/profile" in path -> MockResponse().setBody("""{"status":200,"data":{"id":"fixture"}}""")
            "/edge/users" in path ->
                MockResponse().setBody("""{"data":[{"type":"users","id":"1","attributes":{"name":"Fixture"}}]}""")
            "library-entries" in path && request.method == "GET" -> MockResponse().setBody("""{"data":[${entry(3)}]}""")
            "library-entries" in path ->
                MockResponse().setBody("""{"data":${entry(Regex("\"progress\":(\\d+)").find(body)!!.groupValues[1].toInt())}}""")
            else -> MockResponse().setBody("""{"status":200,"data":true}""")
        }
    }

    private fun MockWebServer.tracker(service: ScrobblerService): Scrobbler = when (service) {
        ScrobblerService.BANGUMI -> bangumi()
        ScrobblerService.MANGABAKA -> {
            val storage = storageFor(service)
            val api = MangaBakaApi(OkHttpClient(), url("/"))
            val repository = MangaBakaRepository(api, storage, MangaBakaAuth(client(), storage, "test"), db)
            storage.user = ScrobblerUser(mangaBakaUser(api, storage), "Fixture", null, service)
            MangaBakaScrobbler(repository, db, mockk())
        }
        else -> {
            val storage = storageFor(service)
            lateinit var repository: KitsuRepository
            val client = client(KitsuInterceptor(storage), KitsuAuthenticator(storage, Provider { repository }))
            repository = KitsuRepository(context, client, storage, db, gateway(client(), kitsu = storage))
            KitsuScrobbler(repository, db, mockk())
        }
    }

    /** The app keeps a number that it derives from the account's text ID. */
    private fun mangaBakaUser(api: MangaBakaApi, storage: ScrobblerStorage): Long {
        val signedIn = storageFor(ScrobblerService.MANGABAKA).apply { accessToken = "new" }
        return runBlocking { MangaBakaRepository(api, signedIn, mockk(), db).loadUser().id }.also {
            sent.clear()
            storage.refreshToken = "refresh"
        }
    }

    private fun MockWebServer.bangumi(storage: ScrobblerStorage = storageFor(ScrobblerService.BANGUMI)): BangumiScrobbler {
        lateinit var repository: BangumiRepository
        val client = client(BangumiInterceptor(storage), BangumiAuthenticator(storage, Provider { repository }))
        repository = BangumiRepository(context, client, storage, db, mockk(relaxed = true))
        return BangumiScrobbler(repository, db, mockk())
    }

    private fun gateway(
        client: OkHttpClient, anilist: ScrobblerStorage = mockk(), kitsu: ScrobblerStorage = mockk(),
    ) = AniListDetailsProgressGateway(client, anilist, mockk(), kitsu, mockk(), mockk(), db, mockk())

    private fun server(answer: (RecordedRequest, String) -> MockResponse) = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body.readUtf8()
                sent += "${request.method} ${request.requestUrl!!.encodedPath} ${request.getHeader("Authorization")} $body"
                return answer(request, body)
            }
        }
    }

    /** Sends every request to the local server, whatever site it is for. */
    private fun MockWebServer.client(auth: Interceptor? = null, renew: Authenticator = Authenticator.NONE): OkHttpClient {
        val local = url("/")
        return OkHttpClient.Builder().apply {
            if (auth != null) addInterceptor(auth)
            authenticator(renew)
            addInterceptor { chain ->
                val url = chain.request().url
                chain.proceed(chain.request().newBuilder().url(
                    local.newBuilder().encodedPath(url.encodedPath).encodedQuery(url.encodedQuery).build()).build())
            }
        }.build()
    }

    private fun report(tracker: Scrobbler, chapter: Long) = runBlocking {
        withTimeout(20_000) { tracker.tryScrobble(work(42), chapter) }
    }

    private fun work(id: Long) = Content(
        id = id, title = "Fixture", altTitles = emptySet(), url = "/work", publicUrl = "",
        rating = 0f, contentRating = null, coverUrl = null, tags = emptySet(), state = null,
        authors = emptySet(), source = TestContentSource,
        chapters = (1L..9L).map { ContentChapter(it, null, it.toFloat(), 0, "/$it", null, 0, null, TestContentSource) },
    )

    private fun row(service: ScrobblerService, type: String = "", target: Long = 70, work: Long = 42) =
        ScrobblingEntity(service.id, target.toInt(), work, target, "do", 3, null, 0f, type)

    private fun content(id: Long) = ScrobblerContent(id = id, name = "New", altName = null, cover = null, url = "")

    private fun storageFor(service: ScrobblerService): ScrobblerStorage {
        val values = ConcurrentHashMap<String, String>()
        val editor = mockk<SharedPreferences.Editor>(relaxed = true)
        every { editor.putString(any(), any()) } answers {
            val value = secondArg<String?>()
            if (value == null) values.remove(firstArg<String>()) else values[firstArg()] = value
            editor
        }
        every { editor.remove(any()) } answers { values.remove(firstArg<String>()); editor }
        every { editor.clear() } answers { values.clear(); editor }
        val prefs = mockk<SharedPreferences> {
            every { edit() } returns editor
            every { getString(any(), any()) } answers { values[firstArg()] }
        }
        val context = mockk<Context> { every { getSharedPreferences(any(), any()) } returns prefs }
        return ScrobblerStorage(context, service).apply {
            accessToken = "old"
            refreshToken = "refresh"
            user = ScrobblerUser(1, "Fixture", null, service)
        }
    }
}
