package org.skepsun.kototoro.reader.ui.colorfilter

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Matrix
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.core.net.toFile
import androidx.core.net.toUri
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.core.util.ContentZipArchive
import org.skepsun.kototoro.core.util.ext.isContentZipUri
import org.skepsun.kototoro.core.util.ext.isFileUri
import org.skepsun.kototoro.core.util.ext.isZipUri
import org.skepsun.kototoro.reader.ui.compose.probeOrientedImageBounds
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile
import kotlin.math.ceil
import kotlin.math.floor

internal data class InspectNativeOverlay(
    val bitmap: ImageBitmap,
    val region: InspectSourceRegion,
)

/**
 * Bounded `inSampleSize = 1` region decoder for the full-screen Inspect dialog.
 *
 * Handles all 8 EXIF orientations (including reflections 2, 4, 5, and 7) consistently in both
 * directions: mapping the requested oriented viewport rectangle back into encoded bitmap
 * coordinates and applying the matching dihedral transform to the decoded region.
 */
internal class ReaderInspectRegionSession private constructor(
    private val decoder: BitmapRegionDecoder,
    private val exifOrientation: Int,
    val orientedSize: IntSize,
) : Closeable {

    // Serializes decodes. Waiting on a Mutex is cancellable, so requests superseded by a newer visible
    // region leave the queue instead of piling up as blocked IO threads behind a monitor.
    private val decodeMutex = Mutex()
    private val stateLock = Any()
    private var closed = false
    private var decoding = false

    suspend fun decodeNativeRegion(region: InspectSourceRegion): ImageBitmap? =
        decodeRegion(IntRect(region.leftPx, region.topPx, region.rightPx, region.bottomPx))

    /** Local-only decode in oriented source pixels. Inspect stays 1:1; OCR may bound the output. */
    suspend fun decodeRegion(region: IntRect, maxDimension: Int? = null): ImageBitmap? = decodeMutex.withLock {
        currentCoroutineContext().ensureActive()
        synchronized(stateLock) {
            if (closed || decoder.isRecycled) return@withLock null
            decoding = true
        }
        try {
            withContext(Dispatchers.IO) { decodeBlocking(region, maxDimension) }
        } finally {
            synchronized(stateLock) {
                decoding = false
                if (closed) recycleDecoder()
            }
        }
    }

    private fun decodeBlocking(region: IntRect, maxDimension: Int?): ImageBitmap? {
        require(maxDimension == null || maxDimension in 1..MAX_REGION_DIMENSION_PX)
        val encodedRect = mapOrientedRectToEncoded(
            left = region.left, top = region.top, right = region.right, bottom = region.bottom,
            encodedWidth = decoder.width, encodedHeight = decoder.height, exifOrientation = exifOrientation,
        ) ?: return null
        val width = encodedRect.width
        val height = encodedRect.height
        if (width <= 0 || height <= 0) return null
        var sample = 1
        if (maxDimension != null) {
            while (maxOf(width, height).toLong() > maxDimension.toLong() * sample) sample *= 2
        }
        val outputWidth = (width.toLong() + sample - 1) / sample
        val outputHeight = (height.toLong() + sample - 1) / sample
        if (outputWidth > MAX_REGION_DIMENSION_PX || outputHeight > MAX_REGION_DIMENSION_PX ||
            outputWidth * outputHeight > MAX_REGION_PIXELS) return null
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decodeRect = Rect(encodedRect.left, encodedRect.top, encodedRect.right, encodedRect.bottom)
        val raw = runCatching { decoder.decodeRegion(decodeRect, opts) }.getOrNull() ?: return null
        val oriented = applyExifOrientation(raw, exifOrientation)
        return oriented.asImageBitmap()
    }

    /** Never blocks on an in-flight decode: the decoder is recycled by that decode once it finishes. */
    override fun close() {
        synchronized(stateLock) {
            if (closed) return
            closed = true
            if (!decoding) recycleDecoder()
        }
    }

    private fun recycleDecoder() {
        runCatching { decoder.recycle() }
    }

    companion object {
        const val MAX_REGION_DIMENSION_PX = 4096
        const val MAX_REGION_PIXELS = 8_000_000L

        /**
         * Opens a session. The blocking open runs to completion even when the caller is cancelled, and
         * a decoder created for a cancelled caller is recycled here rather than leaked.
         */
        suspend fun open(context: Context, model: Any?): ReaderInspectRegionSession? {
            val uri = resolveInspectModelUri(model) ?: return null
            val appContext = context.applicationContext
            val session = withContext(Dispatchers.IO + NonCancellable) { openBlocking(appContext, uri) }
            if (!currentCoroutineContext().isActive) {
                session?.close()
                currentCoroutineContext().ensureActive()
            }
            return session
        }

        private fun openBlocking(context: Context, uri: Uri): ReaderInspectRegionSession? {
            var decoder: BitmapRegionDecoder? = null
            return try {
                openLocalOrArchiveStream(context, uri) { input ->
                    decoder = createRegionDecoder(input)
                }
                val resolved = decoder ?: return null
                val orientation = readExifOrientation(context, uri)
                val oriented = if (isExifTransposed(orientation)) {
                    IntSize(resolved.height, resolved.width)
                } else {
                    IntSize(resolved.width, resolved.height)
                }
                ReaderInspectRegionSession(resolved, orientation, oriented)
            } catch (e: Exception) {
                decoder?.let { runCatching { it.recycle() } }
                null
            }
        }

        private fun createRegionDecoder(input: InputStream): BitmapRegionDecoder? =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                BitmapRegionDecoder.newInstance(input)
            } else {
                @Suppress("DEPRECATION")
                BitmapRegionDecoder.newInstance(input, false)
            }

        private fun readExifOrientation(context: Context, uri: Uri): Int = runCatching {
            var orientation = ExifInterface.ORIENTATION_NORMAL
            openLocalOrArchiveStream(context, uri) { input ->
                orientation = ExifInterface(input).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            }
            orientation
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    }
}

internal fun resolveInspectModelUri(model: Any?): Uri? = when (model) {
    is Uri -> model
    is File -> model.toUri()
    is String -> runCatching { model.toUri() }.getOrNull()
    else -> null
}?.takeIf { uri ->
    uri.isFileUri() || uri.isZipUri() || uri.isContentZipUri() || uri.scheme == "content"
}

internal suspend fun probeInspectModelBounds(context: Context, model: Any?): IntSize? =
    withContext(Dispatchers.IO) {
        val uri = resolveInspectModelUri(model) ?: return@withContext null
        probeOrientedImageBounds(context.applicationContext, uri)
    }

internal fun mapRegionToTargetSource(
    region: InspectSourceRegion,
    referenceSourceWidth: Int,
    referenceSourceHeight: Int,
    targetSourceSize: IntSize,
): InspectSourceRegion? {
    if (referenceSourceWidth <= 0 || referenceSourceHeight <= 0 ||
        targetSourceSize.width <= 0 || targetSourceSize.height <= 0
    ) {
        return null
    }
    if (targetSourceSize.width == referenceSourceWidth && targetSourceSize.height == referenceSourceHeight) {
        return region
    }
    val scaleX = targetSourceSize.width.toFloat() / referenceSourceWidth.toFloat()
    val scaleY = targetSourceSize.height.toFloat() / referenceSourceHeight.toFloat()
    val left = floor(region.leftPx * scaleX).toInt().coerceIn(0, targetSourceSize.width - 1)
    val top = floor(region.topPx * scaleY).toInt().coerceIn(0, targetSourceSize.height - 1)
    val right = ceil(region.rightPx * scaleX).toInt().coerceIn(left + 1, targetSourceSize.width)
    val bottom = ceil(region.bottomPx * scaleY).toInt().coerceIn(top + 1, targetSourceSize.height)
    return region.copy(
        leftPx = left,
        topPx = top,
        rightPx = right,
        bottomPx = bottom,
    )
}

internal fun isExifTransposed(exifOrientation: Int): Boolean = when (exifOrientation) {
    ExifInterface.ORIENTATION_TRANSPOSE,
    ExifInterface.ORIENTATION_ROTATE_90,
    ExifInterface.ORIENTATION_TRANSVERSE,
    ExifInterface.ORIENTATION_ROTATE_270,
    -> true
    else -> false
}

/**
 * Inverse EXIF transform mapping a rectangle `[left, top, right, bottom)` in **oriented** display
 * coordinates back into **encoded** bitmap coordinates of size `[encodedWidth] × [encodedHeight]`.
 *
 * Covers all 8 dihedral EXIF orientations (1–8), including mirrored orientations 2, 4, 5, and 7.
 */
internal fun mapOrientedRectToEncoded(
    left: Int,
    top: Int,
    right: Int,
    bottom: Int,
    encodedWidth: Int,
    encodedHeight: Int,
    exifOrientation: Int,
): IntRect? {
    if (encodedWidth <= 0 || encodedHeight <= 0) return null
    val mapped = when (exifOrientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL ->
            IntRect(encodedWidth - right, top, encodedWidth - left, bottom)
        ExifInterface.ORIENTATION_ROTATE_180 ->
            IntRect(encodedWidth - right, encodedHeight - bottom, encodedWidth - left, encodedHeight - top)
        ExifInterface.ORIENTATION_FLIP_VERTICAL ->
            IntRect(left, encodedHeight - bottom, right, encodedHeight - top)
        ExifInterface.ORIENTATION_TRANSPOSE ->
            IntRect(top, left, bottom, right)
        ExifInterface.ORIENTATION_ROTATE_90 ->
            IntRect(top, encodedHeight - right, bottom, encodedHeight - left)
        ExifInterface.ORIENTATION_TRANSVERSE ->
            IntRect(encodedWidth - bottom, encodedHeight - right, encodedWidth - top, encodedHeight - left)
        ExifInterface.ORIENTATION_ROTATE_270 ->
            IntRect(encodedWidth - bottom, left, encodedWidth - top, right)
        else ->
            IntRect(left, top, right, bottom)
    }
    val clampedLeft = mapped.left.coerceIn(0, encodedWidth - 1)
    val clampedTop = mapped.top.coerceIn(0, encodedHeight - 1)
    val clampedRight = mapped.right.coerceIn(clampedLeft + 1, encodedWidth)
    val clampedBottom = mapped.bottom.coerceIn(clampedTop + 1, encodedHeight)
    return if (clampedRight > clampedLeft && clampedBottom > clampedTop) {
        IntRect(clampedLeft, clampedTop, clampedRight, clampedBottom)
    } else {
        null
    }
}

/**
 * Forward EXIF transform turning a decoded encoded-space bitmap into display orientation for all
 * 8 EXIF orientations (1–8), including horizontal/vertical flips and transpositions.
 */
internal fun applyExifOrientation(bitmap: Bitmap, exifOrientation: Int): Bitmap {
    val matrix = Matrix()
    when (exifOrientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> {
            matrix.setRotate(90f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
        ExifInterface.ORIENTATION_TRANSVERSE -> {
            matrix.setRotate(270f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f)
        else -> return bitmap
    }
    val transformed = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, false)
    if (transformed !== bitmap) {
        bitmap.recycle()
    }
    return transformed
}

private fun openLocalOrArchiveStream(context: Context, uri: Uri, block: (InputStream) -> Unit) {
    when {
        uri.isFileUri() -> uri.toFile().inputStream().use(block)
        uri.isContentZipUri() -> ContentZipArchive.withEntry(context.contentResolver, uri, block)
        uri.isZipUri() -> {
            val zipPath = uri.path ?: uri.schemeSpecificPart ?: return
            val entryName = uri.fragment ?: return
            ZipFile(zipPath).use { zip ->
                val entry = zip.getEntry(entryName)?.takeUnless { it.isDirectory } ?: return
                zip.getInputStream(entry).use(block)
            }
        }
        uri.scheme == "content" -> context.contentResolver.openInputStream(uri)?.use(block)
    }
}
