@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package org.skepsun.kototoro.ios

import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.coroutines.resume
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.suspendCancellableCoroutine
import org.skepsun.kototoro.sync.lan.LanPairIdentity
import org.skepsun.kototoro.sync.lan.LanPairingAuthenticator
import org.skepsun.kototoro.sync.lan.LanPairingBootstrap
import org.skepsun.kototoro.sync.lan.LanPairingConsent
import org.skepsun.kototoro.sync.lan.LanPairingCredential
import org.skepsun.kototoro.sync.lan.LanPairingDiscovery
import org.skepsun.kototoro.sync.lan.LanPairingMethod
import org.skepsun.kototoro.sync.lan.LanPairingPrelude
import org.skepsun.kototoro.sync.lan.LanPairingQr
import org.skepsun.kototoro.sync.lan.LanPairingSession
import org.skepsun.kototoro.sync.lan.LanPairingWindow
import platform.Foundation.NSData
import platform.Foundation.create

class IosLanInvitation internal constructor(val discoveryId: String, val code: String, val qrText: String) {
    override fun toString(): String = "IosLanInvitation(redacted)"
}

class IosLanPairIdentity(val name: String, val certificateSha256: String) {
    internal fun common() = LanPairIdentity(name, certificateSha256)
}

/** Opaque proof that this iOS local certificate and the other device approved. */
class IosLanPeerGrant internal constructor(val localCertificateSha256: String, val peer: IosLanPairIdentity)

interface IosLanPairingReply {
    fun accepted(approved: Boolean)
}

interface IosLanPairingConsent {
    fun approve(peer: IosLanPairIdentity, reply: IosLanPairingReply)
}

/** App implementation owns a single native PAKE connection; never connect it to the data channel. */
interface IosLanPairingPipe {
    fun writeSelector(payload: NSData, reply: IosLanFrameReply)
    fun readSelector(reply: IosLanFrameReply)
    fun begin(initiator: Boolean, discoveryId: String, method: Int, secret: NSData, reply: IosLanFrameReply)
    fun send(type: Int, payload: NSData, reply: IosLanFrameReply)
    fun receive(type: Int, maxLength: Int, reply: IosLanFrameReply)
    fun close()
}

class IosLanPairing {
    val discoveryServiceType get() = LanPairingDiscovery.SERVICE_TYPE
    fun parseDiscovery(fields: Map<String, String>): String? = LanPairingDiscovery.parse(fields)
    fun discoveryAdvertisement(discoveryId: String): Map<String, String>? =
        runCatching { LanPairingDiscovery.advertisement(discoveryId) }.getOrNull()

    private val window = LanPairingWindow.create()

    @Throws(Exception::class)
    suspend fun invitation(): IosLanInvitation {
        val invitation = window.show()
        return IosLanInvitation(invitation.discoveryId, invitation.displayedCode, LanPairingQr.fromInvitation(invitation).toScannableText())
    }

    @Throws(Exception::class)
    suspend fun dismissInvitation() = window.cancel()

    @Throws(Exception::class)
    suspend fun pairWithCode(
        discoveryId: String, code: String, local: IosLanPairIdentity, pipe: IosLanPairingPipe, consent: IosLanPairingConsent,
    ): IosLanPeerGrant? = initiate(LanPairingCredential.fromCode(discoveryId, code), local, pipe, consent)

    @Throws(Exception::class)
    suspend fun pairWithQr(
        text: String, local: IosLanPairIdentity, pipe: IosLanPairingPipe, consent: IosLanPairingConsent,
    ): IosLanPeerGrant? = initiate(LanPairingQr.parse(text)?.let(LanPairingCredential.Companion::fromQr), local, pipe, consent)

    @Throws(Exception::class)
    suspend fun respond(
        local: IosLanPairIdentity, pipe: IosLanPairingPipe, consent: IosLanPairingConsent,
    ): IosLanPeerGrant? = try {
        val reply = nativeCall(pipe, pipe::readSelector)
        val selector = (reply as? Response.Success)?.payload
        val context = if (selector?.length == LanPairingPrelude.SIZE.toULong()) {
            selector.bytes?.readBytes(LanPairingPrelude.SIZE)?.let(LanPairingPrelude::parse)
        } else null
        if (context == null) null else LanPairingSession.respond(context, window, authenticator(pipe), local.common()) {
            confirm(pipe, consent, identity(it))
        }?.let { IosLanPeerGrant(it.localCertificateSha256, identity(it.identity)) }
    } finally {
        pipe.close()
    }

    private suspend fun initiate(
        credential: LanPairingCredential?, local: IosLanPairIdentity,
        pipe: IosLanPairingPipe, consent: IosLanPairingConsent,
    ): IosLanPeerGrant? = try {
        if (credential == null) null else {
            val selector = toData(LanPairingPrelude.encode(credential.context))
            if (nativeCall(pipe) { pipe.writeSelector(selector, it) } !is Response.Success) null
            else LanPairingSession.initiate(credential, authenticator(pipe), local.common()) {
                confirm(pipe, consent, identity(it))
            }?.let { IosLanPeerGrant(it.localCertificateSha256, identity(it.identity)) }
        }
    } finally {
        pipe.close()
    }

    private fun identity(peer: LanPairIdentity) = IosLanPairIdentity(peer.name, peer.certificateSha256)

    private fun authenticator(pipe: IosLanPairingPipe) = LanPairingAuthenticator { credential, initiator ->
        val method = if (credential.context.method == LanPairingMethod.CODE) 1 else 2
        val secret = credential.useSecret { it.encodeToByteArray() }
        val data = try { toData(secret) } finally { secret.fill(0) }
        if (nativeCall(pipe) { pipe.begin(initiator, credential.context.discoveryId, method, data, it) } is Response.Success) {
            PairingChannel(pipe)
        } else null
    }

    @OptIn(ExperimentalAtomicApi::class)
    private suspend fun confirm(pipe: IosLanPairingPipe, consent: IosLanPairingConsent, peer: IosLanPairIdentity): Boolean =
        suspendCancellableCoroutine { continuation ->
            val once = AtomicBoolean(false)
            continuation.invokeOnCancellation { once.store(true); pipe.close() }
            if (!once.load()) consent.approve(peer, object : IosLanPairingReply {
                override fun accepted(approved: Boolean) {
                    if (once.compareAndSet(false, true)) continuation.resume(approved)
                }
            })
        }
}

private sealed interface Response {
    class Success(val payload: NSData?) : Response
    data object Closed : Response
}

@OptIn(ExperimentalAtomicApi::class)
private suspend fun nativeCall(pipe: IosLanPairingPipe, start: (IosLanFrameReply) -> Unit): Response =
    suspendCancellableCoroutine { continuation ->
        val once = AtomicBoolean(false)
        continuation.invokeOnCancellation { once.store(true); pipe.close() }
        if (!once.load()) start(object : IosLanFrameReply {
            override fun completed(payload: NSData?) {
                if (once.compareAndSet(false, true)) continuation.resume(Response.Success(payload))
            }
            override fun failed() {
                if (once.compareAndSet(false, true)) continuation.resume(Response.Closed)
            }
        })
    }

private fun toData(bytes: ByteArray): NSData =
    bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }

private class PairingChannel(private val pipe: IosLanPairingPipe) : LanPairingBootstrap {
    override suspend fun sendIdentity(payload: ByteArray) = write(1, payload)
    override suspend fun receiveIdentity(maxBytes: Int): ByteArray = read(1, maxBytes)
    override suspend fun sendDecision(approved: Boolean) = write(2, byteArrayOf(if (approved) 1 else 0))
    override suspend fun receiveDecision(): Boolean = read(2, 1).single() == 1.toByte()

    private suspend fun write(type: Int, payload: ByteArray) {
        require(payload.size in 1..LanPairingConsent.MAX_IDENTITY_BYTES)
        check(nativeCall(pipe) { pipe.send(type, toData(payload), it) } is Response.Success) { "Pairing connection closed" }
    }

    private suspend fun read(type: Int, max: Int): ByteArray {
        require(max in 1..LanPairingConsent.MAX_IDENTITY_BYTES)
        val response = nativeCall(pipe) { pipe.receive(type, max, it) }
        val bytes = (response as? Response.Success)?.payload ?: error("Pairing connection closed")
        require(bytes.length in 1uL..max.toULong())
        return requireNotNull(bytes.bytes).readBytes(bytes.length.toInt())
    }

    override fun close() = pipe.close()
}
