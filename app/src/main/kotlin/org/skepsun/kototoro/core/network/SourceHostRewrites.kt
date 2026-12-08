package org.skepsun.kototoro.core.network

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response
import java.util.concurrent.ConcurrentHashMap

/**
 * Host → origin rewrites for requests that still carry a source's declared host: URLs saved in the
 * library before the user changed the source address, and absolute URLs an extension builds itself.
 * [org.skepsun.kototoro.mihon.compat.MihonSourceAddressOverride] fills the map when it applies a
 * source address; [SourceHostRewriteInterceptor] is installed on the shared application client and
 * on the extension client derived from it, so API calls and image downloads follow the same address.
 *
 * Only `https` targets are accepted: an address change must never move cookies or a session over
 * plaintext to another host.
 */
object SourceHostRewrites {
    /** Set when [SourceHostRewriteInterceptor] is part of the client graph. */
    @Volatile
    var installed: Boolean = false
        internal set

    private class Entry(val host: String, val target: String, val seq: Long)

    private val entries = ConcurrentHashMap<String, Entry>()
    private val counter = java.util.concurrent.atomic.AtomicLong()

    /** `scheme://host[:port]` that requests for [host] are sent to, or null for the declared host. */
    fun target(host: String): String? =
        entries.values.filter { it.host == host.lowercase() }.maxByOrNull { it.seq }?.target

    fun set(owner: String, host: String?, target: String?) {
        if (host.isNullOrBlank()) return
        if (target == null) {
            entries.remove(owner)
        } else if (target.toHttpUrlOrNull()?.scheme == "https") {
            entries[owner] = Entry(host.lowercase(), target, counter.incrementAndGet())
        }
    }

    fun set(host: String?, target: String?) = set(host ?: "", host, target)

    fun clear(owner: String) {
        entries.remove(owner)
    }

    /** [url] with its origin replaced when its host has an override; null when nothing changes. */
    fun rewrite(url: HttpUrl): HttpUrl? {
        val target = target(url.host) ?: return null
        val origin = target.toHttpUrlOrNull() ?: return null
        if (origin.scheme != "https") return null
        val rewritten = origin.newBuilder()
            .encodedPath(url.encodedPath)
            .encodedQuery(url.encodedQuery)
            .encodedFragment(url.encodedFragment)
            .build()
        return rewritten.takeIf { it != url }
    }
}

/** Applies [SourceHostRewrites] before any other interceptor sees the request. */
class SourceHostRewriteInterceptor : Interceptor {

    init {
        SourceHostRewrites.installed = true
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val rewritten = SourceHostRewrites.rewrite(request.url) ?: return chain.proceed(request)
        val builder = request.newBuilder().url(rewritten)
        for (name in listOf("Referer", "Origin")) {
            val v = request.header(name) ?: continue
            val parsed = v.toHttpUrlOrNull() ?: continue
            if (parsed.host.equals(request.url.host, ignoreCase = true)) {
                val moved = SourceHostRewrites.rewrite(parsed) ?: continue
                builder.header(
                    name,
                    if (name == "Origin") {
                        "${moved.scheme}://${moved.host}" +
                            (if (moved.port != HttpUrl.defaultPort(moved.scheme)) ":${moved.port}" else "")
                    } else {
                        moved.toString()
                    },
                )
            }
        }
        return chain.proceed(builder.build())
    }
}
