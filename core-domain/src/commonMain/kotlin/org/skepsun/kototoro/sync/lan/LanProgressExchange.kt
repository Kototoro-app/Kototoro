package org.skepsun.kototoro.sync.lan

import kotlinx.coroutines.withTimeout

sealed interface LanProgressFrame {
    class Batch(val payload: ByteArray) : LanProgressFrame
    data object End : LanProgressFrame
}

/**
 * A transport supplies this channel only after peer authentication and authorization; frames
 * must be confidential and integrity-protected. There is no plaintext implementation here.
 * An abrupt EOF must throw, not be reported as a successful authenticated End frame.
 */
interface AuthenticatedLanProgressChannel {
    suspend fun send(frame: LanProgressFrame)
    /** Reject oversized frames before allocating their bodies. */
    suspend fun receive(maxPayloadBytes: Int): LanProgressFrame
}

/**
 * Requester writes first, responder reads first. Receiving a complete bounded transfer precedes
 * application; an interrupted incoming transfer is never mistaken for a complete update.
 */
object LanProgressExchange {
    const val MAX_BATCHES = 256
    const val MAX_TRANSFER_BYTES = 16 * 1024 * 1024
    private const val EXCHANGE_TIMEOUT_MS = 45_000L

    suspend fun exchange(
        channel: AuthenticatedLanProgressChannel,
        initiator: Boolean,
        export: suspend () -> List<ByteArray>,
        apply: suspend (List<ByteArray>) -> Unit,
    ) = exchangeVersion(channel, initiator, export, apply, 1)

    /** Explicit, bilateral opt-in. No downgrade and no metadata export before both peers agree. */
    suspend fun exchangeIncludingWorks(
        channel: AuthenticatedLanProgressChannel,
        initiator: Boolean,
        export: suspend () -> List<ByteArray>,
        apply: suspend (List<ByteArray>) -> Unit,
    ) = exchangeVersion(channel, initiator, export, apply, 2)

    private suspend fun exchangeVersion(
        channel: AuthenticatedLanProgressChannel, initiator: Boolean,
        export: suspend () -> List<ByteArray>, apply: suspend (List<ByteArray>) -> Unit, version: Byte,
    ) = withTimeout(EXCHANGE_TIMEOUT_MS) {
        val ready = byteArrayOf(0x4b, 0x4c, 0x50, 0x44, version)
        // TLS 1.3 clients can finish their local handshake before the server accepts the
        // client certificate. Exchange readiness over the authorized channel before exporting.
        if (initiator) {
            receiveReady(channel, ready)
            channel.send(LanProgressFrame.Batch(ready.copyOf()))
            send(channel, export())
            apply(receive(channel))
        } else {
            channel.send(LanProgressFrame.Batch(ready.copyOf()))
            receiveReady(channel, ready)
            val incoming = receive(channel)
            // Snapshot before applying incoming rows. Peers exchange independent local edits,
            // avoiding immediate echo and allowing each database's own transaction to decide winners.
            send(channel, export())
            apply(incoming)
        }
    }

    private suspend fun receiveReady(channel: AuthenticatedLanProgressChannel, ready: ByteArray) {
        val frame = channel.receive(ready.size)
        check(frame is LanProgressFrame.Batch && frame.payload.contentEquals(ready)) {
            "LAN progress peer did not confirm protocol readiness"
        }
    }

    private suspend fun send(channel: AuthenticatedLanProgressChannel, packets: List<ByteArray>) {
        val limits = TransferLimits()
        for (packet in packets) limits.add(packet)
        for (packet in packets) channel.send(LanProgressFrame.Batch(packet))
        channel.send(LanProgressFrame.End)
    }

    private suspend fun receive(channel: AuthenticatedLanProgressChannel): List<ByteArray> {
        val packets = mutableListOf<ByteArray>()
        val limits = TransferLimits()
        while (true) {
            when (val frame = channel.receive(limits.maxNextPayloadBytes)) {
                LanProgressFrame.End -> return packets
                is LanProgressFrame.Batch -> {
                    limits.add(frame.payload)
                    packets += frame.payload
                }
            }
        }
    }

    private class TransferLimits {
        private var packets = 0
        private var bytes = 0
        val maxNextPayloadBytes: Int
            get() = if (packets >= MAX_BATCHES) 0 else minOf(MAX_TRANSFER_BYTES - bytes, LanProgressCodec.MAX_BYTES)

        fun add(payload: ByteArray) {
            require(payload.size in 1..maxNextPayloadBytes) { "LAN progress transfer exceeds limits" }
            packets++
            bytes += payload.size
        }
    }
}
