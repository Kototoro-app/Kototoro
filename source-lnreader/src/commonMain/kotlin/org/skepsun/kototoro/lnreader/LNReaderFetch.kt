package org.skepsun.kototoro.lnreader

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import org.skepsun.kototoro.core.source.SourceSite
import org.skepsun.kototoro.core.source.SourceChallengeException
import org.skepsun.kototoro.core.source.SourceRateLimitException
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * The native half of a plugin's `fetch`: Android's `LNReaderFetchBridge.fetch`, mapping the JSON `RequestInit` the
 * wrapper sends to an [LNReaderHttpRequest] and the response back to the JSON the wrapper turns into a `Response`
 * (`{ok, status, statusText, url, redirected, text, bodyBase64?, headers}`).
 */
@OptIn(ExperimentalEncodingApi::class)
internal class LNReaderFetch(
    private val http: LNReaderHttp,
    private val cookies: LNReaderCookieJar? = null,
    private val userAgent: String? = http.userAgent,
    /** The address the plugin's site was moved to; the plugin keeps seeing its own. */
    private val site: SourceSite? = null,
    private val resourceBudget: LNReaderResourceBudget? = null,
) {
    /**
     * A challenge (or another failure the platform marks fatal) met by any request of the call; thrown afterwards
     * even if the plugin swallowed the failed fetch.
     */
    var pendingFatal: Exception? = null
        private set

    /** The challenged request's URL and User-Agent, so the browser verification can repeat both. */
    var challengedRequest: Pair<String, String?>? = null
        private set

    suspend fun fetch(
        url: String, initJson: String?, bodyBase64: String?, observation: LNReaderCatalogueFetchObservation? = null,
    ): String = try {
        if (!isValidUrl(url)) {
            observation?.failure = LNReaderJsException("Invalid URL while loading chapter catalogue")
            errorResponse(url, 0, "Security Error", "Invalid URL: $url")
        } else {
            perform(site?.toSiteUrl(url) ?: url, parseInit(initJson), bodyBase64, observation)
        }
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        observation?.failure = error
        SourceRateLimitException.find(error)?.let { observation?.rateLimit = it }
        val fatal = LNReaderResourceLimitException.find(error)?.let { resourceBudget?.fail(it) ?: it }
            ?: http.fatalOf(error)
        if (fatal != null) {
            pendingFatal = fatal
            errorResponse(url, 403, "Protected", fatal.message ?: "Protected")
        } else {
            errorResponse(url, 0, "Network Error", error.message ?: "Network error")
        }
    }

    private suspend fun perform(
        url: String, init: JsonObject?, bodyBase64: String?, observation: LNReaderCatalogueFetchObservation?,
    ): String {
        val binary = bodyBase64?.let { Base64.decode(it) }
        val method = if (binary != null) "POST" else init.string("method")?.ifEmpty { null }?.uppercase() ?: "GET"
        val headers = requestHeaders(init, includeOrigin = binary != null || (method != "GET" && method != "HEAD"))
        val body: ByteArray? = when {
            binary != null -> {
                headers.setDefault("Content-Type", "application/octet-stream")
                binary
            }
            method == "POST" || method == "PUT" -> {
                headers.setDefault("Content-Type", "application/x-www-form-urlencoded")
                (extractBody(init) ?: "").encodeToByteArray()
            }
            else -> null
        }
        userAgent?.let { headers.setDefault("User-Agent", it) }
        cookies?.cookieHeader(url)?.let { jar ->
            val existing = headers.indexOfFirst { it.first.equals("Cookie", true) }
            if (existing < 0) headers.add("Cookie" to jar)
            else headers[existing] = "Cookie" to (headers[existing].second.trimEnd(';', ' ') + "; " + jar)
        }
        val request = LNReaderHttpRequest(url, method, headers, body)
        val response = execute(request)
        resourceBudget?.acceptResponse(response.body.size.toLong())
        val challenge = http.challengeFor(request, response)
        if (challenge != null) {
            pendingFatal = challenge
            challengedRequest = response.finalUrl.ifEmpty { url } to headers.lastOrNull { it.first.equals("User-Agent", true) }?.second
            return errorResponse(url, response.status, "Protected", challenge.message ?: "Browser verification required")
        }
        if (response.status >= 400) {
            observation?.failure = LNReaderJsException("HTTP status ${response.status} while loading chapter catalogue")
        }
        if (response.status == 429) {
            val retryAfter = response.headers.lastOrNull { it.first.equals("Retry-After", true) }?.second
                ?.trim()?.toLongOrNull()?.takeIf { it in 0..Long.MAX_VALUE / 1000 }?.times(1000)
            observation?.rateLimit = SourceRateLimitException(retryAfter)
        }
        val contentType = response.headers.lastOrNull { it.first.equals("Content-Type", true) }?.second
        val text = decodeText(response.body, init.string("__responseCharset")?.takeIf { it.isNotBlank() }, contentType)
        val joined = LinkedHashMap<String, String>()
        response.headers.forEach { (name, value) ->
            joined[name] = joined[name]?.let { "$it, $value" } ?: value
        }
        val isText = isTextContentType(contentType)
        val responseText = if (isText) toOriginal(text) else text
        val originalUrl = toOriginal(response.finalUrl)
        if (resourceBudget != null) {
            // Bound the serialized envelope before materialising JSON or base64. Count escaped characters
            // conservatively; actual serialized length is checked again. UTF-16 storage is part of host allowance.
            fun escapedChars(value: String): Long = value.fold(0L) { size, c ->
                size + when {
                    c < ' ' || c.isSurrogate() -> 6L
                    c == '"' || c == '\\' -> 2L
                    else -> 1L
                }
            }
            val estimated = 512L + escapedChars(responseText) + escapedChars(originalUrl) +
                escapedChars(response.statusText) + joined.entries.sumOf { (key, value) ->
                    8L + escapedChars(key) + escapedChars(value)
                } + if (isText) 0L else ((response.body.size.toLong() + 2) / 3) * 4 + 32
            resourceBudget.checkEnvelope(estimated)
        }
        return buildJsonObject {
            put("ok", response.status in 200..299)
            put("status", response.status)
            put("statusText", response.statusText.ifEmpty { "OK" })
            put("url", originalUrl)
            put("redirected", response.finalUrl != url)
            put("text", responseText)
            if (!isText) put("bodyBase64", Base64.encode(response.body))
            put("headers", JsonObject(joined.mapValues { JsonPrimitive(it.value) }))
        }.toString().also { resourceBudget?.checkEnvelope(it.length) }
    }

    /**
     * [request] and, when the platform leaves redirects to the shared side, the redirects after it: a browser's
     * rules (303, and 301/302 after a POST, continue as a GET without a body; 307/308 repeat the request), cookies
     * stored and sent per hop, at most [MAX_REDIRECTS]. The response's [LNReaderHttpResponse.finalUrl] is the last URL.
     */
    private suspend fun execute(request: LNReaderHttpRequest): LNReaderHttpResponse {
        var current = request
        var hops = 0
        while (true) {
            val response = http.execute(current)
            val responseUrl = response.finalUrl.ifEmpty { current.url }
            response.headers.filter { it.first.equals("Set-Cookie", true) }.map { it.second }.takeIf { it.isNotEmpty() }
                ?.let { cookies?.store(responseUrl, it) }
            val location = response.headers.lastOrNull { it.first.equals("Location", true) }?.second
            if (http.followsRedirects || response.status !in REDIRECTS || location == null || hops++ >= MAX_REDIRECTS) {
                return if (response.finalUrl.isNotEmpty()) response
                    else LNReaderHttpResponse(response.status, response.statusText, current.url, response.headers, response.body)
            }
            val target = resolveUrl(responseUrl, location) ?: return response
            val keepsMethod = response.status == 307 || response.status == 308 ||
                (current.method == "GET" || current.method == "HEAD") && response.status != 303
            val method = if (keepsMethod) current.method else "GET"
            val sameOrigin = originOf(target).equals(originOf(current.url), ignoreCase = true)
            val nextHeaders = current.headers.filterNot { (name, _) ->
                name.equals("Cookie", true) || (!keepsMethod && (name.equals("Content-Type", true) || name.equals("Origin", true))) ||
                    (!sameOrigin && name.equals("Authorization", true))
            }.toMutableList()
            cookies?.cookieHeader(target)?.let { nextHeaders.add("Cookie" to it) }
            current = LNReaderHttpRequest(target, method, nextHeaders, if (keepsMethod) current.body else null)
        }
    }

    private fun decodeText(bytes: ByteArray, requested: String?, contentType: String?): String {
        val charset = requested ?: contentType?.split(';')?.drop(1)?.map { it.trim() }
            ?.firstOrNull { it.startsWith("charset=", true) }?.substringAfter('=')?.trim('"', '\'', ' ')
        if (charset == null || charset.equals("utf-8", true) || charset.equals("utf8", true)) return bytes.decodeToString()
        return http.decode(bytes, charset) ?: bytes.decodeToString()
    }

    private fun requestHeaders(init: JsonObject?, includeOrigin: Boolean): MutableList<Pair<String, String>> {
        val result = mutableListOf<Pair<String, String>>()
        (init?.get("headers") as? JsonObject)?.forEach { (key, value) ->
            val text = (value as? JsonPrimitive)?.contentOrNull ?: if (value is JsonNull) "null" else value.toString()
            result += key to if (key.lowercase() in ADDRESS_HEADERS) toSite(text) else text
        }
        val referrer = init.string("referrer")?.takeIf { it.isNotBlank() }?.let(::toSite)
        if (referrer != null && result.none { it.first.equals("Referer", true) }) result += "Referer" to referrer
        if (includeOrigin && referrer != null && result.none { it.first.equals("Origin", true) }) {
            originOf(referrer)?.let { result += "Origin" to it }
        }
        return result
    }

    private fun toSite(text: String) = site?.toSite(text) ?: text

    private fun toOriginal(text: String) = site?.toOriginal(text) ?: text

    private fun MutableList<Pair<String, String>>.setDefault(name: String, value: String) {
        if (none { it.first.equals(name, true) }) add(name to value)
    }

    private fun extractBody(init: JsonObject?): String? {
        val body = init?.get("body") ?: return null
        return when (body) {
            is JsonPrimitive -> if (body.isString) body.content else body.contentOrNull
            is JsonObject -> body.entries.joinToString("&") { (key, value) ->
                "$key=" + formEncode((value as? JsonPrimitive)?.contentOrNull ?: value.toString())
            }
            else -> body.toString()
        }
    }

    private fun errorResponse(url: String, status: Int, statusText: String, error: String): String = buildJsonObject {
        put("ok", false)
        put("status", status)
        put("statusText", statusText)
        put("url", url)
        put("text", "")
        put("error", error)
    }.toString()

    companion object {
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }
        private val REDIRECTS = setOf(301, 302, 303, 307, 308)
        private const val MAX_REDIRECTS = 20
        private val ADDRESS_HEADERS = setOf("referer", "referrer", "origin")

        /** [location] against [base], as a browser resolves a `Location` header. */
        fun resolveUrl(base: String, location: String): String? {
            val trimmed = location.trim()
            if (isValidUrl(trimmed)) return trimmed
            val origin = originOf(base) ?: return null
            return when {
                trimmed.startsWith("//") -> base.substringBefore("://") + ":" + trimmed
                trimmed.startsWith("/") -> origin + trimmed
                trimmed.startsWith("?") -> base.substringBefore('?').substringBefore('#') + trimmed
                else -> {
                    val path = base.substringBefore('?').substringBefore('#')
                    val directory = if (path.length > origin.length) path.substringBeforeLast('/') else origin
                    "$directory/$trimmed"
                }
            }
        }

        private fun parseInit(text: String?): JsonObject? =
            text?.takeIf { it.isNotEmpty() }?.let { runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull() }

        private fun JsonObject?.string(name: String): String? =
            (this?.get(name) as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull

        fun isValidUrl(url: String): Boolean {
            val scheme = url.substringBefore("://", "").lowercase()
            return (scheme == "http" || scheme == "https") && url.length > scheme.length + 3
        }

        fun isTextContentType(contentType: String?): Boolean {
            val type = contentType?.substringBefore(';')?.trim()?.lowercase() ?: return true
            return type.startsWith("text/") || type.contains("json") || type.contains("xml") ||
                type.contains("javascript") || type.contains("x-www-form-urlencoded") || type.contains("html")
        }

        /** `scheme://host[:port]` of [url], as `java.net.URI` gives it; null for relative or opaque URLs. */
        fun originOf(url: String): String? {
            val scheme = url.substringBefore("://", "")
            if (scheme.isEmpty() || scheme.contains('/')) return null
            val authority = url.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
                .substringAfterLast('@')
            if (authority.isEmpty()) return null
            return "$scheme://$authority"
        }

        /** `java.net.URLEncoder.encode(value, "UTF-8")`. */
        fun formEncode(value: String): String = buildString {
            for (byte in value.encodeToByteArray()) {
                val c = byte.toInt() and 0xFF
                when {
                    c in 'a'.code..'z'.code || c in 'A'.code..'Z'.code || c in '0'.code..'9'.code ||
                        c == '.'.code || c == '-'.code || c == '*'.code || c == '_'.code -> append(c.toChar())
                    c == ' '.code -> append('+')
                    else -> {
                        append('%')
                        append("0123456789ABCDEF"[c shr 4])
                        append("0123456789ABCDEF"[c and 0xF])
                    }
                }
            }
        }
    }
}

/**
 * Cloudflare's browser challenge: `cf-mitigated: challenge`, its interstitial page behind a 403/503, or (as Android
 * reports it) any 403 that Cloudflare answered. An ordinary 503 from a site behind Cloudflare is not a challenge.
 */
internal fun isCloudflareChallenge(response: LNReaderHttpResponse): Boolean {
    if (response.status != 403 && response.status != 503) return false
    fun header(name: String) = response.headers.filter { it.first.equals(name, true) }.map { it.second }
    if (header("cf-mitigated").any { it.contains("challenge", true) }) return true
    val cloudflare = header("cf-ray").isNotEmpty() || header("Server").any { it.contains("cloudflare", true) }
    if (!cloudflare) return false
    if (response.status == 403 && header("cf-ray").isNotEmpty()) return true
    val page = response.body.decodeToString(0, minOf(response.body.size, 16_384))
    return CHALLENGE_MARKERS.any { page.contains(it, ignoreCase = true) }
}

private val CHALLENGE_MARKERS = listOf("challenge-platform", "cf_chl_", "Just a moment...", "cf-turnstile")

/**
 * Cookies for the plugin's requests: what the sites set and what a browser verification handed over
 * (`Set-Cookie` lines), sent to the same host and its subdomains. The runtime only ever uses one plugin's partition
 * ([forPlugin]), so a plugin never sees the cookies (a login, a clearance) another plugin's sites set. Platforms back
 * it with their own store (iOS: a persistent store per plugin); [InMemoryLNReaderCookieJar] lasts as long as the runtime.
 */
interface LNReaderCookieJar {
    /** The cookies of the plugin [pluginId] (its `JSON_LNREADER_` source name), kept apart from every other plugin's. */
    fun forPlugin(pluginId: String): LNReaderCookieJar

    /**
     * The partition generation this jar was taken in. A platform store advances it when the plugin's cookies are
     * cleared (an uninstall), and a jar from an earlier generation then neither reads nor writes; 0 where the store
     * has no generations.
     */
    val generation: Long get() = 0L

    /**
     * The cookies a request to [url] would send, as `Set-Cookie` lines, for a WebView (whose cookie store is its own)
     * to load the page with. Empty where the platform has no WebView.
     */
    fun export(url: String): List<String> = emptyList()

    /** Cookies from a browser verification for [url]; returns how many were taken. */
    fun import(url: String, setCookieLines: List<String>): Int

    /** A response's `Set-Cookie` lines for [url]. */
    fun store(url: String, setCookieLines: List<String>) {
        import(url, setCookieLines)
    }

    /** The `Cookie` header for a request to [url], or null when there is none. */
    fun cookieHeader(url: String): String?
}

class InMemoryLNReaderCookieJar : LNReaderCookieJar {
    private val byHost = LinkedHashMap<String, LinkedHashMap<String, String>>()
    private val partitions = HashMap<String, InMemoryLNReaderCookieJar>()

    override fun forPlugin(pluginId: String): LNReaderCookieJar = partitions.getOrPut(pluginId) { InMemoryLNReaderCookieJar() }

    override fun import(url: String, setCookieLines: List<String>): Int {
        val host = hostOf(url) ?: return 0
        var count = 0
        for (line in setCookieLines) {
            val pair = line.substringBefore(';')
            val name = pair.substringBefore('=', "").trim()
            if (name.isEmpty()) continue
            val domain = line.split(';').drop(1).map { it.trim() }
                .firstOrNull { it.startsWith("domain=", true) }?.substringAfter('=')?.trim()?.trimStart('.')?.lowercase()
                ?.takeIf { it.isNotEmpty() }
            // A site sets cookies for itself and its parent domains only, never for another site.
            if (domain != null && host != domain && !host.endsWith(".$domain")) continue
            byHost.getOrPut(domain ?: host) { LinkedHashMap() }[name] = pair.substringAfter('=').trim()
            count++
        }
        return count
    }

    override fun cookieHeader(url: String): String? {
        val host = hostOf(url) ?: return null
        val values = LinkedHashMap<String, String>()
        byHost.forEach { (domain, cookies) -> if (host == domain || host.endsWith(".$domain")) values.putAll(cookies) }
        return values.entries.joinToString("; ") { "${it.key}=${it.value}" }.ifEmpty { null }
    }

    private fun hostOf(url: String): String? = LNReaderPluginMetadata.hostOf(url)?.lowercase()
}

internal fun JsonElement?.asStringOrNull(): String? = (this as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull


/** Captured when a plugin starts a catalogue fetch so late completions cannot poison another operation. */
internal class LNReaderCatalogueFetchObservation {
    var failure: Exception? = null
    var rateLimit: SourceRateLimitException? = null
}
