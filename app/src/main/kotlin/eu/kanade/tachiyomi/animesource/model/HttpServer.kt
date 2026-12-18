package eu.kanade.tachiyomi.animesource.model

import fi.iki.elonen.NanoHTTPD

/** Binary-compatible Aniyomi server base. Host-created listeners must never bind to the LAN. */
open class HttpServer : NanoHTTPD("127.0.0.1", 0) {

    val url: String
        get() = "http://127.0.0.1:$listeningPort"

    fun isRunning(): Boolean = isAlive

    companion object {
        const val PLACEHOLDER_URL = "http://localhost:1"
    }
}
