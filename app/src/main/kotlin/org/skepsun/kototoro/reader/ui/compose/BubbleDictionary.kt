package org.skepsun.kototoro.reader.ui.compose

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlinx.coroutines.CancellationException
import org.skepsun.kototoro.core.dictionary.OfflineDictionaryLibrary
import org.skepsun.kototoro.core.ui.settings.OfflineLookupDialog
import org.skepsun.kototoro.core.ui.text.uiString
import org.skepsun.kototoro.reader.core.TileSplit
import org.skepsun.kototoro.reader.image.ReaderImageAsset
import org.skepsun.kototoro.reader.ui.pager.ReaderPage
import org.skepsun.kototoro.reader.ui.pager.ReaderPageSplit

internal data class BubblePage(val key: Long, val uri: Uri, val fraction: Rect)
internal interface BubbleServices {
    val library: OfflineDictionaryLibrary
    var language: String
    suspend fun recognize(page: BubblePage, language: String): String
}

/**
 * Project a settled Scene placement, not the whole canvas. Do not guess geometry for transient,
 * enhanced, animated or trimmed bitmap assets: an incorrect positive selects another balloon.
 */
internal fun sceneBubblePage(
    area: Rect, bounds: Rect, page: ReaderPage?,
    asset: ReaderImageAsset?, cropEnabled: Boolean, pipeline: ComposeReaderImagePipeline,
): BubblePage? {
    if (page == null || page.isChapterBreak || !bounds.contains(area.center) || bounds.isEmpty) return null
    val uri = pipeline.cachedOriginalUri(page.readerKey) ?: return null
    if (uri != pipeline.cachedDisplayUri(page.readerKey)) return null
    val unitRegion = when (asset) {
        is ReaderImageAsset.Tiled -> {
            val grid = asset.grid
            val g = grid.geometry
            val c = g.contentRect
            val rawW = g.encodedSize.width
            val rawH = g.encodedSize.height
            val (ox, oy) = when (g.orientationDegrees) {
                90 -> (rawH - c.bottom) to c.left
                180 -> (rawW - c.right) to (rawH - c.bottom)
                270 -> c.top to (rawW - c.right)
                else -> c.left to c.top
            }
            val x = ox + if (grid.split == TileSplit.RIGHT)
                grid.contentLogicalSize.width - grid.pageSize.width else 0
            val full = g.orientedSize()
            Rect(x.toFloat() / full.width, oy.toFloat() / full.height,
                (x + grid.pageSize.width).toFloat() / full.width, (oy + grid.pageSize.height).toFloat() / full.height)
        }
        is ReaderImageAsset.ComposeImage, is ReaderImageAsset.AndroidBitmap -> {
            if (cropEnabled || page.split != ReaderPageSplit.NONE) return null
            Rect(0f, 0f, 1f, 1f)
        }
        else -> return null
    }
    val visible = area.intersect(bounds)
    if (visible.isEmpty) return null
    fun x(value: Float) = unitRegion.left + (value - bounds.left) / bounds.width * unitRegion.width
    fun y(value: Float) = unitRegion.top + (value - bounds.top) / bounds.height * unitRegion.height
    return BubblePage(page.readerKey, uri, Rect(x(visible.left), y(visible.top), x(visible.right), y(visible.bottom)))
}

internal fun normalizeBubbleScript(code: String): String = when (code.lowercase().substringBefore('-').substringBefore('_')) {
    "zh" -> "zh"
    "ja" -> "ja"
    "ko" -> "ko"
    else -> "en"
}
private val bubbleScripts = listOf("en", "zh", "ja", "ko")
@Composable private fun bubbleScriptLabel(script: String) = when (script) {
    "ja" -> "日本語"
    "zh" -> "中文"
    "ko" -> "한국어"
    else -> uiString("bubble_lookup_latin")
}

internal val LocalBubbleDisplay = staticCompositionLocalOf<BubbleDisplay?> { null }
internal class BubbleDisplay {
    var root: LayoutCoordinates? = null
    val surfaces = mutableSetOf<(Rect) -> BubblePage?>()
    // A request with no original-page hit displays an explanation, never OCRs the screen.
    data class Request(val page: BubblePage?)
    var request by mutableStateOf<Request?>(null)
        private set
    fun dismiss() { request = null }
    fun lift(area: Rect) {
        val coords = root?.takeIf { it.isAttached } ?: return
        val window = Rect(coords.localToWindow(area.topLeft), coords.localToWindow(area.bottomRight))
        request = Request(surfaces.mapNotNull { it(window) }.singleOrNull())
    }
}

@Composable
internal fun Modifier.bubbleLookupSurface(project: (Rect) -> BubblePage?): Modifier {
    val display = LocalBubbleDisplay.current ?: return this
    val latest by rememberUpdatedState(project)
    val holder = remember(display) { arrayOfNulls<LayoutCoordinates>(1) }
    DisposableEffect(display) {
        val read: (Rect) -> BubblePage? = { window ->
            holder[0]?.takeIf { it.isAttached && it.boundsInWindow().contains(window.center) }?.let { c ->
                val visible = window.intersect(c.boundsInWindow())
                latest(Rect(c.windowToLocal(visible.topLeft), c.windowToLocal(visible.bottomRight)))
            }
        }
        display.surfaces.add(read)
        onDispose { display.surfaces.remove(read); holder[0] = null }
    }
    return onGloballyPositioned { holder[0] = it }
}

@Composable
internal fun BubbleLookupDialog(display: BubbleDisplay, services: BubbleServices, pipeline: ComposeReaderImagePipeline) {
    val request = display.request ?: return
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    if (lifecycle != Lifecycle.State.RESUMED) {
        LaunchedEffect(Unit) { display.dismiss() }
        return
    }
    key(request) {
        var text by remember { mutableStateOf(TextFieldValue("")) }
        var status by remember { mutableStateOf<String?>(null) }
        var ready by remember { mutableStateOf(false) }
        var query by remember { mutableStateOf<String?>(null) }
        var lang by remember { mutableStateOf(services.language) }
        var choosing by remember { mutableStateOf(false) }
        LaunchedEffect(request, lang) {
            ready = false
            status = null
            text = TextFieldValue("")
            val page = request.page
            try {
                if (page == null || pipeline.resolveAvailableOriginalUri(page.key) != page.uri) {
                    status = "unavailable"
                } else {
                    val result = services.recognize(page, lang).trim()
                    if (result.isEmpty()) status = "empty"
                    else text = TextFieldValue(result, TextRange(0))
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                status = "failed"
            } finally {
                ready = true
            }
        }
        val word = query
        if (word != null) {
            OfflineLookupDialog(word, services.library::lookup, display::dismiss)
        } else {
            val selected = (if (text.selection.collapsed) text.text else
                text.text.substring(text.selection.min, text.selection.max)).trim()
            AlertDialog(
                onDismissRequest = display::dismiss,
                title = { Text(uiString("reader_bubble_dictionary")) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (request.page != null) Box {
                            TextButton(onClick = { choosing = true }) {
                                Text(uiString("bubble_lookup_script") + ": " + bubbleScriptLabel(lang))
                            }
                            DropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
                                bubbleScripts.forEach { code ->
                                    DropdownMenuItem(text = { Text(bubbleScriptLabel(code)) }, onClick = {
                                        choosing = false
                                        services.language = code
                                        lang = code
                                    })
                                }
                            }
                        }
                        when {
                            !ready -> CircularProgressIndicator()
                            status != null -> Text(when (status) {
                                "empty" -> uiString("bubble_lookup_empty")
                                "unavailable" -> uiString("bubble_lookup_unavailable")
                                else -> uiString("bubble_lookup_failed")
                            })
                            else -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(uiString("bubble_lookup_select"))
                                OutlinedTextField(value = text, onValueChange = { text = it }, maxLines = 5)
                            }
                        }
                    }
                },
                confirmButton = {
                    if (ready && status == null) TextButton(onClick = { query = selected }, enabled = selected.isNotBlank()) {
                        Text(uiString("bubble_lookup_action"))
                    }
                },
                dismissButton = { TextButton(onClick = display::dismiss) { Text(uiString("close")) } },
            )
        }
    }
}
