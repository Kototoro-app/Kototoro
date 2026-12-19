package org.skepsun.kototoro.reader.ui

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import coil3.BitmapImage
import coil3.ImageLoader
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import kotlinx.coroutines.delay
import org.skepsun.kototoro.core.util.ext.isContentZipUri
import org.skepsun.kototoro.core.util.ext.isFileUri
import org.skepsun.kototoro.core.util.ext.isZipUri
import org.skepsun.kototoro.core.util.ext.mangaSourceExtra
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.reader.ui.compose.ComposeReaderImagePipeline
import org.skepsun.kototoro.reader.ui.compose.DefaultComposeReaderImagePipeline
import org.skepsun.kototoro.reader.ui.pager.ReaderPage

private const val PREVIEW_SIZE = 480
private const val NETWORK_SETTLE_MILLIS = 150L

/** Only remote misses need a dwell time. Never start a download for a temporary pager placeholder. */
internal suspend fun <T> resolveSeekPreview(
    allowNetwork: Boolean,
    local: suspend () -> T?,
    remote: suspend () -> T?,
): T? {
    local()?.let { return it }
    if (!allowNetwork) return null
    delay(NETWORK_SETTLE_MILLIS)
    return remote()
}

private fun directPageUri(url: String): Uri? = url.toUri().takeIf {
    it.isFileUri() || it.isZipUri() || it.isContentZipUri() || it.scheme == "content"
}

/** Share Coil's bounded thumbnail cache between the popup and the first frame of a paged jump. */
internal suspend fun loadSeekPreview(
    context: Context,
    page: ReaderPage,
    pipeline: ComposeReaderImagePipeline,
    loader: ImageLoader,
    allowNetwork: Boolean,
): ImageBitmap? = loader.runCatchingCancellable {
    val display = pipeline.cachedDisplayUri(page.readerKey)
    val identity = display?.toString() ?: page.url
    val key = MemoryCache.Key("reader-seek:$PREVIEW_SIZE:${page.source.name}:${page.readerKey}:${identity.hashCode()}")
    (loader.memoryCache?.get(key)?.image as? BitmapImage)?.let {
        return@runCatchingCancellable it.bitmap.asImageBitmap()
    }
    val data = resolveSeekPreview<Any>(
        allowNetwork = allowNetwork,
        local = { display ?: directPageUri(page.url) ?: pipeline.cachedPageFile(page.url) },
        remote = { page.toContentPage() },
    ) ?: return@runCatchingCancellable null
    val request = ImageRequest.Builder(context)
        .data(data)
        .mangaSourceExtra(page.source)
        .memoryCacheKey(key)
        .size(PREVIEW_SIZE, PREVIEW_SIZE)
        .build()
    val result = execute(request) as? SuccessResult
    (result?.image as? BitmapImage)?.bitmap?.asImageBitmap()
}.getOrNull()

@Composable
internal fun ReaderSliderPagePreview(page: ReaderPage?, pipeline: DefaultComposeReaderImagePipeline) {
    if (page == null) return
    val context = LocalContext.current
    // Key the state as well as the job. A late decode must never appear under another page number.
    key(page.readerKey) {
        val image by produceState<ImageBitmap?>(null, pipeline) {
            value = loadSeekPreview(context, page, pipeline, pipeline.imageLoader, allowNetwork = true)
        }
        image?.let {
            Image(it, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }
    }
}
