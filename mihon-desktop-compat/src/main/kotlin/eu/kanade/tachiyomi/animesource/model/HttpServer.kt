package eu.kanade.tachiyomi.animesource.model

import fi.iki.elonen.NanoHTTPD
import org.skepsun.kototoro.source.host.AniyomiManagedHttpServer

/** Aniyomi v17 server ABI. Unlike the upstream default, the JVM host always binds IPv4 loopback. */
open class HttpServer : NanoHTTPD("127.0.0.1", 0), AniyomiManagedHttpServer {
    val url: String get() = "http://127.0.0.1:$listeningPort"

    fun isRunning(): Boolean = isAlive

    override fun start() { startManaged() }
    override fun stop() { stopManaged() }

    // The host does not dispatch to a plugin's start/stop overrides; only its request handler is virtual.
    @Synchronized
    final override fun startManaged(): Int {
        if (!isAlive) super.start(SOCKET_READ_TIMEOUT, true)
        return listeningPort
    }

    @Synchronized
    final override fun stopManaged() { super.stop() }

    companion object {
        const val PLACEHOLDER_URL = "http://localhost:1"
    }
}
