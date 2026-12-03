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

    private val targets = ConcurrentHashMap<String, String>()

    /** `scheme://host[:port]` that requests for [host] are sent to, or null for the declared host. */
    fun target(host: String): String? = targets[host.lowercase()]

    fun set(host: String?, target: String?) {
        if (host.isNullOrBlank()) return
        if (target == null) {
            targets.remove(host.lowercase())
        } else if (target.toHttpUrlOrNull()?.scheme == "https") {
            targets[host.lowercase()] = target
        }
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
        return chain.proceed(request.newBuilder().url(rewritten).build())
    }
}
