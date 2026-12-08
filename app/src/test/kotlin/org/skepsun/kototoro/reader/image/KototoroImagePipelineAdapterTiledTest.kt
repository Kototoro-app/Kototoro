package org.skepsun.kototoro.reader.image

import android.content.Context
import android.net.Uri
import coil3.ImageLoader
import coil3.asImage
import coil3.request.SuccessResult
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.model.TestContentSource
import org.skepsun.kototoro.reader.core.FloatRect
import org.skepsun.kototoro.reader.core.IntRect
import org.skepsun.kototoro.reader.core.IntSize
import org.skepsun.kototoro.reader.core.PageId
import org.skepsun.kototoro.reader.core.PrefetchPriority
import org.skepsun.kototoro.reader.core.PrefetchReadiness
import org.skepsun.kototoro.reader.core.PrefetchRequest
import org.skepsun.kototoro.reader.core.ReaderCameraSnapshot
import org.skepsun.kototoro.reader.core.ReaderResourceWindow
import org.skepsun.kototoro.reader.ui.compose.ComposeReaderImagePipeline
import org.skepsun.kototoro.reader.ui.compose.ComposeReaderImageState
import org.skepsun.kototoro.reader.ui.pager.ReaderPage
import org.skepsun.kototoro.reader.ui.pager.ReaderPageSplit

@OptIn(ExperimentalCoroutinesApi::class)
class KototoroImagePipelineAdapterTiledTest {

    private val context = mockk<Context>(relaxed = true)
    private val imageLoader = mockk<ImageLoader>(relaxed = true)
    private val testDispatcher = UnconfinedTestDispatcher()
    private val testScope = TestScope(testDispatcher)

    private val page1 = ReaderPage(
        id = 101L,
        url = "https://example.com/strip.jpg",
        preview = null,
        headers = null,
        chapterId = 1L,
        index = 0,
        source = TestContentSource,
    )

    private val pageLeft = ReaderPage(
        id = 102L,
        url = "https://example.com/double.jpg",
        preview = null,
        headers = null,
        chapterId = 1L,
        index = 1,
        source = TestContentSource,
        split = ReaderPageSplit.LEFT,
    )

    private val pageRight = ReaderPage(
        id = 103L,
        url = "https://example.com/double.jpg",
        preview = null,
        headers = null,
        chapterId = 1L,
        index = 2,
        source = TestContentSource,
        split = ReaderPageSplit.RIGHT,
    )

    private class FakeComposeReaderImagePipeline : ComposeReaderImagePipeline {
        var stateToReturn: ComposeReaderImageState? = null
        var trimmedBoundsToReturn: androidx.compose.ui.unit.IntRect? = null
        var reportedDimensions: Triple<ReaderPage, Int, Int>? = null

        override fun observe(page: ReaderPage, force: Boolean): Flow<ComposeReaderImageState> = flow {
            stateToReturn?.let { emit(it) }
        }

        override fun cachedState(pageKey: Long): ComposeReaderImageState? = stateToReturn

        override suspend fun getTrimmedBounds(uri: Uri): androidx.compose.ui.unit.IntRect? = trimmedBoundsToReturn

        override fun onImageDecoded(page: ReaderPage, width: Int, height: Int) {
            reportedDimensions = Triple(page, width, height)
        }
    }

    private class FakeRegionDecodeSource(
        override val metadata: ImageSourceMetadata = ImageSourceMetadata(
            size = IntSize(800, 32000),
            mimeType = "image/jpeg",
            isAnimated = false,
        ),
        override val geometry: ImageSourceGeometry = ImageSourceGeometry(
            encodedSize = IntSize(800, 32000),
        ),
    ) : RegionDecodeSource {
        override suspend fun openSession(): TileDecodeSession = mockk(relaxed = true)
    }

    private class FakeRegionDecoderFactory(
        val sourceToReturn: FakeRegionDecodeSource = FakeRegionDecodeSource(),
    ) : RegionDecoderFactory {
        var shouldFail = false
        var createdWithUri: Uri? = null

        override suspend fun create(
            uri: Uri,
            isAnimatedHint: Boolean?,
            geometryOverride: ImageSourceGeometry?,
        ): RegionDecodeSource {
            if (shouldFail) throw java.io.IOException("Decoder creation failed")
            createdWithUri = uri
            return sourceToReturn
        }
    }

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        val bitmap = mockk<android.graphics.Bitmap>(relaxed = true)
        every { bitmap.width } returns 800
        every { bitmap.height } returns 1200
        val result = mockk<SuccessResult>()
        every { result.image } returns bitmap.asImage()
        coEvery { imageLoader.execute(any()) } returns result
    }

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `toTileSplit converts ReaderPageSplit correctly`() {
        assertEquals(TileSplit.NONE, ReaderPageSplit.NONE.toTileSplit())
        assertEquals(TileSplit.LEFT, ReaderPageSplit.LEFT.toTileSplit())
        assertEquals(TileSplit.RIGHT, ReaderPageSplit.RIGHT.toTileSplit())
    }

    @Test
    fun `acquireAsset returns Tiled asset when planner plans Tiled`() = runTest(testDispatcher) {
        val uri = mockk<Uri>()
        every { uri.toString() } returns "file:///storage/webtoon_strip.jpg"

        val pipeline = FakeComposeReaderImagePipeline().apply {
            stateToReturn = ComposeReaderImageState.OriginalReady(uri)
        }

        val regionFactory = FakeRegionDecoderFactory()
        val mockTileManager = mockk<ReaderTileManager>(relaxed = true)
        val planner = DecodePlanner()

        val adapter = KototoroImagePipelineAdapter(
            context = context,
            composePipeline = pipeline,
            imageLoader = imageLoader,
            scope = this,
            ioDispatcher = testDispatcher,
            regionDecoderFactory = regionFactory,
            decodePlanner = planner,
            tileManager = mockTileManager,
            viewportSizeProvider = { IntSize(1080, 2400) },
            pageLookup = { if (it.value == page1.readerKey) page1 else null },
        )

        val pageId = PageId(page1.readerKey)
        val asset = adapter.acquireAsset(pageId)

        assertNotNull(asset)
        assertTrue(asset is ReaderImageAsset.Tiled)
        val tiled = asset as ReaderImageAsset.Tiled
        assertEquals(pageId, tiled.pageId)
        assertEquals(800, tiled.grid.pageSize.width)
        assertEquals(32000, tiled.grid.pageSize.height)
        assertSame(mockTileManager, tiled.tileStore)

        // Verifies overview requested
        verify { mockTileManager.requestOverview(tiled.grid, any()) }

        // Pipeline dimensions reported
        assertEquals(page1, pipeline.reportedDimensions?.first)
        assertEquals(800, pipeline.reportedDimensions?.second)
        assertEquals(32000, pipeline.reportedDimensions?.third)
    }

    @Test
    fun `split pages map split correctly to TileGrid`() = runTest(testDispatcher) {
        val uri = mockk<Uri>()
        every { uri.toString() } returns "file:///storage/double_spread.jpg"

        val pipeline = FakeComposeReaderImagePipeline().apply {
            stateToReturn = ComposeReaderImageState.OriginalReady(uri)
        }

        val regionFactory = FakeRegionDecoderFactory(
            FakeRegionDecodeSource(
                metadata = ImageSourceMetadata(size = IntSize(1600, 32000), mimeType = "image/jpeg"),
                geometry = ImageSourceGeometry(encodedSize = IntSize(1600, 32000)),
            ),
        )
        val mockTileManager = mockk<ReaderTileManager>(relaxed = true)

        val adapter = KototoroImagePipelineAdapter(
            context = context,
            composePipeline = pipeline,
            imageLoader = imageLoader,
            scope = this,
            ioDispatcher = testDispatcher,
            regionDecoderFactory = regionFactory,
            decodePlanner = DecodePlanner(),
            tileManager = mockTileManager,
            viewportSizeProvider = { IntSize(1080, 2400) },
            pageLookup = { id ->
                when (id.value) {
                    pageLeft.readerKey -> pageLeft
                    pageRight.readerKey -> pageRight
                    else -> null
                }
            },
        )

        val leftAsset = adapter.acquireAsset(PageId(pageLeft.readerKey)) as ReaderImageAsset.Tiled
        assertEquals(TileSplit.LEFT, leftAsset.grid.split)
        assertEquals(800, leftAsset.grid.pageSize.width)

        val rightAsset = adapter.acquireAsset(PageId(pageRight.readerKey)) as ReaderImageAsset.Tiled
        assertEquals(TileSplit.RIGHT, rightAsset.grid.split)
        assertEquals(800, rightAsset.grid.pageSize.width)
    }

    @Test
    fun `requestTiles forwards to tileManager`() = runTest(testDispatcher) {
        val uri = mockk<Uri>()
        every { uri.toString() } returns "file:///storage/strip.jpg"
        val pipeline = FakeComposeReaderImagePipeline().apply {
            stateToReturn = ComposeReaderImageState.OriginalReady(uri)
        }
        val mockTileManager = mockk<ReaderTileManager>(relaxed = true)
        val adapter = KototoroImagePipelineAdapter(
            context = context,
            composePipeline = pipeline,
            imageLoader = imageLoader,
            scope = this,
            ioDispatcher = testDispatcher,
            regionDecoderFactory = FakeRegionDecoderFactory(),
            decodePlanner = DecodePlanner(),
            tileManager = mockTileManager,
            viewportSizeProvider = { IntSize(1080, 2400) },
            pageLookup = { if (it.value == page1.readerKey) page1 else null },
        )

        val pageId = PageId(page1.readerKey)
        val asset = adapter.acquireAsset(pageId) as ReaderImageAsset.Tiled
        val visible = IntRect.fromLtwh(0, 500, 800, 1500)
        val lookahead = IntRect.fromLtwh(0, 0, 800, 3000)

        adapter.requestTiles(pageId, visible, lookahead)
        verify { mockTileManager.requestTiles(asset.grid, visible, lookahead) }
    }

    @Test
    fun `evictAsset releases page from tileManager`() = runTest(testDispatcher) {
        val uri = mockk<Uri>()
        every { uri.toString() } returns "file:///storage/strip.jpg"
        val pipeline = FakeComposeReaderImagePipeline().apply {
            stateToReturn = ComposeReaderImageState.OriginalReady(uri)
        }
        val mockTileManager = mockk<ReaderTileManager>(relaxed = true)

        val adapter = KototoroImagePipelineAdapter(
            context = context,
            composePipeline = pipeline,
            imageLoader = imageLoader,
            scope = this,
            ioDispatcher = testDispatcher,
            regionDecoderFactory = FakeRegionDecoderFactory(),
            decodePlanner = DecodePlanner(),
            tileManager = mockTileManager,
            viewportSizeProvider = { IntSize(1080, 2400) },
            pageLookup = { if (it.value == page1.readerKey) page1 else null },
        )

        val pageId = PageId(page1.readerKey)
        adapter.acquireAsset(pageId)
        assertNotNull(adapter.assets.value[pageId])

        // Update resource window with an empty set to trigger eviction
        adapter.updateResourceWindow(ReaderResourceWindow(emptyList()))

        verify { mockTileManager.releasePage(pageId) }
        assertNull(adapter.assets.value[pageId])
    }

    @Test
    fun `a page acquired under magnification keeps a fit-level base`() = runTest(testDispatcher) {
        // A page is usually acquired while the camera is already magnified (a turn during a zoom), and
        // sizing its base from that camera is what painted a page at fit scale from level zero: 43
        // tiles / 172MB per layer, CPU P99 12.1ms at 2x against 8ms for the same page as a bitmap.
        // The base is the *fit* level here and the camera's level lives in the target layer.
        val uri = mockk<Uri>()
        every { uri.toString() } returns "file:///storage/oversized.jpg"
        val pipeline = FakeComposeReaderImagePipeline().apply {
            stateToReturn = ComposeReaderImageState.OriginalReady(uri)
        }
        val regionFactory = FakeRegionDecoderFactory(
            FakeRegionDecodeSource(
                metadata = ImageSourceMetadata(size = IntSize(6000, 9000), mimeType = "image/jpeg"),
                geometry = ImageSourceGeometry(encodedSize = IntSize(6000, 9000)),
            ),
        )
        val mockTileManager = mockk<ReaderTileManager>(relaxed = true)
        val adapter = KototoroImagePipelineAdapter(
            context = context,
            composePipeline = pipeline,
            imageLoader = imageLoader,
            scope = this,
            ioDispatcher = testDispatcher,
            regionDecoderFactory = regionFactory,
            decodePlanner = DecodePlanner(),
            tileManager = mockTileManager,
            viewportSizeProvider = { IntSize(1280, 2772) },
            pageLookup = { if (it.value == page1.readerKey) page1 else null },
        )

        adapter.onCameraSettled(
            ReaderCameraSnapshot(
                scale = 4f,
                visibleBoundsInScene = FloatRect(0f, 0f, 1280f, 2772f),
            ),
        )

        val pageId = PageId(page1.readerKey)
        val asset = adapter.acquireAsset(pageId) as ReaderImageAsset.Tiled

        assertEquals(4, asset.base.sampleSize, "base must be the fit level, not the camera's")
        assertEquals(1, asset.target?.sampleSize, "the camera's own level belongs in the target")
        assertEquals(IntSize(6000, 9000), asset.target?.grid?.pageSize)
        // The lattice stays small even at the camera's level: enlarging tiles to about a viewport each
        // cut the painted count 4x but raised CPU P99 from 12.1ms to 29.8ms on the same fixture.
        assertEquals(1024, asset.target?.grid?.tileDimension?.width)

        // Back at fit the target is withdrawn; the base was already right.
        adapter.onCameraSettled(
            ReaderCameraSnapshot(
                scale = 1f,
                visibleBoundsInScene = FloatRect(0f, 0f, 1280f, 2772f),
            ),
        )
        val settled = adapter.assets.value[pageId] as ReaderImageAsset.Tiled
        assertEquals(4, settled.base.sampleSize)
        assertNull(settled.target)
    }

    @Test
    fun `fallback to standard single image when factory throws`() = runTest(testDispatcher) {
        val uri = mockk<Uri>()
        every { uri.toString() } returns "file:///storage/normal.jpg"
        val pipeline = FakeComposeReaderImagePipeline().apply {
            stateToReturn = ComposeReaderImageState.OriginalReady(uri)
        }
        val regionFactory = FakeRegionDecoderFactory().apply {
            shouldFail = true
        }
        val mockTileManager = mockk<ReaderTileManager>(relaxed = true)

        val adapter = KototoroImagePipelineAdapter(
            context = context,
            composePipeline = pipeline,
            imageLoader = imageLoader,
            scope = this,
            ioDispatcher = testDispatcher,
            regionDecoderFactory = regionFactory,
            decodePlanner = DecodePlanner(),
            tileManager = mockTileManager,
            viewportSizeProvider = { IntSize(1080, 2400) },
            pageLookup = { if (it.value == page1.readerKey) page1 else null },
        )

        val pageId = PageId(page1.readerKey)
        val asset = adapter.acquireAsset(pageId)

        assertTrue(asset is ReaderImageAsset.ComposeImage)
    }

    @Test
    fun `cropped 4800x6800 page passes constrained decode size to Coil and multi-page headroom respects working set`() =
        runTest(testDispatcher) {
            val uri = mockk<Uri>()
            every { uri.toString() } returns "file:///storage/cropped.png"
            val capturedRequests = mutableListOf<coil3.request.ImageRequest>()
            val mockLoader = mockk<ImageLoader>()
            coEvery { mockLoader.execute(any()) } coAnswers {
                val req = firstArg<coil3.request.ImageRequest>()
                capturedRequests += req
                val resolvedSize = req.sizeResolver.size()
                val outW = (resolvedSize.width as? coil3.size.Dimension.Pixels)?.px ?: 2400
                val outH = (resolvedSize.height as? coil3.size.Dimension.Pixels)?.px ?: 3400
                val bmp = mockk<android.graphics.Bitmap>(relaxed = true) {
                    every { width } returns outW
                    every { height } returns outH
                }
                val img = mockk<coil3.BitmapImage>(relaxed = true) {
                    every { width } returns outW
                    every { height } returns outH
                    every { bitmap } returns bmp
                }
                SuccessResult(
                    image = img,
                    request = req,
                    dataSource = coil3.decode.DataSource.DISK,
                )
            }

            val headroomPlanner = DecodePlanner(
                lodPolicy = ReaderLodPolicy(resolutionToleranceFraction = 0f),
                maxFullDecodePixels = 9_000_000L,
            )

            // 1) Cropped 4800x6800 page whose contentRect is 2400x3400 MUST NOT send an unconstrained request.
            val croppedPipeline = FakeComposeReaderImagePipeline().apply {
                stateToReturn = ComposeReaderImageState.OriginalReady(uri)
                trimmedBoundsToReturn = androidx.compose.ui.unit.IntRect(1200, 1700, 3600, 5100)
            }
            val croppedRegionFactory = FakeRegionDecoderFactory(
                FakeRegionDecodeSource(
                    metadata = ImageSourceMetadata(size = IntSize(4800, 6800), mimeType = "image/png"),
                    geometry = ImageSourceGeometry(encodedSize = IntSize(4800, 6800)),
                ),
            )
            val croppedAdapter = KototoroImagePipelineAdapter(
                context = context,
                composePipeline = croppedPipeline,
                imageLoader = mockLoader,
                scope = this,
                isCropEnabled = true,
                ioDispatcher = testDispatcher,
                regionDecoderFactory = croppedRegionFactory,
                decodePlanner = headroomPlanner,
                tileManager = mockk(relaxed = true),
                viewportSizeProvider = { IntSize(1080, 2520) },
                pageLookup = { if (it.value == page1.readerKey) page1 else null },
            )
            croppedAdapter.acquireAsset(PageId(page1.readerKey))
            assertEquals(1, capturedRequests.size)
            val croppedSize = capturedRequests[0].sizeResolver.size()
            assertEquals(
                coil3.size.Dimension.Pixels(1200),
                croppedSize.width,
                "Cropped 4800x6800 page must constrain Coil decode width to 1200 instead of unconstrained 4800",
            )
            assertEquals(
                coil3.size.Dimension.Pixels(1700),
                croppedSize.height,
            )

            // 2) Three uncropped 2400x3400 pages through the production adapter: pages 1 & 2 (65.28 MB)
            //    fit within the 64 MiB (67,108,864 B) working-set budget, while page 3 (~97.9 MB if full)
            //    stays SampledSingle (1200x1700) so total resident working set stays bounded.
            capturedRequests.clear()
            val multiPages = listOf(
                page1,
                page1.copy(id = 201L, index = 1),
                page1.copy(id = 202L, index = 2),
            )
            val multiPipeline = FakeComposeReaderImagePipeline().apply {
                stateToReturn = ComposeReaderImageState.OriginalReady(uri)
            }
            val multiRegionFactory = FakeRegionDecoderFactory(
                FakeRegionDecodeSource(
                    metadata = ImageSourceMetadata(size = IntSize(2400, 3400), mimeType = "image/png"),
                    geometry = ImageSourceGeometry(encodedSize = IntSize(2400, 3400)),
                ),
            )
            val multiAdapter = KototoroImagePipelineAdapter(
                context = context,
                composePipeline = multiPipeline,
                imageLoader = mockLoader,
                scope = this,
                ioDispatcher = testDispatcher,
                regionDecoderFactory = multiRegionFactory,
                decodePlanner = headroomPlanner,
                tileManager = mockk(relaxed = true),
                viewportSizeProvider = { IntSize(1080, 2520) },
                pageLookup = { id -> multiPages.firstOrNull { it.readerKey == id.value } },
            )
            for (p in multiPages) {
                multiAdapter.acquireAsset(PageId(p.readerKey))
            }
            assertEquals(3, capturedRequests.size)
            // Pages 1 & 2: full Single (unconstrained -> Dimension.Undefined, 65.28 MB <= 64 MiB)
            assertEquals(coil3.size.Dimension.Undefined, capturedRequests[0].sizeResolver.size().width)
            assertEquals(coil3.size.Dimension.Undefined, capturedRequests[1].sizeResolver.size().width)
            // Page 3: bounded SampledSingle (1200x1700) because 97.92 MB > 64 MiB working-set budget
            assertEquals(coil3.size.Dimension.Pixels(1200), capturedRequests[2].sizeResolver.size().width)
            assertEquals(coil3.size.Dimension.Pixels(1700), capturedRequests[2].sizeResolver.size().height)
        }

    @Test
    fun `concurrent decode reservations cap overlapping promotions, release on failure or cancel, and charge tiled ledger once`() =
        runTest(testDispatcher) {
            val uri = mockk<Uri>()
            every { uri.toString() } returns "file:///storage/concurrent.png"
            val headroomPlanner = DecodePlanner(
                lodPolicy = ReaderLodPolicy(resolutionToleranceFraction = 0f),
                maxFullDecodePixels = 9_000_000L,
            )

            // 1) Three overlapping 2400x3400 requests held in flight together: atomic reservation
            //    admits at most 2 full decodes (65.28 MB <= 64 MiB) and bounds the 3rd to 1200x1700.
            val capturedConcurrent = mutableListOf<coil3.request.ImageRequest>()
            val releaseGate = kotlinx.coroutines.CompletableDeferred<Unit>()
            val concurrentLoader = mockk<ImageLoader>()
            coEvery { concurrentLoader.execute(any()) } coAnswers {
                val req = firstArg<coil3.request.ImageRequest>()
                synchronized(capturedConcurrent) {
                    capturedConcurrent += req
                    if (capturedConcurrent.size == 3) releaseGate.complete(Unit)
                }
                releaseGate.await()
                val resolvedSize = req.sizeResolver.size()
                val outW = (resolvedSize.width as? coil3.size.Dimension.Pixels)?.px ?: 2400
                val outH = (resolvedSize.height as? coil3.size.Dimension.Pixels)?.px ?: 3400
                val bmp = mockk<android.graphics.Bitmap>(relaxed = true) {
                    every { width } returns outW
                    every { height } returns outH
                    every { allocationByteCount } returns (outW * outH * 4)
                }
                val img = mockk<coil3.BitmapImage>(relaxed = true) {
                    every { width } returns outW
                    every { height } returns outH
                    every { bitmap } returns bmp
                }
                SuccessResult(image = img, request = req, dataSource = coil3.decode.DataSource.DISK)
            }
            val multiPages = listOf(
                page1,
                page1.copy(id = 301L, index = 1),
                page1.copy(id = 302L, index = 2),
            )
            val pipeline = FakeComposeReaderImagePipeline().apply {
                stateToReturn = ComposeReaderImageState.OriginalReady(uri)
            }
            val regionFactory = FakeRegionDecoderFactory(
                FakeRegionDecodeSource(
                    metadata = ImageSourceMetadata(size = IntSize(2400, 3400), mimeType = "image/png"),
                    geometry = ImageSourceGeometry(encodedSize = IntSize(2400, 3400)),
                ),
            )
            val concurrentAdapter = KototoroImagePipelineAdapter(
                context = context,
                composePipeline = pipeline,
                imageLoader = concurrentLoader,
                scope = this,
                ioDispatcher = testDispatcher,
                regionDecoderFactory = regionFactory,
                decodePlanner = headroomPlanner,
                tileManager = mockk(relaxed = true),
                viewportSizeProvider = { IntSize(1080, 2520) },
                pageLookup = { id -> multiPages.firstOrNull { it.readerKey == id.value } },
            )
            coroutineScope {
                multiPages.map { p ->
                    async { concurrentAdapter.acquireAsset(PageId(p.readerKey)) }
                }.forEach { it.await() }
            }
            assertEquals(3, capturedConcurrent.size)
            val widths = capturedConcurrent.map { it.sizeResolver.size().width }
            assertEquals(
                2,
                widths.count { it == coil3.size.Dimension.Undefined },
                "At most 2 concurrent 2400x3400 pages may promote within 64 MiB, got $widths",
            )
            assertEquals(
                1,
                widths.count { it == coil3.size.Dimension.Pixels(1200) },
                "The 3rd overlapping 2400x3400 page must stay SampledSingle(1200x1700), got $widths",
            )

            // 2) Failed and cancelled jobs release their decode reservations so a retry promotes cleanly.
            val retryRequests = mutableListOf<coil3.request.ImageRequest>()
            var attempt = 0
            val cancelStarted = kotlinx.coroutines.CompletableDeferred<Unit>()
            val cancelHold = kotlinx.coroutines.CompletableDeferred<Unit>()
            val retryLoader = mockk<ImageLoader>()
            coEvery { retryLoader.execute(any()) } coAnswers {
                val req = firstArg<coil3.request.ImageRequest>()
                retryRequests += req
                val currentAttempt = ++attempt
                when (currentAttempt) {
                    1 -> coil3.request.ErrorResult(null, req, java.io.IOException("transient decode failure"))
                    2 -> {
                        cancelStarted.complete(Unit)
                        cancelHold.await()
                        error("unreachable")
                    }
                    else -> {
                        val bmp = mockk<android.graphics.Bitmap>(relaxed = true) {
                            every { width } returns 2400
                            every { height } returns 3400
                            every { allocationByteCount } returns (2400 * 3400 * 4)
                        }
                        val img = mockk<coil3.BitmapImage>(relaxed = true) {
                            every { width } returns 2400
                            every { height } returns 3400
                            every { bitmap } returns bmp
                        }
                        SuccessResult(image = img, request = req, dataSource = coil3.decode.DataSource.DISK)
                    }
                }
            }
            val retryPages = listOf(page1, page1.copy(id = 401L, index = 1))
            val retryAdapter = KototoroImagePipelineAdapter(
                context = context,
                composePipeline = pipeline,
                imageLoader = retryLoader,
                scope = this,
                ioDispatcher = testDispatcher,
                regionDecoderFactory = regionFactory,
                decodePlanner = headroomPlanner,
                tileManager = mockk(relaxed = true),
                viewportSizeProvider = { IntSize(1080, 2520) },
                pageLookup = { id -> retryPages.firstOrNull { it.readerKey == id.value } },
            )
            // Attempt 1 fails -> reservation must be released.
            assertNull(retryAdapter.acquireAsset(PageId(retryPages[0].readerKey)))
            // Attempt 2 starts and is cancelled via window eviction (evictAsset cancels the
            // adapter-owned inFlightLoads Deferred) -> reservation must be released cleanly.
            val cancelledJob = launch {
                runCatching { retryAdapter.retryAsset(PageId(retryPages[0].readerKey)) }
            }
            cancelStarted.await()
            retryAdapter.updateResourceWindow(ReaderResourceWindow(emptyList()))
            cancelledJob.join()
            // Restore resource window for retryPages (which triggers presentation acquisition for both)
            // and verify BOTH retried pages get full-decode headroom (no leaked reservation bytes!).
            retryAdapter.updateResourceWindow(
                ReaderResourceWindow(
                    retryPages.map { p ->
                        PrefetchRequest(
                            pageId = PageId(p.readerKey),
                            priority = PrefetchPriority.IMMEDIATE,
                            readiness = PrefetchReadiness.PRESENTATION_READY,
                        )
                    },
                ),
            )
            assertNotNull(retryAdapter.acquireAsset(PageId(retryPages[0].readerKey)))
            assertNotNull(retryAdapter.acquireAsset(PageId(retryPages[1].readerKey)))
            assertEquals(4, retryRequests.size)
            assertEquals(coil3.size.Dimension.Undefined, retryRequests[2].sizeResolver.size().width)
            assertEquals(coil3.size.Dimension.Undefined, retryRequests[3].sizeResolver.size().width)

            // 3) Mixed tiled + single working set: shared tile ledger is charged once.
            val sharedBudget = TileMemoryBudget(maxBytes = 128L * 1024L * 1024L)
            val realTileManager = ReaderTileManager(
                scope = this,
                decodeDispatcher = testDispatcher,
                budget = sharedBudget,
                sourceFactory = { null },
                costOf = { 0L },
            )
            // Simulate 40 MB of resident tiles in the shared ledger.
            val fakeTileKey = TileKey(pageId = PageId(999L), col = 0, row = 0, sampleSize = 1)
            sharedBudget.charge(fakeTileKey, costBytes = 40_000_000L, retention = TileRetention.VISIBLE)

            val mixedRequests = mutableListOf<coil3.request.ImageRequest>()
            val mixedLoader = mockk<ImageLoader>()
            coEvery { mixedLoader.execute(any()) } coAnswers {
                val req = firstArg<coil3.request.ImageRequest>()
                mixedRequests += req
                val resolvedSize = req.sizeResolver.size()
                val outW = (resolvedSize.width as? coil3.size.Dimension.Pixels)?.px ?: 2400
                val outH = (resolvedSize.height as? coil3.size.Dimension.Pixels)?.px ?: 3400
                val bmp = mockk<android.graphics.Bitmap>(relaxed = true) {
                    every { width } returns outW
                    every { height } returns outH
                    every { allocationByteCount } returns (outW * outH * 4)
                }
                val img = mockk<coil3.BitmapImage>(relaxed = true) {
                    every { width } returns outW
                    every { height } returns outH
                    every { bitmap } returns bmp
                }
                SuccessResult(image = img, request = req, dataSource = coil3.decode.DataSource.DISK)
            }
            val mixedAdapter = KototoroImagePipelineAdapter(
                context = context,
                composePipeline = pipeline,
                imageLoader = mixedLoader,
                scope = this,
                ioDispatcher = testDispatcher,
                regionDecoderFactory = regionFactory,
                decodePlanner = headroomPlanner,
                tileManager = realTileManager,
                viewportSizeProvider = { IntSize(1080, 2520) },
                pageLookup = { id -> multiPages.firstOrNull { it.readerKey == id.value } },
            )
            // With 40 MB resident in tiles, a 32.64 MB full single (72.64 MB > 64 MiB) must stay sampled (1200x1700).
            mixedAdapter.acquireAsset(PageId(multiPages[0].readerKey))
            assertEquals(coil3.size.Dimension.Pixels(1200), mixedRequests[0].sizeResolver.size().width)
            // Releasing the tiled page frees the shared ledger; the next page promotes to full Single!
            sharedBudget.release(fakeTileKey)
            mixedAdapter.acquireAsset(PageId(multiPages[1].readerKey))
            assertEquals(coil3.size.Dimension.Undefined, mixedRequests[1].sizeResolver.size().width)
        }

    @Test
    fun `promotion admission charges crop and split transient copies and budgets RGB_565 conservatively`() =
        runTest(testDispatcher) {
            val uri = mockk<Uri>()
            every { uri.toString() } returns "file:///storage/transient.png"
            val headroomPlanner = DecodePlanner(
                lodPolicy = ReaderLodPolicy(resolutionToleranceFraction = 0f),
                maxFullDecodePixels = 9_000_000L,
            )
            val regionFactory = FakeRegionDecoderFactory(
                FakeRegionDecodeSource(
                    metadata = ImageSourceMetadata(size = IntSize(2400, 3400), mimeType = "image/png"),
                    geometry = ImageSourceGeometry(encodedSize = IntSize(2400, 3400)),
                ),
            )

            fun mockCapturingLoader(out: MutableList<coil3.request.ImageRequest>): ImageLoader {
                val loader = mockk<ImageLoader>()
                coEvery { loader.execute(any()) } coAnswers {
                    val req = firstArg<coil3.request.ImageRequest>()
                    out += req
                    val resolvedSize = req.sizeResolver.size()
                    val outW = (resolvedSize.width as? coil3.size.Dimension.Pixels)?.px ?: 2400
                    val outH = (resolvedSize.height as? coil3.size.Dimension.Pixels)?.px ?: 3400
                    val bmp = mockk<android.graphics.Bitmap>(relaxed = true) {
                        every { width } returns outW
                        every { height } returns outH
                        every { allocationByteCount } returns (outW * outH * 4)
                    }
                    val img = mockk<coil3.BitmapImage>(relaxed = true) {
                        every { width } returns outW
                        every { height } returns outH
                        every { bitmap } returns bmp
                    }
                    SuccessResult(image = img, request = req, dataSource = coil3.decode.DataSource.DISK)
                }
                return loader
            }

            // 1) Cropped 2400x3400 (20px border -> 2360x3360) with 20 MB resident tiles:
            //    20 MB + 32.64 MB (input) + 31.72 MB (crop copy) = 84.36 MB > 64 MiB -> bounded 1180x1680.
            val cropBudget = TileMemoryBudget(maxBytes = 128L * 1024L * 1024L)
            val cropTileManager = ReaderTileManager(
                scope = this,
                decodeDispatcher = testDispatcher,
                budget = cropBudget,
                sourceFactory = { null },
                costOf = { 0L },
            )
            cropBudget.charge(
                TileKey(pageId = PageId(900L), col = 0, row = 0, sampleSize = 1),
                costBytes = 20_000_000L,
                retention = TileRetention.VISIBLE,
            )
            val cropRequests = mutableListOf<coil3.request.ImageRequest>()
            val cropPipeline = FakeComposeReaderImagePipeline().apply {
                stateToReturn = ComposeReaderImageState.OriginalReady(uri)
                trimmedBoundsToReturn = androidx.compose.ui.unit.IntRect(20, 20, 2380, 3380)
            }
            val cropAdapter = KototoroImagePipelineAdapter(
                context = context,
                composePipeline = cropPipeline,
                imageLoader = mockCapturingLoader(cropRequests),
                scope = this,
                isCropEnabled = true,
                ioDispatcher = testDispatcher,
                regionDecoderFactory = regionFactory,
                decodePlanner = headroomPlanner,
                tileManager = cropTileManager,
                viewportSizeProvider = { IntSize(1080, 2520) },
                pageLookup = { if (it.value == page1.readerKey) page1 else null },
            )
            cropAdapter.acquireAsset(PageId(page1.readerKey))
            assertEquals(1, cropRequests.size)
            assertEquals(
                coil3.size.Dimension.Pixels(1180),
                cropRequests[0].sizeResolver.size().width,
                "Cropped 2400x3400 with 20 MB resident must stay bounded (1180px) instead of promoting past 64 MiB",
            )
            assertEquals(coil3.size.Dimension.Pixels(1680), cropRequests[0].sizeResolver.size().height)

            // 2) Split 2400x3400 page with 20 MB resident tiles:
            //    20 MB + 32.64 MB (input) + 16.32 MB (split half copy) = 68.96 MB > 64 MiB -> bounded 1200x1700.
            val splitPage = page1.copy(split = org.skepsun.kototoro.reader.ui.pager.ReaderPageSplit.LEFT)
            val splitRequests = mutableListOf<coil3.request.ImageRequest>()
            val splitPipeline = FakeComposeReaderImagePipeline().apply {
                stateToReturn = ComposeReaderImageState.OriginalReady(uri)
            }
            val splitAdapter = KototoroImagePipelineAdapter(
                context = context,
                composePipeline = splitPipeline,
                imageLoader = mockCapturingLoader(splitRequests),
                scope = this,
                ioDispatcher = testDispatcher,
                regionDecoderFactory = regionFactory,
                decodePlanner = headroomPlanner,
                tileManager = cropTileManager,
                viewportSizeProvider = { IntSize(1080, 2520) },
                pageLookup = { if (it.value == splitPage.readerKey) splitPage else null },
            )
            splitAdapter.acquireAsset(PageId(splitPage.readerKey))
            assertEquals(1, splitRequests.size)
            assertEquals(
                coil3.size.Dimension.Pixels(1200),
                splitRequests[0].sizeResolver.size().width,
                "Split 2400x3400 with 20 MB resident must charge split output copy and stay bounded (1200px)",
            )

            // 3) Conservative RGB_565 admission: Coil disables hardware without guaranteeing 2 bpp,
            //    so 40 MB resident + 32.64 MB (at conservative 4 bpp) = 72.64 MB > 64 MiB -> bounded 1200x1700.
            val rgb565Budget = TileMemoryBudget(maxBytes = 128L * 1024L * 1024L)
            val rgb565TileManager = ReaderTileManager(
                scope = this,
                decodeDispatcher = testDispatcher,
                budget = rgb565Budget,
                sourceFactory = { null },
                costOf = { 0L },
            )
            rgb565Budget.charge(
                TileKey(pageId = PageId(901L), col = 0, row = 0, sampleSize = 1),
                costBytes = 40_000_000L,
                retention = TileRetention.VISIBLE,
            )
            val rgb565Requests = mutableListOf<coil3.request.ImageRequest>()
            val rgb565Adapter = KototoroImagePipelineAdapter(
                context = context,
                composePipeline = splitPipeline,
                imageLoader = mockCapturingLoader(rgb565Requests),
                scope = this,
                bitmapConfig = android.graphics.Bitmap.Config.RGB_565,
                ioDispatcher = testDispatcher,
                regionDecoderFactory = regionFactory,
                decodePlanner = headroomPlanner,
                tileManager = rgb565TileManager,
                viewportSizeProvider = { IntSize(1080, 2520) },
                pageLookup = { if (it.value == page1.readerKey) page1 else null },
            )
            rgb565Adapter.acquireAsset(PageId(page1.readerKey))
            assertEquals(1, rgb565Requests.size)
            assertEquals(
                coil3.size.Dimension.Pixels(1200),
                rgb565Requests[0].sizeResolver.size().width,
                "RGB_565 preference must still budget promotion conservatively at 4 bpp",
            )
        }
}
