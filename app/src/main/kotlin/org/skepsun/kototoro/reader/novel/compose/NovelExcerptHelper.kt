package org.skepsun.kototoro.reader.novel.compose

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.size.Precision
import coil3.size.Scale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.BuildConfig
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.util.ShareHelper
import org.skepsun.kototoro.core.util.ext.toBitmapOrNull
import org.skepsun.kototoro.reader.ui.colorfilter.applyExifOrientation
import org.skepsun.kototoro.reader.ui.colorfilter.isExifTransposed
import java.io.File
import java.io.InputStream

internal enum class ExcerptImageSourceKind {
    CONTENT,
    FILE,
    ABSOLUTE_PATH,
    UNSUPPORTED,
}

internal fun classifyExcerptImageSource(uriString: String): ExcerptImageSourceKind {
    val scheme = excerptUriScheme(uriString)
    return when {
        scheme.equals("content", ignoreCase = true) -> ExcerptImageSourceKind.CONTENT
        scheme.equals("file", ignoreCase = true) -> ExcerptImageSourceKind.FILE
        scheme == null && uriString.startsWith("/") -> ExcerptImageSourceKind.ABSOLUTE_PATH
        else -> ExcerptImageSourceKind.UNSUPPORTED
    }
}

private fun excerptUriScheme(uriString: String): String? {
    val colon = uriString.indexOf(':')
    if (colon <= 0) return null
    val slash = uriString.indexOf('/')
    if (slash >= 0 && slash < colon) return null
    val scheme = uriString.substring(0, colon)
    if (!scheme.first().isLetter()) return null
    return scheme.takeIf { value ->
        value.all { it.isLetterOrDigit() || it == '+' || it == '-' || it == '.' }
    }
}

object NovelExcerptHelper {

    suspend fun loadExcerptBitmap(context: Context, uriString: String?): Bitmap? = withContext(Dispatchers.IO) {
        if (uriString.isNullOrBlank()) return@withContext null
        runCatching {
            val request = ImageRequest.Builder(context)
                .data(uriString)
                .size(
                    NovelExcerptCardRenderer.IMAGE_MAX_WIDTH_PX,
                    NovelExcerptCardRenderer.IMAGE_MAX_HEIGHT_PX,
                )
                .scale(Scale.FIT)
                .precision(Precision.INEXACT)
                .allowHardware(false)
                .build()
            SingletonImageLoader.get(context).execute(request).toBitmapOrNull()
        }.getOrNull() ?: runCatching {
            when (classifyExcerptImageSource(uriString)) {
                ExcerptImageSourceKind.CONTENT -> {
                    decodeExcerptContent(context, Uri.parse(uriString))
                }
                ExcerptImageSourceKind.FILE -> {
                    val path = Uri.parse(uriString).path
                    if (path.isNullOrBlank()) null else decodeExcerptFile(File(path))
                }
                ExcerptImageSourceKind.ABSOLUTE_PATH -> {
                    decodeExcerptFile(File(uriString))
                }
                ExcerptImageSourceKind.UNSUPPORTED -> null
            }
        }.getOrNull()
    }

    /**
     * Power-of-two BitmapFactory sample size that brings the decoded bounds down to the card's
     * image box while keeping enough pixels for the fitted aspect ratio. Uses the oriented display
     * dimensions so EXIF-rotated photos are sampled against the box they actually render into.
     */
    internal fun calculateExcerptSampleSize(
        srcWidth: Int,
        srcHeight: Int,
        targetWidth: Int = NovelExcerptCardRenderer.IMAGE_MAX_WIDTH_PX,
        targetHeight: Int = NovelExcerptCardRenderer.IMAGE_MAX_HEIGHT_PX,
        transposed: Boolean = false,
    ): Int {
        if (srcWidth <= 0 || srcHeight <= 0 || targetWidth <= 0 || targetHeight <= 0) {
            return 1
        }
        val displayWidth = if (transposed) srcHeight else srcWidth
        val displayHeight = if (transposed) srcWidth else srcHeight
        return Integer.highestOneBit(
            maxOf(
                1,
                displayWidth / targetWidth,
                displayHeight / targetHeight,
            ),
        )
    }

    private fun decodeExcerptFile(file: File): Bitmap? {
        if (!file.exists()) return null
        return decodeExcerptImage { file.inputStream() }
    }

    private fun decodeExcerptContent(context: Context, uri: Uri): Bitmap? {
        val resolver = context.contentResolver
        return decodeExcerptImage { resolver.openInputStream(uri) }
    }

    private fun decodeExcerptImage(openStream: () -> InputStream?): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val hasBounds = openStream()?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
            bounds.outWidth > 0 && bounds.outHeight > 0
        } ?: false
        if (!hasBounds) return null
        val orientation = runCatching {
            openStream()?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val options = BitmapFactory.Options().apply {
            inSampleSize = calculateExcerptSampleSize(
                srcWidth = bounds.outWidth,
                srcHeight = bounds.outHeight,
                transposed = isExifTransposed(orientation),
            )
        }
        val decoded = openStream()?.use { stream ->
            BitmapFactory.decodeStream(stream, null, options)
        } ?: return null
        return applyExifOrientation(decoded, orientation)
    }

    suspend fun saveExcerptToGallery(
        context: Context,
        data: NovelExcerptData,
        configuration: NovelExcerptConfiguration,
    ): Result<Uri> = withContext(Dispatchers.IO) {
        runCatching {
            val resolvedData = if (data.imageBitmap == null && !data.imageUri.isNullOrBlank()) {
                val bmp = loadExcerptBitmap(context, data.imageUri)
                if (bmp != null) data.copy(imageBitmap = bmp) else data
            } else data
            val bitmap = NovelExcerptCardRenderer.render(resolvedData, configuration, context = context)
            val filename = "kototoro_excerpt_${System.currentTimeMillis()}.png"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, filename)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Kototoro")
                }
            }
            val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("MediaStore insert failed")
            context.contentResolver.openOutputStream(uri)?.use { output ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
            } ?: error("Could not open gallery output")

            withContext(Dispatchers.Main) {
                Toast.makeText(context, R.string.novel_excerpt_saved, Toast.LENGTH_SHORT).show()
            }
            uri
        }.onFailure { e ->
            android.util.Log.e("NovelExcerptHelper", "Failed to save excerpt", e)
            withContext(Dispatchers.Main) {
                Toast.makeText(context, R.string.novel_excerpt_share_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    suspend fun shareExcerpt(
        context: Context,
        data: NovelExcerptData,
        configuration: NovelExcerptConfiguration,
    ): Result<Uri> = withContext(Dispatchers.IO) {
        runCatching {
            val resolvedData = if (data.imageBitmap == null && !data.imageUri.isNullOrBlank()) {
                val bmp = loadExcerptBitmap(context, data.imageUri)
                if (bmp != null) data.copy(imageBitmap = bmp) else data
            } else data
            val bitmap = NovelExcerptCardRenderer.render(resolvedData, configuration, context = context)
            val directory = File(context.cacheDir, "shared").apply { mkdirs() }
            val file = File(directory, "kototoro_excerpt_${System.currentTimeMillis()}.png")
            file.outputStream().use { output ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
            }
            val uri = FileProvider.getUriForFile(context, "${BuildConfig.APPLICATION_ID}.files", file)

            withContext(Dispatchers.Main) {
                ShareHelper(context).shareImage(uri)
            }
            uri
        }.onFailure { e ->
            android.util.Log.e("NovelExcerptHelper", "Failed to share excerpt", e)
            withContext(Dispatchers.Main) {
                Toast.makeText(context, R.string.novel_excerpt_share_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }
}
