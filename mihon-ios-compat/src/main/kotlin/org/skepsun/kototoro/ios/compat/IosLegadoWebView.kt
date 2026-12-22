package org.skepsun.kototoro.ios.compat

import android.content.Context
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.skepsun.kototoro.core.javascript.LegadoBrowserResult
import org.skepsun.kototoro.core.parser.legado.runtime.LegadoHttpResponse
import org.skepsun.kototoro.legado.host.LegadoHostBrowser
import org.skepsun.kototoro.legado.host.LegadoHostWebView
import java.io.IOException
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Legado's WebView requests and in-app browser on iOS. Hidden loads and script evaluation use the WKWebView behind the
 * `android.webkit.WebView` shim ([IosWebViewProvider]) with the compatibility main Looper; the visible browser is an
 * app-side operation (`browser.present` / `browser.await` in `ExtensionWebKit.swift`). Both share WebKit's default
 * cookie store, which is kept in step with the source client's cookie jar, and use the source's User-Agent.
 */
internal class IosLegadoWebView(
    private val context: Context,
    private val cookieJar: CookieJar,
    private val defaultUserAgent: () -> String,
) : LegadoHostWebView, LegadoHostBrowser {
    override suspend fun getWithWebView(
        url: String,
        headers: Map<String, String>,
        delayMs: Long,
        webJs: String?,
        sourceRegex: String?,
        overrideUrlRegex: String?,
    ): LegadoHttpResponse {
        if (!IosWebKit.isAvailable) throw UnsupportedOperationException("WKWebView is not connected")
        if (!sourceRegex.isNullOrBlank() || !overrideUrlRegex.isNullOrBlank()) {
            return sniff(url, headers, sourceRegex, overrideUrlRegex, webJs, delayMs)
                ?: LegadoHttpResponse(url, "", 500)
        }
        val html = loadPageHtml(url, headers, delayMs, webJs)
        return LegadoHttpResponse(url, html, 200)
    }

    override suspend fun getWebViewOverrideUrl(
        url: String,
        headers: Map<String, String>,
        delayMs: Long,
        webJs: String?,
        overrideUrlRegex: String,
    ): LegadoHttpResponse? {
        if (!IosWebKit.isAvailable) throw UnsupportedOperationException("WKWebView is not connected")
        return sniff(url, headers, null, overrideUrlRegex, webJs, delayMs)
    }

    override suspend fun loadHtmlWithWebView(
        html: String,
        baseUrl: String,
        delayMs: Long,
        webJs: String?,
        userAgent: String?,
    ): String? {
        if (!IosWebKit.isAvailable) throw UnsupportedOperationException("WKWebView is not connected")
        val webView = createWebView(userAgent?.takeIf(String::isNotBlank) ?: defaultUserAgent())
        return try {
            awaitLoad(webView) { webView.loadDataWithBaseURL(baseUrl, html, "text/html", "UTF-8", null) }
            importCookies(baseUrl)
            if (delayMs > 0) delay(delayMs)
            evaluate(webView, webJs?.takeIf(String::isNotBlank) ?: OUTER_HTML)
        } finally {
            runCatching { webView.destroy() }
        }
    }

    private suspend fun loadPageHtml(url: String, headers: Map<String, String>, delayMs: Long, webJs: String?): String {
        val agent = headers.entries.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }?.value
        val webView = createWebView(agent ?: defaultUserAgent())
        return try {
            exportCookies(url)
            awaitLoad(webView) {
                if (headers.isEmpty()) webView.loadUrl(url) else webView.loadUrl(url, headers)
            }
            importCookies(webView.url ?: url, url)
            if (delayMs > 0) delay(delayMs)
            val custom = webJs?.takeIf(String::isNotBlank)
            val extraction = custom ?: OUTER_HTML
            var result = ""
            var attempts = 0
            while (attempts < MAX_CONTENT_ATTEMPTS) {
                result = evaluate(webView, extraction)
                if (custom != null) break
                if (evaluate(webView, CONTENT_READY_JS) == "true") break
                attempts++
                if (attempts < MAX_CONTENT_ATTEMPTS) delay(1000)
            }
            result
        } finally {
            runCatching { webView.destroy() }
        }
    }

    /** Android's sniff: wait for a URL matching `sourceRegex` / `overrideUrlRegex`; null when none appears. */
    private suspend fun sniff(
        url: String,
        headers: Map<String, String>,
        sourceRegex: String?,
        overrideUrlRegex: String?,
        javaScript: String?,
        delayMs: Long,
    ): LegadoHttpResponse? {
        val source = sourceRegex?.takeIf(String::isNotBlank)?.let { runCatching { Regex(it) }.getOrNull() }
        val override = overrideUrlRegex?.takeIf(String::isNotBlank)?.let { runCatching { Regex(it) }.getOrNull() }
        val agent = headers.entries.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }?.value
        val webView = createWebView(agent ?: defaultUserAgent())
        try {
            exportCookies(url)
            return withTimeoutOrNull(SNIFF_TIMEOUT_MS) {
                suspendCancellableCoroutine { continuation ->
                    val finished = AtomicBoolean(false)
                    val idleJob = AtomicReference<Job?>(null)
                    fun finish(result: LegadoHttpResponse?) {
                        idleJob.getAndSet(null)?.cancel()
                        if (finished.compareAndSet(false, true) && continuation.isActive) continuation.resume(result)
                    }
                    continuation.invokeOnCancellation { idleJob.getAndSet(null)?.cancel() }
                    fun matches(candidate: String): Boolean =
                        override?.matches(candidate) == true || source?.matches(candidate) == true
                    webView.webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                            val candidate = request?.url?.toString().orEmpty()
                            if (matches(candidate)) finish(LegadoHttpResponse(url, candidate, 200))
                            return null
                        }

                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                            val candidate = request?.url?.toString().orEmpty()
                            if (matches(candidate)) {
                                finish(LegadoHttpResponse(url, candidate, 200))
                                return true
                            }
                            return false
                        }

                        override fun onPageFinished(view: WebView?, loadedUrl: String?) {
                            if (finished.get()) return
                            val job = CoroutineScope(Dispatchers.IO).launch {
                                val script = javaScript?.takeIf(String::isNotBlank)
                                if (script != null) runCatching { evaluate(webView, script) }
                                delay(1000 + delayMs.coerceAtLeast(0))
                                finish(null)
                            }
                            idleJob.getAndSet(job)?.cancel()
                        }
                    }
                    if (headers.isEmpty()) webView.loadUrl(url) else webView.loadUrl(url, headers)
                }
            }.also { importCookies(url) }
        } finally {
            runCatching { webView.destroy() }
        }
    }

    override fun startBrowserAwait(
        url: String,
        title: String,
        refetchAfterSuccess: Boolean,
        html: String?,
    ): LegadoBrowserResult? {
        if (!IosWebKit.isAvailable) throw UnsupportedOperationException("WKWebView is not connected")
        exportCookies(url)
        val answer = runCatching {
            IosWebKit.command(
                "browser.await",
                payload = IosWebKit.payload(
                    "url" to url, "title" to title, "html" to html, "userAgent" to defaultUserAgent(),
                ),
            )
        }.getOrNull().orEmpty()
        if (answer.isBlank()) {
            importCookies(url)
            return null
        }
        val objectAnswer = runCatching { IosWebKit.json.parseToJsonElement(answer) as? JsonObject }.getOrNull()
        val finalUrl = objectAnswer?.get("url")?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank) ?: url
        val finalHtml = objectAnswer?.get("html")?.jsonPrimitive?.contentOrNull.orEmpty()
        importCookies(finalUrl, url)
        return LegadoBrowserResult(finalUrl, finalHtml)
    }

    override fun startBrowser(url: String, title: String, html: String?) {
        if (!IosWebKit.isAvailable) throw UnsupportedOperationException("WKWebView is not connected")
        exportCookies(url)
        IosWebKit.command(
            "browser.present",
            payload = IosWebKit.payload(
                "url" to url, "title" to title, "html" to html, "userAgent" to defaultUserAgent(),
            ),
        )
    }

    private fun createWebView(userAgent: String): WebView =
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.userAgentString = userAgent
            webViewClient = WebViewClient()
        }

    private suspend fun awaitLoad(webView: WebView, start: () -> Unit) {
        withTimeout(LOAD_TIMEOUT_MS) {
            suspendCancellableCoroutine<Unit> { continuation ->
                webView.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, loadedUrl: String?) {
                        if (continuation.isActive) continuation.resume(Unit)
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        error: WebResourceError?,
                    ) {
                        if (request?.isForMainFrame == true && continuation.isActive) {
                            continuation.resumeWithException(IOException(error?.description?.toString() ?: "WebView load failed"))
                        }
                    }

                    override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                        if (continuation.isActive) {
                            continuation.resumeWithException(IOException("WebView render process gone"))
                        }
                        return true
                    }
                }
                start()
            }
        }
    }

    private suspend fun evaluate(webView: WebView, script: String): String =
        suspendCancellableCoroutine { continuation ->
            webView.evaluateJavascript(script) { value ->
                if (continuation.isActive) continuation.resume(decodeJsString(value))
            }
        }

    /** Swift returns `JSON.stringify(result)` (`"null"` for undefined); decode a string result like Android's JSONTokener. */
    private fun decodeJsString(value: String?): String {
        if (value.isNullOrBlank() || value == "null") return ""
        return runCatching {
            (IosWebKit.json.parseToJsonElement(value) as? JsonPrimitive)?.takeIf { it.isString }?.content
        }.getOrNull() ?: value
    }

    /** Copies the client jar's cookies for [url] into WebKit before a page loads. */
    private fun exportCookies(url: String) {
        val target = url.toHttpUrlOrNull() ?: return
        for (cookie in cookieJar.loadForRequest(target)) {
            if (cookie.expiresAt <= System.currentTimeMillis()) continue
            runCatching {
                IosWebKit.command("cookies.set", payload = IosWebKit.payload("url" to url, "header" to cookieHeader(cookie)))
            }
        }
    }

    private fun cookieHeader(cookie: Cookie): String = buildString {
        append(cookie.name).append('=').append(cookie.value)
        append("; Path=").append(cookie.path)
        append("; Domain=").append(cookie.domain)
        if (cookie.expiresAt < Long.MAX_VALUE) {
            append("; Expires=")
            append(DateTimeFormatter.RFC_1123_DATE_TIME.format(Instant.ofEpochMilli(cookie.expiresAt).atZone(ZoneOffset.UTC)))
        }
        if (cookie.secure) append("; Secure")
        if (cookie.httpOnly) append("; HttpOnly")
    }

    /** Copies WebKit's cookies for the given URLs into the client jar so later requests carry the clearance. */
    private fun importCookies(vararg urls: String) {
        for (url in urls.filter { it.startsWith("http", ignoreCase = true) }.distinct()) {
            val listed = runCatching {
                IosWebKit.json.parseToJsonElement(
                    IosWebKit.command("cookies.list", payload = IosWebKit.payload("url" to url)),
                )
            }.getOrNull() as? JsonArray ?: continue
            val target = url.toHttpUrlOrNull() ?: continue
            val parsed = listed.mapNotNull { item ->
                val cookie = item as? JsonObject ?: return@mapNotNull null
                val header = (cookie["header"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                val cookieUrl = (cookie["url"] as? JsonPrimitive)?.contentOrNull?.toHttpUrlOrNull() ?: target
                Cookie.parse(cookieUrl, header)
            }
            if (parsed.isNotEmpty()) cookieJar.saveFromResponse(target, parsed)
        }
    }

    private companion object {
        const val LOAD_TIMEOUT_MS = 60_000L
        const val SNIFF_TIMEOUT_MS = 60_000L
        const val MAX_CONTENT_ATTEMPTS = 30
        const val OUTER_HTML = "document.documentElement.outerHTML"
        const val CONTENT_READY_JS = """(function() {
            var el = document.getElementById('TextContent') || document.querySelector('#TextContent') || document.querySelector('.content') || document.querySelector('#content');
            if (!el) return false;
            var text = el.innerText || el.textContent || '';
            return text.trim().length > 100;
        })()"""
    }
}
