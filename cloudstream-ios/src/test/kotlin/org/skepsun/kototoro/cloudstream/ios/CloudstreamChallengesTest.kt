package org.skepsun.kototoro.cloudstream.ios

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.source.SourceChallengeException
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class CloudstreamChallengesTest {
    /** A site behind Cloudflare: a managed challenge until the request carries the clearance cookie. */
    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.getHeader("Cookie").orEmpty().contains("cf_clearance=cleared")) {
                    MockResponse().setBody("episodes")
                } else {
                    MockResponse().setResponseCode(403).addHeader("cf-mitigated", "challenge")
                        .addHeader("Content-Type", "text/html").setBody("<title>Just a moment...</title>")
                }
        }
    }

    private class MemoryJar : CookieJar {
        val cookies = mutableListOf<Cookie>()
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) { this.cookies += cookies }
        override fun loadForRequest(url: HttpUrl) = cookies.filter { it.matches(url) }
    }

    @Test
    fun `a challenge a plugin swallowed is reported and the imported clearance lets the retry through`() = runBlocking {
        val challenges = CloudstreamChallenges()
        val jar = MemoryJar()
        val client = OkHttpClient.Builder().cookieJar(jar).addInterceptor(challenges.interceptor).build()
        val url = server.url("/series/1").toString()
        // The plugin's own request: it sees a 403 and gives up quietly, as `safeApiCall` does.
        fun pluginLoad(): List<String> = client.newCall(Request.Builder().url(url).build()).execute().use {
            if (it.isSuccessful) listOf(it.body.string()) else emptyList()
        }
        val platform = IosCloudstreamPlatform(challenges)
        val first = platform.withLoadLinks { pluginLoad() }
        assertEquals(emptyList<String>(), first.value)
        val challenge = requireNotNull(first.challenge) as SourceChallengeException
        assertEquals(server.url("/").toString().trimEnd('/'), challenge.origin)
        // The engine asks the platform to clear it: iOS hands it to the app instead.
        assertThrows(SourceChallengeException::class.java) {
            runBlocking { platform.resolveChallenge(challenge, url, "loadLinks") }
        }
        challenges.attribute("CLOUDSTREAM_Fixture_Site", challenge)
        assertEquals(challenge.origin, challenges.originOf("CLOUDSTREAM_Fixture_Site"))

        // The app's browser cleared the site and hands its cookies back.
        assertEquals(1, CloudstreamChallenges.importCookies(jar, challenge.origin!!, listOf("cf_clearance=cleared; Path=/")))
        challenges.cleared("CLOUDSTREAM_Fixture_Site")
        val retry = platform.withLoadLinks { pluginLoad() }
        assertEquals(listOf("episodes"), retry.value)
        assertNull(retry.challenge)
        assertNull(challenges.originOf("CLOUDSTREAM_Fixture_Site"))
    }

    @Test
    fun `a challenge the platform interceptor turned into a failure is noted too`() {
        val challenges = CloudstreamChallenges()
        val failing = Interceptor { chain ->
            throw IOException("Browser verification required", SourceChallengeException(chain.request().url.toString()))
        }
        val client = OkHttpClient.Builder().addInterceptor(challenges.interceptor).addInterceptor(failing).build()
        val mark = challenges.mark()
        val error = assertThrows(IOException::class.java) {
            client.newCall(Request.Builder().url(server.url("/")).build()).execute()
        }
        assertNotNull(CloudstreamChallenges.find(error))
        assertNotNull(challenges.since(mark))
        // An ordinary 403 is no challenge.
        assertEquals(false, CloudstreamChallenges.isChallenge(okhttp3.Response.Builder()
            .request(Request.Builder().url(server.url("/")).build()).protocol(okhttp3.Protocol.HTTP_1_1)
            .code(403).message("Forbidden").build()))
    }

    @Test
    fun `a swallowed challenge response notes the User-Agent its request carried`() = runBlocking {
        val challenges = CloudstreamChallenges()
        val client = OkHttpClient.Builder().addInterceptor(challenges.interceptor).build()
        val url = server.url("/series/2").toString()
        val mark = challenges.mark()
        client.newCall(Request.Builder().url(url).header("User-Agent", "FixtureUA/1.0").build()).execute().use {
            assertEquals(403, it.code)
        }
        assertEquals("FixtureUA/1.0", challenges.userAgentOf(url))
        assertEquals(server.url("/").toString().trimEnd('/'), challenges.since(mark)?.origin)
    }

    @Test
    fun `concurrent challenge on source A does not leak to source B returning empty`() = runBlocking {
        val challenges = CloudstreamChallenges()
        val client = OkHttpClient.Builder().addInterceptor(challenges.interceptor).build()
        val url = server.url("/series/a").toString()
        val markB = challenges.mark()
        kotlinx.coroutines.withContext(challenges.sourceContext("CLOUDSTREAM_A")) {
            client.newCall(Request.Builder().url(url).build()).execute().close()
        }
        // Source B saw no challenge of its own and returns an empty list: must not inherit source A's challenge.
        assertNull(challenges.since(markB, "CLOUDSTREAM_B"))
        assertEquals(server.url("/").toString().trimEnd('/'), challenges.since(markB, "CLOUDSTREAM_A")?.origin)
    }

    /** A client wired as Cloudstream's `app` client is on iOS; [threads] records where the interceptor ran. */
    private fun appClient(challenges: CloudstreamChallenges, threads: MutableCollection<Thread>): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain -> threads += Thread.currentThread(); chain.proceed(chain.request()) }
            .addInterceptor(challenges.interceptor)
            .eventListenerFactory(challenges.eventListenerFactory())
            .build()

    private suspend fun Call.await(): okhttp3.Response = suspendCancellableCoroutine { continuation ->
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)
            override fun onResponse(call: Call, response: okhttp3.Response) = continuation.resume(response)
        })
    }

    @Test
    fun `challenges of enqueued calls keep the source they were created for`() = runBlocking {
        val challenges = CloudstreamChallenges()
        val threads = ConcurrentLinkedQueue<Thread>()
        val client = appClient(challenges, threads)
        val mark = challenges.mark()
        val caller = Thread.currentThread()
        // Two sources at once: A meets the challenge on OkHttp's dispatcher thread, B only an ordinary page.
        val a = async(challenges.sourceContext("CLOUDSTREAM_A")) {
            client.newCall(Request.Builder().url(server.url("/series/a")).build()).await().close()
        }
        val b = async(challenges.sourceContext("CLOUDSTREAM_B")) {
            client.newCall(Request.Builder().url(server.url("/series/b"))
                .header("Cookie", "cf_clearance=cleared").build()).await().close()
        }
        a.await(); b.await()
        assertEquals(true, threads.isNotEmpty() && threads.none { it === caller })
        assertEquals(server.url("/").toString().trimEnd('/'), challenges.since(mark, "CLOUDSTREAM_A")?.origin)
        assertNull(challenges.since(mark, "CLOUDSTREAM_B"))
    }

    @Test
    fun `challenges of NiceHttp requests reach the source call that made them`() = runBlocking {
        val challenges = CloudstreamChallenges()
        val threads = ConcurrentLinkedQueue<Thread>()
        val requests = com.lagradost.nicehttp.Requests(appClient(challenges, threads))
        val mark = challenges.mark()
        val code = withContext(challenges.sourceContext("CLOUDSTREAM_Nice")) {
            requests.get(server.url("/series/nice").toString()).code
        }
        assertEquals(403, code)
        assertEquals(true, threads.none { it === Thread.currentThread() })
        assertEquals(server.url("/").toString().trimEnd('/'), challenges.since(mark, "CLOUDSTREAM_Nice")?.origin)
        assertNull(challenges.since(mark, "CLOUDSTREAM_Other"))
    }

    @Test
    fun `a challenge outside any source scope is still reported to a source call`() = runBlocking {
        val challenges = CloudstreamChallenges()
        val client = appClient(challenges, ConcurrentLinkedQueue())
        val mark = challenges.mark()
        client.newCall(Request.Builder().url(server.url("/series/unscoped")).build()).await().close()
        assertEquals(server.url("/").toString().trimEnd('/'), challenges.since(mark, "CLOUDSTREAM_A")?.origin)
    }
}
