package org.skepsun.kototoro.reader.translate.domain

import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

class TranslationApiRetryTest {

    private fun buildResponse(request: Request, code: Int, body: String = "{}", retryAfter: String? = null): Response {
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("HTTP $code")
            .apply { if (retryAfter != null) header("Retry-After", retryAfter) }
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()
    }

    @Test
    fun retryOptInRecoversTemporaryFailuresButDoesNotReplayPermanentFailures() = runTest {
        val request = Request.Builder().url("https://example.com/v1/chat/completions")
            .post("{}".toRequestBody("application/json".toMediaType())).build()
        for ((code, retryAfter, expectedCalls) in listOf(
            Triple(503, null, 2), Triple(403, null, 1), Triple(429, "200", 1),
        )) {
            val calls = AtomicInteger()
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val current = calls.incrementAndGet()
                buildResponse(chain.request(), if (current == 1) code else 200, retryAfter = retryAfter)
            }.build()
            TranslationApiRetry.executeWithRetry(client, request, retryInference = true, delayFn = {}).use {
                assertEquals(if (expectedCalls == 2) 200 else code, it.code)
            }
            assertEquals(expectedCalls, calls.get())
        }
    }

    @Test
    fun `does not replay inference post when the server response is ambiguous`() = runTest {
        val calls = AtomicInteger(0)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            calls.incrementAndGet()
            buildResponse(chain.request(), 502)
        }.build()
        val request = Request.Builder().url("https://example.com/v1/chat/completions")
            .post("{}".toRequestBody("application/json".toMediaType())).build()
        TranslationApiRetry.executeWithRetry(client, request, delayFn = { error("Unexpected retry") }).use {
            assertEquals(502, it.code)
        }
        assertEquals(1, calls.get())
    }

    @Test
    fun `retries transient http status codes and succeeds within max attempts`() = runTest {
        val calls = AtomicInteger(0)
        val delays = mutableListOf<Long>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            when (calls.incrementAndGet()) {
                1 -> buildResponse(chain.request(), 429, retryAfter = "2")
                2 -> buildResponse(chain.request(), 503)
                else -> buildResponse(chain.request(), 200, """{"ok":true}""")
            }
        }.build()

        val request = Request.Builder().url("https://example.com/v1/chat/completions").build()
        val response = TranslationApiRetry.executeWithRetry(
            okHttpClient = client,
            request = request,
            maxAttempts = 3,
            baseDelayMs = 500L,
            delayFn = { delays += it },
        )

        response.use {
            assertEquals(200, it.code)
        }
        assertEquals(3, calls.get())
        assertEquals(listOf(2000L, 1000L), delays)
    }

    @Test
    fun `stops retrying once max attempts are exhausted`() = runTest {
        val calls = AtomicInteger(0)
        val delays = mutableListOf<Long>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            calls.incrementAndGet()
            buildResponse(chain.request(), 502)
        }.build()

        val request = Request.Builder().url("https://example.com/v1/chat/completions").build()
        val response = TranslationApiRetry.executeWithRetry(
            okHttpClient = client,
            request = request,
            maxAttempts = 3,
            baseDelayMs = 100L,
            delayFn = { delays += it },
        )

        response.use {
            assertEquals(502, it.code)
        }
        assertEquals(3, calls.get())
        assertEquals(listOf(100L, 200L), delays)
    }

    @Test
    fun `does not retry non-retryable client errors`() = runTest {
        val calls = AtomicInteger(0)
        val delays = mutableListOf<Long>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            calls.incrementAndGet()
            buildResponse(chain.request(), 401)
        }.build()

        val request = Request.Builder().url("https://example.com/v1/chat/completions").build()
        val response = TranslationApiRetry.executeWithRetry(
            okHttpClient = client,
            request = request,
            maxAttempts = 3,
            delayFn = { delays += it },
        )

        response.use {
            assertEquals(401, it.code)
        }
        assertEquals(1, calls.get())
        assertEquals(emptyList<Long>(), delays)
    }

    @Test
    fun `retries io exceptions up to max attempts then throws`() = runTest {
        val calls = AtomicInteger(0)
        val delays = mutableListOf<Long>()
        val client = OkHttpClient.Builder().addInterceptor {
            calls.incrementAndGet()
            throw IOException("connection reset")
        }.build()

        val request = Request.Builder().url("https://example.com/v1/chat/completions").build()
        var thrown: IOException? = null
        try {
            TranslationApiRetry.executeWithRetry(
                okHttpClient = client,
                request = request,
                maxAttempts = 3,
                baseDelayMs = 150L,
                delayFn = { delays += it },
            )
        } catch (e: IOException) {
            thrown = e
        }

        assertEquals("connection reset", thrown?.message)
        assertEquals(3, calls.get())
        assertEquals(listOf(150L, 300L), delays)
    }

    @Test
    fun `clamps huge retry-after header values to max retry delay`() {
        assertEquals(
            TranslationApiRetry.MAX_RETRY_DELAY_MS,
            TranslationApiRetry.computeRetryDelayMs(attemptIndex = 0, retryAfterHeader = "999999999999"),
        )
    }
}
