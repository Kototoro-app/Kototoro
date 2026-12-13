package org.skepsun.kototoro.sync.lan

import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class LanPairingConsentTest {
    @Test
    fun onlyBothApprovalsReturnThePeerIdentity() = runBlocking {
        val localA = LanPairIdentity("Phone", "a".repeat(64))
        val localB = LanPairIdentity("TV", "b".repeat(64))
        for ((phoneApproves, tvApproves) in listOf(true to true, true to false, false to true)) {
            val aToB = Channel<Any>()
            val bToA = Channel<Any>()
            var tvPrompts = 0
            val a = async {
                LanPairingConsent.exchange(ChannelDouble(aToB, bToA), true, localA) {
                    assertEquals(localB, it)
                    phoneApproves
                }
            }
            val b = async {
                LanPairingConsent.exchange(ChannelDouble(bToA, aToB), false, localB) {
                    assertEquals(localA, it)
                    tvPrompts++
                    tvApproves
                }
            }
            if (phoneApproves && tvApproves) {
                val fromA = requireNotNull(a.await())
                assertEquals(localA.certificateSha256, fromA.localCertificateSha256)
                assertEquals(localB, fromA.identity)
                val fromB = requireNotNull(b.await())
                assertEquals(localB.certificateSha256, fromB.localCertificateSha256)
                assertEquals(localA, fromB.identity)
            } else {
                assertNull(a.await())
                assertNull(b.await())
            }
            assertEquals(if (phoneApproves) 1 else 0, tvPrompts)
        }
    }

    private class ChannelDouble(private val out: Channel<Any>, private val input: Channel<Any>) :
        AuthenticatedLanPairingChannel {
        override suspend fun sendIdentity(payload: ByteArray) = out.send(payload)
        override suspend fun receiveIdentity(maxBytes: Int) = (input.receive() as ByteArray).also {
            require(it.size <= maxBytes)
        }
        override suspend fun sendDecision(approved: Boolean) = out.send(approved)
        override suspend fun receiveDecision() = input.receive() as Boolean
    }
}
