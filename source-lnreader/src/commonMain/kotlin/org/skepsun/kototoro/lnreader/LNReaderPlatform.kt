package org.skepsun.kototoro.lnreader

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

/** The preference key Android's `LNReaderPluginStorage` uses for [key] of [pluginId]. */
fun storageKey(pluginId: String, key: String): String = pluginId + "_DB_" + key

/** `@libs/aes` support; null where the platform has no implementation. */
fun interface LNReaderCrypto {
    /** AES-GCM decryption with a 128-bit tag appended to [data]; null when it fails. */
    fun aesGcmDecrypt(key: ByteArray, iv: ByteArray, data: ByteArray): ByteArray?
}
