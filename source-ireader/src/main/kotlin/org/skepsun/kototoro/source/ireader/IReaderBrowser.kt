package org.skepsun.kototoro.source.ireader

import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import ireader.core.http.BrowserEngineInterface
import ireader.core.http.BrowserResult
import ireader.core.http.DEFAULT_USER_AGENT
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response
import org.skepsun.kototoro.core.source.SourceBrowserSession
import org.skepsun.kototoro.core.source.SourceChallengeException
import java.io.IOException
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.Continuation
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.intrinsics.startCoroutineUninterceptedOrReturn

/**
 * What the embedding platform adds to IReader's networking: the browser identity, the page it last had to verify,
 * and a real browser to render pages for IReader's `BrowserEngine`. Desktop JVMs and tests use [None].
 */
interface IReaderBrowserPlatform {
    /** The User-Agent the platform's browser sends; IReader requests without their own use it, so clearance fits. */
    val userAgent: String? get() = null

    /** The page the platform's own challenge handling met for [url]'s site, with the User-Agent it was asked with. */
    fun challengeSession(url: String): SourceBrowserSession? = null

    /**
     * [url] rendered by a real browser (scripts run, waiting up to [timeoutMillis] for [selector] when given); null
     * when the platform has no browser, so the page is fetched over HTTP instead.
     */
    fun render(url: String, headers: Map<String, String>, userAgent: String, selector: String?, timeoutMillis: Long):
        IReaderRenderedPage? = null

    object None : IReaderBrowserPlatform
}

data class IReaderRenderedPage(val html: String, val statusCode: Int = 200)

/**
 * Browser verifications IReader requests met, by host. Extensions often turn a challenged response into an empty
 * list or their own error, so a runtime call that fails (or finds nothing) after a challenge was recorded for its
 * site reports the challenge instead, and the client's verification flow can clear it.
 */
internal class IReaderChallenges {
    private class Entry(val session: SourceBrowserSession, val at: Long)

    private val entries = ConcurrentHashMap<String, Entry>()

    fun record(url: String, userAgent: String?) {
        val host = url.toHttpUrlOrNull()?.host ?: return
        entries[host] = Entry(SourceBrowserSession(url, userAgent), System.nanoTime())
    }

    fun clear(url: String) {
        url.toHttpUrlOrNull()?.host?.let(entries::remove)
    }

    /** One runtime call's window, see [begin]. */
    class CallWindow internal constructor(val since: Long) {
        /** Another runtime call ran at some point during this one, so challenges must be matched to its site. */
        @Volatile
        var overlapped: Boolean = false
            internal set
    }

    private val active = LinkedHashSet<CallWindow>()

    /** Opens a runtime call's window; pass it to [since] and close it with [end]. */
    fun begin(): CallWindow = synchronized(active) {
        val window = CallWindow(System.nanoTime())
        if (active.isNotEmpty()) {
            window.overlapped = true
            active.forEach { it.overlapped = true }
        }
        active += window
        window
    }

    fun end(window: CallWindow) {
        synchronized(active) { active -= window }
    }

    /**
     * The newest challenge recorded during [window] for the site of [host]. Alone, a call takes any challenge (an
     * extension's API or CDN host may differ from its `baseUrl`); while other calls overlap, only one on the same
     * registrable domain (eTLD+1), so concurrent calls across sources never inherit another source's challenge.
     */
    fun since(window: CallWindow, host: String?): SourceBrowserSession? =
        since(window.since, host, anyHost = !window.overlapped)

    /** The newest challenge recorded at or after [since] (a [System.nanoTime] value) matching [host]'s site. */
    fun since(since: Long, host: String?, anyHost: Boolean = false): SourceBrowserSession? {
        if (host == null && !anyHost) return null
        return entries.entries
            .filter { (entryHost, entry) -> entry.at - since >= 0 && (anyHost || sameSite(entryHost, host!!)) }
            .maxByOrNull { it.value.at }
            ?.value?.session
    }

    fun session(url: String): SourceBrowserSession? = url.toHttpUrlOrNull()?.host?.let { entries[it]?.session }

    /**
     * Records challenges on IReader's requests: a [SourceChallengeException] the platform's own interceptor raised
     * (iOS), or a Cloudflare-style answer reaching the extension (hosts without such an interceptor).
     */
    fun interceptor(): Interceptor = Interceptor { chain ->
        val request = chain.request()
        val response = try {
            chain.proceed(request)
        } catch (error: IOException) {
            challengeIn(error)?.let { record(request.url.toString(), request.header("User-Agent")) }
            throw error
        }
        if (isChallenge(response)) record(response.request.url.toString(), response.request.header("User-Agent"))
        response
    }

    companion object {
        fun challengeIn(error: Throwable?): SourceChallengeException? {
            var current = error
            var depth = 0
            while (current != null && depth++ < 16) {
                if (current is SourceChallengeException) return current
                current = current.cause?.takeIf { it !== current }
            }
            return null
        }

        /** Same host, or the same registrable domain (`api.site.com` and `www.site.com`); IPs only match exactly. */
        internal fun sameSite(a: String, b: String): Boolean {
            val left = a.lowercase()
            val right = b.lowercase()
            if (left == right) return true
            val leftSite = registrableDomain(left) ?: return false
            return leftSite == registrableDomain(right)
        }

        private fun registrableDomain(host: String): String? =
            "https://$host/".toHttpUrlOrNull()?.topPrivateDomain()

        /** Cloudflare's interstitial: 403/503 marked `cf-mitigated`, or served by Cloudflare with its challenge page. */
        fun isChallenge(response: Response): Boolean {
            if (response.code != 403 && response.code != 503) return false
            if (response.header("cf-mitigated").equals("challenge", ignoreCase = true)) return true
            if (response.header("Server")?.contains("cloudflare", ignoreCase = true) != true) return false
            val body = runCatching { response.peekBody(64 * 1024).string() }.getOrDefault("")
            return isChallengeHtml(body)
        }

        /** Cloudflare's interstitial document, whatever HTTP status the browser or client saw it with. */
        fun isChallengeHtml(html: String): Boolean =
            CHALLENGE_MARKERS.any { html.contains(it, ignoreCase = true) }

        private val CHALLENGE_MARKERS = listOf("Just a moment", "challenge-platform", "cf-browser-verification", "cf_chl_")
    }
}

/**
 * Stands in for IReader's `BrowserEngine.fetch`: the desktop `BrowserEngine` (a final class) fetches with a client of
 * its own, outside the platform's cookies, User-Agent and challenge handling, and renders nothing. [IReaderClassLoader]
 * points extensions' calls here; the platform's browser renders the page when it has one, otherwise the shared client
 * fetches it. Failures (a challenge in particular) reach the runtime instead of becoming an error result.
 */
object IReaderBrowserBridge {
    internal const val OWNER = "org/skepsun/kototoro/source/ireader/IReaderBrowserBridge"
    private val clients: MutableMap<BrowserEngineInterface, IReaderHttpClients> =
        Collections.synchronizedMap(WeakHashMap())

    internal fun register(engine: BrowserEngineInterface, owner: IReaderHttpClients) { clients[engine] = owner }

    @JvmStatic
    suspend fun fetch(
        engine: BrowserEngineInterface,
        url: String,
        selector: String?,
        headers: Map<String, String>,
        timeout: Long,
        userAgent: String,
    ): BrowserResult {
        val owner = clients[engine] ?: return engine.fetch(url, selector, headers, timeout, userAgent)
        val settings = coroutineContext[IReaderCallSettings]
        val agent = userAgent.takeUnless { it.isBlank() || it == DEFAULT_USER_AGENT } ?: settings?.userAgent
            ?: owner.platform.userAgent ?: userAgent.ifBlank { DEFAULT_USER_AGENT }
        val address = settings?.site?.toSiteUrl(url) ?: url
        owner.platform.render(address, headers, agent, selector, timeout)?.let { page ->
            if (IReaderChallenges.isChallengeHtml(page.html)) {
                owner.challenges.record(address, agent)
                throw SourceChallengeException(address)
            }
            return BrowserResult(settings?.site?.toOriginal(page.html) ?: page.html, statusCode = page.statusCode)
        }
        val response = owner.default.get(url) {
            headers.forEach { (name, value) -> header(name, value) }
            if (headers.keys.none { it.equals("User-Agent", ignoreCase = true) }) header("User-Agent", agent)
        }
        return BrowserResult(response.bodyAsText(), statusCode = response.status.value)
    }

    /** The interface's `fetch$default`: fills the arguments [mask] marks with their declared defaults. */
    @JvmStatic
    fun fetchDefault(
        engine: BrowserEngineInterface, url: String, selector: String?, headers: Map<String, String>?, timeout: Long,
        userAgent: String?, continuation: Continuation<BrowserResult>, mask: Int, @Suppress("UNUSED_PARAMETER") marker: Any?,
    ): Any? {
        val block: suspend () -> BrowserResult = {
            fetch(
                engine, url,
                if (mask and 0x2 != 0) null else selector,
                if (mask and 0x4 != 0) emptyMap() else headers.orEmpty(),
                if (mask and 0x8 != 0) 50_000L else timeout,
                if (mask and 0x10 != 0) DEFAULT_USER_AGENT else userAgent ?: DEFAULT_USER_AGENT,
            )
        }
        return block.startCoroutineUninterceptedOrReturn(continuation)
    }
}
