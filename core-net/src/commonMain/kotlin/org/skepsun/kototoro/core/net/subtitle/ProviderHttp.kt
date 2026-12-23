package org.skepsun.kototoro.core.net.subtitle

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpRedirect
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.plugins.pluginOrNull
import io.ktor.client.request.headers
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.readByteArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

public enum class SubtitleProviderFailure {
    AUTHENTICATION,
    RATE_LIMIT,
    UNSUPPORTED,
    NOT_FOUND,
    NETWORK,
    INVALID_RESPONSE,
    OVERSIZE,
    ENCODING_REQUIRED,
}

/** Intentionally omits the upstream request, response, and exception cause (which may contain secrets). */
public class SubtitleProviderException(
    public val reason: SubtitleProviderFailure,
    public val retryAfterSeconds: Long? = null,
) : Exception(reason.name)

internal fun subtitleFailure(reason: SubtitleProviderFailure): Nothing = throw SubtitleProviderException(reason)

internal class ProviderHttp(private val client: HttpClient) {
    init {
        // The caller supplies a dedicated, cookie-free client; automatic redirects would bypass our host checks.
        require(client.pluginOrNull(HttpRedirect) == null) { "Subtitle client must disable automatic redirects" }
    }

    suspend fun json(
        url: Url,
        headers: Map<String, String>,
        requestBody: String? = null,
        apiError: (JsonObject) -> SubtitleProviderFailure? = { null },
    ): JsonObject {
        val response = call(url, headers, requestBody, JSON_LIMIT) { it.host == url.host }
        if (response.status == 401 || response.status == 403 || response.status == 429) response.checkStatus()
        val parsed = runCatching { Json.parseToJsonElement(response.bytes.decodeToString()) as? JsonObject }.getOrNull()
        parsed?.let(apiError)?.let { throw SubtitleProviderException(it, response.retryAfterSeconds) }
        response.checkStatus()
        return parsed ?: subtitleFailure(SubtitleProviderFailure.INVALID_RESPONSE)
    }

    suspend fun file(
        url: Url,
        fileName: String,
        isHostAllowed: (Url) -> Boolean,
    ): SubtitleAsset {
        // Temporary download links need no API identity or source-video credentials.
        val response = call(url, emptyMap(), null, FILE_LIMIT, isHostAllowed)
        response.checkStatus(authenticated = false)
        val type = response.contentType?.substringBefore(';')?.trim()?.lowercase()
        if (response.bytes.isEmpty() || type == "text/html" || type == "application/json") {
            subtitleFailure(SubtitleProviderFailure.INVALID_RESPONSE)
        }
        return SubtitleAsset(fileName, response.bytes)
    }

    private suspend fun call(
        initialUrl: Url,
        requestHeaders: Map<String, String>,
        requestBody: String?,
        limit: Int,
        isHostAllowed: (Url) -> Boolean,
    ): ProviderResponse {
        try {
            return withTimeoutOrNull(REQUEST_TIMEOUT_MS) {
                var current = initialUrl
                repeat(MAX_REDIRECTS + 1) { hop ->
                    if (!current.isSecureSubtitleUrl() || !isHostAllowed(current)) {
                        subtitleFailure(SubtitleProviderFailure.INVALID_RESPONSE)
                    }
                    val response = client.prepareRequest(current) {
                        method = if (requestBody == null) HttpMethod.Get else HttpMethod.Post
                        expectSuccess = false
                        headers {
                            requestHeaders.forEach { (name, value) -> append(name, value) }
                        }
                        if (requestBody != null) setBody(requestBody)
                    }.execute { response ->
                        val status = response.status.value
                        val location = response.headers[HttpHeaders.Location]
                        val retryAfter = response.headers[HttpHeaders.RetryAfter]?.trim()?.toLongOrNull()
                            ?.takeIf { it >= 0 }?.coerceAtMost(86_400L)
                        val contentType = response.headers[HttpHeaders.ContentType]
                        val bytes = if (status in REDIRECTS || status in listOf(401, 403, 429)) {
                            ByteArray(0)
                        } else {
                            if (response.headers[HttpHeaders.ContentLength]?.toLongOrNull()?.let { it > limit } == true) {
                                subtitleFailure(SubtitleProviderFailure.OVERSIZE)
                            }
                            response.bodyAsChannel().readRemaining(limit.toLong() + 1).readByteArray().also {
                                if (it.size > limit) subtitleFailure(SubtitleProviderFailure.OVERSIZE)
                            }
                        }
                        ProviderResponse(status, location, contentType, retryAfter, bytes)
                    }
                    if (response.status !in REDIRECTS) return@withTimeoutOrNull response
                    if (hop == MAX_REDIRECTS || requestBody != null && response.status !in listOf(307, 308)) {
                        subtitleFailure(SubtitleProviderFailure.INVALID_RESPONSE)
                    }
                    val location = response.location ?: subtitleFailure(SubtitleProviderFailure.INVALID_RESPONSE)
                    current = if (location.startsWith("/") && !location.startsWith("//")) {
                        subtitleUrl("https://${current.host}$location")
                    } else {
                        subtitleUrl(location)
                    }
                }
                subtitleFailure(SubtitleProviderFailure.INVALID_RESPONSE)
            } ?: subtitleFailure(SubtitleProviderFailure.NETWORK)
        } catch (error: CancellationException) {
            throw error
        } catch (error: SubtitleProviderException) {
            throw error
        } catch (_: Exception) {
            // Ktor and engine error messages can contain full request/temporary URL.
            subtitleFailure(SubtitleProviderFailure.NETWORK)
        }
    }

    private data class ProviderResponse(
        val status: Int,
        val location: String?,
        val contentType: String?,
        val retryAfterSeconds: Long?,
        val bytes: ByteArray,
    ) {
        fun checkStatus(authenticated: Boolean = true) {
            if (status in 200..299) return
            val reason = when (status) {
                401, 403 -> if (authenticated) SubtitleProviderFailure.AUTHENTICATION else SubtitleProviderFailure.NOT_FOUND
                404, 410 -> SubtitleProviderFailure.NOT_FOUND
                429 -> SubtitleProviderFailure.RATE_LIMIT
                in 500..599 -> SubtitleProviderFailure.NETWORK
                else -> SubtitleProviderFailure.INVALID_RESPONSE
            }
            throw SubtitleProviderException(reason, retryAfterSeconds)
        }
    }

    private companion object {
        val REDIRECTS = setOf(301, 302, 303, 307, 308)
        const val JSON_LIMIT = 2 * 1024 * 1024
        const val FILE_LIMIT = 8 * 1024 * 1024
        const val REQUEST_TIMEOUT_MS = 15_000L
        const val MAX_REDIRECTS = 3
    }
}

internal fun subtitleUrl(raw: String): Url {
    if (!raw.startsWith("https://", ignoreCase = true) || '\\' in raw || raw.any { it.isISOControl() }) {
        subtitleFailure(SubtitleProviderFailure.INVALID_RESPONSE)
    }
    return runCatching { Url(raw) }.getOrNull()?.takeIf(Url::isSecureSubtitleUrl)
        ?: subtitleFailure(SubtitleProviderFailure.INVALID_RESPONSE)
}

private fun Url.isSecureSubtitleUrl(): Boolean =
    protocol == URLProtocol.HTTPS && port == 443 && user == null && password == null && fragment.isEmpty()

internal fun Url.isUnderSubtitleDomain(domain: String): Boolean =
    host.equals(domain, ignoreCase = true) || host.endsWith(".$domain", ignoreCase = true)

internal fun requireSubtitleKey(key: String): String =
    key.trim().takeIf { it.isNotEmpty() && it.length <= 8_192 && it.none(Char::isISOControl) }
        ?: subtitleFailure(SubtitleProviderFailure.AUTHENTICATION)

internal fun requireCandidateProvider(candidate: SubtitleCandidate, provider: SubtitleProviderId) {
    if (candidate.provider != provider) subtitleFailure(SubtitleProviderFailure.INVALID_RESPONSE)
}

internal fun String?.subtitleImdbNumber(): Long? =
    this?.lowercase()?.removePrefix("tt")?.toLongOrNull()?.takeIf { it > 0 }

internal fun conflictingSubtitleId(expected: Long?, actual: Long?): Boolean =
    expected != null && actual != null && expected != actual

internal fun JsonElement?.obj(): JsonObject? = this as? JsonObject
internal fun JsonElement?.array(): JsonArray? = this as? JsonArray
internal fun JsonObject.string(key: String): String? =
    (get(key) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)
internal fun JsonObject.flag(key: String): Boolean? =
    (get(key) as? JsonPrimitive)?.let {
        it.booleanOrNull ?: when (it.contentOrNull) {
            "1" -> true
            "0" -> false
            else -> null
        }
    }
internal fun JsonObject.count(key: String): Int? = string(key)?.toIntOrNull()?.takeIf { it >= 0 }
internal fun List<JsonElement>.subtitleObjects(): List<JsonObject> = mapNotNull { it.obj() }

internal fun subtitleFileName(raw: String?): String? = raw
    ?.substringAfterLast('/')
    ?.substringAfterLast('\\')
    ?.filterNot(Char::isISOControl)
    ?.trim()
    ?.takeIf { it.isNotEmpty() && it != "." && it != ".." && it.length <= 255 }

internal fun subtitleExtension(raw: String?): String? =
    raw?.substringAfterLast('.', "")?.lowercase()?.takeIf { it in setOf("srt", "vtt", "ass", "ssa") }

internal fun subtitleFormat(raw: String?): String? = when (raw?.lowercase()) {
    "srt", "subrip(srt)" -> "srt"
    "webvtt", "vtt" -> "vtt"
    "ass", "advanced substation alpha", "advanced substation alpha (ass)", "substation alpha v4+" -> "ass"
    "ssa", "substation alpha", "substation alpha (ssa)" -> "ssa"
    else -> subtitleExtension(raw)
}

internal fun subtitleQueryUrl(base: String, arguments: Map<String, String>): Url = io.ktor.http.URLBuilder(base).apply {
    arguments.forEach { (key, value) -> parameters.append(key, value) }
}.build()
