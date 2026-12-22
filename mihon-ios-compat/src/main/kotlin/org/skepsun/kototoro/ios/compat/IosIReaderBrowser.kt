package org.skepsun.kototoro.ios.compat

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import org.skepsun.kototoro.core.source.SourceBrowserSession
import org.skepsun.kototoro.parsers.network.UserAgents
import org.skepsun.kototoro.source.ireader.IReaderBrowserPlatform
import org.skepsun.kototoro.source.ireader.IReaderRenderedPage

/** The User-Agent of the app's WKWebView, shared by sources (their requests and verification pages). */
internal val iosWebKitUserAgent: String by lazy {
    if (IosWebKit.isAvailable) {
        runCatching { IosWebKit.command("userAgent.default") }.getOrNull()?.takeIf(String::isNotBlank)
            ?: UserAgents.CHROME_MOBILE
    } else {
        UserAgents.CHROME_MOBILE
    }
}

/**
 * What IReader extensions get from iOS: the WebKit identity, the challenged page the platform's Cloudflare
 * interceptor last saw, and a WKWebView page render for IReader's `BrowserEngine`. Cookies are the host client's jar
 * (and the shared WebKit cookie store), so a clearance works for both.
 */
internal class IosIReaderBrowser(
    private val client: OkHttpClient,
    private val command: (operation: String, view: Long, payload: JsonObject) -> String = { operation, view, payload ->
        IosWebKit.command(operation, view, payload)
    },
    private val isWebKitAvailable: () -> Boolean = { IosWebKit.isAvailable },
) : IReaderBrowserPlatform {
    override val userAgent: String get() = iosWebKitUserAgent

    override fun challengeSession(url: String): SourceBrowserSession? =
        client.interceptors.filterIsInstance<CloudflareInterceptor>().firstOrNull()?.session(url)

    override fun render(
        url: String,
        headers: Map<String, String>,
        userAgent: String,
        selector: String?,
        timeoutMillis: Long,
    ): IReaderRenderedPage? {
        if (!isWebKitAvailable()) return null
        val view = runCatching { command("create", 0L, JsonObject(emptyMap())).toLong() }.getOrNull() ?: return null
        try {
            exportCookies(url)
            command("configure", view, IosWebKit.payload("userAgent" to userAgent, "javaScript" to true))
            command("load", view, IosWebKit.payload(
                "url" to url,
                "headers" to buildJsonObject { headers.forEach { (name, value) -> put(name, value) } },
            ))
            val deadline = System.nanoTime() + timeoutMillis.coerceIn(1_000L, 60_000L) * 1_000_000L
            val script = renderScript(selector, waitForSelector = true)
            val finalScript = renderScript(null, waitForSelector = false)
            while (System.nanoTime() < deadline) {
                renderResult(view, script)?.let { return page(it) }
                Thread.sleep(120)
            }
            // A selector that never appeared still leaves the page itself worth reading.
            return renderResult(view, finalScript)?.let(::page)
        } finally {
            runCatching { command("destroy", view, JsonObject(emptyMap())) }
            importCookies(url)
        }
    }

    private fun renderResult(view: Long, script: String): Rendered? {
        val value = runCatching { command("evaluate", view, IosWebKit.payload("script" to script)) }
            .getOrNull() ?: return null
        if (value.isBlank() || value == "null") return null
        val result = runCatching { IosWebKit.json.parseToJsonElement(value).jsonObject }.getOrNull() ?: return null
        val html = result["html"]?.jsonPrimitive?.content ?: return null
        val status = result["status"]?.jsonPrimitive?.intOrNull ?: 200
        return Rendered(html, status)
    }

    private fun page(rendered: Rendered) = IReaderRenderedPage(rendered.html, rendered.status)

    private data class Rendered(val html: String, val status: Int)

    /** Cookies the host client already holds (a clearance or login) go into WebKit before the page loads. */
    private fun exportCookies(url: String) {
        val httpUrl = url.toHttpUrlOrNull() ?: return
        for (cookie in runCatching { client.cookieJar.loadForRequest(httpUrl) }.getOrDefault(emptyList())) {
            if (cookie.expiresAt <= System.currentTimeMillis() || !cookie.matches(httpUrl)) continue
            runCatching {
                command("cookies.set", 0L, IosWebKit.payload("url" to url, "header" to cookie.toString()))
            }
        }
    }

    /** Cookies the rendered page received (a clearance, a login) go back to the host client's jar. */
    private fun importCookies(url: String) {
        val httpUrl = url.toHttpUrlOrNull() ?: return
        val listed = runCatching {
            IosWebKit.json.parseToJsonElement(command("cookies.list", 0L, IosWebKit.payload("url" to url)))
        }.getOrNull() ?: return
        val cookies = (listed as? JsonArray).orEmpty().mapNotNull { item ->
            val entry = item as? JsonObject ?: return@mapNotNull null
            val header = entry["header"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val cookieUrl = entry["url"]?.jsonPrimitive?.content?.toHttpUrlOrNull() ?: httpUrl
            Cookie.parse(cookieUrl, header)
        }
        if (cookies.isNotEmpty()) runCatching { client.cookieJar.saveFromResponse(httpUrl, cookies) }
    }

    internal fun renderScript(selector: String?, waitForSelector: Boolean): String {
        val quoted = selector?.takeIf { it.isNotBlank() }?.let { JsonPrimitive(it).toString() } ?: "null"
        val requireSelector = waitForSelector && selector != null
        return """
            (function () {
              if (!location.href || location.href === 'about:blank') return null;
              if (document.readyState !== 'complete') return null;
              var selector = $quoted;
              if (selector && !document.querySelector(selector) && $requireSelector) return null;
              var nav = performance.getEntriesByType ? performance.getEntriesByType('navigation')[0] : null;
              return {
                html: document.documentElement ? document.documentElement.outerHTML : '',
                status: (nav && nav.responseStatus) ? nav.responseStatus : 200
              };
            })()
        """.trimIndent()
    }
}

