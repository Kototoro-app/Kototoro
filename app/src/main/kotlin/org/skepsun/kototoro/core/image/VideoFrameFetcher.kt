package org.skepsun.kototoro.core.image

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.core.net.toUri
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import coil3.toAndroidUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import okio.Buffer
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.skepsun.kototoro.core.util.ext.MimeType
import org.skepsun.kototoro.core.util.ext.printStackTraceDebug
import org.skepsun.kototoro.local.data.LocalStorageCache
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import java.io.File
import coil3.Uri as CoilUri

/**
 * Renders a representative frame of a local video as an image. A video URI opts in by carrying the
 * [FRAGMENT] marker (see [toVideoFrameUri]), so ordinary file/content URIs are never intercepted.
 *
 * The very first frame is usually black or a logo, so a few candidate positions are sampled and the
 * first one that is not nearly uniform wins.
 */
class VideoFrameFetcher(
    private val uri: Uri,
    private val context: Context,
    private val cache: LocalStorageCache,
) : Fetcher {

    override suspend fun fetch(): SourceFetchResult {
        val file = cachedFrame(context, cache, uri.buildUpon().fragment(null).build(), preferEmbeddedCover = true)
            ?: throw java.io.IOException("Cannot extract a video frame from $uri")
        return SourceFetchResult(
            source = ImageSource(file.toOkioPath(), FileSystem.SYSTEM),
            mimeType = "image/jpeg",
            dataSource = DataSource.DISK,
        )
    }

    class Factory(private val cache: LocalStorageCache) : Fetcher.Factory<CoilUri> {

        override fun create(data: CoilUri, options: Options, imageLoader: ImageLoader): Fetcher? {
            val androidUri = data.toAndroidUri()
            return if (androidUri.isVideoFrameUri()) VideoFrameFetcher(androidUri, options.context, cache) else null
        }
    }

    companion object {

        const val FRAGMENT = "kototoro-video-frame"
        private const val MAX_DIMENSION = 640
        private const val STORED_JPEG_QUALITY = 85
        private const val MAX_COVER_DIMENSION = 1080
        private const val DARK_LUMA = 24
        private const val FLAT_STDDEV = 8.0

        fun Uri.isVideoFrameUri() = fragment == FRAGMENT

        fun Uri.toVideoFrameUri(): Uri = buildUpon().fragment(FRAGMENT).build()

        fun String.toVideoFrameUrl(): String = toUri().toVideoFrameUri().toString()

        /**
         * The stored JPEG of [uri]'s representative frame, extracting and storing it on first use. The key carries the
         * file's size and modification time, so a replaced video is extracted again instead of showing the old frame.
         */
        suspend fun cachedFrame(
            context: Context,
            cache: LocalStorageCache,
            uri: Uri,
            preferEmbeddedCover: Boolean = false,
        ): File? {
            val kind = if (preferEmbeddedCover) "video-cover" else "video-frame"
            val key = "$kind:$uri:${fileSignature(context, uri)}"
            runCatchingCancellable { cache[key] }.getOrNull()?.let { return it }
            // A video the platform cannot open (missing, unreadable, unsupported codec) is "no frame", never a crash.
            val bitmap = runCatchingCancellable {
                runInterruptible(Dispatchers.IO) {
                    // An embedded cover (MP4 covr, Matroska cover attachment) beats any frame of the video.
                    (if (preferEmbeddedCover) embeddedCover(context, uri) else null) ?: extractFrame(context, uri)
                }
            }.onFailure { it.printStackTraceDebug() }.getOrNull() ?: return null
            return runCatchingCancellable {
                val buffer = Buffer()
                withContext(Dispatchers.Default) {
                    bitmap.compress(Bitmap.CompressFormat.JPEG, STORED_JPEG_QUALITY, buffer.outputStream())
                }
                cache.set(key, buffer, MimeType("image/jpeg"))
            }.onFailure { it.printStackTraceDebug() }.getOrNull()
        }

        private fun embeddedCover(context: Context, uri: Uri): Bitmap? {
            val bytes = EmbeddedVideoCover.read(context, uri) ?: return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_COVER_DIMENSION) sample *= 2
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        }

        private fun fileSignature(context: Context, uri: Uri): String = runCatching {
            if (uri.scheme == "file") {
                val file = File(requireNotNull(uri.path))
                "${file.length()}:${file.lastModified()}"
            } else {
                context.contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val size = cursor.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 }
                            ?.let(cursor::getLong) ?: 0L
                        val modified = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                            .takeIf { it >= 0 }?.let(cursor::getLong) ?: 0L
                        "$size:$modified"
                    } else {
                        null
                    }
                } ?: "0:0"
            }
        }.getOrDefault("0:0")

        internal fun extractFrame(context: Context, uri: Uri): Bitmap? {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()?.takeIf { it > 0 }
                val positionsMs = if (durationMs == null) {
                    listOf(0L)
                } else if (durationMs < 4_000L) {
                    listOf(durationMs / 2)
                } else {
                    listOf(1_000L, durationMs / 10, durationMs / 4, durationMs / 2)
                }
                var fallback: Bitmap? = null
                for (position in positionsMs) {
                    val frame = retriever.getFrameAtTime(
                        position * 1_000L,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    )?.let(::downscale) ?: continue
                    if (!frame.isBlandFrame()) {
                        return frame
                    }
                    if (fallback == null) fallback = frame
                }
                return fallback ?: retriever.getFrameAtTime(-1L)?.let(::downscale)
            } finally {
                runCatching { retriever.release() }
            }
        }

        private fun downscale(source: Bitmap): Bitmap {
            val longest = maxOf(source.width, source.height)
            if (longest <= MAX_DIMENSION) return source
            val scale = MAX_DIMENSION.toFloat() / longest
            val scaled = Bitmap.createScaledBitmap(
                source,
                (source.width * scale).toInt().coerceAtLeast(1),
                (source.height * scale).toInt().coerceAtLeast(1),
                true,
            )
            if (scaled !== source) source.recycle()
            return scaled
        }

        /** True for near-black or near-uniform frames (black intro, solid fade, plain logo card). */
        private fun Bitmap.isBlandFrame(): Boolean {
            val stepX = (width / 16).coerceAtLeast(1)
            val stepY = (height / 16).coerceAtLeast(1)
            var count = 0
            var sum = 0.0
            var sumSq = 0.0
            var y = 0
            while (y < height) {
                var x = 0
                while (x < width) {
                    val pixel = getPixel(x, y)
                    val luma = 0.299 * ((pixel shr 16) and 0xFF) +
                        0.587 * ((pixel shr 8) and 0xFF) +
                        0.114 * (pixel and 0xFF)
                    sum += luma
                    sumSq += luma * luma
                    count++
                    x += stepX
                }
                y += stepY
            }
            if (count == 0) return true
            val mean = sum / count
            val variance = (sumSq / count - mean * mean).coerceAtLeast(0.0)
            return mean < DARK_LUMA || Math.sqrt(variance) < FLAT_STDDEV
        }
    }
}
