package org.skepsun.kototoro.core.network

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import org.skepsun.kototoro.mihon.compat.MihonRequestContext
import org.skepsun.kototoro.mihon.compat.SourceRequestContext
import org.skepsun.kototoro.parsers.model.ContentSource
import java.util.concurrent.ConcurrentHashMap

/**
 * Per-source host → origin rewrites for requests that still carry the source's declared host: URLs
 * saved in the library before the user changed the source address, and absolute URLs an extension
 * builds itself. [org.skepsun.kototoro.mihon.compat.MihonSourceAddressOverride] fills the map when it
 * applies a source address; [SourceHostRewriteInterceptor] is installed on the shared application
 * client and on the extension client derived from it.
 *
 * Only requests that belong to the owning source are rewritten: other sources on the same site,
 * trackers and unattributed requests keep going where they were sent.
 *
 * Only `https` targets are accepted: an address change must never move cookies or a session over
 * plaintext to another host.
 */
object SourceHostRewrites {
    /** Set when [SourceHostRewriteInterceptor] is part of the client graph. */
    @Volatile
    var installed: Boolean = false
        internal set

    private data class Entry(val host: String, val target: String)

    private val entries = ConcurrentHashMap<String, Entry>()

    /** Installs, replaces or (null [target]) removes the rewrite of [owner]'s declared [host]. */
    fun set(owner: String, host: String?, target: String?) {
        if (host.isNullOrBlank() || target == null || target.toHttpUrlOrNull()?.scheme != "https") {
            entries.remove(owner)
        } else {
            entries[owner] = Entry(host.lowercase(), target)
        }
    }

    fun clear(owner: String) {
        entries.remove(owner)
    }

    /** [url] moved to [owner]'s configured origin; null when nothing changes. */
    fun rewrite(url: HttpUrl, owner: String?): HttpUrl? {
        val entry = entries[owner ?: return null] ?: return null
        if (entry.host != url.host) return null
        val origin = entry.target.toHttpUrlOrNull() ?: return null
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
        val owner = request.sourceName()
        val rewritten = SourceHostRewrites.rewrite(request.url, owner) ?: return chain.proceed(request)
        val builder = request.newBuilder().url(rewritten)
            // An explicit Host header would still name the old site.
            .removeHeader("Host")
        for (name in listOf("Referer", "Origin")) {
            val parsed = request.header(name)?.toHttpUrlOrNull() ?: continue
            val moved = SourceHostRewrites.rewrite(parsed, owner) ?: continue
            builder.header(name, if (name == "Origin") moved.origin() else moved.toString())
        }
        // The source may solve a browser challenge on the address the user pointed it at.
        request.tag(SourceRequestContext::class.java)
            ?.takeIf { it.allowsBrowserRequest(request.url.toString()) }
            ?.let { context ->
                builder.tag(
                    SourceRequestContext::class.java,
                    context.copy(allowedBrowserOrigins = context.allowedBrowserOrigins + rewritten.origin()),
                )
            }
        return chain.proceed(builder.build())
    }

    private fun Request.sourceName(): String? =
        tag(SourceRequestContext::class.java)?.source?.name
            ?: tag(ContentSource::class.java)?.name
            ?: header(CommonHeaders.MANGA_SOURCE)?.let(CommonHeaders::decodeSourceName)
            ?: MihonRequestContext.currentSource()?.name

    private fun HttpUrl.origin(): String =
        "$scheme://$host" + if (port != HttpUrl.defaultPort(scheme)) ":$port" else ""
}
