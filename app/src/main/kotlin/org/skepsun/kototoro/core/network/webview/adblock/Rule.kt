package org.skepsun.kototoro.core.network.webview.adblock

import okhttp3.HttpUrl

@Volatile
private var publicSuffixSupported = true

private fun HttpUrl.safeTopPrivateDomain(): String {
    if (publicSuffixSupported) {
        try {
            return topPrivateDomain() ?: host
        } catch (_: IllegalStateException) {
            publicSuffixSupported = false
        }
    }
    return fallbackRegistrableDomain(host)
}

private fun fallbackRegistrableDomain(host: String): String {
    val parts = host.split('.')
    return if (parts.size >= 2) "${parts[parts.size - 2]}.${parts[parts.size - 1]}" else host
}

/**
 * Lazily computes and caches per-request lookups (`topPrivateDomain()`, `fullPath`, `pathAndQuery`)
 * without `Lazy` wrapper allocations so checking many rules against one URL stays allocation-light.
 */
class RequestMatchContext(
    val url: HttpUrl,
    val baseUrl: HttpUrl?,
) {
    private var _urlString: String? = null
    private var _effectiveDomain: String? = null
    private var _fullPath: String? = null
    private var _pathAndQuery: String? = null
    private var _isThirdPartyComputed = false
    private var _isThirdParty: Boolean? = null

    val urlString: String
        get() = _urlString ?: url.toString().also { _urlString = it }

    val effectiveDomain: String
        get() = _effectiveDomain ?: url.safeTopPrivateDomain().also { _effectiveDomain = it }

    val fullPath: String
        get() = _fullPath ?: "${url.host}/${url.encodedPath}".also { _fullPath = it }

    val pathAndQuery: String
        get() = _pathAndQuery ?: (
            url.encodedQuery?.let { "${url.encodedPath}?$it" } ?: url.encodedPath
            ).also { _pathAndQuery = it }

    val isThirdParty: Boolean?
        get() {
            if (!_isThirdPartyComputed) {
                _isThirdParty = baseUrl?.let { effectiveDomain != it.safeTopPrivateDomain() }
                _isThirdPartyComputed = true
            }
            return _isThirdParty
        }
}

sealed interface Rule {

    operator fun invoke(url: HttpUrl, baseUrl: HttpUrl?): Boolean

    fun matches(context: RequestMatchContext): Boolean = invoke(context.url, context.baseUrl)

    data class Domain(
        val domain: String,
        val pathPrefix: String? = null,
        val hasSeparatorAnchor: Boolean = false,
    ) : Rule {

        override fun invoke(url: HttpUrl, baseUrl: HttpUrl?): Boolean =
            matches(RequestMatchContext(url, baseUrl))

        override fun matches(context: RequestMatchContext): Boolean {
            val host = context.url.host
            val hostMatches = host == domain ||
                host.endsWith(".$domain") ||
                context.effectiveDomain == domain
            if (!hostMatches) {
                return false
            }
            if (pathPrefix == null) {
                return true
            }
            val candidate = context.pathAndQuery
            if (!candidate.startsWith(pathPrefix)) {
                return false
            }
            if (!hasSeparatorAnchor || candidate.length == pathPrefix.length) {
                return true
            }
            return isAdblockSeparator(candidate[pathPrefix.length])
        }

        private fun isAdblockSeparator(c: Char): Boolean =
            !c.isLetterOrDigit() && c != '_' && c != '-' && c != '.' && c != '%'
    }

    data class ExactUrl(val url: HttpUrl) : Rule {

        override operator fun invoke(url: HttpUrl, baseUrl: HttpUrl?): Boolean = url == this.url

        override fun matches(context: RequestMatchContext): Boolean = context.url == this.url
    }

    data class Path(private val path: String, private val contains: Boolean) : Rule {

        override fun invoke(url: HttpUrl, baseUrl: HttpUrl?): Boolean =
            matches(RequestMatchContext(url, baseUrl))

        override fun matches(context: RequestMatchContext): Boolean {
            val fullPath = context.fullPath
            return if (contains) {
                fullPath.contains(path)
            } else {
                fullPath.endsWith(path)
            }
        }
    }

    data class WithModifiers(
        val baseRule: Rule,
        private val script: Boolean?,
        private val thirdParty: Boolean?,
        private val domains: Set<String>?,
        private val domainsNot: Set<String>?,
    ) : Rule {

        override fun invoke(url: HttpUrl, baseUrl: HttpUrl?): Boolean =
            matches(RequestMatchContext(url, baseUrl))

        override fun matches(context: RequestMatchContext): Boolean {
            if (!baseRule.matches(context)) {
                return false
            }
            thirdParty?.let { expectedThirdParty ->
                val actualThirdParty = context.isThirdParty ?: return false
                if (actualThirdParty != expectedThirdParty) {
                    return false
                }
            }
            // TODO check other modifiers
            return true
        }
    }
}
