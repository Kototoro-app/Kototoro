package org.skepsun.kototoro.core.source

/** The upstream Aniyomi placeholder is an exact origin, never a substring or a general-purpose redirect. */
object AniyomiHttpServerPlaceholder {
    const val ORIGIN = "http://localhost:1"

    fun isPlaceholder(url: String): Boolean = url.startsWith(ORIGIN) &&
        (url.length == ORIGIN.length || url[ORIGIN.length] in "/?#")

    fun rewrite(url: String, loopbackPort: Int): String {
        if (!isPlaceholder(url)) return url
        require(loopbackPort in 1024..65535)
        return "http://127.0.0.1:$loopbackPort" + url.substring(ORIGIN.length)
    }
}
