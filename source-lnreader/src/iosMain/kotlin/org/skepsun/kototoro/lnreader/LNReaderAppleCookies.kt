package org.skepsun.kototoro.lnreader

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSHTTPCookie
import platform.Foundation.NSLocale
import platform.Foundation.NSLock
import platform.Foundation.NSTimeZone
import platform.Foundation.NSURL
import platform.Foundation.NSUserDefaults
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.timeZoneForSecondsFromGMT

/**
 * The plugins' cookies, one persistent store per plugin ([forPlugin]) in [defaults]: a Cloudflare clearance or a login
 * survives restarts and expires on the server's terms, the way Safari keeps them, while session cookies end with the
 * process. Nothing goes to the system cookie storage, so one plugin (or the rest of the app) never sends another's
 * cookies, and a plugin only keeps cookies its request URL may set. Requests send them explicitly, so the HTTP client
 * must leave URL Loading's own cookie handling off (`HTTPShouldHandleCookies = false`).
 *
 * Each partition has a generation, which [clearAll] (an uninstall) advances: a jar taken before that, still held by a
 * plugin call or page render that was running, neither reads nor writes any more, so a late response cannot put the
 * old install's cookies into a reinstalled plugin's partition.
 */
class SystemLNReaderCookieJar internal constructor(
    private val defaults: NSUserDefaults,
    private val partition: String,
    /** When this process started: session cookies saved before it belong to an earlier run. */
    private val sessionStart: Double,
    /** The partition's generation this jar was taken in. */
    override val generation: Long,
) : LNReaderCookieJar {
    constructor(defaults: NSUserDefaults = NSUserDefaults.standardUserDefaults) :
        this(defaults, "", processStart, lock.locked { generationOf(defaults, "") })

    internal constructor(defaults: NSUserDefaults, partition: String, sessionStart: Double) :
        this(defaults, partition, sessionStart, lock.locked { generationOf(defaults, partition) })

    override fun forPlugin(pluginId: String): SystemLNReaderCookieJar =
        SystemLNReaderCookieJar(defaults, pluginId, sessionStart, lock.locked { generationOf(defaults, pluginId) })

    /** False once the partition was cleared after this jar was taken: it then keeps nothing and sends nothing. */
    val isCurrent: Boolean get() = lock.locked { current() }

    private fun current() = generationOf(defaults, partition) == generation

    override fun import(url: String, setCookieLines: List<String>): Int {
        if (!isCurrent) return 0
        val target = NSURL.URLWithString(url) ?: return 0
        val host = target.host?.lowercase() ?: return 0
        val now = nowSeconds()
        val taken = setCookieLines.flatMap { line ->
            // One line at a time: a joined header would split at the commas inside `Expires` dates.
            @Suppress("UNCHECKED_CAST")
            (NSHTTPCookie.cookiesWithResponseHeaderFields(mapOf<Any?, Any?>("Set-Cookie" to line), target) as List<NSHTTPCookie>)
                .map { it.toStored(now) }
                .filter { it.name.isNotEmpty() && it.hostMatches(host) }
        }
        if (taken.isEmpty()) return 0
        val written = update { cookies ->
            for (cookie in taken) {
                cookies.removeAll { it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path }
                // An expired cookie is how a server deletes one.
                if (cookie.expires == null || cookie.expires > now) cookies += cookie
            }
        }
        // The generation is checked again under the lock that writes: an uninstall in between keeps nothing.
        return if (written) taken.size else 0
    }

    override fun cookieHeader(url: String): String? =
        matching(url).joinToString("; ") { "${it.name}=${it.value}" }.ifEmpty { null }

    /** The cookies for [url] as `Set-Cookie` lines, for the hidden WKWebView of the plugin's `fetchViaWebview`. */
    override fun export(url: String): List<String> = matching(url).map { cookie ->
        val parts = mutableListOf("${cookie.name}=${cookie.value}")
        // Host-only cookies stay host-only: a Domain attribute would widen them to the subdomains.
        if (cookie.domain.startsWith('.')) parts += "Domain=${cookie.domain}"
        parts += "Path=${cookie.path}"
        cookie.expires?.let { parts += "Expires=${cookieDateFormat.stringFromDate(NSDate.dateWithTimeIntervalSince1970(it))}" }
        if (cookie.secure) parts += "Secure"
        if (cookie.httpOnly) parts += "HttpOnly"
        parts.joinToString("; ")
    }

    /** Removes the cookies stored for [url]'s host and its parent domains. */
    fun clear(url: String) {
        val host = NSURL.URLWithString(url)?.host?.lowercase() ?: return
        update { cookies -> cookies.removeAll { it.hostMatches(host) } }
    }

    /**
     * Every cookie of this plugin goes, e.g. when the plugin is uninstalled, and the partition moves to a new
     * generation first: jars taken before (this one included) are retired, and [forPlugin] hands out current ones.
     */
    fun clearAll() = lock.locked {
        defaults.setObject("${generationOf(defaults, partition) + 1}", GENERATION_PREFIX + partition)
        defaults.removeObjectForKey(key)
    }

    private fun matching(url: String): List<StoredCookie> {
        val target = NSURL.URLWithString(url) ?: return emptyList()
        val host = target.host?.lowercase() ?: return emptyList()
        val secure = target.scheme.equals("https", ignoreCase = true)
        val path = requestPath(url)
        val now = nowSeconds()
        return lock.locked { load() }
            .filter { it.hostMatches(host) && it.pathMatches(path) && (secure || !it.secure) && it.isLive(now) }
            // RFC 6265 §5.4: longer paths first.
            .sortedByDescending { it.path.length }
    }

    /** False when the write was dropped because the partition moved to a new generation. */
    private fun update(change: (MutableList<StoredCookie>) -> Unit): Boolean = lock.locked {
        // A late write through a jar from before an uninstall is dropped.
        if (!current()) return@locked false
        val now = nowSeconds()
        val cookies = load().filterTo(mutableListOf()) { it.isLive(now) }
        change(cookies)
        val kept = cookies.sortedByDescending { it.savedAt }.take(MAX_COOKIES)
        if (kept.isEmpty()) {
            defaults.removeObjectForKey(key)
        } else {
            defaults.setObject(buildJsonArray { kept.forEach { add(it.toJson()) } }.toString(), key)
        }
        true
    }

    private fun load(): List<StoredCookie> {
        if (!current()) return emptyList()
        val text = defaults.stringForKey(key) ?: return emptyList()
        val array = runCatching { Json.parseToJsonElement(text) as? JsonArray }.getOrNull() ?: return emptyList()
        return array.mapNotNull { (it as? JsonObject)?.toStored() }
    }

    private val key get() = KEY_PREFIX + partition

    private fun StoredCookie.isLive(now: Double) = if (expires != null) expires > now else savedAt >= sessionStart

    private data class StoredCookie(
        val name: String,
        val value: String,
        /** Lower case; a leading dot for a domain cookie (it also goes to the subdomains), none for a host-only one. */
        val domain: String,
        val path: String,
        /** Seconds since 1970, or null for a session cookie. */
        val expires: Double?,
        val secure: Boolean,
        val httpOnly: Boolean,
        val savedAt: Double,
    ) {
        fun hostMatches(host: String) =
            if (domain.startsWith('.')) host == domain.substring(1) || host.endsWith(domain) else host == domain

        fun pathMatches(requestPath: String) =
            requestPath == path || requestPath.startsWith(if (path.endsWith('/')) path else "$path/")

        fun toJson() = buildJsonObject {
            put("n", name)
            put("v", value)
            put("d", domain)
            put("p", path)
            expires?.let { put("e", it) }
            put("s", secure)
            put("h", httpOnly)
            put("t", savedAt)
        }
    }

    private companion object {
        const val KEY_PREFIX = "lnreader_plugin_cookies."
        const val GENERATION_PREFIX = "lnreader_plugin_cookies_generation."
        const val MAX_COOKIES = 300
        val lock = NSLock()
        val processStart = nowSeconds()
        val cookieDateFormat = NSDateFormatter().apply {
            locale = NSLocale(localeIdentifier = "en_US_POSIX")
            timeZone = NSTimeZone.timeZoneForSecondsFromGMT(0)
            dateFormat = "EEE, dd MMM yyyy HH:mm:ss 'GMT'"
        }

        fun nowSeconds() = NSDate().timeIntervalSince1970

        /** Read under [lock]; stored as text so it survives as a 64-bit number. */
        fun generationOf(defaults: NSUserDefaults, partition: String): Long =
            defaults.stringForKey(GENERATION_PREFIX + partition)?.toLongOrNull() ?: 0L

        fun NSHTTPCookie.toStored(now: Double) = StoredCookie(
            name = name,
            value = value,
            domain = domain.lowercase(),
            path = path.ifEmpty { "/" },
            expires = expiresDate?.timeIntervalSince1970,
            secure = isSecure(),
            httpOnly = isHTTPOnly(),
            savedAt = now,
        )

        fun JsonObject.toStored(): StoredCookie? {
            fun text(name: String) = (get(name) as? JsonPrimitive)?.contentOrNull
            fun flag(name: String) = (get(name) as? JsonPrimitive)?.booleanOrNull ?: false
            return StoredCookie(
                name = text("n") ?: return null,
                value = text("v") ?: return null,
                domain = text("d") ?: return null,
                path = text("p") ?: "/",
                expires = (get("e") as? JsonPrimitive)?.doubleOrNull,
                secure = flag("s"),
                httpOnly = flag("h"),
                savedAt = (get("t") as? JsonPrimitive)?.doubleOrNull ?: 0.0,
            )
        }

        /** The path of [url] as written (NSURL drops a trailing slash), `/` when there is none. */
        fun requestPath(url: String): String {
            val rest = url.substringAfter("://", "")
            val slash = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }
            if (slash < 0 || rest[slash] != '/') return "/"
            return rest.substring(slash).substringBefore('?').substringBefore('#')
        }

        inline fun <T> NSLock.locked(block: () -> T): T {
            lock()
            try {
                return block()
            } finally {
                unlock()
            }
        }
    }
}
