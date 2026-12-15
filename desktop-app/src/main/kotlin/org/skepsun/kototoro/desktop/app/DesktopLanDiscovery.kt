package org.skepsun.kototoro.desktop.app

import java.io.Closeable
import java.net.InetAddress
import java.util.UUID
import javax.jmdns.JmDNS
import javax.jmdns.ServiceInfo
import org.skepsun.kototoro.core.library.DesktopLanLocalLink
import org.skepsun.kototoro.core.library.LanNearbySync
import org.skepsun.kototoro.sync.lan.LanPairingDiscovery

/** Short-lived IPv4 DNS-SD; discovery supplies only an untrusted address and invitation selector. */
internal object DesktopLanDiscovery {
    private fun serviceType(sync: Boolean) =
        (if (sync) LanNearbySync.SERVICE_TYPE else LanPairingDiscovery.SERVICE_TYPE) + ".local."
    private const val maxResults = 64
    private val anonymousName = Regex("Kototoro-[0-9a-f]{12}( \\(\\d{1,4}\\))?")
    private val localTarget = Regex("[A-Za-z0-9_-]{1,63}(\\.[A-Za-z0-9_-]{1,63})*\\.local\\.?", RegexOption.IGNORE_CASE)

    data class Candidate(val name: String, val id: String, val address: String, val port: Int)

    fun browse(link: DesktopLanLocalLink, sync: Boolean = false): List<Candidate> = open(link).use { dns ->
        val type = serviceType(sync)
        val entries = dns.list(type, 2_500)
        if (entries.size > maxResults) return@use emptyList()
        entries.mapNotNull { info ->
            if (!type.equals(info.type, ignoreCase = true)) return@mapNotNull null
            candidate(info.name, info.server, info.port, info.textBytes,
                info.inet4Addresses.map { it.hostAddress }, link::permitsDiscoveryAddress)
        }.groupBy { it.id }.values.mapNotNull { it.singleOrNull() }.sortedBy { it.name }
    }

    fun advertise(link: DesktopLanLocalLink, inviteId: String, port: Int, sync: Boolean = false): Closeable {
        val type = serviceType(sync)
        require(port in 1..65535)
        val data = LanPairingDiscovery.advertisement(inviteId)
        val dns = open(link)
        try {
            dns.registerService(ServiceInfo.create(type, "Kototoro-" + inviteId.take(12), port, 0, 0, data))
            return dns
        } catch (e: Throwable) {
            runCatching { dns.close() }
            throw e
        }
    }

    private fun open(link: DesktopLanLocalLink): JmDNS {
        val address = link.currentDiscoveryAddress()
        // Supply both the hostname and address explicitly, so JmDNS never announces the computer name.
        val label = "kototoro-" + UUID.randomUUID().toString().replace("-", "").take(12)
        return JmDNS.create(InetAddress.getByAddress(label, address.address), label)
    }

    internal fun candidate(
        name: String, target: String?, port: Int, txt: ByteArray, addresses: List<String>, permits: (String) -> Boolean,
    ): Candidate? {
        if (!anonymousName.matches(name) || target == null || target.length > 255 || !localTarget.matches(target) ||
            port !in 1..65535 || txt.size !in 1..64
        ) return null
        val properties = mutableMapOf<String, String>()
        var at = 0
        while (at < txt.size) {
            val length = txt[at++].toInt() and 255
            if (length == 0 || length > txt.size - at) return null
            val bytes = txt.copyOfRange(at, at + length)
            if (bytes.any { it.toInt() !in 32..126 }) return null
            val field = bytes.decodeToString()
            val key = field.substringBefore('=')
            if (key == field || properties.put(key, field.substringAfter('=')) != null) return null
            at += length
        }
        val id = LanPairingDiscovery.parse(properties) ?: return null
        if (!name.startsWith("Kototoro-" + id.take(12))) return null
        val address = addresses.distinct().singleOrNull()?.takeIf(permits) ?: return null
        return Candidate(name, id, address, port)
    }
}
