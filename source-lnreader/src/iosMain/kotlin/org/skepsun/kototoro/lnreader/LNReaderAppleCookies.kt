package org.skepsun.kototoro.lnreader

import platform.Foundation.NSHTTPCookie
import platform.Foundation.NSHTTPCookieStorage
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSLocale
import platform.Foundation.NSURL
import platform.Foundation.NSTimeZone
import platform.Foundation.timeZoneForSecondsFromGMT

/**
 * The plugins' cookies in the system cookie storage: persistent cookies (a Cloudflare clearance, a login) survive
 * restarts the way Safari's do, and expire on the server's terms. Requests send them explicitly, so the HTTP client
 * must leave URL Loading's own cookie handling off (`HTTPShouldHandleCookies = false`) to avoid sending them twice.
 */
class SystemLNReaderCookieJar(
    private val storage: NSHTTPCookieStorage = NSHTTPCookieStorage.sharedHTTPCookieStorage,
) : LNReaderCookieJar {
    override fun import(url: String, setCookieLines: List<String>): Int {
        val target = NSURL.URLWithString(url) ?: return 0
        var count = 0
        for (line in setCookieLines) {
            // One line at a time: a joined header would split at the commas inside `Expires` dates.
            @Suppress("UNCHECKED_CAST")
            val cookies = NSHTTPCookie.cookiesWithResponseHeaderFields(mapOf<Any?, Any?>("Set-Cookie" to line), target)
                as List<NSHTTPCookie>
            cookies.forEach {
                storage.setCookie(it)
                count++
            }
        }
        return count
    }

    override fun cookieHeader(url: String): String? {
        val target = NSURL.URLWithString(url) ?: return null
        @Suppress("UNCHECKED_CAST")
        val cookies = storage.cookiesForURL(target) as? List<NSHTTPCookie> ?: return null
        return cookies.joinToString("; ") { "${it.name}=${it.value}" }.ifEmpty { null }
    }

    /**
     * The stored cookies for [url] as `Set-Cookie` lines, so a hidden WKWebView (whose cookie store is separate from
     * URL Loading's) can be given the same cookies before a plugin's `fetchViaWebview` loads the page.
     */
    fun export(url: String): List<String> {
        val target = NSURL.URLWithString(url) ?: return emptyList()
        @Suppress("UNCHECKED_CAST")
        val cookies = storage.cookiesForURL(target) as? List<NSHTTPCookie> ?: return emptyList()
        return cookies.map { cookie ->
            val parts = mutableListOf("${cookie.name}=${cookie.value}")
            if (cookie.domain.isNotEmpty()) parts += "Domain=${cookie.domain}"
            if (cookie.path.isNotEmpty()) parts += "Path=${cookie.path}"
            cookie.expiresDate?.let { parts += "Expires=${cookieDateFormat.stringFromDate(it)}" }
            if (cookie.isSecure()) parts += "Secure"
            if (cookie.isHTTPOnly()) parts += "HttpOnly"
            parts.joinToString("; ")
        }
    }

    /** Removes the cookies stored for [url]'s host and its parent domains. */
    fun clear(url: String) {
        val target = NSURL.URLWithString(url) ?: return
        @Suppress("UNCHECKED_CAST")
        (storage.cookiesForURL(target) as? List<NSHTTPCookie>)?.forEach { storage.deleteCookie(it) }
    }

    private companion object {
        val cookieDateFormat = NSDateFormatter().apply {
            locale = NSLocale(localeIdentifier = "en_US_POSIX")
            timeZone = NSTimeZone.timeZoneForSecondsFromGMT(0)
            dateFormat = "EEE, dd MMM yyyy HH:mm:ss 'GMT'"
        }
    }
}
