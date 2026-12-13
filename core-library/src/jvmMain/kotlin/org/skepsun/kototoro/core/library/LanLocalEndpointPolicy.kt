package org.skepsun.kototoro.core.library

import java.net.InetAddress

/** No hostnames, public addresses, off-link routes or self endpoints in user-facing LAN pairing. */
internal object LanLocalEndpointPolicy {
    fun parseIpv4(text: String): InetAddress? {
        if (text.length !in 7..15) return null
        val parts = text.split('.')
        if (parts.size != 4) return null
        val bytes = ByteArray(4)
        for ((index, part) in parts.withIndex()) {
            if (part.length !in 1..3 || part.any { it !in '0'..'9' } ||
                (part.length > 1 && part.startsWith('0'))) return null
            val value = part.toInt()
            if (value > 255) return null
            bytes[index] = value.toByte()
        }
        return InetAddress.getByAddress(bytes)
    }

    fun permits(remote: InetAddress, local: InetAddress, prefix: Int): Boolean {
        if (remote == local || remote.isAnyLocalAddress || remote.isMulticastAddress ||
            remote.isLoopbackAddress || !LanTlsPeerTransport.isAllowedAddress(remote)) return false
        val target = remote.address
        val origin = local.address
        if (target.size != origin.size || prefix !in 1..target.size * 8) return false
        var allHostZero = true
        var allHostOne = true
        for (i in target.indices) {
            val mask = (0xff shl (8 - (prefix - i * 8).coerceIn(0, 8))) and 0xff
            val hostMask = mask xor 0xff
            val value = target[i].toInt() and 0xff
            if (((value xor origin[i].toInt()) and mask) != 0) return false
            allHostZero = allHostZero && (value and hostMask) == 0
            allHostOne = allHostOne && (value and hostMask) == hostMask
        }
        // Ordinary IPv4 broadcast and subnet identifiers are not peers (/31 is point-to-point).
        return target.size != 4 || prefix >= 31 || (!allHostZero && !allHostOne)
    }
}
