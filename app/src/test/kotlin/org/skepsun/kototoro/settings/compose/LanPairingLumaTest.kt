package org.skepsun.kototoro.settings.compose

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer

class LanPairingLumaTest {
    @Test
    fun readsValidEnvelopeFromPaddedLumaPlane() {
        val text = "kototoro-lan:v1:" + "a".repeat(32) + ":" + "b".repeat(32)
        val frame = qrFrame(text)
        assertEquals(text, decodeLanPairingLuma(frame, 270, 1, 256, 256))
        assertEquals(3, frame.position())
    }

    @Test
    fun rejectsOrdinaryQrAndUnsupportedEnvelope() {
        for (text in listOf("https://example.test/", "kototoro-lan:v2:" + "a".repeat(32) + ":" + "b".repeat(32))) {
            assertNull(decodeLanPairingLuma(qrFrame(text), 270, 1, 256, 256))
        }
    }

    @Test
    fun ignoresTruncatedAndUnsupportedLuma() {
        assertNull(decodeLanPairingLuma(ByteBuffer.allocate(12), 25, 1, 24, 24))
        assertNull(decodeLanPairingLuma(ByteBuffer.allocate(64), Int.MAX_VALUE, 1, 2, 3))
        assertNull(decodeLanPairingLuma(ByteBuffer.allocate(64), 16, 2, 8, 4))
        assertNull(decodeLanPairingLuma(ByteBuffer.allocate(64), 7, 1, 8, 4))
    }

    private fun qrFrame(text: String): ByteBuffer {
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 256, 256)
        // Deliberately omit trailing padding in the last row; use a nonzero buffer position.
        val bytes = ByteArray(3 + 255 * 270 + 256)
        for (y in 0 until 256) {
            for (x in 0 until 256) bytes[3 + y * 270 + x] = if (matrix[x, y]) 0 else 0xff.toByte()
        }
        return ByteBuffer.wrap(bytes).apply { position(3) }
    }
}
