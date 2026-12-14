package org.skepsun.kototoro.core.library

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Network
import android.os.Build
import kotlinx.coroutines.flow.map
import org.skepsun.kototoro.sync.lan.LanPairingQr

/** Foreground-only Android settings bridge. Creating it never starts discovery or a listener. */
class AndroidLanPairingSettingsSession private constructor(
    private val host: AndroidLanForegroundPairing,
) {
    class Nearby internal constructor(internal val candidate: AndroidLanDiscovery.Candidate) {
        // Only an anonymous, ephemeral suffix; never a hostname or device identity.
        val label: String = candidate.service.serviceName.removePrefix("Kototoro-")
    }

    class Invite internal constructor(display: JvmLanForegroundPairing.InvitationDisplay) {
        val code: String = display.code
        val qr: String = display.qrText
        val invitationId: String = display.id
        val address: String = requireNotNull(display.address.hostAddress)
        val port: Int = display.port
        override fun toString(): String = "Invite(redacted)"
    }

    fun nearby() = host.candidates().map { list -> list.map(::Nearby) }

    suspend fun invite(publish: (Invite) -> Unit, consent: suspend (String) -> Boolean): Boolean =
        host.invite({ publish(Invite(it)) }) { consent(it.name) } != null

    suspend fun code(selected: Nearby, code: String, consent: suspend (String) -> Boolean): Boolean =
        host.pairWithCode(selected.candidate, code) { consent(it.name) } != null

    suspend fun manual(id: String, hostAddress: String, port: Int, code: String, consent: suspend (String) -> Boolean): Boolean =
        host.pairManually(id, hostAddress, port, code) { consent(it.name) } != null

    suspend fun qr(selected: Nearby, qr: String, consent: suspend (String) -> Boolean): Boolean =
        host.pairWithQr(selected.candidate, qr) { consent(it.name) } != null

    companion object {
        val canDiscover: Boolean get() = Build.VERSION.SDK_INT >= 34

        /** A prefix only selects the candidate; the coordinator checks the full resolved invite ID. */
        fun qrCandidateLabel(qr: String): String? = LanPairingQr.parse(qr)?.discoveryId?.take(12)

        suspend fun open(context: Context, deviceLabel: String): AndroidLanPairingSettingsSession? {
            val network = singleLanSettingsNetwork(context) ?: return null
            return AndroidLanPairingSettingsSession(AndroidLanForegroundPairing.open(context, network, deviceLabel))
        }
    }
}

/** Explicit foreground use only; do not choose arbitrarily between Wi-Fi and Ethernet. */
internal fun singleLanSettingsNetwork(context: Context): Network? {
    val connectivity = context.getSystemService(ConnectivityManager::class.java)
    return connectivity.allNetworks.singleOrNull { network ->
        connectivity.getNetworkCapabilities(network)?.let {
            it.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
                (it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
        } == true
    }
}
