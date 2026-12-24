package org.skepsun.kototoro.core.source

/**
 * A source the user moved to another address: its plugin declares one site and [address] is the one to use. Requests
 * go to the new address ([toSite]) and what comes back is read as the original's ([toOriginal]), so the plugin, and
 * the IDs and addresses saved for its works, never notice the move and stay valid whichever address is set.
 *
 * Both replace the host wherever it stands in a text (pages, JSON, episode data), never as a part of another host:
 * subdomains are separate sites.
 */
class SourceSite private constructor(private val original: Authority, private val target: Authority) {
    /** `https://host[:port]` as the user set it. */
    val address: String = target.origin

    fun toSite(text: String): String = replace(text, original, target)

    fun toOriginal(text: String): String = replace(text, target, original)

    /** [url] at the new address when it is one of the original site's; anything else is returned as it is. */
    fun toSiteUrl(url: String): String {
        val parts = parse(url) ?: return url
        return if (parts.first.name == original.name) target.origin + parts.second else url
    }

    private class Authority(val scheme: String, val name: String) {
        val origin: String get() = "$scheme://$name"
    }

    companion object {
        private val URL = Regex("^(https?)://([^/?#\\\\]*)(.*)$", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

        /**
         * Null when [originalUrl] is no web address, or [address] is not an https host (a bare host counts): a mirror
         * must not move cookies over plaintext, and only the host is replaced.
         */
        fun of(originalUrl: String, address: String): SourceSite? {
            val original = parse(originalUrl.trim())?.first ?: return null
            val input = address.trim().let { if ("://" in it) it else "https://$it" }
            val (target, rest) = parse(input) ?: return null
            if (target.scheme != "https" || rest.isNotEmpty() && rest != "/" || '.' !in target.name) return null
            return SourceSite(original, target)
        }

        /** `scheme://host[:port]` of [url]; null when it is no web address. */
        fun origin(url: String): String? = parse(url.trim())?.first?.origin

        private fun parse(url: String): Pair<Authority, String>? {
            val (scheme, authority, rest) = URL.find(url)?.destructured ?: return null
            val host = authority.substringBefore(':').lowercase()
            val port = authority.substringAfter(':', "")
            if (host.isEmpty() || host.any { !it.isLetterOrDigit() && it != '.' && it != '-' }) return null
            if (':' in authority && port.toIntOrNull() !in 1..65535) return null
            val default = if (scheme.equals("https", true)) "443" else "80"
            return Authority(scheme.lowercase(), if (port.isEmpty() || port == default) host else "$host:$port") to rest
        }

        private fun replace(text: String, from: Authority, to: Authority): String {
            var next = text.indexOf(from.name)
            if (next < 0) return text
            val result = StringBuilder(text.length + 16)
            var copied = 0
            while (next >= 0) {
                val end = next + from.name.length
                if (isWhole(text, next, end)) {
                    result.append(text, copied, next)
                    if (from.scheme != to.scheme) replaceScheme(result, from.scheme, to.scheme)
                    result.append(to.name)
                    copied = end
                }
                next = text.indexOf(from.name, end)
            }
            return result.append(text, copied, text.length).toString()
        }

        /** Whether the host at [start] stands alone, not inside a longer host nor on another port. */
        private fun isWhole(text: String, start: Int, end: Int): Boolean {
            val before = text.getOrNull(start - 1)
            val escaped = text.regionMatches(start - 3, "%2F", 0, 3, ignoreCase = true) ||
                text.regionMatches(start - 6, "\\u002F", 0, 6, ignoreCase = true)
            if (before != null && !escaped && (before.isLetterOrDigit() || before in ".-_")) return false
            val after = text.getOrNull(end) ?: return true
            val following = text.getOrNull(end + 1)
            return when (after) {
                '.' -> following?.isLetterOrDigit() != true
                ':' -> following?.isDigit() != true
                else -> !after.isLetterOrDigit() && after != '-' && after != '_'
            }
        }

        /** Turns `http://` (or JSON's `http:\/\/`) at the end of [result] into the other scheme. */
        private fun replaceScheme(result: StringBuilder, from: String, to: String) {
            for (slashes in listOf("://", ":\\/\\/")) {
                val start = result.length - from.length - slashes.length
                if (start < 0 || result.substring(start) != from + slashes) continue
                if (start > 0 && result[start - 1].isLetterOrDigit()) return
                result.setLength(start)
                result.append(to).append(slashes)
                return
            }
        }
    }
}
