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
}
