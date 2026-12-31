package org.skepsun.kototoro.core.lnreader

import android.content.Context
import android.util.Log
import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.QuickJsException
import com.dokar.quickjs.QuickJsInterruptedException
import com.dokar.quickjs.binding.FunctionBinding
import eu.kanade.tachiyomi.network.await
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import okio.Buffer
import org.skepsun.kototoro.core.exceptions.CloudFlareProtectedException
import org.skepsun.kototoro.lnreader.LNReaderCrypto
import org.skepsun.kototoro.lnreader.LNReaderHttp
import org.skepsun.kototoro.lnreader.LNReaderHttpRequest
import org.skepsun.kototoro.lnreader.LNReaderHttpResponse
import org.skepsun.kototoro.lnreader.LNReaderJsEngine
import org.skepsun.kototoro.lnreader.LNReaderJsException
import org.skepsun.kototoro.lnreader.LNReaderResourceBudget
import org.skepsun.kototoro.lnreader.LNReaderResourceLimitException
import org.skepsun.kototoro.lnreader.LNReaderStorage
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.network.CloudFlareHelper
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/*
 * Android's side of the shared LNReader runtime (`source-lnreader`): the plugin protocol (bootstrap scripts, cheerio,
 * fetch mapping, pluginSettings) is common code; Android injects QuickJS, OkHttp with its interceptors and cookie
 * jar, SharedPreferences storage and JCE.
 */

/** QuickJS (dokar3/quickjs-kt) with the limits Android has always given plugins. */
internal class QuickJsLNReaderEngine(private val budget: LNReaderResourceBudget? = null) : LNReaderJsEngine {
    private val qjs = QuickJs.create(jobDispatcher = Dispatchers.Default).apply {
        maxStackSize = MAX_STACK_SIZE
        memoryLimit = budget?.heapMiB?.toLong()?.shl(20) ?: MEMORY_LIMIT
        if (budget != null) evaluationTimeoutMillis = 25_000L
    }

    override suspend fun evaluate(script: String, fileName: String): String? = try {
        qjs.evaluate<Any?>(script, fileName)?.toString()
    } catch (error: QuickJsException) {
        if (budget != null && (error is QuickJsInterruptedException ||
                error.message?.contains("out of memory", true) == true ||
                error.message?.contains("stack overflow", true) == true ||
                (error.message == null && qjs.memoryUsage.mallocSize >= qjs.memoryLimit * 8 / 10))) {
            throw budget.fail(LNReaderResourceLimitException("LNReader exceeded its staged JS memory/CPU budget", error))
        }
        throw LNReaderJsException(error.message ?: "JavaScript error", error)
    }

    override fun defineFunction(name: String, body: (List<String?>) -> String?) {
        qjs.defineBinding(name, FunctionBinding<String?> { args -> body(args.map { it?.toString() }) })
    }

    @Volatile
    var closedSuccessfully: Boolean = false
        private set
    private var closeAttempted = false

    @Synchronized
    override fun close() {
        if (closeAttempted) return
        closeAttempted = true
        // quickjs-kt 1.0.15 interrupts and waits on the native JS lock before freeing the runtime.
        qjs.close()
        closedSuccessfully = true
    }

    private companion object {
        const val MAX_STACK_SIZE = 1L shl 20 // 1 MB
        const val MEMORY_LIMIT = 64L shl 20 // 64 MB
    }
}

/**
 * Plugin requests on the app's OkHttp client, tagged with the source so its interceptors (User-Agent, Cloudflare,
 * cookies) apply. A Cloudflare 403 that the interceptors did not classify becomes a [CloudFlareProtectedException]
 * carrying the request, and interceptor exceptions asking for a browser end the plugin call.
 */
internal class OkHttpLNReaderHttp(
    private val client: OkHttpClient,
    private val source: ContentSource?,
    private val budget: LNReaderResourceBudget? = null,
) : LNReaderHttp {
    override suspend fun execute(request: LNReaderHttpRequest): LNReaderHttpResponse {
        val headers = Headers.Builder().apply { request.headers.forEach { (name, value) -> add(name, value) } }.build()
        val contentType = headers["Content-Type"]?.toMediaTypeOrNull()
        val body = request.body?.toRequestBody(contentType)
            ?: if (request.method == "POST" || request.method == "PUT") ByteArray(0).toRequestBody(contentType) else null
        val built = Request.Builder()
            .url(request.url)
            .headers(headers)
            .method(request.method, body)
            .apply { source?.let { tag(ContentSource::class.java, it) } }
            .build()
        return withContext(Dispatchers.IO) {
            client.newCall(built).await().use { response ->
            LNReaderHttpResponse(
                status = response.code,
                statusText = response.message,
                finalUrl = response.request.url.toString(),
                headers = response.headers.map { (name, value) -> name to value },
                body = response.body?.let { body ->
                    if (budget == null) body.bytes() else readBoundedLNReaderBody(body, budget)
                } ?: ByteArray(0),
            )
            }
        }
    }

    override fun decode(bytes: ByteArray, charset: String): String? =
        runCatching { String(bytes, java.nio.charset.Charset.forName(charset)) }.getOrNull()

    override fun challengeFor(request: LNReaderHttpRequest, response: LNReaderHttpResponse): Exception? {
        // A 403 served by Cloudflare that the interceptor could not classify as a challenge (e.g. a plain
        // "Forbidden" page on a POST) would otherwise reach the plugin as a generic failure.
        if (response.status != 403 || response.headers.none { it.first.equals("cf-ray", ignoreCase = true) }) return null
        val headers = Headers.Builder().apply { request.headers.forEach { (name, value) -> add(name, value) } }.build()
        return CloudFlareProtectedException(
            url = CloudFlareHelper.getBrowserChallengeUrl(request.url),
            source = source,
            headers = headers,
            method = request.method,
            body = request.body?.decodeToString(),
            originalUrl = request.url,
        )
    }

    override fun fatalOf(error: Exception): Exception? = LNReaderResourceLimitException.find(error) ?: lnReaderVerificationOf(error)
}

/**
 * Read at most one bounded decompressed response plus one detection byte, before materialising an array.
 * OkHttp transparent gzip gives the decompressed body source; unknown content-length is bounded too.
 */
internal suspend fun readBoundedLNReaderBody(body: ResponseBody, budget: LNReaderResourceBudget): ByteArray {
    val limit = budget.maxResponseBytes
    fun exceeded(): Nothing = throw budget.fail(
        LNReaderResourceLimitException("LNReader response exceeds the staged $limit-byte limit"),
    )
    if (body.contentLength() > limit) exceeded()
    val buffer = Buffer()
    val source = body.source()
    while (true) {
        currentCoroutineContext().ensureActive()
        budget.throwIfFailed()
        val read = source.read(buffer, minOf(8_192L, limit - buffer.size + 1))
        if (read == -1L) break
        if (buffer.size > limit) exceeded()
    }
    return buffer.readByteArray()
}

/**
 * The browser verification behind [error] (a Cloudflare challenge or another interactive step, anywhere in its cause
 * chain), if any. It ends the plugin call and must reach the caller, which opens the browser: never swallowed by a
 * retry, an alternate path or a cached fallback.
 */
internal fun lnReaderVerificationOf(error: Throwable): Exception? =
    generateSequence(error) { it.cause }.firstOrNull {
        it.javaClass.name.contains("CloudFlare") || it.javaClass.name.contains("InteractiveAction")
    } as? Exception

/** Rethrows [error] when no retry or fallback may handle it: cancellation, or a browser verification. */
internal fun rethrowLNReaderFatal(error: Throwable) {
    if (error is kotlinx.coroutines.CancellationException) throw error
    LNReaderResourceLimitException.find(error)?.let { throw it }
    lnReaderVerificationOf(error)?.let { throw it }
}

/** `@libs/storage` in [LNReaderPluginStorage]'s SharedPreferences, under the layout Android has always used. */
internal class AndroidLNReaderStorage(context: Context) : LNReaderStorage {
    private val prefs = LNReaderPluginStorage(context)
    override fun get(pluginId: String, key: String): String? = prefs.getRaw(pluginId, key)
    override fun set(pluginId: String, key: String, item: String) = prefs.setRaw(pluginId, key, item)
    override fun delete(pluginId: String, key: String) = prefs.delete(pluginId, key)
    override fun keys(pluginId: String): List<String> = prefs.keys(pluginId)
}

/** `@libs/aes` through JCE; a wrong tag (`AEADBadTagException`) gives null. */
internal object JceLNReaderCrypto : LNReaderCrypto {
    override fun aesGcmDecrypt(key: ByteArray, iv: ByteArray, data: ByteArray): ByteArray? = runCatching {
        Cipher.getInstance("AES/GCM/NoPadding")
            .apply { init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv)) }
            .doFinal(data)
    }.getOrElse { error ->
        Log.e("LNReaderCrypto", "AES-GCM decrypt failed: ${error.message}")
        null
    }
}
