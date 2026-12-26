package org.skepsun.kototoro.desktop.app

import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.reader.core.FloatRect
import org.skepsun.kototoro.reader.core.IntSize
import org.skepsun.kototoro.reader.core.PageGeometryHint
import org.skepsun.kototoro.reader.core.PageId
import org.skepsun.kototoro.reader.core.ReaderViewport
import org.skepsun.kototoro.reader.core.VerticalReaderScene
import org.skepsun.kototoro.reader.core.VisibleNode
import java.awt.image.BufferedImage
import java.nio.file.Path

/** Issue #1272: long pages are decoded ahead of the viewport and a decode is never done twice. */
internal class DesktopTileCacheTest {
    private val long = DesktopReaderImage(Path.of("long.png"), 690, 15000, true)
    private val tiles = desktopTiles(long, VisibleNode(PageId(1), FloatRect(0f, 0f, 690f, 15000f),
        FloatRect(0f, 0f, 500f, 15000f)))
    private fun pixel() = BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB).toComposeImageBitmap()
    private fun rows(plan: List<DesktopTileRequest>) = plan.map { it.spec.key.row }.distinct()

    @Test
    fun `a tile entering the viewport joins its lookahead decode`() = runBlocking<Unit> {
        var decodes = 0
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val cache = DesktopTileCache { decodes++; started.complete(Unit); release.await(); pixel() }
        val ahead = async(Dispatchers.Default) { cache.warm(tiles[0]) }
        started.await()
        val shown = async(Dispatchers.Default) { cache.load(tiles[0]) }
        delay(100)
        release.complete(Unit)
        ahead.await(); shown.await(); cache.load(tiles[0])
        assertEquals(1, decodes)
    }

    @Test
    fun `lookahead waits for tiles on screen, also when one of them is scrolled away`() = runBlocking<Unit> {
        val order = java.util.Collections.synchronizedList(mutableListOf<DesktopTileRequest>())
        val started = CompletableDeferred<Unit>()
        val cache = DesktopTileCache { request ->
            order += request
            if (request == tiles[0]) { started.complete(Unit); CompletableDeferred<Unit>().await() }
            pixel()
        }
        val shown = async(Dispatchers.Default) { cache.load(tiles[0]) }
        started.await()
        val ahead = async(Dispatchers.Default) { cache.warm(tiles[1]) }
        delay(100)
        assertEquals(listOf(tiles[0]), order.toList())
        shown.cancelAndJoin()
        withTimeout(2000) { ahead.await() }
        assertNotNull(cache.peek(tiles[1]))
        assertNull(cache.peek(tiles[0]))
    }

    @Test
    fun `the least recently shown tile is dropped over the budget`() = runBlocking<Unit> {
        val size = tiles[1].spec.estimatedBytes
        val cache = DesktopTileCache(size * 5 / 2) { pixel() }
        cache.load(tiles[1]); cache.load(tiles[2])
        cache.peek(tiles[1])
        cache.load(tiles[3])
        assertNotNull(cache.peek(tiles[1])); assertNull(cache.peek(tiles[2])); assertNotNull(cache.peek(tiles[3]))
    }

    @Test
    fun `the strip plans one screen ahead then one behind, into the next page`() {
        val scene = VerticalReaderScene(690, 1000, listOf(1L, 2L).map { PageId(it) to PageGeometryHint.Exact(690, 15000) }, 0)
        fun plan(top: Float) = stripTileLookahead(scene,
            scene.resolve(ReaderViewport(FloatRect.fromLtwh(0f, top, 690f, 1000f)))) { long }
        // Rows 10 and 11 are on screen.
        assertEquals(listOf(12, 13, 9, 8), rows(plan(5130f)))
        assertTrue(plan(14000f).any { it.spec.key.pageId == PageId(2) && it.spec.key.row == 0 })
        assertTrue(stripTileLookahead(scene, scene.resolve(ReaderViewport(FloatRect.fromLtwh(0f, 0f, 690f, 1000f)))) { null }.isEmpty())
    }

    @Test
    fun `a paged long page plans around the camera`() {
        val node = VisibleNode(PageId(1), FloatRect(0f, 0f, 690f, 15000f), FloatRect(0f, 5130f, 690f, 6130f))
        assertEquals(listOf(12, 13, 9, 8), rows(pageTileLookahead(long, node, 1f)))
        assertTrue(pageTileLookahead(long.copy(height = 1000), node, 1f).isEmpty())
    }
}
