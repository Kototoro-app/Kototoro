package org.skepsun.kototoro.core.lnreader

import android.content.Context
import android.util.Log
import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.QuickJsException
import com.dokar.quickjs.binding.FunctionBinding
import eu.kanade.tachiyomi.network.await
import kotlinx.coroutines.Dispatchers
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.skepsun.kototoro.core.exceptions.CloudFlareProtectedException
import org.skepsun.kototoro.lnreader.LNReaderCrypto
import org.skepsun.kototoro.lnreader.LNReaderHttp
import org.skepsun.kototoro.lnreader.LNReaderHttpRequest
import org.skepsun.kototoro.lnreader.LNReaderHttpResponse
import org.skepsun.kototoro.lnreader.LNReaderJsEngine
import org.skepsun.kototoro.lnreader.LNReaderJsException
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
internal class QuickJsLNReaderEngine : LNReaderJsEngine {
    private val qjs = QuickJs.create(jobDispatcher = Dispatchers.Default).apply {
        maxStackSize = MAX_STACK_SIZE
        memoryLimit = MEMORY_LIMIT
    }

    override suspend fun evaluate(script: String, fileName: String): String? = try {
        qjs.evaluate<Any?>(script, fileName)?.toString()
    } catch (error: QuickJsException) {
        throw LNReaderJsException(error.message ?: "JavaScript error", error)
    }

    override fun defineFunction(name: String, body: (List<String?>) -> String?) {
        qjs.defineBinding(name, FunctionBinding<String?> { args -> body(args.map { it?.toString() }) })
    }

    override fun close() = qjs.close()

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
        return client.newCall(built).await().use { response ->
            LNReaderHttpResponse(
                status = response.code,
                statusText = response.message,
                finalUrl = response.request.url.toString(),
                headers = response.headers.map { (name, value) -> name to value },
                body = response.body?.bytes() ?: ByteArray(0),
            )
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

    override fun fatalOf(error: Exception): Exception? = lnReaderVerificationOf(error)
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
    lnReaderVerificationOf(error)?.let { throw it }
}

/**
 * The chapters of a novel paged through `parsePage` (pages 1..[totalPages]): each page gets three attempts with a
 * growing pause; after a page fails for good the pages read so far are kept. Cancellation and browser verifications
 * end it at once instead of counting as a failed attempt.
 */
internal suspend fun <T> collectLNReaderChapterPages(
    totalPages: Int,
    log: (String) -> Unit = {},
    pause: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) },
    fetchPage: suspend (Int) -> List<T>,
): List<T> {
    val chapters = mutableListOf<T>()
    for (page in 1..totalPages) {
        var success = false
        var retries = 0
        while (!success && retries < 3) {
            try {
                val pageChapters = fetchPage(page)
                chapters.addAll(pageChapters)
                log("parsePage($page/$totalPages) returned ${pageChapters.size} chapters")
                success = true
            } catch (e: Exception) {
                rethrowLNReaderFatal(e)
                retries++
                log("parsePage($page) attempt $retries failed: ${e.message}")
                if (retries >= 3) {
                    log("parsePage($page) failed 3 times, giving up on remaining pages.")
                    break
                }
                pause(1000L * retries)
            }
        }
        if (!success) break
        if (page < totalPages) pause(300L)
    }
    return chapters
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
