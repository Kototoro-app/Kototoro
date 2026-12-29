package org.skepsun.kototoro.cloudstream.runtime

import com.lagradost.cloudstream3.MainPageRequest
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Request
import org.skepsun.kototoro.cloudstream.model.CloudstreamSource
import org.skepsun.kototoro.core.source.SourceSite
import java.util.Collections
import java.util.WeakHashMap

/**
 * What the shared Cloudstream engine ([CloudstreamCatalog]) needs from its host. Android supplies its logging,
 * Cloudflare exceptions and WebView resolver; the Windows host lets its shared HTTP client clear challenges at the
 * network level, so its challenge hooks stay at the defaults.
 */
interface CloudstreamPlatform {
    val isDebug: Boolean get() = false
    fun debug(message: String) {}
    fun warn(message: String, error: Throwable? = null) {}
    fun error(message: String, error: Throwable? = null) {}

    /** Runs plugin code on behalf of [source]; its requests get the source's headers (see [CloudstreamRequestScope]). */
    suspend fun <T> withSource(source: CloudstreamSource, block: suspend () -> T): T =
        CloudstreamRequestScope.withSource(source, block)

    /**
     * Runs a `loadLinks` call. A host may let challenge pages through so the plugin can try its other mirrors, and
     * report the first challenge it saw for a retry after the plugin gave up.
     */
    suspend fun <T> withLoadLinks(block: suspend () -> T): CloudstreamLoadLinksExecution<T> =
        CloudstreamLoadLinksExecution(block(), null)

    /** The challenge, attributed to [source], that caused [error]; null when [error] is no challenge. */
    fun findChallenge(error: Throwable, source: CloudstreamSource): Throwable? = null

    /** Tries to clear [challenge]; true when the failed call is worth retrying. */
    suspend fun resolveChallenge(challenge: Throwable, url: String, stage: String): Boolean = false

    /** An episode ended up without links because of [error], which the caller only sees as "no links". */
    suspend fun linksFailed(error: Throwable) {}

    /**
     * The site is not being asked for this episode, or not only by this call: its links come with the episode, are
     * remembered from an earlier answer, or are being loaded by another call right now. Said before the first link.
     */
    suspend fun linksAtHand() {}

    /** A short description of the cookies sent to [url], for diagnostics. */
    fun cookieSummary(url: String): String = ""

    /** Debug-only diagnostics when a main page produced nothing at all. */
    suspend fun diagnoseEmptyMainPage(source: CloudstreamSource, request: MainPageRequest, slot: Int, page: Int) {}
}

data class CloudstreamLoadLinksExecution<T>(val value: T, val challenge: Throwable?)

/**
 * The Cloudstream source a plugin call runs for, carried across the plugin's threads, and the request headers a
 * source's requests get when the plugin leaves them out (User-Agent, its site as Referer, an Origin for POSTs) —
 * what the official app's requests carry.
 */
object CloudstreamRequestScope {
    private val currentSource = ThreadLocal<CloudstreamSource?>()
    /** The source each call was created for ([eventListenerFactory]); weak, so finished calls are not kept. */
    private val callSources = Collections.synchronizedMap(WeakHashMap<Call, CloudstreamSource>())

    /** The User-Agent for requests without one; Cloudstream's own by default. */
    @Volatile
    var userAgent: String? = null

    /** The User-Agent the user chose for a source, null for the default; the JVM hosts install their setting here. */
    @Volatile
    var userAgentOverride: (CloudstreamSource) -> String? = { null }

    /** Where the user moved a source to, null while it is at its plugin's own address. */
    @Volatile
    var siteOverride: (CloudstreamSource) -> SourceSite? = { null }

    /**
     * What a request of [source] declaring [declared] sends: the user's choice in place of a missing User-Agent or
     * Cloudstream's own; one the plugin set itself (an API that only answers its app, say) stays.
     */
    fun resolveUserAgent(declared: String?, source: CloudstreamSource?): String? {
        val isDefault = declared.isNullOrBlank() || declared == userAgent
        if (!isDefault) return declared
        return source?.let(userAgentOverride) ?: declared?.takeIf(String::isNotBlank) ?: userAgent
    }

    fun current(): CloudstreamSource? = currentSource.get()

    suspend fun <T> withSource(source: CloudstreamSource, block: suspend () -> T): T =
        withContext(currentSource.asContextElement(source)) { block() }

    /** [request] with the headers [source] supplies when missing. */
    fun withSourceHeaders(request: Request, source: CloudstreamSource): Request.Builder {
        val referer = request.header(REFERER)?.takeIf { it.isNotBlank() } ?: (source.api.mainUrl.trimEnd('/') + "/")
        val site = siteOverride(source)
        return request.newBuilder().apply {
            if (site != null) {
                // Addresses the plugin built from a constant, and saved ones, name the original site.
                url(site.toSiteUrl(request.url.toString()))
                for (name in listOf(REFERER, ORIGIN)) request.header(name)?.let { header(name, site.toSite(it)) }
            }
            val declared = request.header(USER_AGENT)
            val agent = resolveUserAgent(declared, source)
            if (!agent.isNullOrBlank() && agent != declared) header(USER_AGENT, agent)
            if (request.header(REFERER).isNullOrBlank()) header(REFERER, referer)
            if (request.method.uppercase() !in setOf("GET", "HEAD") && request.header(ORIGIN).isNullOrBlank()) {
                referer.toHttpUrlOrNull()?.let { header(ORIGIN, "${it.scheme}://${it.host}") }
            }
        }
    }

    /**
     * Notes, when a call is created (on the thread creating it, inside the plugin call's [withSource]), the source it is
     * made for, then defers to [delegate]. Install it next to [interceptor]: calls enqueued with `Call.enqueue` (as
     * NiceHttp makes them) run their interceptors on a dispatcher thread, where [current] knows no source.
     */
    fun eventListenerFactory(delegate: EventListener.Factory? = null): EventListener.Factory =
        EventListener.Factory { call ->
            current()?.let { callSources[call] = it }
            delegate?.create(call) ?: EventListener.NONE
        }

    /** The source [call] was created for, when it was created inside [withSource] on a client with [eventListenerFactory]. */
    fun sourceOf(call: Call): CloudstreamSource? = callSources[call]

    /** Applies [withSourceHeaders] to requests made inside [withSource], synchronous or enqueued. */
    fun interceptor(): Interceptor = Interceptor { chain ->
        val source = sourceOf(chain.call()) ?: current()
        chain.proceed(if (source == null) chain.request() else withSourceHeaders(chain.request(), source).build())
    }

    private const val USER_AGENT = "User-Agent"
    private const val REFERER = "Referer"
    private const val ORIGIN = "Origin"
}
