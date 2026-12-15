package org.skepsun.kototoro.core.library

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyStore
import java.security.cert.X509Certificate
import javax.net.ssl.KeyManagerFactory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.entity.MangaEntity
import org.skepsun.kototoro.sync.google.data.model.SyncHistory
import org.skepsun.kototoro.sync.lan.AuthenticatedLanPairingChannel
import org.skepsun.kototoro.sync.lan.LanPairIdentity
import org.skepsun.kototoro.sync.lan.LanPairingConsent
import org.skepsun.kototoro.sync.lan.LanPairingDiscovery
import org.skepsun.kototoro.sync.lan.LanProgressExchange
import org.skepsun.kototoro.sync.lan.LanProgressFrame
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LanTlsPeerTransportTest {
    @Test
    fun mutuallyPinnedPeersExchangeInBothDirectionsAndRejectOtherIdentities() = runBlocking {
        val dir = Files.createTempDirectory("kototoro-lan-tls-test")
        try {
            val a = makeIdentity(dir.resolve("a.p12"))
            val b = makeIdentity(dir.resolve("b.p12"))
            val unauthorized = ByteArray(32)
            val loopback = InetAddress.getLoopbackAddress()
            for (rejectClient in listOf(null, true, false)) {
                val aTransport = LanTlsPeerTransport(a.keyManagers, if (rejectClient == false) unauthorized else b.pin)
                val bTransport = LanTlsPeerTransport(b.keyManagers, if (rejectClient == true) unauthorized else a.pin)
                ServerSocket(0, 4, loopback).use { server ->
                    server.soTimeout = 5000
                    supervisorScope {
                        val accepted = async(Dispatchers.IO) {
                            runCatching {
                                server.accept().use { raw ->
                                    bTransport.authenticate(raw, false).use { secure ->
                                        var incoming = ByteArray(0)
                                        LanProgressExchange.exchange(secure, false, { listOf(byteArrayOf(2)) }) {
                                            incoming = it.single()
                                        }
                                        incoming
                                    }
                                }
                            }
                        }
                        val outgoing = runCatching {
                            Socket(loopback, server.localPort).use { raw ->
                                aTransport.authenticate(raw, true).use { secure ->
                                    var incoming = ByteArray(0)
                                    LanProgressExchange.exchange(secure, true, { listOf(byteArrayOf(1)) }) {
                                        incoming = it.single()
                                    }
                                    incoming
                                }
                            }
                        }
                        val incoming = accepted.await()
                        if (rejectClient == null) {
                            assertContentEquals(byteArrayOf(1), incoming.getOrThrow())
                            assertContentEquals(byteArrayOf(2), outgoing.getOrThrow())
                        } else {
                            assertTrue(incoming.isFailure)
                            assertTrue(outgoing.isFailure)
                        }
                    }
                }
            }
        } finally {
            Files.deleteIfExists(dir.resolve("a.p12"))
            Files.deleteIfExists(dir.resolve("b.p12"))
            Files.deleteIfExists(dir)
        }
    }

    @Test
    fun exchangesRoomProgressOverActualTlsSocketsWithoutDrive() = runBlocking {
        val dir = Files.createTempDirectory("kototoro-lan-room-tls")
        val aDb = fixtureDb()
        val bDb = fixtureDb()
        try {
            val a = makeIdentity(dir.resolve("a.p12"))
            val b = makeIdentity(dir.resolve("b.p12"))
            val aIdentity = LanPairIdentity("Phone", a.pin.toHexString())
            val bIdentity = LanPairIdentity("TV", b.pin.toHexString())
            val aStore = LanPeerTrustStore(dir, aIdentity.certificateSha256)
            val bStore = LanPeerTrustStore(dir, bIdentity.certificateSha256)
            val aToB = Channel<Any>()
            val bToA = Channel<Any>()
            val consent = async { LanPairingConsent.exchange(PairChannel(bToA, aToB), false, bIdentity) { true } }
            aStore.grant(requireNotNull(LanPairingConsent.exchange(PairChannel(aToB, bToA), true, aIdentity) { true }))
            val bGrant = requireNotNull(consent.await())
            val aStorage = LibraryLanProgressSync(aDb)
            val bStorage = LibraryLanProgressSync(bDb)
            val configured = setOf("ONLINE")
            aDb.getMangaDao().upsert(fixtureWork(1, "manga"))
            aDb.getMangaDao().upsert(fixtureWork(2, "video"))
            bDb.getMangaDao().upsert(fixtureWork(501, "manga"))
            bDb.getMangaDao().upsert(fixtureWork(502, "video"))
            aDb.getHistoryDao().upsertSync(SyncHistory(1, 10, 20, chapterId = 19).toEntity())
            bDb.getHistoryDao().upsertSync(SyncHistory(502, 10, 55, chapterId = 7).toEntity())
            val loopback = InetAddress.getLoopbackAddress()

            // A has granted B, but B has not persisted the approval yet.
            ServerSocket(0, 1, loopback).use { server ->
                server.soTimeout = 5_000
                val incoming = async(Dispatchers.IO) {
                    runCatching {
                        bStore.exchangeProgress(server.accept(), b.keyManagers, aIdentity.certificateSha256, false, bStorage) { configured }
                    }
                }
                val outgoing = runCatching {
                    aStore.exchangeProgress(Socket(loopback, server.localPort), a.keyManagers,
                        bIdentity.certificateSha256, true, aStorage) { configured }
                }
                assertTrue(incoming.await().isFailure)
                assertTrue(outgoing.isFailure)
                assertNull(aDb.getHistoryDao().find(2))
                assertNull(bDb.getHistoryDao().find(501))
            }
            bStore.grant(bGrant)

            // Revoke B while its authenticated exchange is waiting to read the enabled source set.
            // A is waiting for readiness and must not apply updates. Both sides close promptly.
            ServerSocket(0, 1, loopback).use { server ->
                server.soTimeout = 5_000
                val suspended = CompletableDeferred<Unit>()
                val accepted = async(Dispatchers.IO) {
                    runCatching {
                        bStore.exchangeProgress(server.accept(), b.keyManagers, aIdentity.certificateSha256, false, bStorage) {
                            suspended.complete(Unit)
                            awaitCancellation()
                        }
                    }
                }
                val dialed = async(Dispatchers.IO) {
                    runCatching {
                        aStore.exchangeProgress(Socket(loopback, server.localPort), a.keyManagers,
                            bIdentity.certificateSha256, true, aStorage) { configured }
                    }
                }
                withTimeout(8_000) {
                    suspended.await()
                    assertTrue(bStore.forget(aIdentity.certificateSha256))
                    assertTrue(accepted.await().isFailure)
                    assertTrue(dialed.await().isFailure)
                }
                assertNull(aDb.getHistoryDao().find(2))
                assertNull(bDb.getHistoryDao().find(501))
            }
            bStore.grant(bGrant) // Reuse the synthetic consent grant for the independent positive case.

            ServerSocket(0, 1, loopback).use { server ->
                server.soTimeout = 5_000
                val listener = async(Dispatchers.IO) {
                    // An unrelated connection to the advertised port must not consume the waiting session.
                    assertNull(acceptAuthenticatedOrNull {
                        bStore.exchangeProgress(server.accept(), b.keyManagers, aIdentity.certificateSha256, false, bStorage) {
                            error("Untrusted peer reached source selection")
                        }
                    })
                    bStore.exchangeProgress(server.accept(), b.keyManagers, aIdentity.certificateSha256, false, bStorage) { configured }
                }
                Socket(loopback, server.localPort).use { it.getOutputStream().write("noise".encodeToByteArray()) }
                assertFailsWith<java.io.IOException> {
                    acceptAuthenticatedOrNull<Unit> { throw java.io.IOException("Post-handshake failure") }
                }
                val outcome = aStore.exchangeProgress(Socket(loopback, server.localPort), a.keyManagers,
                    bIdentity.certificateSha256, true, aStorage) { configured }
                assertEquals(LanProgressImportResult(1, 0), outcome)
                assertEquals(LanProgressImportResult(1, 0), listener.await())
            }
            assertEquals(7L, aDb.getHistoryDao().find(2)?.chapterId)
            assertEquals(55L, aDb.getHistoryDao().find(2)?.updatedAt)
            assertEquals(19L, bDb.getHistoryDao().find(501)?.chapterId)
            assertEquals(20L, bDb.getHistoryDao().find(501)?.updatedAt)

            // An existing pairing does not grant metadata by itself. Mismatched choices close
            // the socket before export, while mutual opt-in imports a previously unseen title.
            aDb.getMangaDao().upsert(fixtureWork(3, "novel"))
            aDb.getHistoryDao().upsertSync(SyncHistory(3, 10, 60, chapterId = 12).toEntity())
            val receiver = LibraryLanProgressSync(bDb) { "https://example.org" }.forExchange(true)
            for (optIn in listOf(false, true)) {
                ServerSocket(0, 1, loopback).use { server ->
                    server.soTimeout = 5_000
                    val listening = async(Dispatchers.IO) {
                        runCatching {
                            bStore.exchangeProgress(server.accept(), b.keyManagers, aIdentity.certificateSha256,
                                false, receiver) { configured }
                        }
                    }
                    // Synthetic discovery result, not an actual multicast: exercise the same selection
                    // as Android and desktop, then the real pinned TLS and Room transfer on loopback.
                    val client = aIdentity.certificateSha256
                    val selected = bIdentity.certificateSha256
                    val third = "4".repeat(64)
                    fun endpoint(pin: String, port: Int): Pair<String, Int> {
                        val fields = LanPairingDiscovery.advertisement(LanNearbySync.advertise(pin, client))
                        return requireNotNull(LanPairingDiscovery.parse(fields)) to port
                    }
                    val expected = endpoint(selected, server.localPort)
                    val other = endpoint(third, 1)
                    assertNull(LanNearbySync.select(listOf(other), selected, client) { it.first })
                    assertNull(LanNearbySync.select(listOf(expected, expected), selected, client) { it.first })
                    val match = requireNotNull(LanNearbySync.select(listOf(other, expected), selected, client) { it.first })
                    val outgoing = runCatching {
                        aStore.exchangeProgress(Socket(loopback, match.second), a.keyManagers,
                            selected, true, aStorage.forExchange(optIn)) { configured }
                    }
                    val incoming = withTimeout(8_000) { listening.await() }
                    if (optIn) {
                        assertEquals(LanProgressImportResult(0, unchanged = 2), outgoing.getOrThrow())
                        assertEquals(LanProgressImportResult(1, unchanged = 2, addedWorks = 1), incoming.getOrThrow())
                        assertEquals(12L, bDb.getHistoryDao().find(-1)?.chapterId)
                    } else {
                        assertTrue(outgoing.isFailure && incoming.isFailure)
                        assertNull(bDb.getMangaDao().find(-1))
                    }
                }
            }
        } finally {
            aDb.close()
            bDb.close()
            Files.newDirectoryStream(dir, "peers-*.v1").use { paths -> paths.forEach(Files::deleteIfExists) }
            Files.deleteIfExists(dir.resolve("a.p12"))
            Files.deleteIfExists(dir.resolve("b.p12"))
            Files.deleteIfExists(dir)
        }
    }

    @Test
    fun restoredGrantsAuthenticateAndForgetBlocksTheNextSocket() = runBlocking {
        val dir = Files.createTempDirectory("kototoro-lan-granted-tls")
        try {
            val a = makeIdentity(dir.resolve("a.p12"))
            val b = makeIdentity(dir.resolve("b.p12"))
            val aIdentity = LanPairIdentity("Phone", a.pin.toHexString())
            val bIdentity = LanPairIdentity("TV", b.pin.toHexString())
            val aToB = Channel<Any>()
            val bToA = Channel<Any>()
            val consent = async { LanPairingConsent.exchange(PairChannel(bToA, aToB), false, bIdentity) { true } }
            val aStore = LanPeerTrustStore(dir, aIdentity.certificateSha256)
            val bStore = LanPeerTrustStore(dir, bIdentity.certificateSha256)
            aStore.grant(requireNotNull(LanPairingConsent.exchange(PairChannel(aToB, bToA), true, aIdentity) { true }))
            bStore.grant(requireNotNull(consent.await()))
            val restored = LanPeerTrustStore(dir, aIdentity.certificateSha256)
            val address = InetAddress.getLoopbackAddress()
            for (revoked in listOf(false, true)) {
                if (revoked) assertTrue(restored.forget(bIdentity.certificateSha256))
                ServerSocket(0, 4, address).use { server ->
                    server.soTimeout = 5000
                    val incoming = async(Dispatchers.IO) {
                        runCatching {
                            server.accept().use { tcp ->
                                bStore.authenticate(tcp, b.keyManagers, aIdentity.certificateSha256, false)
                                    .use { it.send(LanProgressFrame.End) }
                            }
                        }
                    }
                    val outgoing = runCatching {
                        Socket(address, server.localPort).use { tcp ->
                            restored.authenticate(tcp, a.keyManagers, bIdentity.certificateSha256, true).use {
                                it.receive(1)
                            }
                        }
                    }
                    assertEquals(!revoked, outgoing.isSuccess)
                    assertEquals(!revoked, incoming.await().isSuccess)
                }
            }
        } finally {
            Files.newDirectoryStream(dir).use { paths -> paths.forEach(Files::deleteIfExists) }
            Files.deleteIfExists(dir)
        }
    }

    private class PairChannel(private val out: Channel<Any>, private val input: Channel<Any>) :
        AuthenticatedLanPairingChannel {
        override suspend fun sendIdentity(payload: ByteArray) = out.send(payload)
        override suspend fun receiveIdentity(maxBytes: Int) = input.receive() as ByteArray
        override suspend fun sendDecision(approved: Boolean) = out.send(approved)
        override suspend fun receiveDecision() = input.receive() as Boolean
    }

    private fun fixtureDb() = Room.inMemoryDatabaseBuilder<MangaDatabase>()
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        .build()

    private fun fixtureWork(id: Long, key: String) = MangaEntity(
        id = id, title = key, altTitles = null, url = "/$key", publicUrl = "https://example.org/$key",
        rating = 0f, isNsfw = false, contentRating = null, coverUrl = "", largeCoverUrl = null,
        state = null, authors = null, source = "ONLINE",
    )

    private data class Identity(val keyManagers: Array<javax.net.ssl.KeyManager>, val pin: ByteArray)

    /** Generates ephemeral localhost-only certificates; no static secrets are checked in. */
    private fun makeIdentity(file: Path): Identity {
        val password = "testfixture"
        val executable = if (System.getProperty("os.name").startsWith("Windows")) "keytool.exe" else "keytool"
        val keytool = Path.of(System.getProperty("java.home"), "bin", executable)
        val process = ProcessBuilder(
            keytool.toString(), "-genkeypair", "-alias", "peer", "-keyalg", "EC", "-groupname", "secp256r1",
            "-dname", "CN=Kototoro LAN fixture", "-validity", "1", "-storetype", "PKCS12", "-keystore",
            file.toString(), "-storepass", password,
        ).redirectErrorStream(true).start()
        val logs = process.inputStream.bufferedReader().readText()
        check(process.waitFor() == 0) { logs }
        val store = KeyStore.getInstance("PKCS12")
        val chars = password.toCharArray()
        Files.newInputStream(file).use { store.load(it, chars) }
        val km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        km.init(store, chars)
        return Identity(km.keyManagers, LanTlsPeerTransport.fingerprint(store.getCertificate("peer") as X509Certificate))
    }
}
