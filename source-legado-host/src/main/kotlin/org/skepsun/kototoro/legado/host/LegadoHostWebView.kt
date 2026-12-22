package org.skepsun.kototoro.legado.host

import org.skepsun.kototoro.core.javascript.LegadoBrowserResult
import org.skepsun.kototoro.core.parser.legado.runtime.LegadoHttpResponse

/**
 * WebView operations Legado sources ask for (`webView: true`, `webJs`, `sourceRegex`, `java.webView`). A host that has
 * no WebView (the desktop app) passes none and those calls fail as unsupported; iOS answers from its WKWebView bridge.
 * Headers carry the source's User-Agent and cookies; the host's cookie jar is shared with the client's requests.
 */
interface LegadoHostWebView {
    suspend fun getWithWebView(
        url: String,
        headers: Map<String, String>,
        delayMs: Long,
        webJs: String?,
        sourceRegex: String? = null,
        overrideUrlRegex: String? = null,
    ): LegadoHttpResponse

    suspend fun loadHtmlWithWebView(
        html: String,
        baseUrl: String,
        delayMs: Long,
        webJs: String?,
        userAgent: String?,
    ): String?

    suspend fun getWebViewOverrideUrl(
        url: String,
        headers: Map<String, String>,
        delayMs: Long,
        webJs: String?,
        overrideUrlRegex: String,
    ): LegadoHttpResponse?
}

/**
 * The visible in-app browser scripts open with `java.startBrowser` / `java.startBrowserAwait` (and login flows). The
 * host supplies it with the same cookie store as [LegadoHostWebView]; desktop passes none.
 */
interface LegadoHostBrowser {
    /** Opens the browser and blocks until the user finishes or closes it; null when nothing came back. */
    fun startBrowserAwait(url: String, title: String, refetchAfterSuccess: Boolean, html: String?): LegadoBrowserResult?

    /** Opens the browser without waiting for the user. */
    fun startBrowser(url: String, title: String, html: String?)
}
