package org.skepsun.kototoro.reader.image

import android.content.Context
import android.net.Uri
import coil3.ImageLoader
import coil3.asImage
import coil3.request.ErrorResult
import coil3.request.SuccessResult
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.model.TestContentSource
import org.skepsun.kototoro.reader.core.IntSize
import org.skepsun.kototoro.reader.core.PageId
import org.skepsun.kototoro.reader.core.PrefetchPriority
import org.skepsun.kototoro.reader.core.PrefetchReadiness
import org.skepsun.kototoro.reader.core.PrefetchRequest
import org.skepsun.kototoro.reader.core.ReaderResourceWindow
import org.skepsun.kototoro.reader.ui.compose.ComposeReaderImagePipeline
import org.skepsun.kototoro.reader.ui.compose.ComposeReaderImageState
import org.skepsun.kototoro.reader.ui.pager.ReaderPage

/** Turning translation on or off reloads every page of the chapter: a new reloadNonce under the same page. */
@OptIn(ExperimentalCoroutinesApi::class)
class KototoroImagePipelineAdapterReloadTest {

    private val context = mockk<Context>(relaxed = true)
    private val imageLoader = mockk<ImageLoader>(relaxed = true)
    private val testDispatcher = UnconfinedTestDispatcher()
    private val pipeline = VersionedPipeline()

    private val page = ReaderPage(
        id = 101L,
        url = "https://example.com/strip.jpg",
        preview = null,
        headers = null,
        chapterId = 1L,
        index = 0,
        source = TestContentSource,
    )
    private val reloaded = page.copy(reloadNonce = 1L)
    private val pageId = PageId(page.stableKey)
    private var currentPage = page

    private class VersionedPipeline : ComposeReaderImagePipeline {
        val states = HashMap<Long, CompletableDeferred<ComposeReaderImageState>>()

        fun expect(page: ReaderPage) = states.getOrPut(page.readerKey) { CompletableDeferred() }

        override fun observe(page: ReaderPage, force: Boolean): Flow<ComposeReaderImageState> = flow {
            emit(ComposeReaderImageState.LoadingOriginal)
            emit(expect(page).await())
        }
    }

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        coEvery { imageLoader.execute(any()) } answers {
            val bitmap = mockk<android.graphics.Bitmap>(relaxed = true)
            every { bitmap.width } returns 800
            every { bitmap.height } returns 1200
            mockk<SuccessResult> { every { image } returns bitmap.asImage() }
        }
    }

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `a reload keeps the stable key and changes the reader key`() {
        assertEquals(page.readerKey, page.stableKey)
        assertEquals(page.stableKey, reloaded.stableKey)
        assertNotEquals(page.readerKey, reloaded.readerKey)
    }

    @Test
    fun `the current image stays until the reloaded one is decoded`() = runTest(testDispatcher) {
        val adapter = adapter(backgroundScope)
        pipeline.expect(page).complete(ready("file:///original.jpg"))
        adapter.updateResourceWindow(window())
        val original = assertNotNull(adapter.assets.value[pageId]).let { adapter.assets.value.getValue(pageId) }

        currentPage = reloaded
        adapter.reloadChangedPages()
        advanceTimeBy(1_000)
        assertSame(original, adapter.assets.value[pageId])
        assertEquals(ReaderImageLoadState.Ready, adapter.loadStates.value[pageId])
        assertEquals(IntSize(800, 1200), adapter.probeCachedDimensions(pageId))

        pipeline.expect(reloaded).complete(ready("file:///translated.jpg"))
        assertNotNull(adapter.assets.value[pageId])
        assertNotSame(original, adapter.assets.value[pageId])
        coVerify(exactly = 2) { imageLoader.execute(any()) }
    }

    @Test
    fun `a reload that resolves to the same file is not decoded again`() = runTest(testDispatcher) {
        val adapter = adapter(backgroundScope)
        pipeline.expect(page).complete(ready("file:///original.jpg"))
        adapter.updateResourceWindow(window())
        val original = adapter.assets.value.getValue(pageId)

        currentPage = reloaded
        pipeline.expect(reloaded).complete(ready("file:///original.jpg"))
        adapter.reloadChangedPages()
        adapter.updateResourceWindow(window())

        assertSame(original, adapter.assets.value[pageId])
        coVerify(exactly = 1) { imageLoader.execute(any()) }
    }

    @Test
    fun `a failed reload keeps the current image and is not repeated by scrolling`() = runTest(testDispatcher) {
        val adapter = adapter(backgroundScope)
        pipeline.expect(page).complete(ready("file:///original.jpg"))
        adapter.updateResourceWindow(window())
        val original = adapter.assets.value.getValue(pageId)

        coEvery { imageLoader.execute(any()) } returns
            mockk<ErrorResult> { every { throwable } returns IllegalStateException("broken") }
        currentPage = reloaded
        pipeline.expect(reloaded).complete(ready("file:///translated.jpg"))
        adapter.reloadChangedPages()
        repeat(3) { adapter.updateResourceWindow(window()) }

        assertSame(original, adapter.assets.value[pageId])
        coVerify(exactly = 2) { imageLoader.execute(any()) }
    }

    @Test
    fun `a page that failed is loaded again when it is reloaded`() = runTest(testDispatcher) {
        val adapter = adapter(backgroundScope)
        pipeline.expect(page).complete(ComposeReaderImageState.Failed(null, IllegalStateException("offline")))
        adapter.updateResourceWindow(window())
        assertTrue(adapter.loadStates.value[pageId] is ReaderImageLoadState.Failed)

        currentPage = reloaded
        pipeline.expect(reloaded).complete(ready("file:///translated.jpg"))
        adapter.reloadChangedPages()

        assertNotNull(adapter.assets.value[pageId])
        assertEquals(ReaderImageLoadState.Ready, adapter.loadStates.value[pageId])
    }

    @Test
    fun `a reloaded strip is shown once its overview is decoded and then frees the old tiles`() =
        runTest(testDispatcher) {
            val tiles = MutableStateFlow<Map<TileKey, ReaderTile>>(emptyMap())
            val tileManager = mockk<ReaderTileManager>(relaxed = true)
            every { tileManager.tiles } returns tiles
            val adapter = adapter(backgroundScope, tileManager)
            pipeline.expect(page).complete(ready("file:///original.jpg"))
            adapter.updateResourceWindow(window())
            val original = adapter.assets.value[pageId] as ReaderImageAsset.Tiled
            assertEquals(pageId, original.grid.pageId)

            currentPage = reloaded
            pipeline.expect(reloaded).complete(ready("file:///translated.jpg"))
            adapter.reloadChangedPages()
            // Its first tiles are not decoded yet.
            assertSame(original, adapter.assets.value[pageId])

            val owner = PageId(reloaded.readerKey)
            val overviewKey = original.overviewKey!!.copy(pageId = owner)
            tiles.value = mapOf(overviewKey to mockk(relaxed = true))

            val replacement = adapter.assets.value[pageId] as ReaderImageAsset.Tiled
            assertEquals(owner, replacement.grid.pageId)
            assertEquals(pageId, replacement.pageId)
            verify(exactly = 0) { tileManager.releasePage(pageId) }
            advanceTimeBy(1_000)
            verify(exactly = 1) { tileManager.releasePage(pageId) }
            verify(exactly = 0) { tileManager.releasePage(owner) }

            adapter.updateResourceWindow(ReaderResourceWindow(emptyList()))
            verify(exactly = 1) { tileManager.releasePage(owner) }
        }

    private fun adapter(scope: CoroutineScope, tileManager: ReaderTileManager? = null) = KototoroImagePipelineAdapter(
        context = context,
        composePipeline = pipeline,
        imageLoader = imageLoader,
        scope = scope,
        ioDispatcher = testDispatcher,
        regionDecoderFactory = if (tileManager != null) StripDecoderFactory else FailingDecoderFactory,
        tileManager = tileManager,
        viewportSizeProvider = { IntSize(1080, 2400) },
        pageLookup = { id -> currentPage.takeIf { it.stableKey == id.value } },
    )

    private fun window() = ReaderResourceWindow(
        listOf(PrefetchRequest(pageId, PrefetchPriority.IMMEDIATE, PrefetchReadiness.PRESENTATION_READY)),
    )

    private fun ready(uriString: String): ComposeReaderImageState {
        val uri = mockk<Uri>(relaxed = true)
        every { uri.toString() } returns uriString
        return ComposeReaderImageState.OriginalReady(uri)
    }

    private object FailingDecoderFactory : RegionDecoderFactory {
        override suspend fun create(uri: Uri, isAnimatedHint: Boolean?, geometryOverride: ImageSourceGeometry?) =
            throw java.io.IOException("no region decoder")
    }

    private object StripDecoderFactory : RegionDecoderFactory {
        override suspend fun create(
            uri: Uri,
            isAnimatedHint: Boolean?,
            geometryOverride: ImageSourceGeometry?,
        ): RegionDecodeSource = object : RegionDecodeSource {
            override val metadata = ImageSourceMetadata(IntSize(800, 32000), "image/jpeg", isAnimated = false)
            override val geometry = ImageSourceGeometry(encodedSize = IntSize(800, 32000))
            override suspend fun openSession(): TileDecodeSession = mockk(relaxed = true)
        }
    }
}
