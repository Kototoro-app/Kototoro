package org.skepsun.kototoro.reader.translate.domain

import eu.kanade.tachiyomi.network.await
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException

internal object TranslationApiRetry {

    const val DEFAULT_MAX_ATTEMPTS: Int = 3
    const val DEFAULT_BASE_DELAY_MS: Long = 600L
    const val MAX_RETRY_DELAY_MS: Long = 10_000L

    fun isRetryableStatusCode(code: Int): Boolean {
        return code == 408 || code == 429 || code in 500..599
    }

    fun computeRetryDelayMs(
        attemptIndex: Int,
        retryAfterHeader: String? = null,
        baseDelayMs: Long = DEFAULT_BASE_DELAY_MS,
        maxDelayMs: Long = MAX_RETRY_DELAY_MS,
    ): Long {
        val headerSeconds = retryAfterHeader?.trim()?.toLongOrNull()
        if (headerSeconds != null && headerSeconds >= 0L) {
            return headerSeconds.coerceAtMost(maxDelayMs / 1000L) * 1000L
        }
        val shift = attemptIndex.coerceIn(0, 10)
        return (baseDelayMs shl shift).coerceIn(0L, maxDelayMs)
    }

    suspend fun executeWithRetry(
        okHttpClient: OkHttpClient,
        request: Request,
        maxAttempts: Int = DEFAULT_MAX_ATTEMPTS,
        baseDelayMs: Long = DEFAULT_BASE_DELAY_MS,
        delayFn: suspend (Long) -> Unit = { delay(it) },
        onRetry: ((attempt: Int, maxAttempts: Int, reason: String, delayMs: Long) -> Unit)? = null,
    ): Response {
        // Only retry read-only requests. A failed inference response can still represent paid work.
        if (request.method != "GET") return okHttpClient.newCall(request).await()
        val boundedAttempts = maxAttempts.coerceAtLeast(1)
        var lastException: IOException? = null

        for (attempt in 1..boundedAttempts) {
            try {
                val response = okHttpClient.newCall(request).await()
                if (!isRetryableStatusCode(response.code) || attempt >= boundedAttempts) {
                    return response
                }
                val delayMs = computeRetryDelayMs(
                    attemptIndex = attempt - 1,
                    retryAfterHeader = response.header("Retry-After"),
                    baseDelayMs = baseDelayMs,
                )
                val statusCode = response.code
                response.close()
                onRetry?.invoke(attempt, boundedAttempts, "HTTP $statusCode", delayMs)
                if (delayMs > 0L) {
                    delayFn(delayMs)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                lastException = e
                if (attempt >= boundedAttempts) {
                    throw e
                }
                val delayMs = computeRetryDelayMs(
                    attemptIndex = attempt - 1,
                    baseDelayMs = baseDelayMs,
                )
                onRetry?.invoke(attempt, boundedAttempts, e.message ?: e::class.java.simpleName, delayMs)
                if (delayMs > 0L) {
                    delayFn(delayMs)
                }
            }
        }

        throw lastException ?: IOException("LLM API request failed after $boundedAttempts attempts")
    }
}
