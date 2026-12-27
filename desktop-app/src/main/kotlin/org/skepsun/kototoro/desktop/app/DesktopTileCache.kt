package org.skepsun.kototoro.desktop.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.reader.core.FloatRect
import org.skepsun.kototoro.reader.core.IntSize
import org.skepsun.kototoro.reader.core.ReaderFrame
import org.skepsun.kototoro.reader.core.ReaderScene
import org.skepsun.kototoro.reader.core.SceneAxisProjection
import org.skepsun.kototoro.reader.core.TileKey
import org.skepsun.kototoro.reader.core.TileSpec
import org.skepsun.kototoro.reader.core.VisibleImageTiles
import org.skepsun.kototoro.reader.core.VisibleNode
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/** One region of one page file. */
internal data class DesktopTileRequest(val path: Path, val spec: TileSpec)

/**
 * Recently decoded regions of long pages, bounded by pixel memory. A region decode reads the file from its start, so a
 * tile low on a page is slow: tiles are decoded before the viewport reaches them ([DesktopTileLookahead]) and kept for
 * scrolling back, and [DesktopTiledImage] draws a ready tile in the frame it enters the viewport.
 */
internal class DesktopTileCache(
    private val budgetBytes: Long = 96L * 1024 * 1024,
    private val decode: suspend (DesktopTileRequest) -> ImageBitmap = ::decodeTile,
) {
    private data class Key(val path: Path, val tile: TileKey)
    private class Entry(val image: ImageBitmap, val bytes: Long)

    private val entries = LinkedHashMap<Key, Entry>(64, .75f, true)
    private var bytes = 0L
    private val locks = ConcurrentHashMap<Key, Mutex>()

    /** Tiles on screen that are still being decoded; the lookahead lets them go first. */
    private val waiting = MutableStateFlow(0)

    fun peek(request: DesktopTileRequest): ImageBitmap? = synchronized(entries) { entries[key(request)]?.image }

    /** A tile on screen. Joins a lookahead decode of the same tile instead of starting it again. */
    suspend fun load(request: DesktopTileRequest): ImageBitmap {
        peek(request)?.let { return it }
        waiting.update { it + 1 }
        try { return decodeOnce(request) } finally { waiting.update { it - 1 } }
    }

    /** A tile the viewport may reach next: starts only while no tile on screen is waiting. */
    suspend fun warm(request: DesktopTileRequest) {
        waiting.first { it == 0 }
        decodeOnce(request)
    }

    private suspend fun decodeOnce(request: DesktopTileRequest): ImageBitmap {
        val key = key(request)
        val lock = locks.computeIfAbsent(key) { Mutex() }
        try {
            return lock.withLock { peek(request) ?: decode(request).also { store(key, request.spec.estimatedBytes, it) } }
        } finally { if (!lock.isLocked) locks.remove(key, lock) }
    }

    /** Evicted bitmaps are left to the collector: a composed tile may still be drawing one. */
    private fun store(key: Key, size: Long, image: ImageBitmap) = synchronized(entries) {
        entries.put(key, Entry(image, size))?.let { bytes -= it.bytes }
        bytes += size
        val eldest = entries.entries.iterator()
        while (bytes > budgetBytes && entries.size > 1 && eldest.hasNext()) {
            bytes -= eldest.next().value.bytes
            eldest.remove()
        }
    }

    private fun key(request: DesktopTileRequest) = Key(request.path, request.spec.key)

    companion object {
        val shared = DesktopTileCache()
    }
}

private suspend fun decodeTile(request: DesktopTileRequest): ImageBitmap = withContext(DesktopDispatchers.decode) {
    val decoded = DesktopTileDecoder.decode(request.path, request.spec)
    try { decoded.toComposeImageBitmap() } finally { decoded.flush() }
}

/** The tiles [node] shows of [image]. */
internal fun desktopTiles(image: DesktopReaderImage, node: VisibleNode, displayScale: Float = 1f): List<DesktopTileRequest> =
    VisibleImageTiles.resolve(node, IntSize(image.width, image.height), displayScale)
        .map { DesktopTileRequest(image.path, it) }

/** The tiles of a strip within one screen after [frame], nearest first, then those within one screen before it. */
internal fun stripTileLookahead(scene: ReaderScene, frame: ReaderFrame,
    image: (Long) -> DesktopReaderImage?): List<DesktopTileRequest> {
    val direction = scene.readingDirection
    val screen = SceneAxisProjection.primaryDimension(frame.viewport.bounds, direction)
    fun tiles(shown: ReaderFrame) = shown.visibleNodes.flatMap { node ->
        image(node.pageId.value)?.takeIf { it.tiled }?.let { desktopTiles(it, node) }.orEmpty()
    }
    fun around(ahead: Float, behind: Float) =
        tiles(scene.resolve(SceneAxisProjection.expand(frame.viewport, direction, ahead, behind)))
    return lookaheadPlan(tiles(frame), around(screen, 0f), around(0f, screen).asReversed())
}

/** The tiles of one paged page within one screen below what the camera shows, then those within one screen above it. */
internal fun pageTileLookahead(image: DesktopReaderImage, node: VisibleNode, displayScale: Float): List<DesktopTileRequest> {
    if (!image.tiled) return emptyList()
    val shown = node.visibleRegion
    fun tiles(top: Float, bottom: Float) = desktopTiles(image,
        node.copy(visibleRegion = FloatRect(shown.left, top, shown.right, bottom)), displayScale)
    return lookaheadPlan(tiles(shown.top, shown.bottom), tiles(shown.top, shown.bottom + shown.height),
        tiles(shown.top - shown.height, shown.bottom).asReversed())
}

/** Stops well below the cache budget, so on a very large window the lookahead never evicts its own tiles. */
private fun lookaheadPlan(visible: List<DesktopTileRequest>, ahead: List<DesktopTileRequest>,
    behind: List<DesktopTileRequest>): List<DesktopTileRequest> {
    var bytes = 0L
    return (ahead + behind).distinct().minus(visible.toSet()).takeWhile {
        bytes += it.spec.estimatedBytes
        bytes <= LOOKAHEAD_BYTES
    }
}

/**
 * Decodes the tiles of [plan] in the background. A decode that has started always finishes, also when scrolling moves
 * the plan on, so a tile entering the viewport is joined and not decoded a second time.
 */
@Composable
internal fun DesktopTileLookahead(cache: DesktopTileCache = DesktopTileCache.shared, plan: () -> List<DesktopTileRequest>) {
    val current by rememberUpdatedState(plan)
    LaunchedEffect(cache) {
        val latest = MutableStateFlow(emptyList<DesktopTileRequest>())
        // Each tile is tried once while it stays in the plan: a broken file is left to the visible tile to report.
        val tried = HashSet<DesktopTileRequest>()
        launch { snapshotFlow { current() }.collect { latest.value = it } }
        repeat(LOOKAHEAD_WORKERS) {
            launch {
                var finished: List<DesktopTileRequest>? = null
                while (true) {
                    val wanted = latest.first { it !== finished }
                    val next = synchronized(tried) {
                        tried.retainAll(wanted.toSet())
                        wanted.firstOrNull { cache.peek(it) == null && tried.add(it) }
                    }
                    if (next == null) { finished = wanted; continue }
                    try { cache.warm(next) } catch (error: CancellationException) { throw error } catch (_: Exception) {}
                }
            }
        }
    }
}

/** As many as the decoder runs at once; a tile on screen waits for at most the decodes already running. */
private const val LOOKAHEAD_WORKERS = 2
private const val LOOKAHEAD_BYTES = 48L * 1024 * 1024
