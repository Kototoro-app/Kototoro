package org.skepsun.kototoro.reader.ui.colorfilter

import androidx.exifinterface.media.ExifInterface
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test

/**
 * Verifies exact dihedral inverse mapping in [mapOrientedRectToEncoded] across all 8 standard
 * EXIF orientations (1–8), including mirrored orientations 2, 4, 5, and 7.
 */
class ReaderInspectExifTransformTest {

    @Test
    fun allEightExifOrientationsRoundTripOffCentreRectangles() {
        val encW = 600
        val encH = 900
        val allOrientations = listOf(
            ExifInterface.ORIENTATION_NORMAL,
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL,
            ExifInterface.ORIENTATION_ROTATE_180,
            ExifInterface.ORIENTATION_FLIP_VERTICAL,
            ExifInterface.ORIENTATION_TRANSPOSE,
            ExifInterface.ORIENTATION_ROTATE_90,
            ExifInterface.ORIENTATION_TRANSVERSE,
            ExifInterface.ORIENTATION_ROTATE_270,
        )

        fun forwardPixel(ex: Int, ey: Int, orientation: Int): Pair<Int, Int> = when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> (encW - 1 - ex) to ey
            ExifInterface.ORIENTATION_ROTATE_180 -> (encW - 1 - ex) to (encH - 1 - ey)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> ex to (encH - 1 - ey)
            ExifInterface.ORIENTATION_TRANSPOSE -> ey to ex
            ExifInterface.ORIENTATION_ROTATE_90 -> (encH - 1 - ey) to ex
            ExifInterface.ORIENTATION_TRANSVERSE -> (encH - 1 - ey) to (encW - 1 - ex)
            ExifInterface.ORIENTATION_ROTATE_270 -> ey to (encW - 1 - ex)
            else -> ex to ey
        }

        // Off-centre asymmetric rectangle in oriented display space
        val reqLeft = 110
        val reqTop = 45
        val reqRight = 270
        val reqBottom = 215

        for (orientation in allOrientations) {
            val encoded = mapOrientedRectToEncoded(
                left = reqLeft,
                top = reqTop,
                right = reqRight,
                bottom = reqBottom,
                encodedWidth = encW,
                encodedHeight = encH,
                exifOrientation = orientation,
            )
            assertNotNull(encoded, "Orientation $orientation should produce valid encoded rect")
            encoded!!

            // Forward-mapping the four encoded rect corners must cover the exact requested oriented rect.
            val corners = listOf(
                forwardPixel(encoded.left, encoded.top, orientation),
                forwardPixel(encoded.right - 1, encoded.top, orientation),
                forwardPixel(encoded.left, encoded.bottom - 1, orientation),
                forwardPixel(encoded.right - 1, encoded.bottom - 1, orientation),
            )
            val minOx = corners.minOf { it.first }
            val maxOx = corners.maxOf { it.first }
            val minOy = corners.minOf { it.second }
            val maxOy = corners.maxOf { it.second }

            assertEquals(reqLeft, minOx, "Orientation $orientation left mismatch")
            assertEquals(reqRight - 1, maxOx, "Orientation $orientation right mismatch")
            assertEquals(reqTop, minOy, "Orientation $orientation top mismatch")
            assertEquals(reqBottom - 1, maxOy, "Orientation $orientation bottom mismatch")
        }
    }
}
