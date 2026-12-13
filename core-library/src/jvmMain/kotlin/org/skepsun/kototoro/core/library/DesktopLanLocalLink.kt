package org.skepsun.kototoro.core.library

import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections

/** A caller-selected JVM interface/address snapshot; rechecked before opening or using a socket. */
class DesktopLanLocalLink private constructor(
    val interfaceName: String,
    private val local: Inet4Address,
    private val prefix: Int,
) {
    val address: String get() = local.hostAddress

    internal fun bindListener(): ServerSocket {
        requireCurrent()
        return ServerSocket().also { socket ->
            try {
                socket.bind(InetSocketAddress(local, 0), 1)
            } catch (e: Throwable) {
                runCatching { socket.close() }
                throw e
            }
        }
    }

    internal fun connect(ipv4: String, port: Int): Socket {
        require(port in 1..65535)
        val remote = requireNotNull(LanLocalEndpointPolicy.parseIpv4(ipv4)) { "Enter a numeric IPv4 address" }
        require(allowsPeer(remote)) { "Peer is not on the selected local IPv4 link" }
        return Socket().also { socket ->
            try {
                socket.bind(InetSocketAddress(local, 0))
                socket.connect(InetSocketAddress(remote, port), 3_000)
                check(socket.localAddress == local && allowsPeer(remote)) { "Selected interface changed" }
            } catch (e: Throwable) {
                runCatching { socket.close() }
                throw e
            }
        }
    }

    /** Used by desktop discovery before and after a scoped multicast operation. */
    fun permitsDiscoveryAddress(ipv4: String): Boolean =
        LanLocalEndpointPolicy.parseIpv4(ipv4)?.let(::allowsPeer) == true

    fun currentDiscoveryAddress(): Inet4Address {
        requireCurrent()
        val network = NetworkInterface.getByName(interfaceName)
        check(network != null && network.supportsMulticast()) { "Selected link does not support multicast" }
        return local
    }

    internal fun allowsPeer(remote: InetAddress): Boolean =
        stillPresent() && LanLocalEndpointPolicy.permits(remote, local, prefix) &&
            NetworkInterface.getByInetAddress(remote) == null

    private fun requireCurrent() {
        if (!stillPresent()) throw IOException("Selected local address is no longer available")
    }

    private fun stillPresent(): Boolean = NetworkInterface.getByName(interfaceName)?.let { intf ->
        eligible(intf) && intf.interfaceAddresses.any {
            it.address == local && it.networkPrefixLength.toInt() == prefix
        }
    } == true

    companion object {
        /** No default interface or wildcard address. Call off the UI thread. */
        fun available(): List<DesktopLanLocalLink> =
            Collections.list(NetworkInterface.getNetworkInterfaces()).filter(::eligible).flatMap { intf ->
                intf.interfaceAddresses.mapNotNull { row ->
                    val ip = row.address as? Inet4Address ?: return@mapNotNull null
                    val prefix = row.networkPrefixLength.toInt()
                    if (prefix !in 1..31 || ip.isLoopbackAddress || !LanTlsPeerTransport.isAllowedAddress(ip)) {
                        return@mapNotNull null
                    }
                    DesktopLanLocalLink(intf.name, ip, prefix)
                }
            }

        private fun eligible(intf: NetworkInterface): Boolean =
            intf.isUp && !intf.isLoopback && !intf.isPointToPoint && !intf.isVirtual
    }
}
