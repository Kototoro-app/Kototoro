package org.skepsun.kototoro.desktop.app

import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.security.cert.X509Certificate
import javax.net.ssl.KeyManagerFactory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class DesktopLanIdentityTest {
    @TempDir lateinit var root: Path

    @Test
    fun generatedTwinUseEcdsaIdentityReopensAndOnlySystemStoreCarriesSecrets() {
        val slot = MemorySlot()
        val pin = open(slot)
        assertEquals(pin, open(slot))
        assertEquals(1, slot.writes)
        assertTrue(requireNotNull(slot.record).length < 2560)
        assertTrue(Files.walk(root).use { files -> files.filter(Files::isRegularFile).allMatch {
            it.fileName.toString() == "identity.lock" && Files.size(it) == 0L
        } })
        val reset = MemorySlot()
        assertNotEquals(pin, open(reset))
    }

    @Test
    fun neverRepairsOrWritesOverCorruptCredential() {
        val slot = MemorySlot().apply { record = "v1:bad:not-a-key" }
        assertThrows(IllegalArgumentException::class.java) { open(slot) }
        assertEquals("v1:bad:not-a-key", slot.record)
        assertEquals(0, slot.writes)
    }

    @Test
    fun rejectsUnavailableOsKeyStoreWithoutFileFallback() {
        val inaccessible = object : DesktopDriveCredentialStore {
            override fun read(): String? = error("keyring unavailable")
            override fun write(value: String) = error("must not write")
            override fun clear() = error("must not clear")
        }
        assertThrows(IllegalStateException::class.java) { open(inaccessible) }
        assertTrue(Files.walk(root).use { files -> files.filter(Files::isRegularFile).allMatch { Files.size(it) == 0L } })
    }

    private fun open(slot: DesktopDriveCredentialStore): String = DesktopLanIdentity.open(root, slot) { keys, password, _ ->
        val alias = keys.aliases().nextElement()
        val leaf = keys.getCertificate(alias) as X509Certificate
        assertEquals("EC", leaf.publicKey.algorithm)
        assertTrue(leaf.keyUsage[0]) // digitalSignature
        assertEquals(setOf("1.3.6.1.5.5.7.3.1", "1.3.6.1.5.5.7.3.2"), leaf.extendedKeyUsage.toSet())
        leaf.checkValidity()
        val keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keys, password) }
        assertTrue(keyManagers.keyManagers.isNotEmpty())
        MessageDigest.getInstance("SHA-256").digest(leaf.encoded).toHexString()
    }

    private class MemorySlot : DesktopDriveCredentialStore {
        var record: String? = null
        var writes = 0
        override fun read() = record
        override fun write(value: String) { record = value; writes++ }
        override fun clear() { record = null }
    }
}
