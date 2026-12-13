package org.skepsun.kototoro.sync.lan

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class LanPairingDiscoveryTest {
    private val id = "0123456789abcdef".repeat(2)

    @Test
    fun discoveryOnlyCarriesVersionAndAnonymousId() {
        val fields = LanPairingDiscovery.advertisement(id)
        assertEquals(mapOf("v" to "1", "id" to id), fields)
        assertEquals(id, LanPairingDiscovery.parse(fields))
        assertNull(LanPairingDiscovery.parse(fields + ("pin" to "123456")))
        assertNull(LanPairingDiscovery.parse(fields + ("v" to "2")))
        assertNull(LanPairingDiscovery.parse(fields + ("id" to id.uppercase())))
    }

    @Test
    fun prefaceHasFixedBytesAndRejectsMalformedSelectors() {
        for ((method, wire) in listOf(LanPairingMethod.CODE to 1, LanPairingMethod.QR to 2)) {
            val encoded = LanPairingPrelude.encode(LanPairingContext(id, method))
            val decoded = requireNotNull(LanPairingPrelude.parse(encoded))
            assertEquals(id, decoded.discoveryId)
            assertEquals(method, decoded.method)
            assertArrayEquals(byteArrayOf(75, 76, 80, 1, wire.toByte()) + id.hexToByteArray(), encoded)
            assertNull(LanPairingPrelude.parse(encoded + 0.toByte()))
            assertNull(LanPairingPrelude.parse(encoded.copyOf(20)))
            assertNull(LanPairingPrelude.parse(encoded.copyOf().apply { this[3] = 2 }))
            assertNull(LanPairingPrelude.parse(encoded.copyOf().apply { this[4] = 3 }))
        }
    }
}
