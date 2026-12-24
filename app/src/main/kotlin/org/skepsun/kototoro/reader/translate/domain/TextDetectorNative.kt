package org.skepsun.kototoro.reader.translate.domain

import android.graphics.Bitmap
import android.util.Log
import java.nio.Buffer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.cos
import kotlin.math.sin

/** The smallest rotated rectangle around a detected contour, in map coordinates. */
internal data class TextContourBox(
    val centerX: Double,
    val centerY: Double,
    val width: Double,
    val height: Double,
    val angleDegrees: Double,
    val score: Float,
) {

    /** Corners after moving every side outwards by [distance]. */
    fun expandedCorners(distance: Double): List<Pair<Double, Double>> {
        val angle = Math.toRadians(angleDegrees)
        val halfCos = cos(angle) * 0.5
        val halfSin = sin(angle) * 0.5
        val expandedWidth = width + distance * 2.0
        val expandedHeight = height + distance * 2.0
        val x0 = centerX - halfSin * expandedHeight - halfCos * expandedWidth
        val y0 = centerY + halfCos * expandedHeight - halfSin * expandedWidth
        val x1 = centerX + halfSin * expandedHeight - halfCos * expandedWidth
        val y1 = centerY - halfCos * expandedHeight - halfSin * expandedWidth
        return listOf(x0 to y0, x1 to y1, 2 * centerX - x0 to 2 * centerY - y0, 2 * centerX - x1 to 2 * centerY - y1)
    }
}

/** Image steps of the text detectors, implemented in `src/main/cpp/textdetector` and built into the ncnn library. */
internal object TextDetectorNative {

    private const val BOX_FIELDS = 6

    val isAvailable: Boolean by lazy {
        runCatching { System.loadLibrary("realesrgan_ncnn") }
            .onFailure { Log.e("TextDetectorNative", "Cannot load the text detector library", it) }
            .isSuccess
    }

    /** Scales to [width] x [height], smooths and pads. Returns planar RGB in -1..1. */
    fun preparePage(bitmap: Bitmap, width: Int, height: Int, paddedWidth: Int, paddedHeight: Int): FloatBuffer {
        val buffer = allocateRgb(paddedWidth, paddedHeight)
        withArgbPixels(bitmap) { nativePreparePage(it, width, height, paddedWidth, paddedHeight, buffer) }
        return buffer
    }

    /** Places strips of a long image side by side and scales them to [outputSize]. Returns planar RGB in -1..1. */
    fun prepareStrips(
        bitmap: Bitmap,
        transpose: Boolean,
        stripTops: IntArray,
        patchSize: Int,
        outputSize: Int,
    ): FloatBuffer {
        val buffer = allocateRgb(outputSize, outputSize)
        withArgbPixels(bitmap) { nativePrepareStrips(it, transpose, stripTops, patchSize, outputSize, buffer) }
        return buffer
    }

    /** Finds the boxes around the pixels set in [mask]; the score is the mean probability inside each contour. */
    fun findBoxes(
        probabilities: FloatArray,
        mask: ByteArray,
        width: Int,
        height: Int,
        maxContours: Int,
        minPoints: Int,
        minSide: Float,
    ): List<TextContourBox> {
        val values = nativeFindBoxes(probabilities, mask, width, height, maxContours, minPoints, minSide)
        return List(values.size / BOX_FIELDS) { index ->
            val offset = index * BOX_FIELDS
            TextContourBox(
                centerX = values[offset].toDouble(),
                centerY = values[offset + 1].toDouble(),
                width = values[offset + 2].toDouble(),
                height = values[offset + 3].toDouble(),
                angleDegrees = values[offset + 4].toDouble(),
                score = values[offset + 5],
            )
        }
    }

    private fun allocateRgb(width: Int, height: Int): FloatBuffer =
        ByteBuffer.allocateDirect(width * height * 3 * Float.SIZE_BYTES).order(ByteOrder.nativeOrder()).asFloatBuffer()

    private inline fun withArgbPixels(bitmap: Bitmap, block: (Bitmap) -> Unit) {
        if (bitmap.config == Bitmap.Config.ARGB_8888) return block(bitmap)
        val copy = checkNotNull(bitmap.copy(Bitmap.Config.ARGB_8888, false)) { "Cannot read the page image" }
        try {
            block(copy)
        } finally {
            copy.recycle()
        }
    }

    private external fun nativePreparePage(
        bitmap: Bitmap,
        width: Int,
        height: Int,
        paddedWidth: Int,
        paddedHeight: Int,
        output: Buffer,
    )

    private external fun nativePrepareStrips(
        bitmap: Bitmap,
        transpose: Boolean,
        stripTops: IntArray,
        patchSize: Int,
        outputSize: Int,
        output: Buffer,
    )

    private external fun nativeFindBoxes(
        probabilities: FloatArray,
        mask: ByteArray,
        width: Int,
        height: Int,
        maxContours: Int,
        minPoints: Int,
        minSide: Float,
    ): FloatArray
}
