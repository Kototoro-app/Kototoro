package org.skepsun.kototoro.settings.compose

import com.google.zxing.BinaryBitmap
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.skepsun.kototoro.core.library.AndroidLanPairingSettingsSession
import java.nio.ByteBuffer

/** Decode a bounded YUV luma plane with row padding, without modifying the camera buffer. */
internal fun decodeLanPairingLuma(
    source: ByteBuffer,
    rowStride: Int,
    pixelStride: Int,
    width: Int,
    height: Int,
): String? {
    if (width !in 1..4096 || height !in 1..4096 || pixelStride != 1 || rowStride < width) return null
    if ((height - 1L) * rowStride + width > source.remaining()) return null
    val view = source.duplicate()
    val origin = view.position()
    val pixels = ByteArray(width * height)
    for (row in 0 until height) {
        view.position(origin + row * rowStride)
        view.get(pixels, row * width, width)
    }
    val luma = PlanarYUVLuminanceSource(pixels, width, height, 0, 0, width, height, false)
    val result = try {
        QRCodeReader().decode(BinaryBitmap(HybridBinarizer(luma))).text
    } catch (_: ReaderException) {
        return null
    }
    return result?.takeIf { AndroidLanPairingSettingsSession.qrCandidateLabel(it) != null }
}
