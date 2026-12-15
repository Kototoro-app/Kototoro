package org.skepsun.kototoro.core.library

import android.content.Context
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class NearbySyncUnavailable internal constructor() : IOException("No unique nearby sync endpoint")

/** Foreground reconnect/settings facade. The native pairing engine is not needed to reconnect. */
class AndroidLanSyncSettingsSession private constructor(
    private val context: Context,
    private val trust: AndroidLanTrust,
    private val library: LibraryLanProgressSync,
    private val enabledOnlineSources: suspend () -> Set<String>,
) {
    class Peer internal constructor(internal val pin: String, internal val owner: AndroidLanSyncSettingsSession) {
        val label: String get() = pin.take(12)
        override fun toString(): String = "PairedLanPeer"
    }

    val localLabel: String get() = trust.localPairingLabel()

    suspend fun peers(): List<Peer> = withContext(Dispatchers.IO) {
        trust.pairedPins().map { Peer(it, this@AndroidLanSyncSettingsSession) }
    }

    suspend fun forget(peer: Peer): Boolean = withContext(Dispatchers.IO) {
        trust.forget(checkedPin(peer))
    }

    /** Null means no unambiguous selected Wi-Fi/Ethernet link. */
    suspend fun listen(peer: Peer, includeWorks: Boolean = false, publish: (String, Int) -> Unit): LanProgressImportResult? {
        val pin = checkedPin(peer)
        return transport(includeWorks)?.listen(pin, publish)
    }

    suspend fun findAndConnect(peer: Peer, includeWorks: Boolean = false): LanProgressImportResult? {
        val pin = checkedPin(peer)
        return transport(includeWorks)?.findAndConnect(pin)
    }

    suspend fun connect(peer: Peer, ipv4: String, port: Int, includeWorks: Boolean = false): LanProgressImportResult? {
        val pin = checkedPin(peer)
        return transport(includeWorks)?.connect(pin, ipv4, port)
    }

    private fun checkedPin(peer: Peer): String {
        require(peer.owner === this) { "Peer belongs to a different foreground session" }
        return peer.pin
    }

    private fun transport(includeWorks: Boolean): AndroidLanPairedProgress? =
        singleLanSettingsNetwork(context)?.let { AndroidLanPairedProgress(context, it, library.forExchange(includeWorks), enabledOnlineSources) }

    companion object {
        suspend fun open(
            context: Context,
            library: LibraryLanProgressSync,
            enabledOnlineSources: suspend () -> Set<String>,
        ): AndroidLanSyncSettingsSession = withContext(Dispatchers.IO) {
            val app = context.applicationContext
            AndroidLanSyncSettingsSession(app, AndroidLanTrust(app), library, enabledOnlineSources)
        }
    }
}
