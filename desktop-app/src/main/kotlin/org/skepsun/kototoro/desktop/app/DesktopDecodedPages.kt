package org.skepsun.kototoro.desktop.app

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import kotlinx.coroutines.withContext
import java.nio.file.Path

/**
 * Recently decoded reader pages, bounded by pixel memory. The composable used to decode on first composition, so each
 * page that entered the scene showed "preparing" for a frame or more even when its file had been cached for a while;
 * the prefetch and page loads now decode ahead into this cache and [ReaderImage] reads it synchronously.
 */
internal object DesktopDecodedPages {
    /** About 192 MiB of N32 pixels, a few dozen manga pages. */
    private const val BUDGET_BYTES = 192L * 1024 * 1024

    private val entries = object : LinkedHashMap<Path, ImageBitmap>(64, .75f, true) {}
    private var bytes = 0L

    private fun cost(image: ImageBitmap) = image.width.toLong() * image.height * 4

    fun peek(path: Path): ImageBitmap? = synchronized(entries) { entries[path] }

    /** The decoded page, from the cache when present; decodes on the decode dispatcher otherwise. */
    suspend fun load(path: Path): ImageBitmap {
        peek(path)?.let { return it }
        val decoded = withContext(DesktopDispatchers.decode) {
            var unpublished: org.jetbrains.skia.Bitmap? = null
            try {
                val bitmap = DesktopImageDecoder.decode(path).also { unpublished = it }
                bitmap.asComposeImageBitmap().also { unpublished = null }
            } finally { unpublished?.close() }
        }
        synchronized(entries) {
            entries.put(path, decoded)?.let { bytes -= cost(it) }
            bytes += cost(decoded)
            val iterator = entries.entries.iterator()
            while (bytes > BUDGET_BYTES && entries.size > 1 && iterator.hasNext()) {
                val eldest = iterator.next()
                if (eldest.key == path) continue
                bytes -= cost(eldest.value)
                iterator.remove()
            }
        }
        return decoded
    }

    /** Warms [path] without surfacing failures; the reader reports a broken page itself when it shows it. */
    suspend fun warm(image: DesktopReaderImage) {
        if (image.tiled) return
        try { load(image.path) } catch (error: kotlinx.coroutines.CancellationException) { throw error } catch (_: Exception) {}
    }
}
