package org.skepsun.kototoro.reader.translate.domain

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import java.io.File
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** 64 MB of ARGB_8888: a screen-wide page several screens tall. Longer strips are enlarged less. */
internal const val MAX_TEXT_CANVAS_PIXELS = 16_000_000L

/** 128 MB: an upscaled page keeps more, since shrinking it would throw away what the upscaler added. */
private const val MAX_BACKGROUND_PIXELS = 32_000_000L

/**
 * How much to enlarge a page before lettering it, so that the reader does not stretch the drawn text itself.
 * Never below 1, and never so large that the canvas exceeds [maxPixels].
 */
internal fun textCanvasScale(
    width: Int,
    height: Int,
    displayWidth: Int,
    maxPixels: Long = MAX_TEXT_CANVAS_PIXELS,
): Float {
    if (width <= 0 || height <= 0) return 1f
    val wanted = displayWidth.toFloat() / width
    val allowed = sqrt(maxPixels.toDouble() / (width.toDouble() * height)).toFloat()
    return minOf(wanted, allowed).coerceAtLeast(1f)
}

/** Returns [page] itself when it is already wide enough, or when there is no memory for a larger copy. */
internal fun enlargeForText(page: Bitmap, displayWidth: Int): Bitmap {
    val scale = textCanvasScale(page.width, page.height, displayWidth)
    if (scale == 1f) return page
    return try {
        Bitmap.createScaledBitmap(
            page,
            (page.width * scale).roundToInt(),
            (page.height * scale).roundToInt(),
            true,
        )
    } catch (_: OutOfMemoryError) {
        page
    }
}

/** Decodes an upscaled page into a bitmap that can be drawn on, or null when it cannot be read. */
internal fun decodeTextBackground(file: File, displayWidth: Int): Bitmap? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, options)
    if (options.outWidth <= 0 || options.outHeight <= 0) return null
    var sample = 1
    while (options.outWidth.toLong() * options.outHeight / (sample * sample) > MAX_BACKGROUND_PIXELS) sample *= 2
    val decoded = BitmapFactory.decodeFile(
        file.absolutePath,
        BitmapFactory.Options().apply {
            inSampleSize = sample
            inMutable = true
            inPreferredConfig = Bitmap.Config.ARGB_8888
        },
    ) ?: return null
    return enlargeForText(decoded, displayWidth).also { if (it !== decoded) decoded.recycle() }
}

/** A canvas on [target] that takes coordinates of a [pageWidth] x [pageHeight] page. */
internal fun pageCanvas(target: Bitmap, pageWidth: Int, pageHeight: Int): Canvas = Canvas(target).apply {
    scale(target.width.toFloat() / pageWidth, target.height.toFloat() / pageHeight)
}
