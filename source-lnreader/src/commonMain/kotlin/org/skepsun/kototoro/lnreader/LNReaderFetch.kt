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
import org.skepsun.kototoro.core.source.SourceChallengeException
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
) {
    /** A challenge met by any request of the call; thrown afterwards even if the plugin swallowed the failure. */
    var pendingChallenge: SourceChallengeException? = null
        private set

    suspend fun fetch(url: String, initJson: String?, bodyBase64: String?): String = try {
        if (!isValidUrl(url)) {
            errorResponse(url, 0, "Security Error", "Invalid URL: $url")
        } else {
            perform(url, parseInit(initJson), bodyBase64)
        }
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        errorResponse(url, 0, "Network Error", error.message ?: "Network error")
    }

    private suspend fun perform(url: String, init: JsonObject?, bodyBase64: String?): String {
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
        cookies?.cookieHeader(url)?.let { jar ->
            val existing = headers.indexOfFirst { it.first.equals("Cookie", true) }
            if (existing < 0) headers.add("Cookie" to jar)
            else headers[existing] = "Cookie" to (headers[existing].second.trimEnd(';', ' ') + "; " + jar)
        }
        val response = http.execute(LNReaderHttpRequest(url, method, headers, body))
        if (response.status == 403 && response.headers.any { it.first.equals("cf-ray", true) }) {
            pendingChallenge = SourceChallengeException(url)
            return errorResponse(url, 403, "Protected", "Browser verification required")
        }
        val contentType = response.headers.lastOrNull { it.first.equals("Content-Type", true) }?.second
        val text = decodeText(response.body, init.string("__responseCharset")?.takeIf { it.isNotBlank() }, contentType)
        val joined = LinkedHashMap<String, String>()
        response.headers.forEach { (name, value) ->
            joined[name] = joined[name]?.let { "$it, $value" } ?: value
        }
        return buildJsonObject {
            put("ok", response.status in 200..299)
            put("status", response.status)
            put("statusText", response.statusText.ifEmpty { "OK" })
            put("url", response.finalUrl)
            put("redirected", response.finalUrl != url)
            put("text", text)
            if (!isTextContentType(contentType)) put("bodyBase64", Base64.encode(response.body))
            put("headers", JsonObject(joined.mapValues { JsonPrimitive(it.value) }))
        }.toString()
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
            result += key to text
        }
        val referrer = init.string("referrer")?.takeIf { it.isNotBlank() }
        if (referrer != null && result.none { it.first.equals("Referer", true) }) result += "Referer" to referrer
        if (includeOrigin && referrer != null && result.none { it.first.equals("Origin", true) }) {
            originOf(referrer)?.let { result += "Origin" to it }
        }
        return result
    }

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
 * Cookies a browser verification handed over (`Set-Cookie` lines), sent with the plugin's requests to the same
 * host and its subdomains. The platform's own cookie store keeps working underneath.
 */
class LNReaderCookieJar {
    private val byHost = LinkedHashMap<String, LinkedHashMap<String, String>>()

    fun import(url: String, setCookieLines: List<String>): Int {
        val host = hostOf(url) ?: return 0
        var count = 0
        for (line in setCookieLines) {
            val pair = line.substringBefore(';')
            val name = pair.substringBefore('=', "").trim()
            if (name.isEmpty()) continue
            val domain = line.split(';').drop(1).map { it.trim() }
                .firstOrNull { it.startsWith("domain=", true) }?.substringAfter('=')?.trim()?.trimStart('.')?.lowercase()
            byHost.getOrPut(domain ?: host) { LinkedHashMap() }[name] = pair.substringAfter('=').trim()
            count++
        }
        return count
    }

    fun cookieHeader(url: String): String? {
        val host = hostOf(url) ?: return null
        val values = LinkedHashMap<String, String>()
        byHost.forEach { (domain, cookies) -> if (host == domain || host.endsWith(".$domain")) values.putAll(cookies) }
        return values.entries.joinToString("; ") { "${it.key}=${it.value}" }.ifEmpty { null }
    }

    private fun hostOf(url: String): String? = LNReaderPluginMetadata.hostOf(url)?.lowercase()
}

internal fun JsonElement?.asStringOrNull(): String? = (this as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull
