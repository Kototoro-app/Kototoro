package org.skepsun.kototoro.sourcescore

import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.prepareGet
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

const val SOURCE_SCORE_BASE_URL = "https://129-225-148-40.sslip.io"

sealed interface SourceScoreResponse {

    /** A snapshot of a supported schema, as text; core-domain's `SourceScoreSnapshot` reads it. */
    data class Updated(val text: String, val etag: String?) : SourceScoreResponse

    /** The copy matching the ETag passed in is still current. */
    data object NotModified : SourceScoreResponse

    /** The service moved on to a response this version cannot read. */
    data class UnsupportedSchema(val schema: Int) : SourceScoreResponse

    /** Not a snapshot at all, such as a captive portal's page. */
    data object Malformed : SourceScoreResponse

    data class HttpError(val status: Int) : SourceScoreResponse

    data class NetworkError(val cause: Exception) : SourceScoreResponse
}

/** `GET /v1/meta`: the current proof-of-work difficulty, accepted day ranges and batch limits. */
@Serializable
data class SourceScoreLimits(
    @SerialName("body_bytes") val bodyBytes: Int,
    @SerialName("rows") val rows: Int,
    @SerialName("sources") val sources: Int,
    @SerialName("writes_per_day") val writesPerDay: Int,
)

data class SourceScoreMeta(
    val powBits: Int,
    val today: String,
    val uploadFrom: String,
    val uploadTo: String,
    val withdrawFrom: String,
    val withdrawTo: String,
    val limits: SourceScoreLimits,
)

sealed interface SourceScoreMetaResponse {
    data class Ok(val meta: SourceScoreMeta) : SourceScoreMetaResponse
    data object Malformed : SourceScoreMetaResponse
    /** Non-success answer; [retryAfterSeconds] keeps the server's `Retry-After` on 429/503. */
    data class HttpError(val status: Int, val retryAfterSeconds: Long? = null) : SourceScoreMetaResponse
    data class NetworkError(val cause: Exception) : SourceScoreMetaResponse
}

sealed interface SourceScoreUploadResponse {
    /** 202: the batch replaced this `(day, rid)` and counts. */
    data class Accepted(val text: String) : SourceScoreUploadResponse

    /** 400, 413, 415 or 422: this batch will never be accepted; drop it without retrying. */
    data class Rejected(val status: Int, val error: String?) : SourceScoreUploadResponse

    /** 403 `pow_required` or `pow_invalid`: refresh `/v1/meta`, recompute the nonce once, then drop if refused again. */
    data class PowRefused(val error: String) : SourceScoreUploadResponse

    /** 429: wait at least [retryAfterSeconds] (the server's `Retry-After`). */
    data class RateLimited(val retryAfterSeconds: Long?, val error: String?) : SourceScoreUploadResponse

    /** 503 `busy`: back off, obeying [retryAfterSeconds] when the server names one. */
    data class Unavailable(val retryAfterSeconds: Long?) : SourceScoreUploadResponse

    data class HttpError(val status: Int) : SourceScoreUploadResponse
    data class NetworkError(val cause: Exception) : SourceScoreUploadResponse
}

/**
 * The public source score service. The platform supplies a client without cookies, Cloudflare handling or retries, so
 * that a request carries nothing but the region and a user agent every installation shares.
 */
class SourceScoreApi(
    private val httpClient: HttpClient,
    private val baseUrl: String = SOURCE_SCORE_BASE_URL,
    private val nowMillis: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
) {

    private data class CachedMeta(val meta: SourceScoreMeta, val fetchedAt: Long)

    private var cachedMeta: CachedMeta? = null

    /** [region] is a `SourceScoreRegion` name. Every failure but cancellation is an answer, not an exception. */
    suspend fun scores(region: String, etag: String? = null): SourceScoreResponse = try {
        httpClient.prepareGet(baseUrl.trimEnd('/') + "/v1/sources/scores") {
            expectSuccess = false
            parameter("region", region)
            header(HttpHeaders.UserAgent, USER_AGENT)
            header(HttpHeaders.Accept, "application/json")
            etag?.let { header(HttpHeaders.IfNoneMatch, it) }
        }.execute { response ->
            when {
                response.status == HttpStatusCode.NotModified -> SourceScoreResponse.NotModified
                response.status.isSuccess() -> read(response.bodyAsText(), response.headers[HttpHeaders.ETag])
                else -> SourceScoreResponse.HttpError(response.status.value)
            }
        }
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        SourceScoreResponse.NetworkError(error)
    }

    private fun read(text: String, etag: String?): SourceScoreResponse {
        val body = try {
            Json.parseToJsonElement(text) as? JsonObject
        } catch (_: IllegalArgumentException) {
            null
        }
        val schema = (body?.get("schema") as? JsonPrimitive)?.intOrNull
        return when {
            schema == null || schema < 1 -> SourceScoreResponse.Malformed
            schema > SCHEMA -> SourceScoreResponse.UnsupportedSchema(schema)
            else -> SourceScoreResponse.Updated(text, etag)
        }
    }

    /**
     * The service's current parameters, cached in memory for five minutes. [forceRefresh] is for a 403 proof-of-work
     * refusal, which means the cached difficulty is stale.
     */
    suspend fun meta(forceRefresh: Boolean = false): SourceScoreMetaResponse {
        val now = nowMillis()
        if (!forceRefresh) {
            cachedMeta?.let { cached ->
                if (now - cached.fetchedAt in 0 until META_CACHE_MILLIS) return SourceScoreMetaResponse.Ok(cached.meta)
            }
        }
        val response = try {
            httpClient.prepareGet(baseUrl.trimEnd('/') + "/v1/meta") {
                expectSuccess = false
                header(HttpHeaders.UserAgent, USER_AGENT)
                header(HttpHeaders.Accept, "application/json")
                if (forceRefresh) header(HttpHeaders.CacheControl, "no-cache")
            }.execute { response ->
                if (response.status.isSuccess()) {
                    parseMeta(response.bodyAsText())
                        ?.let { SourceScoreMetaResponse.Ok(it) }
                        ?: SourceScoreMetaResponse.Malformed
                } else {
                    val error = parseError(response.bodyAsText())
                    val retry = if (response.status.value == 429 || response.status.value == 503) {
                        retryAfter(response, error)
                    } else {
                        null
                    }
                    SourceScoreMetaResponse.HttpError(response.status.value, retry)
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            SourceScoreMetaResponse.NetworkError(error)
        }
        if (response is SourceScoreMetaResponse.Ok) cachedMeta = CachedMeta(response.meta, now)
        return response
    }

    /**
     * Sends one batch exactly as [body] holds it: raw UTF-8 JSON, no Content-Encoding and no Cookie, with the fixed
     * user agent and, when the service asks for proof of work, [nonce] in `X-Kss-Pow`.
     */
    suspend fun postProbes(body: ByteArray, nonce: String?): SourceScoreUploadResponse = try {
        httpClient.preparePost(baseUrl.trimEnd('/') + "/v1/sources/probes") {
            expectSuccess = false
            header(HttpHeaders.UserAgent, USER_AGENT)
            header(HttpHeaders.Accept, "application/json")
            nonce?.let { header(HEADER_POW, it) }
            setBody(ByteArrayContent(body, ContentType.Application.Json))
        }.execute { response ->
            when (response.status.value) {
                202 -> SourceScoreUploadResponse.Accepted(response.bodyAsText())
                403 -> {
                    val error = parseError(response.bodyAsText())
                    if (error.code == "pow_required" || error.code == "pow_invalid") {
                        SourceScoreUploadResponse.PowRefused(error.code)
                    } else {
                        SourceScoreUploadResponse.Rejected(403, error.code)
                    }
                }
                400, 413, 415, 422 -> {
                    val error = parseError(response.bodyAsText())
                    SourceScoreUploadResponse.Rejected(response.status.value, error.code)
                }
                429 -> {
                    val error = parseError(response.bodyAsText())
                    val retry = retryAfter(response, error)
                    SourceScoreUploadResponse.RateLimited(retry, error.code)
                }
                503 -> {
                    val error = parseError(response.bodyAsText())
                    SourceScoreUploadResponse.Unavailable(retryAfter(response, error))
                }
                else -> SourceScoreUploadResponse.HttpError(response.status.value)
            }
        }
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        SourceScoreUploadResponse.NetworkError(error)
    }

    private fun parseMeta(text: String): SourceScoreMeta? {
        val root = try {
            Json.parseToJsonElement(text) as? JsonObject
        } catch (_: IllegalArgumentException) {
            null
        } ?: return null
        if (root.int("v") != 1) return null
        val powBits = root.int("pow_bits") ?: return null
        if (powBits !in 0..MAX_POW_BITS) return null
        val today = root.string("today") ?: return null
        val upload = root["upload_days"] as? JsonObject ?: return null
        val withdraw = root["withdraw_days"] as? JsonObject ?: return null
        val limits = root["limits"] as? JsonObject ?: return null
        val parsedLimits = SourceScoreLimits(
            bodyBytes = limits.int("body_bytes") ?: return null,
            rows = limits.int("rows") ?: return null,
            sources = limits.int("sources") ?: return null,
            writesPerDay = limits.int("writes_per_day") ?: return null,
        )
        if (parsedLimits.bodyBytes <= 0 || parsedLimits.rows <= 0 || parsedLimits.sources <= 0 ||
            parsedLimits.writesPerDay <= 0
        ) {
            return null
        }
        val uploadFrom = upload.string("from") ?: return null
        val uploadTo = upload.string("to") ?: return null
        val withdrawFrom = withdraw.string("from") ?: return null
        val withdrawTo = withdraw.string("to") ?: return null
        if (!isDay(today) || !isDay(uploadFrom) || !isDay(uploadTo) || !isDay(withdrawFrom) || !isDay(withdrawTo)) {
            return null
        }
        return SourceScoreMeta(powBits, today, uploadFrom, uploadTo, withdrawFrom, withdrawTo, parsedLimits)
    }

    private fun JsonObject.int(name: String): Int? = (this[name] as? JsonPrimitive)?.intOrNull

    private fun JsonObject.string(name: String): String? =
        (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private data class ErrorBody(val code: String?, val retryAfter: Long?)

    private fun parseError(text: String): ErrorBody {
        val root = try {
            Json.parseToJsonElement(text) as? JsonObject
        } catch (_: IllegalArgumentException) {
            null
        } ?: return ErrorBody(null, null)
        val code = root.string("error")
        val retry = (root["retry_after"] as? JsonPrimitive)?.longOrNull?.takeIf { it > 0 }
        return ErrorBody(code, retry)
    }

    private fun retryAfter(response: io.ktor.client.statement.HttpResponse, error: ErrorBody): Long? =
        response.headers[HttpHeaders.RetryAfter]?.trim()?.toLongOrNull()?.takeIf { it > 0 } ?: error.retryAfter

    private fun isDay(text: String): Boolean {
        if (text.length != 10 || text[4] != '-' || text[7] != '-') return false
        for (index in 0 until 10) {
            if (index != 4 && index != 7 && text[index] !in '0'..'9') return false
        }
        val year = text.substring(0, 4).toIntOrNull() ?: return false
        val month = text.substring(5, 7).toIntOrNull() ?: return false
        val day = text.substring(8, 10).toIntOrNull() ?: return false
        if (month !in 1..12 || day !in 1..31) return false
        val leap = (year % 4 == 0 && year % 100 != 0) || year % 400 == 0
        val maxDay = when (month) {
            1, 3, 5, 7, 8, 10, 12 -> 31
            4, 6, 9, 11 -> 30
            else -> if (leap) 29 else 28
        }
        return day <= maxDay
    }

    companion object {
        const val USER_AGENT = "kototoro-score/1"
        const val HEADER_POW = "X-Kss-Pow"
        const val MAX_POW_BITS = 22

        const val META_CACHE_MILLIS = 5 * 60 * 1000L

        /** The newest response shape this client reads. */
        const val SCHEMA = 1
    }
}
