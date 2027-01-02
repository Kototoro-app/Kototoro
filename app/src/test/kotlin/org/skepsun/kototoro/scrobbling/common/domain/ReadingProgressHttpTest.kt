package org.skepsun.kototoro.scrobbling.common.domain

import android.content.Context
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.scrobbling.anilist.data.AniListDetailsProgressGateway
import org.skepsun.kototoro.scrobbling.anilist.data.AniListRepository
import org.skepsun.kototoro.scrobbling.bangumi.data.BangumiInterceptor
import org.skepsun.kototoro.scrobbling.bangumi.data.BangumiRepository
import org.skepsun.kototoro.scrobbling.bangumi.domain.BangumiScrobbler
import org.skepsun.kototoro.scrobbling.common.data.PendingProgress
import org.skepsun.kototoro.scrobbling.common.data.ProgressBinding
import org.skepsun.kototoro.scrobbling.common.data.ScrobblingDao
import org.skepsun.kototoro.scrobbling.common.data.ScrobblingEntity
import org.skepsun.kototoro.scrobbling.common.data.progressTarget
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblingStatus
import org.skepsun.kototoro.scrobbling.kitsu.data.KitsuRepository
import org.skepsun.kototoro.scrobbling.mal.data.MALRepository
import org.skepsun.kototoro.scrobbling.mangabaka.data.MangaBakaApi
import org.skepsun.kototoro.scrobbling.mangabaka.data.MangaBakaRepository
import org.skepsun.kototoro.scrobbling.mangaupdates.data.MangaUpdatesInterceptor
import org.skepsun.kototoro.scrobbling.mangaupdates.data.MangaUpdatesRepository
import org.skepsun.kototoro.scrobbling.shikimori.data.ShikimoriRepository
import org.skepsun.kototoro.scrobbling.simkl.data.SimklInterceptor
import org.skepsun.kototoro.scrobbling.simkl.data.SimklRepository
import org.skepsun.kototoro.scrobbling.simkl.domain.SimklScrobbler
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ReadingProgressHttpTest {
    private val dao = mockk<ScrobblingDao>(relaxed = true)
    private val db = mockk<MangaDatabase> { every { getScrobblingDao() } returns dao }
    private val context = mockk<Context>(relaxed = true)
    private val entered = CompletableDeferred<Unit>()
    private val resume = CountDownLatch(1)
    private val revision = Job()
    private lateinit var link: ScrobblingEntity

    init {
        coEvery { dao.progressBindings(42) } answers { listOf(ProgressBinding(link.progressTarget(), revision)) }
        coEvery { dao.findByLocalManga(any(), any()) } answers { link }
        coEvery { dao.updateCachedChapter(any(), any(), any(), any()) } answers {
            assertEquals(link, firstArg<ScrobblingEntity>())
            link = link.copy(chapter = secondArg(), status = thirdArg<String?>() ?: link.status)
            if (arg<Job?>(3) == null) revision.cancel()
            true
        }
        coEvery { dao.upsert(any()) } answers {
            link = firstArg()
            revision.cancel()
        }
        coEvery { dao.bind(any()) } answers {
            link = firstArg()
            revision.cancel()
            link
        }
    }

    /** Pause either before authentication or after the server answered, without contacting any real host. */
    private fun MockWebServer.client(auth: Interceptor, beforeAuth: Boolean = false): OkHttpClient {
        val local = url("/")
        fun pause() {
            entered.complete(Unit)
            check(resume.await(15, TimeUnit.SECONDS))
        }
        return OkHttpClient.Builder()
            .addInterceptor { chain ->
                if (beforeAuth) pause()
                chain.proceed(chain.request())
            }
            .addInterceptor(auth)
            .addInterceptor { chain ->
                val request = chain.request()
                val destination = local.newBuilder().encodedPath(request.url.encodedPath)
                    .encodedQuery(request.url.encodedQuery).build()
                chain.proceed(request.newBuilder().url(destination).build()).also { if (!beforeAuth) pause() }
            }
            .build()
    }

    @Test
    fun `the shared gateway checks ownership and uses the bound media kind before writing`() = runBlocking {
        MockWebServer().use { server ->
            resume.countDown()
            val client = server.client(Interceptor { it.proceed(it.request()) })
            val ani = trackerStorage(ScrobblerService.ANILIST)
            val mal = trackerStorage(ScrobblerService.MAL)
            val kitsu = trackerStorage(ScrobblerService.KITSU)
            val shiki = trackerStorage(ScrobblerService.SHIKIMORI)
            val gateway = AniListDetailsProgressGateway(client, ani, mal, kitsu, shiki, mockk(), db, mockk())
            val trackers = listOf(
                AniListRepository(context, client, ani, db, gateway).readerProgress,
                MALRepository(context, client, mal, db, mockk(), gateway).readerProgress,
                KitsuRepository(context, client, kitsu, db, gateway).readerProgress,
                ShikimoriRepository(context, client, shiki, db, gateway).readerProgress,
            )
            for (tracker in trackers) {
                link = ScrobblingEntity(tracker.service.id, 10, 42, 70, "current", 3, null, .5f, "anime")
                val viewer = when (tracker.service) {
                    ScrobblerService.ANILIST -> """{"data":{"Viewer":{"id":2}}}"""
                    ScrobblerService.KITSU -> """{"data":[{"type":"users","id":"1"}]}"""
                    else -> """{"id":1}"""
                }
                server.enqueue(MockResponse().setBody(viewer))
                if (tracker.service != ScrobblerService.ANILIST) server.enqueue(MockResponse().setBody("{}"))
                val pending = PendingProgress(ProgressBinding(link.progressTarget(), revision), tracker.session()!!)
                withTimeout(10_000) { tracker.dispatch(pending, 6) }
                assertEquals("Bearer fixture", server.takeRequest(1, TimeUnit.SECONDS)!!.getHeader("Authorization"))
                if (tracker.service == ScrobblerService.ANILIST) continue
                val read = server.takeRequest(1, TimeUnit.SECONDS)!!
                assertEquals("GET", read.method)
                val url = read.requestUrl!!
                when (tracker.service) {
                    ScrobblerService.KITSU -> assertEquals("70", url.queryParameter("filter[animeId]"))
                    ScrobblerService.MAL -> assertEquals("/v2/anime/70", url.encodedPath)
                    else -> assertEquals("Anime", url.queryParameter("target_type"))
                }
            }
            assertEquals(7, server.requestCount)
            coVerify(exactly = 0) { dao.updateCachedChapter(any(), any(), any(), any()) }
        }
    }

    @Test
    fun `MangaBaka and MangaUpdates pin the account and patch the series in the captured link`() = runBlocking {
        MockWebServer().use { server ->
            resume.countDown()
            val mu = trackerStorage(ScrobblerService.MANGAUPDATES)
            val baka = trackerStorage(ScrobblerService.MANGABAKA)
            val client = server.client(MangaUpdatesInterceptor(mu, mockk()))
            val trackers = listOf(
                MangaUpdatesRepository(client, mockk(), mu, db).readerProgress,
                MangaBakaRepository(MangaBakaApi(OkHttpClient(), server.url("/")), baka, mockk(), db).readerProgress,
            )
            for (tracker in trackers) {
                link = ScrobblingEntity(tracker.service.id, 10, 42, 70, "4", 3, null, .5f)
                server.enqueue(MockResponse().setBody("""{"status":200,"data":true}"""))
                val pending = PendingProgress(ProgressBinding(link.progressTarget(), revision), tracker.session()!!)
                tracker.dispatch(pending, 6)
                val request = server.takeRequest(1, TimeUnit.SECONDS)!!
                assertEquals("Bearer fixture", request.getHeader("Authorization"))
                val body = request.body.readUtf8()
                if (tracker.service == ScrobblerService.MANGAUPDATES) {
                    assertTrue(body.contains("\"list_id\":4"))
                    assertTrue(body.contains("\"id\":70"))
                } else {
                    assertEquals("/v1/my/library/70", request.path)
                    assertFalse(body.contains("state"))
                }
                assertEquals(6, link.chapter)
                assertEquals(.5f, link.rating)
            }
        }
    }

    @Test
    fun `logout during OkHttp dispatch never sends an old Bangumi report as the next user`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("{}"))
            val storage = trackerStorage(ScrobblerService.BANGUMI)
            val client = server.client(BangumiInterceptor(storage), beforeAuth = true)
            val repository = BangumiRepository(context, client, storage, db, mockk())
            link = ScrobblingEntity(5, 10, 42, 70, "do", 3, null, 0f)
            val tracker = repository.readerProgress
            val pending = PendingProgress(ProgressBinding(link.progressTarget(), revision), tracker.session()!!)
            val job = launch(Dispatchers.Default) { tracker.dispatch(pending, 6) }
            try {
                withTimeout(10_000) { entered.await() }
                repository.logout()
                storage.login(ScrobblerService.BANGUMI)
                storage.accessToken = "new-account"
            } finally {
                resume.countDown()
                job.join()
            }
            assertTrue(job.isCancelled)
            assertEquals(0, server.requestCount)
            coVerify(exactly = 0) { dao.updateCachedChapter(any(), any(), any(), any()) }
        }
    }

    @Test
    fun `a completed movie cannot be completed again and an explicit zero clears completion`() = runBlocking {
        MockWebServer().use { server ->
            resume.countDown()
            server.enqueue(MockResponse().setBody("{}"))
            val storage = trackerStorage(ScrobblerService.SIMKL)
            val client = server.client(SimklInterceptor(storage, "test", "1"))
            val repository = SimklRepository(context, client, storage, db)
            link = ScrobblingEntity(7, 10, 42, 70, "completed", 1, "keep", .75f, "movies")
            val tracker = repository.readerProgress
            val pending = PendingProgress(ProgressBinding(link.progressTarget(), revision), tracker.session()!!)
            tracker.dispatch(pending, 3)
            assertEquals(0, server.requestCount)
            repository.updateRate(10, 42, 0)
            assertTrue(server.takeRequest(1, TimeUnit.SECONDS)!!.body.readUtf8().contains("plantowatch"))
            assertEquals(0, link.chapter)
            assertEquals("plantowatch", link.status)
        }
    }

    @Test
    fun `manual rewind follows delayed Bangumi progress and invalidates older queued work`() = delayedEdit(false)

    @Test
    fun `manual Simkl status wins over delayed movie completion and keeps the rating and link`() = delayedEdit(true)

    private fun delayedEdit(movie: Boolean) = runBlocking {
        MockWebServer().use { server ->
            repeat(4) { server.enqueue(MockResponse().setBody("{}")) }
            val service = if (movie) ScrobblerService.SIMKL else ScrobblerService.BANGUMI
            val storage = trackerStorage(service)
            val scrobbler = if (movie) {
                val client = server.client(SimklInterceptor(storage, "test", "1"))
                SimklScrobbler(SimklRepository(context, client, storage, db), db, mockk())
            } else {
                val client = server.client(BangumiInterceptor(storage))
                BangumiScrobbler(BangumiRepository(context, client, storage, db, mockk()), db, mockk())
            }
            link = ScrobblingEntity(service.id, 10, 42, 70, if (movie) "watching" else "do",
                0, "keep", .75f, if (movie) "movies" else "")
            val original = link
            val tracker = scrobbler.readerProgress!!
            val pending = PendingProgress(ProgressBinding(link.progressTarget(), revision), tracker.session()!!)
            withTimeout(15_000) {
                val report = launch(Dispatchers.Default) { tracker.dispatch(pending, 6) }
                entered.await()
                val edit = launch(start = CoroutineStart.UNDISPATCHED) {
                    if (movie) scrobbler.updateScrobblingInfo(42, .75f, ScrobblingStatus.ON_HOLD, "keep")
                    else scrobbler.updateProgress(42, 2)
                }
                assertFalse(edit.isCompleted)
                resume.countDown()
                report.join()
                edit.join()
                launch { tracker.dispatch(pending, 7) }.join()
            }
            val first = server.takeRequest(1, TimeUnit.SECONDS)!!
            assertEquals("Bearer fixture", first.getHeader("Authorization"))
            val second = server.takeRequest(1, TimeUnit.SECONDS)!!
            if (movie) {
                assertEquals("/sync/add-to-list", first.requestUrl!!.encodedPath)
                assertEquals("test", first.requestUrl!!.queryParameter("client_id"))
                assertTrue(first.body.readUtf8().contains("completed"))
                assertTrue(second.body.readUtf8().contains("hold"))
                assertEquals(original.copy(chapter = 1, status = "hold"), link)
                assertEquals(3, server.requestCount)
            } else {
                assertTrue(first.body.readUtf8().contains("\"ep_status\":6"))
                assertTrue(second.body.readUtf8().contains("\"ep_status\":2"))
                assertEquals(original.copy(chapter = 2), link)
                assertEquals(2, server.requestCount)
            }
        }
    }
}
