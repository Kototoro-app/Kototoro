package org.skepsun.kototoro.core.library

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import java.net.InetAddress
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.core.db.MangaDatabase

class DesktopLanLinkTest {
    @TempDir lateinit var directory: Path

    @Test
    fun selectedLiveLinkBindsOnlyItsAddressAndRejectsInvalidPeersBeforeDial() {
        val links = DesktopLanLocalLink.available()
        assumeTrue(links.isNotEmpty(), "No eligible private IPv4 interface on this host")
        val link = links.first()
        val bound = requireNotNull(LanLocalEndpointPolicy.parseIpv4(link.address))
        link.bindListener().use { socket ->
            assertEquals(bound, socket.inetAddress)
            assertFalse(socket.inetAddress.isAnyLocalAddress)
            assertFalse(socket.inetAddress.isLoopbackAddress)
            assertTrue(socket.localPort > 0)
        }
        for (address in listOf(link.address, "127.0.0.1", "0.0.0.0", "8.8.8.8", "example.invalid", "010.0.0.2")) {
            assertFailsWith<IllegalArgumentException> { link.connect(address, 12345).close() }
        }
        assertFalse(link.allowsPeer(InetAddress.getLoopbackAddress()))
    }

    @Test
    fun unpairedPeerCannotOpenSyncListenerOrDial() = runBlocking {
        val links = DesktopLanLocalLink.available()
        assumeTrue(links.isNotEmpty(), "No eligible private IPv4 interface on this host")
        val password = "fixture-password".toCharArray()
        val keyFile = directory.resolve("fixture.p12")
        val keytool = Path.of(System.getProperty("java.home"), "bin", if (
            System.getProperty("os.name").startsWith("Windows", ignoreCase = true)
        ) "keytool.exe" else "keytool")
        val process = ProcessBuilder(
            keytool.toString(), "-genkeypair", "-alias", "peer", "-keyalg", "EC",
            "-groupname", "secp256r1", "-dname", "CN=LAN desktop fixture",
            "-validity", "1", "-storetype", "PKCS12", "-keystore", keyFile.toString(),
            "-storepass", String(password),
        ).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        assertEquals(0, process.waitFor(), output)
        val keystore = KeyStore.getInstance("PKCS12").apply { Files.newInputStream(keyFile).use { load(it, password) } }
        val library = Room.inMemoryDatabaseBuilder<MangaDatabase>()
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
        try {
            val linksSession = DesktopLanPeerSession(keystore, password, directory.resolve("grants"), "Desktop",
                LibraryLanProgressSync(library)) { error("Unapproved peers must not read source configuration") }
            assertTrue(linksSession.localLabel.matches(Regex("[a-f0-9]{12}")))
            assertTrue(linksSession.pairedPins().isEmpty())
            val unpaired = "a".repeat(64)
            assertFailsWith<IllegalStateException> {
                linksSession.listenSync(links.first(), unpaired) { _, _ -> error("Listener must not start") }
            }
            assertFailsWith<IllegalStateException> {
                linksSession.connectSync(links.first(), unpaired, "8.8.8.8", 12345)
            }
            assertFalse(linksSession.pairWithCode(links.first(), "8.8.8.8", 12345, "bad-id", "123456") {
                error("Invalid selector must not reach consent")
            })
        } finally {
            password.fill('\u0000')
            library.close()
        }
    }
}
