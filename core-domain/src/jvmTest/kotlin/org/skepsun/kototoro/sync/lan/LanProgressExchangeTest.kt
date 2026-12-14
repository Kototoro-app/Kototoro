package org.skepsun.kototoro.sync.lan

import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class LanProgressExchangeTest {
    @Test
    fun transferWorksInBothDirectionsWithoutEcho() = runBlocking {
        val aToB = Channel<LanProgressFrame>()
        val bToA = Channel<LanProgressFrame>()
        val a = ChannelDouble(aToB, bToA)
        val b = ChannelDouble(bToA, aToB)
        val resultA = async {
            var update = emptyList<ByteArray>()
            LanProgressExchange.exchange(a, true, { listOf(byteArrayOf(1)) }) { update = it }
            update
        }
        val resultB = async {
            var update = emptyList<ByteArray>()
            LanProgressExchange.exchange(b, false, { listOf(byteArrayOf(2), byteArrayOf(3)) }) { update = it }
            update
        }
        assertEquals(2, resultA.await().size)
        assertArrayEquals(byteArrayOf(2), resultA.await()[0])
        assertArrayEquals(byteArrayOf(3), resultA.await()[1])
        assertArrayEquals(byteArrayOf(1), resultB.await().single())
    }

    @Test
    fun truncatedOrOversizeIncomingTransferIsNeverApplied() {
        for (oversize in listOf(false, true)) {
            var applied = false
            var sends = 0
            val channel = object : AuthenticatedLanProgressChannel {
                private var reads = 0
                override suspend fun send(frame: LanProgressFrame) { sends++ }
                override suspend fun receive(maxPayloadBytes: Int): LanProgressFrame =
                    when (reads++) {
                        0 -> LanProgressFrame.Batch(byteArrayOf(0x4b, 0x4c, 0x50, 0x44, 1))
                        1 -> LanProgressFrame.Batch(if (oversize) ByteArray(maxPayloadBytes + 1) else byteArrayOf(1))
                        else -> error("transport closed without an end frame")
                    }
            }
            assertThrows(RuntimeException::class.java) {
                runBlocking { LanProgressExchange.exchange(channel, false, { emptyList() }) { applied = true } }
            }
            assertFalse(applied)
            assertEquals(1, sends) // Only readiness, no history.
        }
    }

    @Test
    fun requesterDoesNotExportOrSendWithoutAuthenticatedReadiness() {
        var exported = false
        var sent = false
        for (frame in listOf(LanProgressFrame.End, LanProgressFrame.Batch(byteArrayOf(0x4b, 0x4c, 0x50, 0x44, 2)))) {
            val channel = object : AuthenticatedLanProgressChannel {
                override suspend fun send(frame: LanProgressFrame) { sent = true }
                override suspend fun receive(maxPayloadBytes: Int) = frame
            }
            assertThrows(IllegalStateException::class.java) {
                runBlocking {
                    LanProgressExchange.exchange(channel, true, { exported = true; emptyList() }) {
                        error("must not apply")
                    }
                }
            }
        }
        assertFalse(exported)
        assertFalse(sent)
    }

    private class ChannelDouble(
        private val outbound: Channel<LanProgressFrame>,
        private val inbound: Channel<LanProgressFrame>,
    ) : AuthenticatedLanProgressChannel {
        override suspend fun send(frame: LanProgressFrame) = outbound.send(frame)
        override suspend fun receive(maxPayloadBytes: Int): LanProgressFrame =
            inbound.receive().also { frame ->
                if (frame is LanProgressFrame.Batch) require(frame.payload.size <= maxPayloadBytes)
            }
    }
}
