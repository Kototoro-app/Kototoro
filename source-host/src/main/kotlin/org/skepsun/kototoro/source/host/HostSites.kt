package org.skepsun.kototoro.source.host

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.skepsun.kototoro.core.source.SourceSite

/** The OkHttp side of [SourceSite]: what a source sends goes to its new address, answers look like the original's. */
object HostSites {
    private val ADDRESS_HEADERS = listOf("Referer", "Origin")
    private val TEXT_TYPES = listOf("json", "xml", "javascript", "html", "x-www-form-urlencoded")

    fun request(request: Request, site: SourceSite): Request = request.newBuilder().apply {
        url(site.toSiteUrl(request.url.toString()))
        for (name in ADDRESS_HEADERS) request.header(name)?.let { header(name, site.toSite(it)) }
    }.build()

    /** [response] with its final address and, in text, the links in its body named as the original site's. */
    fun response(response: Response, site: SourceSite): Response {
        val request = response.request.newBuilder().url(site.toOriginal(response.request.url.toString())).build()
        val builder = response.newBuilder().request(request)
        val body = response.body
        val type = body.contentType()
        val isText = type == null || type.type == "text" || TEXT_TYPES.any { it in type.subtype }
        if (isText && request.method != "HEAD" && response.header("Content-Encoding") == null) {
            // One char per byte: hosts are ASCII, and every other byte survives whatever the page's charset is.
            val text = body.bytes().toString(Charsets.ISO_8859_1)
            val bytes = site.toOriginal(text).toByteArray(Charsets.ISO_8859_1)
            builder.removeHeader("Content-Length").body(bytes.toResponseBody(type))
        }
        return builder.build()
    }

    /** [jar] for a source that asks for cookies by the original address, while they are the new site's. */
    fun cookies(jar: CookieJar, site: SourceSite): CookieJar = object : CookieJar {
        override fun loadForRequest(url: HttpUrl): List<Cookie> = jar.loadForRequest(moved(url))
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) = jar.saveFromResponse(moved(url), cookies)
        private fun moved(url: HttpUrl) = site.toSiteUrl(url.toString()).toHttpUrlOrNull() ?: url
    }
}
