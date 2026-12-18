package org.skepsun.kototoro.desktop.compat

import eu.kanade.tachiyomi.animesource.model.HttpServer
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import fi.iki.elonen.NanoHTTPD
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.net.ConnectException
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket

class AniyomiHttpServerAbiTest {
    @Test
    fun `extension sees v17 server ABI and host starts and stops real IPv4 loopback`() {
        assertEquals(HttpServer::class.java, AnimeHttpSource::class.java.getMethod("createHttpServer").returnType)
        assertEquals("http://localhost:1", HttpServer.PLACEHOLDER_URL)
        val server = object : HttpServer() {
            override fun serve(session: IHTTPSession): Response =
                NanoHTTPD.newFixedLengthResponse("fixture " + session.uri)
        }
        assertFalse(server.isRunning())
        val port = server.startManaged()
        try {
            assertTrue(server.isRunning())
            assertEquals(port, server.startManaged())
            val result = java.net.URI.create(server.url + "/local").toURL().openConnection(java.net.Proxy.NO_PROXY).apply {
                connectTimeout = 2_000
                readTimeout = 2_000
            }.getInputStream().bufferedReader().use { it.readText() }
            assertEquals("fixture /local", result)
            val localInterfaces = NetworkInterface.getNetworkInterfaces().toList()
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>().filterNot { it.isLoopbackAddress || it.isAnyLocalAddress || it.isMulticastAddress }
            localInterfaces.firstOrNull()?.let { lan ->
                assertThrows(ConnectException::class.java) {
                    Socket().use { it.connect(InetSocketAddress(lan, port), 1_000) }
                }
            }
        } finally {
            server.stopManaged()
        }
        assertFalse(server.isRunning())
        assertThrows(ConnectException::class.java) {
            Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 1_000) }
        }
    }
}
