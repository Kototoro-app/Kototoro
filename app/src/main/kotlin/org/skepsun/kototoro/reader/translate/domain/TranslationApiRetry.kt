package org.skepsun.kototoro.reader.translate.domain

import eu.kanade.tachiyomi.network.await
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException

internal object TranslationApiRetry {

    const val DEFAULT_MAX_ATTEMPTS: Int = 3
    const val DEFAULT_BASE_DELAY_MS: Long = 600L
    const val MAX_RETRY_DELAY_MS: Long = 10_000L

    private val retryableInferenceStatuses = setOf(408, 429, 500, 502, 503, 504)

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
        retryInference: Boolean = false,
        onRetry: ((attempt: Int, maxAttempts: Int, reason: String, delayMs: Long) -> Unit)? = null,
    ): Response {
        currentCoroutineContext().ensureActive()
        val isInference = request.method != "GET"
        // An ambiguous failure can represent billable work. Only replay after opt-in.
        if (isInference && !retryInference) return okHttpClient.newCall(request).await()
        val boundedAttempts = maxAttempts.coerceIn(1, DEFAULT_MAX_ATTEMPTS)
        var lastException: IOException? = null

        for (attempt in 1..boundedAttempts) {
            currentCoroutineContext().ensureActive()
            try {
                val response = okHttpClient.newCall(request).await()
                val retryable = if (isInference) response.code in retryableInferenceStatuses
                    else isRetryableStatusCode(response.code)
                val retryAfter = response.header("Retry-After")
                val waitSeconds = retryAfter?.trim()?.toLongOrNull()
                if (!retryable || attempt >= boundedAttempts ||
                    (isInference && retryAfter != null && (waitSeconds == null || waitSeconds > MAX_RETRY_DELAY_MS / 1000L))) {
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
                if (attempt >= boundedAttempts ||
                    (isInference && e !is SocketTimeoutException && e !is SocketException)) {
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
