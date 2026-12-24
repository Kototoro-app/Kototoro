package org.skepsun.kototoro.lnreader

import org.skepsun.kototoro.core.source.SourceChallengeException
import org.skepsun.kototoro.core.source.SourceHostSettings
import org.skepsun.kototoro.core.source.SourceSite

/**
 * One JavaScript global context. Calls come from one coroutine at a time (a plugin session never overlaps itself),
 * so implementations need no locking of their own. Values cross the boundary as strings: the bridges exchange JSON.
 */
interface LNReaderJsEngine {
    /**
     * Runs [script] as a classic script and returns its completion value as text: null for `undefined`/`null`,
     * strings as is, anything else through `String(value)`. Promise jobs the script queued run before this returns.
     * A thrown JavaScript error becomes [LNReaderJsException].
     */
    suspend fun evaluate(script: String, fileName: String): String?

    /**
     * Defines the global function [name]. Arguments arrive as text (`undefined`/`null` as null, others via
     * `String(value)`); the return value is a JavaScript string, or `undefined` for null. [body] runs synchronously
     * inside the calling script and must not evaluate scripts itself.
     */
    fun defineFunction(name: String, body: (List<String?>) -> String?)

    fun close()
}

class LNReaderJsException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** An HTTP request a plugin's `fetch` made; [body] is the raw payload, if any. */
class LNReaderHttpRequest(
    val url: String,
    val method: String,
    val headers: List<Pair<String, String>>,
    val body: ByteArray?,
)

/**
 * The response the platform got. [finalUrl] is the address after redirects (the request URL when the client cannot
 * tell). [headers] may repeat a name.
 */
class LNReaderHttpResponse(
    val status: Int,
    val statusText: String,
    val finalUrl: String,
    val headers: List<Pair<String, String>>,
    val body: ByteArray,
)

/** The platform's network stack: cookies, proxy and User-Agent policies are its own. */
interface LNReaderHttp {
    /** Throws on network failure (no response at all); HTTP error statuses are ordinary responses. */
    suspend fun execute(request: LNReaderHttpRequest): LNReaderHttpResponse

    /** [bytes] as text in the named charset (`gbk`, `windows-1251`, ...); null when the platform does not know it. */
    fun decode(bytes: ByteArray, charset: String): String?

    /**
     * The User-Agent requests carry when the plugin sets none; null leaves it to the platform. A browser verification
     * uses the same one, because Cloudflare binds its clearance to the User-Agent the challenge was passed with.
     */
    val userAgent: String? get() = null

    /**
     * True when [execute] follows redirects itself (OkHttp). Otherwise it returns 3xx responses as they are and the
     * shared fetch follows them, keeping the cookie jar up to date on each hop and reporting the final URL.
     */
    val followsRedirects: Boolean get() = true

    /**
     * The failure to end the whole plugin call with when [response] is a browser challenge; null when it is not.
     * The default recognises Cloudflare ([isCloudflareChallenge]) as a [SourceChallengeException]; Android keeps its
     * own `CloudFlareProtectedException`, which carries what its browser needs to replay the request.
     */
    fun challengeFor(request: LNReaderHttpRequest, response: LNReaderHttpResponse): Exception? =
        if (isCloudflareChallenge(response)) SourceChallengeException(response.finalUrl.ifEmpty { request.url }) else null

    /**
     * A failure of [execute] that must end the whole plugin call (even if the plugin catches the failed fetch), such
     * as Android's interceptors asking for a browser verification; null for ordinary network errors.
     */
    fun fatalOf(error: Exception): Exception? = null
}

/**
 * `fetchViaWebview` of `@libs/fetch`: [url] rendered in a hidden web view with [userAgent] and the site's cookies,
 * waiting for [waitForSelector] (when given) up to [timeoutMillis], then [settleMillis] more; returns the page's HTML,
 * or null when it did not load. Platforms without one leave plugins on their fallback path.
 */
interface LNReaderWebView {
    suspend fun render(url: String, waitForSelector: String?, timeoutMillis: Long, settleMillis: Long, userAgent: String?): String?

    /**
     * This WebView for one plugin, loading pages with the cookies in [cookies] (that plugin's partition) and keeping
     * what the pages set there; the runtime renders only through such a view.
     */
    fun withCookies(cookies: LNReaderCookieJar): LNReaderWebView = this
}

/**
 * Backing of `@libs/storage`: raw JSON items keyed per plugin, laid out as LNReader does
 * (`<pluginId>_DB_<key>` holding `{created, value, expires?}`). Expiry is handled in JavaScript.
 */
interface LNReaderStorage {
    fun get(pluginId: String, key: String): String?
    fun set(pluginId: String, key: String, item: String)
    fun delete(pluginId: String, key: String)
    fun keys(pluginId: String): List<String>
}

class InMemoryLNReaderStorage : LNReaderStorage {
    private val values = LinkedHashMap<String, String>()
    override fun get(pluginId: String, key: String): String? = values[storageKey(pluginId, key)]
    override fun set(pluginId: String, key: String, item: String) { values[storageKey(pluginId, key)] = item }
    override fun delete(pluginId: String, key: String) { values.remove(storageKey(pluginId, key)) }
    override fun keys(pluginId: String): List<String> {
        val prefix = storageKey(pluginId, "")
        return values.keys.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }
    }
}

/**
 * The host's User-Agent and address settings per plugin (keyed by source name), in the same storage under a name of
 * their own, so a plugin neither lists nor clears them.
 */
fun lnReaderHostSettings(storage: LNReaderStorage): SourceHostSettings = SourceHostSettings(
    read = { storage.get(HOST_SETTINGS_ID, it) },
    write = { key, value ->
        if (value == null) storage.delete(HOST_SETTINGS_ID, key) else storage.set(HOST_SETTINGS_ID, key, value)
        true
    },
)

private const val HOST_SETTINGS_ID = "kototoro_host"

/** [view] for a plugin whose site was moved: it loads pages from the new address and returns them as the old one's. */
internal class LNReaderSiteWebView(private val view: LNReaderWebView, private val site: SourceSite) : LNReaderWebView {
    override suspend fun render(
        url: String, waitForSelector: String?, timeoutMillis: Long, settleMillis: Long, userAgent: String?,
    ): String? = view.render(site.toSiteUrl(url), waitForSelector, timeoutMillis, settleMillis, userAgent)
        ?.let(site::toOriginal)
}

/** The preference key Android's `LNReaderPluginStorage` uses for [key] of [pluginId]. */
fun storageKey(pluginId: String, key: String): String = pluginId + "_DB_" + key

/** `@libs/aes` support; null where the platform has no implementation. */
fun interface LNReaderCrypto {
    /** AES-GCM decryption with a 128-bit tag appended to [data]; null when it fails. */
    fun aesGcmDecrypt(key: ByteArray, iv: ByteArray, data: ByteArray): ByteArray?
}
