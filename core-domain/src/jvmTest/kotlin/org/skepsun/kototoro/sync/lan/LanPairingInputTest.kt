package org.skepsun.kototoro.sync.lan

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LanPairingInputTest {
    @Test
    fun roundTripCarriesOnlyDiscoveryIdAndOneTimeSecret() = runBlocking {
        val window = LanPairingWindow({ 0 }) { size -> ByteArray(size) { 0x11 } }
        val invitation = window.show()
        val text = LanPairingQr.fromInvitation(invitation).toScannableText()
        val parsed = requireNotNull(LanPairingQr.parse(text))
        assertEquals(invitation.discoveryId, parsed.discoveryId)
        assertEquals(invitation.qrSecret, parsed.usePassword { it })
        assertEquals(text, parsed.toScannableText())
        assertFalse(parsed.toString().contains(invitation.qrSecret))
        assertFalse(text.contains("http"))
    }

    @Test
    fun rejectsUnknownVersionsUrlsNoncanonicalFieldsAndOversizedPayloads() {
        val exact = "kototoro-lan:v1:${"a".repeat(32)}:${"b".repeat(32)}"
        for (input in listOf(
            "https://example.org/test", exact.replace("v1", "v2"), exact.uppercase(),
            "$exact\n", " $exact", "$exact:other", exact.dropLast(1), exact.dropLast(1) + 'ａ',
            "x".repeat(4096)
        )) assertNull(LanPairingQr.parse(input))
        assertTrue(isLanPairingCode("000009"))
        for (invalid in listOf("12345", "1234567", " 12345", "１２３４５６", "abc123"))
            assertFalse(isLanPairingCode(invalid))
    }
}
