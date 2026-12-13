package org.skepsun.kototoro.core.library

import android.content.Context
import android.net.Network
import android.os.Build
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.sync.lan.ApprovedLanPeer
import org.skepsun.kototoro.sync.lan.LanPairIdentity
import org.skepsun.kototoro.sync.lan.LanPairingCredential
import org.skepsun.kototoro.sync.lan.LanPairingQr

/** Host for the future phone/TV foreground view. No native dependency is loaded implicitly. */
internal class AndroidLanForegroundPairing(
    private val discovery: AndroidLanDiscovery,
    private val trust: AndroidLanTrust,
    deviceLabel: String,
) {
    private val flow = JvmLanForegroundPairing(trust.localIdentity(deviceLabel), trust::grant)

    fun candidates() = discovery.browse()

    suspend fun invite(
        publish: (JvmLanForegroundPairing.InvitationDisplay) -> Unit,
        confirm: suspend (LanPairIdentity) -> Boolean,
    ) = coroutineScope {
        withLanResource(discovery::bindListener) { bound ->
            val socket = requireNotNull(bound)
            var advertising: Job? = null
            try {
                flow.invite(socket, discovery::allowsPeer, publish = { invite ->
                    publish(invite)
                    if (Build.VERSION.SDK_INT >= 34) {
                        advertising = launch {
                            discovery.advertise(invite.id, socket).catch { cause ->
                                if (cause !is IOException && cause !is SecurityException) throw cause
                                // Retain the numeric fallback if service publication fails.
                            }.collect()
                        }
                    }
                }, confirm)
            } finally {
                advertising?.cancel()
            }
        }
    }

    suspend fun pairWithCode(candidate: AndroidLanDiscovery.Candidate, code: String,
                             confirm: suspend (LanPairIdentity) -> Boolean) =
        pairWithCode(discovery.resolve(candidate), code, confirm)

    suspend fun pairManually(invitationId: String, host: String, port: Int, code: String,
                             confirm: suspend (LanPairIdentity) -> Boolean) =
        discovery.manual(invitationId, host, port)?.let { pairWithCode(it, code, confirm) }

    suspend fun pairWithQr(candidate: AndroidLanDiscovery.Candidate, text: String,
                           confirm: suspend (LanPairIdentity) -> Boolean): ApprovedLanPeer? {
        val qr = LanPairingQr.parse(text) ?: return null
        val credential = LanPairingCredential.fromQr(qr)
        val endpoint = discovery.resolve(candidate)
        if (credential.context.discoveryId != endpoint.invitationId) return null
        return flow.connect(credential, { discovery.connect(endpoint) }, confirm)
    }

    private suspend fun pairWithCode(endpoint: AndroidLanDiscovery.Endpoint, code: String,
                                     confirm: suspend (LanPairIdentity) -> Boolean) =
        LanPairingCredential.fromCode(endpoint.invitationId, code)?.let { credential ->
            flow.connect(credential, { discovery.connect(endpoint) }, confirm)
        }

    companion object {
        /** Call only after experimental native packaging/permissions were explicitly selected by the UI. */
        suspend fun open(context: Context, network: Network, deviceLabel: String) = withContext(Dispatchers.IO) {
            System.loadLibrary("kototoro_lan_pairing")
            AndroidLanForegroundPairing(AndroidLanDiscovery(context, network), AndroidLanTrust(context), deviceLabel)
        }
    }
}
