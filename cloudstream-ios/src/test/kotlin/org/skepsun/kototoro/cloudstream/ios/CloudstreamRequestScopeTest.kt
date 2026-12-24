package org.skepsun.kototoro.cloudstream.ios

import com.lagradost.cloudstream3.MainAPI
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.cloudstream.model.CloudstreamSource
import org.skepsun.kototoro.cloudstream.runtime.CloudstreamRequestScope
import org.skepsun.kototoro.core.source.SourceSite
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** A source's default Referer and Origin reach its enqueued calls too, whose interceptors run on dispatcher threads. */
class CloudstreamRequestScopeTest {
    private val source = CloudstreamSource(object : MainAPI() {
        override var name = "Scoped"
        override var mainUrl = "https://scoped.example"
    }, "scoped.cs3", "Scoped")

    private val client = OkHttpClient.Builder()
        .addInterceptor(CloudstreamRequestScope.interceptor())
        .eventListenerFactory(CloudstreamRequestScope.eventListenerFactory())
        .build()

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)
            override fun onResponse(call: Call, response: Response) = continuation.resume(response)
        })
    }

    @Test
    fun `enqueued calls made in a source scope carry its headers`() = runBlocking {
        MockWebServer().use { server ->
            repeat(3) { server.enqueue(MockResponse().setBody("ok")) }
            CloudstreamRequestScope.withSource(source) {
                client.newCall(Request.Builder().url(server.url("/page")).build()).await().close()
                client.newCall(Request.Builder().url(server.url("/search"))
                    .post(FormBody.Builder().add("q", "x").build()).build()).await().close()
            }
            val page = server.takeRequest()
            assertEquals("https://scoped.example/", page.getHeader("Referer"))
            assertNull(page.getHeader("Origin"))
            val search = server.takeRequest()
            assertEquals("https://scoped.example/", search.getHeader("Referer"))
            assertEquals("https://scoped.example", search.getHeader("Origin"))

            // Outside any scope nothing is added.
            client.newCall(Request.Builder().url(server.url("/plain")).build()).await().close()
            assertNull(server.takeRequest().getHeader("Referer"))
        }
    }

    @Test
    fun `a chosen User-Agent replaces the default one but not a plugin's own`() = runBlocking {
        val scope = CloudstreamRequestScope
        val before = scope.userAgent
        scope.userAgent = "Library/1.0"
        scope.userAgentOverride = { if (it.name == source.name) "Chosen/2.0" else null }
        try {
            MockWebServer().use { server ->
                repeat(4) { server.enqueue(MockResponse().setBody("ok")) }
                suspend fun sent(agent: String?): String? {
                    val request = Request.Builder().url(server.url("/")).apply { agent?.let { header("User-Agent", it) } }
                    scope.withSource(source) { client.newCall(request.build()).await().close() }
                    return server.takeRequest().getHeader("User-Agent")
                }
                assertEquals("Chosen/2.0", sent(null))
                assertEquals("Chosen/2.0", sent("Library/1.0"))
                assertEquals("PluginApp/3.0", sent("PluginApp/3.0"))
                scope.userAgentOverride = { null }
                assertEquals("Library/1.0", sent(null))
            }
        } finally {
            scope.userAgent = before
            scope.userAgentOverride = { null }
        }
    }

    @Test
    fun `requests naming a moved source's old address go to the new one`() {
        val site = SourceSite.of("https://scoped.example/en", "new.example:8443")!!
        CloudstreamRequestScope.siteOverride = { site }
        try {
            val request = Request.Builder().url("https://scoped.example/show?id=1")
                .header("Referer", "https://scoped.example/").build()
            val sent = CloudstreamRequestScope.withSourceHeaders(request, source).build()
            assertEquals("https://new.example:8443/show?id=1", sent.url.toString())
            assertEquals("https://new.example:8443/", sent.header("Referer"))
            val other = Request.Builder().url("https://cdn.scoped.example/a").build()
            assertEquals(other.url, CloudstreamRequestScope.withSourceHeaders(other, source).build().url)
        } finally {
            CloudstreamRequestScope.siteOverride = { null }
        }
        // Episode data is often JSON; other hosts that merely contain this one stay.
        val data = """{"url":"https:\/\/scoped.example\/e\/1","cdn":"https://scoped.example.net/x"}"""
        val moved = site.toSite(data)
        assertEquals("""{"url":"https:\/\/new.example:8443\/e\/1","cdn":"https://scoped.example.net/x"}""", moved)
        assertEquals(data, site.toOriginal(moved))
    }
}
