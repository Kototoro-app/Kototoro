package org.skepsun.kototoro.core.library

import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.sync.lan.AuthenticatedLanPairingChannel
import org.skepsun.kototoro.sync.lan.LanPairIdentity
import org.skepsun.kototoro.sync.lan.LanPairingConsent

class LanPeerTrustStoreTest {
    @TempDir lateinit var dir: Path
    private val phone = LanPairIdentity("Phone", "a".repeat(64))
    private val tv = LanPairIdentity("TV", "b".repeat(64))

    @Test
    fun approvedGrantSurvivesRestartButNotLocalIdentityChangeOrRevocation() = runBlocking {
        val store = LanPeerTrustStore(dir, phone.certificateSha256)
        assertNull(store.trustedFingerprint(tv.certificateSha256))
        assertTrue(store.pairedPins().isEmpty())
        val aToB = Channel<Any>()
        val bToA = Channel<Any>()
        val approveOther = async { LanPairingConsent.exchange(PairChannel(bToA, aToB), false, tv) { true } }
        val approved = requireNotNull(LanPairingConsent.exchange(PairChannel(aToB, bToA), true, phone) { true })
        requireNotNull(approveOther.await())

        store.grant(approved)
        val restarted = LanPeerTrustStore(dir, phone.certificateSha256)
        assertEquals(listOf(tv.certificateSha256), restarted.pairedPins())
        assertArrayEquals(ByteArray(32) { 0xbb.toByte() }, restarted.trustedFingerprint(tv.certificateSha256))
        val newIdentity = LanPeerTrustStore(dir, "c".repeat(64))
        assertNull(newIdentity.trustedFingerprint(tv.certificateSha256))
        assertThrows(IllegalArgumentException::class.java) { newIdentity.grant(approved) }
        assertTrue(restarted.forget(tv.certificateSha256))
        assertFalse(restarted.forget(tv.certificateSha256))
        assertTrue(restarted.pairedPins().isEmpty())
        assertNull(LanPeerTrustStore(dir, phone.certificateSha256).trustedFingerprint(tv.certificateSha256))
    }

    @Test
    fun acceptsNoTrustedPinFromMalformedRecord() {
        val file = dir.resolve("peers-${phone.certificateSha256}.v1")
        Files.write(file, (tv.certificateSha256 + "\ncorrupt\n").encodeToByteArray())
        val store = LanPeerTrustStore(dir, phone.certificateSha256)
        assertThrows(IllegalStateException::class.java) { store.trustedFingerprint(tv.certificateSha256) }
        Files.write(file, ByteArray(4096))
        assertThrows(IllegalStateException::class.java) { store.trustedFingerprint(tv.certificateSha256) }
    }

    private class PairChannel(private val out: Channel<Any>, private val input: Channel<Any>) :
        AuthenticatedLanPairingChannel {
        override suspend fun sendIdentity(payload: ByteArray) = out.send(payload)
        override suspend fun receiveIdentity(maxBytes: Int) = input.receive() as ByteArray
        override suspend fun sendDecision(approved: Boolean) = out.send(approved)
        override suspend fun receiveDecision() = input.receive() as Boolean
    }
}
