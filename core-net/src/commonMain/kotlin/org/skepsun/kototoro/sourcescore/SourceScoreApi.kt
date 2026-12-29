package org.skepsun.kototoro.sourcescore

import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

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

/**
 * The public source score service. The platform supplies a client without cookies, Cloudflare handling or retries, so
 * that a request carries nothing but the region and a user agent every installation shares.
 */
class SourceScoreApi(
    private val httpClient: HttpClient,
    private val baseUrl: String,
) {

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

    companion object {
        const val USER_AGENT = "kototoro-score/1"

        /** The newest response shape this client reads. */
        const val SCHEMA = 1
    }
}
