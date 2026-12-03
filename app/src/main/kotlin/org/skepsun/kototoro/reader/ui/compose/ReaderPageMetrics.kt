package org.skepsun.kototoro.reader.ui.compose

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.ui.unit.IntSize
import androidx.core.net.toFile
import androidx.exifinterface.media.ExifInterface
import org.skepsun.kototoro.core.util.ContentZipArchive
import org.skepsun.kototoro.core.util.ext.isContentZipUri
import org.skepsun.kototoro.core.util.ext.isFileUri
import org.skepsun.kototoro.core.util.ext.isZipUri
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile

/**
 * Header-only oriented pixel dimension probe for any local, archive (`file+zip`, `zip`, `cbz`,
 * `content+zip`), or `content://` page URI supported by Kototoro.
 * Reads only the image header + EXIF orientation without triggering downloads or allocating
 * a pixel buffer.
 */
internal fun probeOrientedImageBounds(context: Context, uri: Uri): IntSize? = runCatching {
    when {
        uri.isFileUri() -> probeOrientedImageBounds(uri.toFile())
        uri.isZipUri() -> {
            val zipPath = uri.path ?: uri.schemeSpecificPart ?: return@runCatching null
            val entryName = uri.fragment ?: return@runCatching null
            ZipFile(zipPath).use { zip ->
                val entry = zip.getEntry(entryName)?.takeUnless { it.isDirectory }
                    ?: return@runCatching null
                val raw = zip.getInputStream(entry).use(::decodeBoundsFromStream)
                    ?: return@runCatching null
                val orientation = runCatching {
                    zip.getInputStream(entry).use(::readExifOrientationFromStream)
                }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
                applyExifOrientationToBounds(raw, orientation)
            }
        }
        uri.isContentZipUri() -> {
            var result: IntSize? = null
            ContentZipArchive.withEntry(context.contentResolver, uri) { input ->
                result = probeOrientedImageBoundsFromSingleStream(input)
            }
            result
        }
        uri.scheme == "content" -> {
            val raw = context.contentResolver.openInputStream(uri)?.use(::decodeBoundsFromStream)
                ?: return@runCatching null
            val orientation = runCatching {
                context.contentResolver.openInputStream(uri)?.use(::readExifOrientationFromStream)
            }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
            applyExifOrientationToBounds(raw, orientation)
        }
        else -> null
    }
}.getOrNull()

private fun probeOrientedImageBoundsFromSingleStream(input: InputStream): IntSize? {
    val buffered = BufferedInputStream(input, HEADER_MARK_LIMIT_BYTES)
    buffered.mark(HEADER_MARK_LIMIT_BYTES)
    val raw = decodeBoundsFromStream(buffered) ?: return null
    val orientation = runCatching {
        buffered.reset()
        readExifOrientationFromStream(buffered)
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    return applyExifOrientationToBounds(raw, orientation)
}

private fun decodeBoundsFromStream(input: InputStream): IntSize? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeStream(input, null, options)
    val rawW = options.outWidth
    val rawH = options.outHeight
    return if (rawW > 0 && rawH > 0) IntSize(rawW, rawH) else null
}

private fun readExifOrientationFromStream(input: InputStream): Int =
    ExifInterface(input).getAttributeInt(
        ExifInterface.TAG_ORIENTATION,
        ExifInterface.ORIENTATION_NORMAL,
    )

internal fun applyExifOrientationToBounds(raw: IntSize, orientation: Int): IntSize {
    val swapped = orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
        orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
        orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
        orientation == ExifInterface.ORIENTATION_TRANSVERSE
    return if (swapped) IntSize(raw.height, raw.width) else raw
}

private const val HEADER_MARK_LIMIT_BYTES = 128 * 1024

/**
 * Header-only oriented pixel dimension probe for a local cached page file.
 * Reads only the image header + EXIF orientation without allocating a pixel buffer.
 */
internal fun probeOrientedImageBounds(file: File): IntSize? = runCatching {
    if (!file.isFile || !file.canRead()) return@runCatching null
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, options)
    val rawW = options.outWidth
    val rawH = options.outHeight
    if (rawW <= 0 || rawH <= 0) return@runCatching null
    val orientation = runCatching {
        ExifInterface(file.absolutePath).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL,
        )
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    applyExifOrientationToBounds(IntSize(rawW, rawH), orientation)
}.getOrNull()
