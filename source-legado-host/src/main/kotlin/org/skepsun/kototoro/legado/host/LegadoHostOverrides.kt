package org.skepsun.kototoro.legado.host

import okhttp3.OkHttpClient
import org.json.JSONObject
import org.skepsun.kototoro.core.javascript.LegadoBrowserResult
import org.skepsun.kototoro.core.parser.legado.runtime.LegadoHttpResponse
import org.skepsun.kototoro.core.parser.legado.runtime.LegadoPlanHttpExecutor
import org.skepsun.kototoro.core.source.SourceHostSettings
import org.skepsun.kototoro.core.source.SourceSite
import org.skepsun.kototoro.source.host.HostSites

/**
 * The User-Agent and address the user chose for a book source, applied around its rules and scripts: they, and the
 * variables and login data kept under `bookSourceUrl`, go on with the source's own address.
 */
class LegadoHostOverrides(internal val settings: SourceHostSettings) {
    fun site(source: LegadoHostSource): SourceSite? = settings.site(source.id, source.config.bookSourceUrl)

    fun userAgent(source: LegadoHostSource): String? = settings.userAgent(source.id)

    fun client(client: OkHttpClient, source: LegadoHostSource): OkHttpClient {
        val site = site(source) ?: return client
        return client.newBuilder().cookieJar(HostSites.cookies(client.cookieJar, site)).apply {
            interceptors().add(0) { chain -> HostSites.response(chain.proceed(HostSites.request(chain.request(), site)), site) }
        }.build()
    }

    fun webView(webView: LegadoHostWebView?, source: LegadoHostSource): LegadoHostWebView? {
        val site = site(source)
        return if (webView == null || site == null) webView else MovedWebView(webView, site)
    }

    fun browser(browser: LegadoHostBrowser?, source: LegadoHostSource): LegadoHostBrowser? {
        val site = site(source)
        return if (browser == null || site == null) browser else MovedBrowser(browser, site)
    }

    /** [source] with the chosen User-Agent in place of its `header`'s, which requests, scripts and browsers all read. */
    internal fun apply(source: LegadoHostSource): LegadoHostSource {
        val agent = userAgent(source) ?: return source
        val raw = source.config.header
        val headers = LegadoPlanHttpExecutor.parseHeaderJson(raw)
        // Headers computed by a script stay; their requests take the agent as the default.
        if (headers.isEmpty() && !raw.isNullOrBlank() && raw.trim() != "{}") return source
        val changed = headers.filterKeys { !it.equals("User-Agent", ignoreCase = true) } + ("User-Agent" to agent)
        return source.copy(config = source.config.copy(header = JSONObject(changed).toString()))
    }

    private class MovedWebView(private val view: LegadoHostWebView, private val site: SourceSite) : LegadoHostWebView {
        override suspend fun getWithWebView(
            url: String, headers: Map<String, String>, delayMs: Long, webJs: String?, sourceRegex: String?,
            overrideUrlRegex: String?,
        ) = view.getWithWebView(
            site.toSiteUrl(url), headers.moved(), delayMs, webJs, sourceRegex, overrideUrlRegex,
        ).original()

        override suspend fun loadHtmlWithWebView(
            html: String, baseUrl: String, delayMs: Long, webJs: String?, userAgent: String?,
        ) = view.loadHtmlWithWebView(site.toSite(html), site.toSiteUrl(baseUrl), delayMs, webJs, userAgent)
            ?.let(site::toOriginal)

        override suspend fun getWebViewOverrideUrl(
            url: String, headers: Map<String, String>, delayMs: Long, webJs: String?, overrideUrlRegex: String,
        ) = view.getWebViewOverrideUrl(site.toSiteUrl(url), headers.moved(), delayMs, webJs, overrideUrlRegex)?.original()

        private fun Map<String, String>.moved() = mapValues { (name, value) ->
            if (name.equals("Referer", true) || name.equals("Origin", true)) site.toSite(value) else value
        }

        private fun LegadoHttpResponse.original() = copy(url = site.toOriginal(url), body = site.toOriginal(body))
    }

    private class MovedBrowser(private val browser: LegadoHostBrowser, private val site: SourceSite) : LegadoHostBrowser {
        override fun startBrowserAwait(
            url: String, title: String, refetchAfterSuccess: Boolean, html: String?,
        ): LegadoBrowserResult? =
            browser.startBrowserAwait(site.toSiteUrl(url), title, refetchAfterSuccess, html?.let(site::toSite))
                ?.let { LegadoBrowserResult(site.toOriginal(it.url), site.toOriginal(it.html)) }

        override fun startBrowser(url: String, title: String, html: String?) =
            browser.startBrowser(site.toSiteUrl(url), title, html?.let(site::toSite))
    }
}
