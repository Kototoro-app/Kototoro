package org.skepsun.kototoro.aniyomi

import eu.kanade.tachiyomi.animesource.model.HttpServer
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import java.io.Closeable
import java.io.IOException
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A selected playback or download owns its listener. Resolving a list of candidates alone
 * does not start one, and a listener is never reused for a different source instance.
 */
internal class AniyomiHostedStream private constructor(
    val source: AnimeHttpSource,
    private val server: HttpServer,
    private val port: Int,
) : Closeable {
    private val closed = AtomicBoolean()

    fun rewrite(url: String): String {
        if (!isPlaceholder(url)) return url
        check(!closed.get()) { "Aniyomi stream listener has closed" }
        return "http://127.0.0.1:$port" + url.substring(HttpServer.PLACEHOLDER_URL.length)
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            synchronized(server) { runCatching { server.stop() } }
        }
    }

    companion object {
        fun isPlaceholder(url: String): Boolean {
            if (!url.startsWith(HttpServer.PLACEHOLDER_URL)) return false
            if (url.length > HttpServer.PLACEHOLDER_URL.length &&
                url[HttpServer.PLACEHOLDER_URL.length] !in "/?#"
            ) return false
            return runCatching {
                val uri = URI(url)
                uri.scheme == "http" && uri.rawAuthority == "localhost:1"
            }.getOrDefault(false)
        }

        fun needsServer(url: String, tracks: Iterable<String>): Boolean =
            isPlaceholder(url) || tracks.any(::isPlaceholder)

        @Throws(IOException::class)
        fun open(source: AnimeHttpSource): AniyomiHostedStream {
            val server = try {
                source.createHttpServer()
            } catch (error: LinkageError) {
                throw IOException("Aniyomi stream listener ABI is unavailable", error)
            } ?: throw IOException("Aniyomi source did not supply a stream listener")
            return synchronized(server) {
                // A source that returns a singleton cannot have two concurrent owners.
                if (server.isRunning()) throw IOException("Aniyomi source returned an already running listener")
                try {
                    server.start()
                    val port = server.listeningPort
                    if (!server.isRunning() || port !in 1024..65535) {
                        throw IOException("Aniyomi stream listener did not open a local port")
                    }
                    AniyomiHostedStream(source, server, port)
                } catch (error: LinkageError) {
                    runCatching { server.stop() }
                    throw IOException("Aniyomi stream listener ABI is unavailable", error)
                } catch (error: Exception) {
                    runCatching { server.stop() }
                    throw error
                }
            }
        }
    }
}
