package org.skepsun.kototoro.reader.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import kotlinx.coroutines.delay
import org.skepsun.kototoro.core.util.ext.mangaSourceExtra
import org.skepsun.kototoro.parsers.model.ContentPage

/** How long the thumb has to rest on a page before it is fetched, so a drag does not request every page passed. */
private const val SETTLE_MILLIS = 150L

/** The page under the reader slider's thumb. */
@Composable
internal fun ReaderSliderPagePreview(page: ContentPage?) {
    val context = LocalContext.current
    val settled by produceState<ContentPage?>(null, page) {
        delay(SETTLE_MILLIS)
        value = page
    }
    // A page still waiting to settle shows nothing rather than the previous page under a new number.
    val shown = settled?.takeIf { it == page } ?: return
    val request = remember(shown) {
        ImageRequest.Builder(context)
            .data(shown)
            .mangaSourceExtra(shown.source)
            .build()
    }
    AsyncImage(
        model = request,
        contentDescription = null,
        contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxSize(),
    )
}
