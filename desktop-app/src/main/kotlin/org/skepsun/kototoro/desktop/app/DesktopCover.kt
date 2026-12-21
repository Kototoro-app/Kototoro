package org.skepsun.kototoro.desktop.app

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image as SkiaImage
import org.skepsun.kototoro.core.ui.buttons.TextButton
import org.skepsun.kototoro.core.source.SourceContent
import org.skepsun.kototoro.core.ui.compose.VideoHeroBackdropLayer
import org.skepsun.kototoro.core.ui.compose.detailsMediaStylePolicy
import org.skepsun.kototoro.core.ui.theme.CoverDominantColor
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

@Composable
internal fun DesktopCover(
    content: SourceContent,
    cache: DesktopCovers,
    modifier: Modifier,
    large: Boolean = false,
    alpha: Float = 1f,
    placeholderColor: Color = Color.Unspecified,
) {
    var revision by remember(content.source.name, content.id, content.coverUrl, content.largeCoverUrl) {
        mutableIntStateOf(0)
    }
    val cover = rememberDesktopCover(content, cache, large, revision)
    val image = cover.bitmap
    val containerModifier = if (image == null && placeholderColor != Color.Unspecified) {
        modifier.background(placeholderColor)
    } else {
        modifier
    }
    Box(containerModifier, contentAlignment = Alignment.Center) {
        if (image != null) Image(
            image,
            desktopText("details.cover", content.title),
            contentScale = ContentScale.Crop,
            alpha = alpha,
            modifier = Modifier.fillMaxSize().testTag("cover:${content.id}"),
        )
        else Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(content.title.take(1), fontSize = 44.sp, color = Accent.copy(alpha = alpha))
            if (cover.failed) TextButton({ revision++ }, modifier = Modifier.testTag("cover-retry:${content.id}")) {
                Text(desktopText("error.coverRetry"))
            }
        }
    }
}

private data class DesktopCoverState(val bitmap: ImageBitmap? = null, val failed: Boolean = false)

/**
 * Decoded cover bitmaps, keyed by the file, its modification time and its size: leaving a shelf and coming back reuses
 * the bitmaps instead of reading and decoding every cover again. The cache is bounded by entries and by the pixels it
 * holds — a decoded cover is RGBA in native Skia memory, which garbage collection does not shrink on its own — and it
 * evicts the least recently used entry first. [clear] empties it when the image cache is cleared on disk.
 */
internal object DesktopCoverBitmaps {
    private const val MAX_ENTRIES = 64
    /** 96 MiB of pixels keeps the covers below the reader's own decode budget instead of growing without a bound. */
    private const val MAX_BYTES = 96L * 1024 * 1024
    private val lock = Any()
    private class Entry(val bitmap: ImageBitmap, val bytes: Long)
    private val entries = LinkedHashMap<String, Entry>(MAX_ENTRIES, .75f, true)
    private var bytes = 0L

    fun get(path: Path): ImageBitmap? = synchronized(lock) {
        val key = keyOf(path)
        if (key == null) null else entries[key]?.bitmap
    }

    fun put(path: Path, bitmap: ImageBitmap) = synchronized(lock) {
        val key = keyOf(path)
        if (key != null) {
            entries.remove(key)?.let { bytes -= it.bytes }
            val size = bitmap.width.toLong() * bitmap.height * 4
            entries[key] = Entry(bitmap, size)
            bytes += size
            val eldest = entries.entries.iterator()
            while ((entries.size > MAX_ENTRIES || bytes > MAX_BYTES) && eldest.hasNext()) {
                bytes -= eldest.next().value.bytes
                eldest.remove()
            }
        }
    }

    fun clear() = synchronized(lock) {
        entries.clear()
        bytes = 0L
    }

    /** A rewritten cover gets a new timestamp (and usually a new size), so a stale bitmap can never be served. */
    private fun keyOf(path: Path): String? = try {
        "${path.toAbsolutePath()}\u0000${Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS).toMillis()}" +
            "\u0000${Files.size(path)}"
    } catch (_: IOException) { null }
}

@Composable
private fun rememberDesktopCover(content: SourceContent, cache: DesktopCovers, large: Boolean,
    revision: Int = 0): DesktopCoverState {
    val url = if (large) content.largeCoverUrl ?: content.coverUrl else content.coverUrl
    val cover by produceState(DesktopCoverState(), cache, content.source, content.id, url, revision) {
        value = DesktopCoverState()
        if (!url.isNullOrBlank()) try {
            val path = cache.load(content, large, refresh = revision > 0)
            val bitmap = withContext(DesktopDispatchers.decode) {
                // The conversion creates a separate Bitmap retained by Compose; an unchanged file reuses it.
                DesktopCoverBitmaps.get(path) ?: SkiaImage.makeFromEncoded(Files.readAllBytes(path)).use { encoded ->
                    encoded.toComposeImageBitmap().also { DesktopCoverBitmaps.put(path, it) }
                }
            }
            value = DesktopCoverState(bitmap)
        } catch (error: CancellationException) { throw error }
        catch (_: Exception) { value = DesktopCoverState(failed = true) }
    }
    return cover
}

/**
 * Extracts and caches the cover's dominant hue using the shared CMP extractor and adapts the backdrop style
 * per media family (crisp cinema hero for video vs soft blurred artwork wash for manga/novel).
 */
@Composable
internal fun DesktopArtworkBackground(
    content: SourceContent,
    cache: DesktopCovers,
    modifier: Modifier,
) {
    val image = rememberDesktopCover(content, cache, large = true).bitmap
    val mediaStylePolicy = remember(content.source.contentType) {
        detailsMediaStylePolicy(content.source.contentType)
    }
    val dominantKey = remember(content.source.name, content.url, content.coverUrl, content.largeCoverUrl) {
        "${content.source.name}\n${content.url}\n${content.largeCoverUrl ?: content.coverUrl.orEmpty()}"
    }
    var dominantColor by remember(dominantKey) {
        mutableStateOf(CoverDominantColor.cached(dominantKey))
    }
    LaunchedEffect(dominantKey, image) {
        if (image == null) return@LaunchedEffect
        CoverDominantColor.cached(dominantKey)?.let { cached ->
            dominantColor = cached
            return@LaunchedEffect
        }
        val extracted = withContext(DesktopDispatchers.decode) {
            CoverDominantColor.extract(image)
        }
        if (extracted != null) {
            CoverDominantColor.putCached(dominantKey, extracted)
        }
        dominantColor = extracted
    }
    val isDark = LocalDesktopDark.current
    val baseCanvas = Canvas
    val targetCanvas = remember(baseCanvas, dominantColor, isDark, mediaStylePolicy) {
        CoverDominantColor.resolvePageBackground(
            baseColor = baseCanvas,
            dominantColor = dominantColor,
            isDarkTheme = isDark,
            strength = mediaStylePolicy.dominantBackgroundStrength,
        )
    }
    val tintedCanvas by animateColorAsState(
        targetValue = targetCanvas,
        animationSpec = tween(durationMillis = 350),
        label = "desktopDominantCanvas",
    )

    Box(modifier.clipToBounds().background(tintedCanvas).background(desktopCanvasBrush())) {
        if (image != null) {
            if (mediaStylePolicy.useVideoHeroBackdrop) {
                VideoHeroBackdropLayer(
                    height = 420.dp,
                    backgroundColor = tintedCanvas,
                    blurRadius = 18.dp,
                    useRealtimeBlur = true,
                    diffusedArtwork = { m ->
                        Image(image, null, contentScale = ContentScale.Crop, modifier = m)
                    },
                    sharpArtwork = { m ->
                        Image(image, null, contentScale = ContentScale.Crop, modifier = m.testTag("details-artwork"))
                    },
                )
            } else {
                Image(image, null, contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().blur(40.dp).testTag("details-artwork"))
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(
                    tintedCanvas.copy(alpha = .72f), tintedCanvas.copy(alpha = .92f), tintedCanvas,
                ))))
            }
        }
    }
}
