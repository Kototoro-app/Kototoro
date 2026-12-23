package org.skepsun.kototoro.ios

import kotlinx.coroutines.suspendCancellableCoroutine
import org.skepsun.kototoro.lnreader.LNReaderWebView
import org.skepsun.kototoro.lnreader.LNReaderCookieJar
import kotlin.coroutines.resume

/**
 * The app's hidden WKWebView, for an LNReader plugin's `fetchViaWebview` (`@libs/fetch`). Implemented in Swift: the
 * view is created on the main thread with [userAgent] and a fresh, non-persistent website data store holding only the
 * cookies that plugin's HTTP requests to the page would carry (as `Set-Cookie` lines); the page's own cookies are
 * handed back for the shared runtime to keep with that plugin's.
 */
interface IosLNReaderWebRenderer {
    /**
     * Loads [url], waits for [waitForSelector] (when given) up to [timeoutMillis], then [settleMillis] before reading
     * the page's HTML. [completion] gets the HTML (null when the page did not load) and the page's `Set-Cookie` lines.
     * Called from a background thread; [completion] may be called on any thread. May return a cancel callback.
     */
    fun render(
        url: String,
        waitForSelector: String?,
        timeoutMillis: Long,
        settleMillis: Long,
        userAgent: String?,
        cookies: List<String>,
        completion: (String?, List<String>) -> Unit,
    ): (() -> Unit)?
}

/** Renders with the cookies of [cookies], which the runtime narrows to one plugin's partition ([withCookies]). */
class IosLNReaderWebView(
    private val renderer: IosLNReaderWebRenderer,
    private val cookies: LNReaderCookieJar,
) : LNReaderWebView {
    override fun withCookies(cookies: LNReaderCookieJar): LNReaderWebView = IosLNReaderWebView(renderer, cookies)

    override suspend fun render(
        url: String,
        waitForSelector: String?,
        timeoutMillis: Long,
        settleMillis: Long,
        userAgent: String?,
    ): String? = suspendCancellableCoroutine { continuation ->
        try {
            val cancel = renderer.render(
                url, waitForSelector, timeoutMillis, settleMillis, userAgent, cookies.export(url),
            ) { html, lines ->
                if (lines.isNotEmpty()) cookies.import(url, lines)
                if (continuation.isActive) continuation.resume(html)
            }
            continuation.invokeOnCancellation { cancel?.invoke() }
        } catch (_: Exception) {
            if (continuation.isActive) continuation.resume(null)
        }
    }
}
