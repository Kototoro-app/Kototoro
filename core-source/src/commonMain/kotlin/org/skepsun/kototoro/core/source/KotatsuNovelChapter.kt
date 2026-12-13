package org.skepsun.kototoro.core.source

import kotlin.io.encoding.Base64

/**
 * Kotatsu Redo text parsers return one page with the chapter URL, not the chapter body.
 * The parser, rather than the host HTTP client, resolves it to an HTML data URL.
 */
suspend fun resolveKotatsuNovelHtml(
    chapterUrl: String,
    pageUrl: String,
    resolvePageUrl: suspend () -> String,
): String? {
    val dataUrl = if (pageUrl.startsWith("data:", ignoreCase = true)) {
        pageUrl
    } else {
        if (pageUrl.isBlank() || pageUrl != chapterUrl) return null
        val hasScheme = ':' in pageUrl.substringBefore('/').substringBefore('?').substringBefore('#')
        if (hasScheme &&
            !pageUrl.startsWith("https://", ignoreCase = true) &&
            !pageUrl.startsWith("http://", ignoreCase = true)
        ) return null
        resolvePageUrl()
    }

    val comma = dataUrl.indexOf(',')
    if (comma < 0) return null
    val parameters = dataUrl.substring(0, comma).split(';')
    if (!parameters.first().equals("data:text/html", ignoreCase = true) ||
        parameters.none { it.equals("base64", ignoreCase = true) }
    ) return null
    val html = try {
        val body = dataUrl.substring(comma + 1)
        Base64.Default.decode(if (body.any(Char::isWhitespace)) body.filterNot(Char::isWhitespace) else body)
            .decodeToString()
    } catch (_: IllegalArgumentException) {
        return null
    }
    return html.takeIf(String::isNotBlank)
}
