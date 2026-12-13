package org.skepsun.kototoro.core.library

import java.net.InetAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LanLocalEndpointPolicyTest {
    @Test
    fun onlyParsesCanonicalDottedDecimal() {
        assertEquals("192.168.1.22", LanLocalEndpointPolicy.parseIpv4("192.168.1.22")?.hostAddress)
        listOf("example.test", "192.168.1", "192.168.01.22", "192.168.256.22",
            "192.168.1.22:5", "192.168.1.22 ", "0xc0.168.1.22", "::1", "192.168.1.+2")
            .forEach { assertNull(LanLocalEndpointPolicy.parseIpv4(it), it) }
    }

    @Test
    fun rejectsNonPeerAddressesAndOtherSubnets() {
        val local = ip("192.168.1.72")
        assertTrue(LanLocalEndpointPolicy.permits(ip("192.168.1.65"), local, 26))
        listOf("192.168.1.72", "192.168.1.64", "192.168.1.127", "192.168.1.128",
            "192.168.2.10", "127.0.0.1", "224.0.0.1", "0.0.0.0", "8.8.8.8")
            .forEach { assertFalse(LanLocalEndpointPolicy.permits(ip(it), local, 26), it) }
        assertFalse(LanLocalEndpointPolicy.permits(ip("8.8.8.9"), ip("8.8.8.8"), 24))
        assertFalse(LanLocalEndpointPolicy.permits(ip("192.168.1.80"), local, 0))
        assertTrue(LanLocalEndpointPolicy.permits(ip("192.168.1.73"), local, 31))
    }

    @Test
    fun acceptsOnlyOnLinkLocalIpv6() {
        assertTrue(LanLocalEndpointPolicy.permits(ip("fd00::2"), ip("fd00::1"), 64))
        assertTrue(LanLocalEndpointPolicy.permits(ip("fe80::2"), ip("fe80::1"), 64))
        assertFalse(LanLocalEndpointPolicy.permits(ip("fd00:1::2"), ip("fd00::1"), 64))
        assertFalse(LanLocalEndpointPolicy.permits(ip("2001:db8::2"), ip("2001:db8::1"), 64))
        assertFalse(LanLocalEndpointPolicy.permits(ip("192.168.1.2"), ip("fd00::1"), 64))
    }

    private fun ip(value: String) = InetAddress.getByName(value)
}
