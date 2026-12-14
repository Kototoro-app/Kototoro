package org.skepsun.kototoro.sync.lan

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

class LanPairingSessionTest {
    private val phone = LanPairIdentity("Phone", "a".repeat(64))
    private val tv = LanPairIdentity("TV", "b".repeat(64))

    @Test
    fun ignoresStaleDiscoveryIdAndReleasesFailedAttemptWithoutRefreshingInvitation() = runBlocking {
        val window = LanPairingWindow({ 0L }) { count -> ByteArray(count) { 1 } }
        val invitation = window.show()
        var handshakes = 0
        val noAuth = LanPairingAuthenticator { _, _ -> handshakes++; null }
        val consent: suspend (LanPairIdentity) -> Boolean = { error("Unauthenticated peer prompted the user") }
        assertNull(LanPairingSession.respond(LanPairingContext("0".repeat(32), LanPairingMethod.QR), window, noAuth, tv, consent))
        assertEquals(0, handshakes)
        repeat(LanPairingWindow.MAX_ATTEMPTS + 1) {
            val method = if (it % 2 == 0) LanPairingMethod.QR else LanPairingMethod.CODE
            assertNull(LanPairingSession.respond(LanPairingContext(invitation.discoveryId, method), window, noAuth, tv, consent))
        }
        assertEquals(LanPairingWindow.MAX_ATTEMPTS, handshakes)
        assertEquals(invitation, window.show())
        assertNull(LanPairingCredential.fromCode("bad-id", "123456"))
        assertNull(LanPairingCredential.fromCode(invitation.discoveryId, "12345"))
        assertFalse(requireNotNull(LanPairingCredential.fromCode(invitation.discoveryId, "123456")).toString().contains("123456"))
    }

    @Test
    fun expiryWhileTheUserIsConfirmingSendsDenialAndCloses() = runBlocking {
        var now = 0L
        val window = LanPairingWindow({ now }) { count -> ByteArray(count) { 1 } }
        val invite = window.show()
        var decision: Boolean? = null
        var closed = false
        val channel = object : LanPairingBootstrap {
            override suspend fun sendIdentity(payload: ByteArray) = Unit
            override suspend fun receiveIdentity(maxBytes: Int) =
                """{"name":"Phone","certificateSha256":"${phone.certificateSha256}"}""".encodeToByteArray()
            override suspend fun sendDecision(approved: Boolean) { decision = approved }
            override suspend fun receiveDecision() = true
            override fun close() { closed = true }
        }
        val granted = LanPairingSession.respond(
            LanPairingContext(invite.discoveryId, LanPairingMethod.CODE), window,
            LanPairingAuthenticator { _, _ -> channel }, tv,
        ) {
            now += LanPairingWindow.INVITATION_MILLIS
            true
        }
        assertNull(granted)
        assertEquals(false, decision)
        assertEquals(true, closed)
    }

    @Test
    fun realJpakeBootstrapOnlyIssuesGrantsAfterCorrectSecretAndBothApprovals() = runBlocking {
        val executable = System.getenv("KOTOTORO_LAN_JPAKE_FIXTURE")
        assumeTrue(!executable.isNullOrBlank(), "Set KOTOTORO_LAN_JPAKE_FIXTURE to run the isolated native test")
        val binary = requireNotNull(executable)
        for ((method, wrong, approved) in listOf(
            Triple(LanPairingMethod.CODE, false, true),
            Triple(LanPairingMethod.QR, false, true),
            Triple(LanPairingMethod.CODE, true, true),
            Triple(LanPairingMethod.QR, true, true),
            Triple(LanPairingMethod.CODE, false, false),
        )) {
            coroutineScope {
                val window = LanPairingWindow.create()
                val invite = window.show()
                val qr = requireNotNull(LanPairingQr.parse(LanPairingQr.fromInvitation(invite).toScannableText()))
                val credential = when (method) {
                    LanPairingMethod.CODE -> requireNotNull(LanPairingCredential.fromCode(
                        invite.discoveryId, if (wrong) changeLast(invite.displayedCode) else invite.displayedCode,
                    ))
                    LanPairingMethod.QR -> LanPairingCredential.fromQr(if (wrong)
                        requireNotNull(LanPairingQr.parse(changeLast(qr.toScannableText()))) else qr)
                }
                val responder = ProcessAuthenticator(binary)
                var responderPrompts = 0
                var initiatorPrompts = 0
                val remote = async {
                    LanPairingSession.respond(credential.context, window, responder, tv) {
                        responderPrompts++
                        assertEquals(phone, it)
                        approved
                    }
                }
                val local = LanPairingSession.initiate(
                    credential, ProcessAuthenticator(binary, responder.port.await()), phone,
                ) {
                    initiatorPrompts++
                    assertEquals(tv, it)
                    true
                }
                if (approved && !wrong) {
                    assertEquals(tv, local?.identity)
                    assertEquals(phone, remote.await()?.identity)
                    assertNull(window.begin(method, invite.discoveryId))
                } else {
                    assertNull(local)
                    assertNull(remote.await())
                    assertNotNull(window.begin(method, invite.discoveryId))
                    window.cancel()
                }
                assertEquals(if (wrong) 0 else 1, responderPrompts)
                assertEquals(if (wrong) 0 else 1, initiatorPrompts)
            }
        }
    }

    private fun changeLast(value: String): String = value.dropLast(1) + if (value.last() == '0') '1' else '0'

    /** Test-only transport; one isolated subprocess owns the J-PAKE socket on each side. */
    private class ProcessAuthenticator(private val executable: String, private val remotePort: Int? = null) :
        LanPairingAuthenticator {
        val port = CompletableDeferred<Int>()

        override suspend fun authenticate(credential: LanPairingCredential, initiator: Boolean): LanPairingBootstrap? {
            val args = if (initiator) listOf(executable, "initiator", requireNotNull(remotePort).toString())
                else listOf(executable, "responder")
            val process = ProcessBuilder(args).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            val channel = ProcessChannel(process)
            var authenticated = false
            try {
                authenticated = runInterruptible(Dispatchers.IO) {
                    if (!initiator) {
                        val line = channel.readLine()
                        require(line.startsWith("PORT "))
                        port.complete(line.removePrefix("PORT ").toInt())
                    }
                    // Domain-separate the two methods and invite IDs before entering the library PAKE.
                    val bytes = credential.useSecret { "${credential.context.protocolLabel}:$it".encodeToByteArray() }
                    try {
                        require(bytes.size in 1..127)
                        channel.output.writeByte(bytes.size)
                        channel.output.write(bytes)
                        channel.output.flush()
                    } finally {
                        bytes.fill(0)
                    }
                    channel.readLine() == "AUTH"
                }
                return channel.takeIf { authenticated }
            } catch (_: EOFException) {
                return null
            } finally {
                if (!authenticated) channel.close()
                if (!port.isCompleted) port.cancel()
            }
        }
    }

    private class ProcessChannel(private val process: Process) : LanPairingBootstrap {
        private val input = DataInputStream(process.inputStream)
        val output = DataOutputStream(process.outputStream)

        fun readLine(): String = buildString {
            repeat(32) {
                val b = input.readUnsignedByte()
                if (b == 10) return@buildString
                require(b in 32..126)
                append(b.toChar())
            }
            error("Oversized fixture status line")
        }

        override suspend fun sendIdentity(payload: ByteArray) = send(1, payload)
        override suspend fun receiveIdentity(maxBytes: Int): ByteArray = receive(1, maxBytes)
        override suspend fun sendDecision(approved: Boolean) = send(2, byteArrayOf(if (approved) 1 else 0))
        override suspend fun receiveDecision(): Boolean = receive(2, 1).single() == 1.toByte()

        private suspend fun send(type: Int, payload: ByteArray): Unit = runInterruptible(Dispatchers.IO) {
            output.writeByte('S'.code)
            output.writeByte(type)
            output.writeShort(payload.size)
            output.write(payload)
            output.flush()
            check(input.readUnsignedByte() == 'Y'.code)
        }

        private suspend fun receive(type: Int, maximum: Int): ByteArray = runInterruptible(Dispatchers.IO) {
            output.writeByte('R'.code)
            output.writeByte(type)
            output.flush()
            val size = input.readUnsignedShort()
            require(size in 1..maximum)
            ByteArray(size).also(input::readFully)
        }

        override fun close() {
            process.destroyForcibly()
            runCatching { output.close() }
            runCatching { input.close() }
        }
    }
}
