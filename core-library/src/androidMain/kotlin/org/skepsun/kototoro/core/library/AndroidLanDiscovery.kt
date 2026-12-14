package org.skepsun.kototoro.core.library

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.ServerSocket
import java.util.concurrent.Executor
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.skepsun.kototoro.sync.lan.LanPairingDiscovery

/** Explicitly selected Wi-Fi/Ethernet only. No discovery, listener, or TCP dial on construction. */
@Suppress("MissingPermission") // Caller owns applicable platform permissions and handles denial.
internal class AndroidLanDiscovery(context: Context, private val network: Network, pairedSync: Boolean = false) {
    private val typeName = if (pairedSync) LanNearbySync.SERVICE_TYPE else LanPairingDiscovery.SERVICE_TYPE
    private val connectivity = checkNotNull(context.getSystemService(ConnectivityManager::class.java))
    private val nsd = checkNotNull(context.getSystemService(NsdManager::class.java))

    internal class Candidate(internal val service: NsdServiceInfo)
    class Endpoint internal constructor(val invitationId: String, val address: InetAddress, val port: Int)

    /** Advertise an already bound listener, only for the lifetime of foreground collection. */
    fun advertise(invitationId: String, listener: ServerSocket): Flow<String> = callbackFlow {
        check(Build.VERSION.SDK_INT >= 34 && usable())
        check(listener.isBound && !listener.isClosed && listener.localPort in 1..65535)
        val host = listener.inetAddress
        check(!host.isAnyLocalAddress && !host.isLoopbackAddress &&
            LanTlsPeerTransport.isAllowedAddress(host) &&
            connectivity.getLinkProperties(network)?.linkAddresses?.any { it.address == host } == true)
        val info = NsdServiceInfo().apply {
            network = this@AndroidLanDiscovery.network
            serviceName = "Kototoro-" + invitationId.take(12)
            serviceType = typeName
            port = listener.localPort
            LanPairingDiscovery.advertisement(invitationId).forEach { (key, value) -> setAttribute(key, value) }
        }
        val registration = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) { trySend(info.serviceName) }
            override fun onRegistrationFailed(info: NsdServiceInfo, code: Int) { close(IOException("NSD register: $code")) }
            override fun onServiceUnregistered(info: NsdServiceInfo) { close() }
            override fun onUnregistrationFailed(info: NsdServiceInfo, code: Int) { close(IOException("NSD unregister: $code")) }
        }
        nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, registration)
        val deadline = launch { delay(INVITATION_LIFETIME_MS); close() }
        awaitClose {
            deadline.cancel()
            runCatching { nsd.unregisterService(registration) }
        }
    }

    /** Unresolved ephemeral instances: cannot be used as a host address or a trusted identity. */
    fun browse(): Flow<List<Candidate>> = callbackFlow {
        check(Build.VERSION.SDK_INT >= 34 && usable())
        val found = mutableMapOf<String, Candidate>()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) { close() }
            override fun onStartDiscoveryFailed(type: String, code: Int) { close(IOException("NSD browse: $code")) }
            override fun onStopDiscoveryFailed(type: String, code: Int) { close(IOException("NSD stop: $code")) }

            override fun onServiceFound(info: NsdServiceInfo) {
                if (info.network != network || !matchesType(info) || !anonymousName(info.serviceName)) return
                if (found.size >= 64 && info.serviceName !in found) {
                    close(IOException("Too many LAN pairing advertisements"))
                    return
                }
                val existing = found[info.serviceName]
                if (existing == null) {
                    found[info.serviceName] = Candidate(info)
                    trySend(found.values.toList())
                }
            }

            override fun onServiceLost(info: NsdServiceInfo) {
                if (info.network == network && found.remove(info.serviceName) != null) {
                    trySend(found.values.toList())
                }
            }
        }
        nsd.discoverServices(typeName, NsdManager.PROTOCOL_DNS_SD,
            network, callbackExecutor, listener)
        val deadline = launch { delay(INVITATION_LIFETIME_MS); close() }
        awaitClose {
            deadline.cancel()
            runCatching { nsd.stopServiceDiscovery(listener) }
        }
    }

    /** Resolve only the selected service and stop once a complete eligible response is received. */
    suspend fun resolve(candidate: Candidate): Endpoint = withTimeout(5_000) {
        resolveUpdates(candidate).first()
    }

    private fun resolveUpdates(candidate: Candidate): Flow<Endpoint> = callbackFlow {
        check(Build.VERSION.SDK_INT >= 34 && usable() && candidate.service.network == network)
        val callback = object : NsdManager.ServiceInfoCallback {
            override fun onServiceInfoCallbackRegistrationFailed(code: Int) { close(IOException("NSD resolve: $code")) }
            override fun onServiceInfoCallbackUnregistered() { close() }
            override fun onServiceLost() { close(IOException("LAN pairing advertisement ended")) }

            override fun onServiceUpdated(info: NsdServiceInfo) {
                if (info.network != network || info.serviceName != candidate.service.serviceName ||
                    !matchesType(info) || info.port !in 1..65535) return
                val id = LanPairingDiscovery.parse(info.attributes.mapValues { (_, value) ->
                    value?.takeIf { it.size <= 32 && it.all { byte -> byte.toInt() in 32..126 } }
                        ?.toString(Charsets.US_ASCII).orEmpty()
                }) ?: return
                if (!info.serviceName.startsWith("Kototoro-" + id.take(12))) return
                val addresses = info.hostAddresses
                val address = if (typeName == LanNearbySync.SERVICE_TYPE) {
                    addresses.filterIsInstance<Inet4Address>().firstNotNullOfOrNull(::onLink)
                } else addresses.firstNotNullOfOrNull(::onLink)
                if (address == null) return
                trySend(Endpoint(id, address, info.port))
            }
        }
        nsd.registerServiceInfoCallback(candidate.service, callbackExecutor, callback)
        awaitClose { runCatching { nsd.unregisterServiceInfoCallback(callback) } }
    }

    /** Caller delivers public invite ID, numeric address and port separately; never resolves DNS. */
    fun manual(invitationId: String, host: String, port: Int): Endpoint? {
        if (port !in 1..65535 ||
            LanPairingDiscovery.parse(mapOf("v" to "1", "id" to invitationId)) == null) return null
        val address = LanLocalEndpointPolicy.parseIpv4(host)?.let(::onLink) ?: return null
        return Endpoint(invitationId, address, port)
    }

    /** Bind before dialing so a VPN/default-network switch cannot route the pairing socket. Call off main. */
    fun connect(endpoint: Endpoint): Socket = connectOnLink(endpoint.address, endpoint.port)

    /** Paired data is addressed explicitly and uses the same selected interface, never DNS. */
    fun connectPaired(host: String, port: Int): Socket {
        require(port in 1..65535)
        val address = requireNotNull(LanLocalEndpointPolicy.parseIpv4(host)) { "Enter a numeric IPv4 address" }
        return connectOnLink(address, port)
    }

    private fun connectOnLink(peer: InetAddress, port: Int): Socket {
        val address = onLink(peer) ?: throw IOException("LAN endpoint is no longer on-link")
        val socket = Socket()
        try {
            network.bindSocket(socket)
            socket.connect(InetSocketAddress(address, port), 3_000)
            return socket
        } catch (error: Throwable) {
            runCatching { socket.close() }
            throw error
        }
    }

    /** No wildcard listener: bind only the chosen Wi-Fi/Ethernet network's concrete local address. */
    fun bindListener(): ServerSocket {
        check(usable())
        val host = connectivity.getLinkProperties(network)?.linkAddresses?.asSequence()
            ?.map { it.address }?.filterIsInstance<Inet4Address>()
            ?.firstOrNull { !it.isLoopbackAddress && LanTlsPeerTransport.isAllowedAddress(it) }
            ?: throw IOException("Selected network has no private IPv4 address")
        return ServerSocket(0, 1, host)
    }

    fun allowsPeer(address: InetAddress): Boolean = onLink(address) != null

    private fun usable(): Boolean {
        val caps = connectivity.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
            (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
    }

    private fun onLink(address: InetAddress): InetAddress? {
        if (!usable()) return null
        val properties = connectivity.getLinkProperties(network) ?: return null
        if (properties.linkAddresses.any { it.address == address } ||
            properties.linkAddresses.none { LanLocalEndpointPolicy.permits(address, it.address, it.prefixLength) }) return null
        if (address !is Inet6Address || !address.isLinkLocalAddress) return address
        val interfaceName = properties.interfaceName ?: return null
        val iface = NetworkInterface.getByName(interfaceName) ?: return null
        if (address.scopeId != 0 && address.scopeId != iface.index) return null
        return Inet6Address.getByAddress(null, address.address, iface.index)
    }

    private fun matchesType(info: NsdServiceInfo) =
        info.serviceType?.trim('.') == typeName

    private fun anonymousName(name: String): Boolean = INVITE_NAME.matches(name)

    private companion object {
        const val INVITATION_LIFETIME_MS = 300_000L
        // A single looper serializes Android callbacks and discovery state, not network I/O.
        val callbackExecutor = Executor { android.os.Handler(android.os.Looper.getMainLooper()).post(it) }
        val INVITE_NAME = Regex("Kototoro-[0-9a-f]{12}( \\(\\d{1,4}\\))?")
    }
}
