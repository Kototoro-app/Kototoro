package org.skepsun.kototoro.settings.sources.unified

import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

@ConsistentCopyVisibility
data class UnifiedSourceWebsite internal constructor(
    val name: String,
    val url: String,
) {
    internal val label: String
        get() = if (name.isBlank()) url else "$name\n$url"
}

/** Only accept a declared HTTP(S) site; never infer an address from a name or repository URL. */
internal fun declaredSourceWebsite(name: String, address: () -> String?): UnifiedSourceWebsite? {
    // A third-party runtime getter can fail independently of the rest of the package.
    val rawUrl = runCatching(address).getOrNull()?.trim()?.takeIf(String::isNotEmpty) ?: return null
    val uri = try {
        URI(rawUrl).parseServerAuthority()
    } catch (_: URISyntaxException) {
        return null
    }
    val scheme = uri.scheme?.lowercase(Locale.ROOT)
    val host = uri.host?.lowercase(Locale.ROOT) ?: return null
    if ((scheme != "http" && scheme != "https") || uri.rawUserInfo != null ||
        uri.rawQuery != null || uri.rawFragment != null ||
        (uri.port != -1 && uri.port !in 1..65535)
    ) return null

    val path = uri.rawPath.takeUnless { it == "/" }.orEmpty()
    val port = when {
        uri.port == -1 || (scheme == "http" && uri.port == 80) || (scheme == "https" && uri.port == 443) -> ""
        else -> ":${uri.port}"
    }
    return UnifiedSourceWebsite(name.trim(), "$scheme://$host$port$path")
}

internal fun sourceWebsites(sites: Iterable<UnifiedSourceWebsite>): List<UnifiedSourceWebsite> =
    sites.distinctBy { it.url }.sortedWith(compareBy({ it.name.lowercase(Locale.ROOT) }, { it.url }))
