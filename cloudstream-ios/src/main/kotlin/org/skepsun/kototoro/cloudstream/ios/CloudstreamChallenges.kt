package org.skepsun.kototoro.cloudstream.ios

import kotlinx.coroutines.asContextElement
import okhttp3.Call
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.EventListener
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response
import org.skepsun.kototoro.cloudstream.model.CloudstreamSource
import org.skepsun.kototoro.cloudstream.runtime.CloudstreamLoadLinksExecution
import org.skepsun.kototoro.cloudstream.runtime.CloudstreamPlatform
import org.skepsun.kototoro.cloudstream.runtime.CloudstreamRequestScope
import org.skepsun.kototoro.core.source.SourceChallengeException
import java.io.IOException
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.CoroutineContext

/**
 * The browser challenges Cloudstream plugin requests met, so the app's verification flow (automatic attempt, then the
 * visible browser; Swift's `ChallengeSolver`) can run even when a plugin swallowed the failure.
 *
 * On iOS the platform client's `CloudflareInterceptor` first tries the site in a hidden WKWebView and otherwise fails
 * the request with a [SourceChallengeException]; plugins commonly catch that (`safeApiCall`, mirror loops) and return
 * nothing. [interceptor] sits in Cloudstream's `app` client in front of that interceptor and notes each challenge, and
 * also challenge responses no interceptor turned into failures (`cf-mitigated: challenge`, or a Cloudflare 403/503).
 * A call that then ends empty or failed reports the first challenge noted since it started ([since]).
 *
 * Each challenge carries the source whose plugin call made the request. NiceHttp (Cloudstream's `app`) sends with
 * `Call.enqueue`, so [interceptor] runs on OkHttp's dispatcher threads where the coroutine's source scope is not set;
 * [eventListenerFactory] notes the source when the call is created, on the caller's thread, and the interceptor reads
 * it back from `chain.call()`.
 */
class CloudstreamChallenges {
    private data class ChallengeEntry(val seq: Long, val url: String, val userAgent: String?, val sourceName: String?)

    private val sequence = AtomicLong()
    private val seen = ConcurrentLinkedDeque<ChallengeEntry>()
    private val bySource = ConcurrentHashMap<String, String>()
    private val userAgents = ConcurrentHashMap<String, String>()
    private val activeSource = ThreadLocal<String?>()
    /** The source each live call was created for; weak, so finished calls drop out with their `Call`. */
    private val callSources = Collections.synchronizedMap(WeakHashMap<Call, String>())

    /** Coroutine context element tagging requests made on behalf of [sourceName] for challenge isolation. */
    fun sourceContext(sourceName: String?): CoroutineContext = activeSource.asContextElement(sourceName)

    /** A position in the challenge log; pass it to [since] after the call. */
    fun mark(): Long = sequence.get()

    /**
     * The first challenge noted after [mark], or null. When [sourceName] is given, only challenges tagged with that
     * source match so concurrent searches across sources never contaminate one another.
     */
    fun since(mark: Long, sourceName: String? = null): SourceChallengeException? {
        val after = seen.filter { it.seq > mark }
        if (sourceName == null) return after.firstOrNull()?.let { SourceChallengeException(it.url) }
        // The source's own challenge first; a request no source was bound to (made outside any plugin scope) is
        // still reported rather than lost, but another source's challenge never is.
        val entry = after.firstOrNull { it.sourceName == sourceName } ?: after.firstOrNull { it.sourceName == null }
        return entry?.let { SourceChallengeException(it.url) }
    }

    /**
     * Wraps [delegate] to note, when a call is created (on the thread that creates it, inside the plugin call's source
     * scope), which source it is made for; install it on Cloudstream's `app` client with [interceptor].
     */
    fun eventListenerFactory(delegate: EventListener.Factory? = null): EventListener.Factory =
        EventListener.Factory { call ->
            currentSourceName()?.let { callSources[call] = it }
            delegate?.create(call) ?: EventListener.NONE
        }

    /**
     * The source [call] was created for, when it was created inside a source scope: the one the shared request scope
     * noted for its headers, else the one noted here (which also knows the [activeSource] fallback).
     */
    internal fun sourceOf(call: Call): String? = CloudstreamRequestScope.sourceOf(call)?.name ?: callSources[call]

    /** Notes a challenge at [url], whose request carried [userAgent] (Cloudflare binds its clearance to it). */
    fun record(url: String, userAgent: String?, sourceName: String? = currentSourceName()) {
        seen.addLast(ChallengeEntry(sequence.incrementAndGet(), url, userAgent, sourceName))
        if (!userAgent.isNullOrBlank()) {
            SourceChallengeException.originOf(url)?.let { origin -> userAgents[origin] = userAgent }
        }
        while (seen.size > MAX_SEEN) seen.pollFirst()
    }

    private fun currentSourceName(): String? = CloudstreamRequestScope.current()?.name ?: activeSource.get()

    /** Remembers that [source]'s call failed on [challenge], so its browser session opens that site. */
    fun attribute(source: String, challenge: SourceChallengeException) {
        challenge.origin?.let { bySource[source] = it }
    }

    /** The site [source] last failed a challenge on, if any. */
    fun originOf(source: String): String? = bySource[source]

    /** The User-Agent the challenged requests to [url]'s site carried, when one was seen. */
    fun userAgentOf(url: String): String? = SourceChallengeException.originOf(url)?.let(userAgents::get)

    /** Forgets [source]'s challenge once its cookies were imported. */
    fun cleared(source: String) {
        bySource.remove(source)?.let(userAgents::remove)
    }

    val interceptor = Interceptor { chain ->
        val request = chain.request()
        // Async calls run here on a dispatcher thread: the source noted at creation, else the current scope's.
        val sourceName = sourceOf(chain.call()) ?: currentSourceName()
        val response = try {
            chain.proceed(request)
        } catch (error: IOException) {
            if (find(error) != null) record(request.url.toString(), request.header("User-Agent"), sourceName)
            throw error
        }
        if (isChallenge(response)) {
            record(response.request.url.toString(), response.request.header("User-Agent"), sourceName)
        }
        response
    }

    companion object {
        private const val MAX_SEEN = 32

        /** The [SourceChallengeException] in [error]'s cause chain, if any. */
        fun find(error: Throwable): SourceChallengeException? {
            var current: Throwable? = error
            var depth = 0
            while (current != null && depth++ < 16) {
                if (current is SourceChallengeException) return current
                current = current.cause?.takeIf { it !== current }
            }
            return null
        }

        /** A Cloudflare challenge page (managed or interactive), told apart from ordinary 403/503s by its headers. */
        fun isChallenge(response: Response): Boolean {
            if (response.header("cf-mitigated").equals("challenge", ignoreCase = true)) return true
            return response.code in setOf(403, 503) &&
                response.header("Server").orEmpty().startsWith("cloudflare", ignoreCase = true) &&
                response.header("cf-ray") != null && response.header("Content-Type").orEmpty().contains("html")
        }

        /** Stores browser cookies (`Set-Cookie` strings) for [url] in [jar]; the number kept. */
        fun importCookies(jar: CookieJar, url: String, cookies: List<String>): Int {
            val httpUrl = url.toHttpUrlOrNull() ?: return -1
            val parsed = cookies.mapNotNull { Cookie.parse(httpUrl, it) }
            jar.saveFromResponse(httpUrl, parsed)
            return parsed.size
        }
    }
}

/**
 * The iOS host's hooks into the shared Cloudstream engine. A challenge is never solved inside the JVM: the call fails
 * with it, the app verifies the site (automatically or in its browser), imports the cookies and retries once.
 */
class IosCloudstreamPlatform(private val challenges: CloudstreamChallenges) : CloudstreamPlatform {
    override fun warn(message: String, error: Throwable?) = log("W", message, error)
    override fun error(message: String, error: Throwable?) = log("E", message, error)

    override suspend fun <T> withLoadLinks(block: suspend () -> T): CloudstreamLoadLinksExecution<T> {
        val mark = challenges.mark()
        val sourceName = CloudstreamRequestScope.current()?.name
        val value = block()
        return CloudstreamLoadLinksExecution(value, challenges.since(mark, sourceName))
    }

    override fun findChallenge(error: Throwable, source: CloudstreamSource): Throwable? =
        CloudstreamChallenges.find(error)?.also { challenges.attribute(source.name, it) }

    /** Hands the challenge to the app: it cannot be cleared without the app's browser. */
    override suspend fun resolveChallenge(challenge: Throwable, url: String, stage: String): Boolean =
        throw (challenge as? SourceChallengeException ?: CloudstreamChallenges.find(challenge) ?: SourceChallengeException(url))

    private fun log(level: String, message: String, error: Throwable?) {
        System.err.println("[cloudstream] $level $message" + (error?.let { ": $it" } ?: ""))
    }
}
