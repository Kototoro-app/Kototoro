package org.skepsun.kototoro.reader.ui.compose

import android.net.Uri
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.util.progress.ProgressDeferred
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.reader.domain.PageLoader
import org.skepsun.kototoro.reader.domain.isPageIdentityDisplayValid
import org.skepsun.kototoro.reader.ui.pager.ReaderPage

class ComposeReaderImagePipelineIdentityTest {

    private fun fakeUri(scheme: String, value: String): Uri = mockk<Uri>(relaxed = true) {
        every { this@mockk.scheme } returns scheme
        every { this@mockk.toString() } returns value
    }

    private fun testPage(id: Long = 101L): ReaderPage {
        val source = mockk<ContentSource>(relaxed = true) {
            every { name } returns "LOCAL"
        }
        return ReaderPage(
            id = id,
            url = "file+zip:///tmp/fixture.cbz#001.png",
            preview = null,
            headers = null,
            chapterId = 1L,
            index = 0,
            source = source,
        )
    }

    @Test
    fun `each surviving subscriber receives the shared image`() = runTest {
        for (cancelNewer in listOf(false, true)) {
            val data = CompletableDeferred<PageLoader.PageUriIdentity>()
            val task = ProgressDeferred(data, MutableStateFlow(0f))
            val loader = mockk<PageLoader>(relaxed = true) {
                every { loadPageIdentityAsync(any(), false, any()) } returns task
            }
            val pipeline = DefaultComposeReaderImagePipeline(loader, mockk(relaxed = true), mockk(relaxed = true))
            val page = testPage()
            fun subscribe() = async { pipeline.observe(page).first { it is ComposeReaderImageState.OriginalReady } }
            val menu = subscribe()
            testScheduler.runCurrent()
            val reader = subscribe()
            testScheduler.runCurrent()
            if (cancelNewer) reader.cancelAndJoin()
            val source = fakeUri("file+zip", page.url)
            data.complete(PageLoader.PageUriIdentity(source, source, false))
            assertEquals(ComposeReaderImageState.OriginalReady(source), menu.await())
            if (!cancelNewer) assertEquals(menu.await(), reader.await())
            assertEquals(source, pipeline.cachedDisplay(page.readerKey))
            testScheduler.runCurrent()
            verify(exactly = 2) { loader.releasePageIdentityTask(any(), task) }
        }
    }

    @Test
    fun `failure from a replaced task delivers the current successful result`() = runTest {
        val older = CompletableDeferred<PageLoader.PageUriIdentity>()
        val newer = CompletableDeferred<PageLoader.PageUriIdentity>()
        val loader = mockk<PageLoader>(relaxed = true) {
            every { loadPageIdentityAsync(any(), any(), any()) } returnsMany listOf(
                ProgressDeferred(older, MutableStateFlow(0f)), ProgressDeferred(newer, MutableStateFlow(0f)),
            )
        }
        val pipeline = DefaultComposeReaderImagePipeline(loader, mockk(relaxed = true), mockk(relaxed = true))
        val page = testPage()
        fun subscribe() = async {
            pipeline.observe(page).first { it is ComposeReaderImageState.OriginalReady || it is ComposeReaderImageState.Failed }
        }
        val first = subscribe()
        testScheduler.runCurrent()
        val second = subscribe()
        testScheduler.runCurrent()
        val source = fakeUri("file+zip", page.url)
        newer.complete(PageLoader.PageUriIdentity(source, source, false))
        assertEquals(ComposeReaderImageState.OriginalReady(source), second.await())
        older.completeExceptionally(IllegalStateException("old request failed"))
        assertEquals(second.await(), first.await())
        assertEquals(source, pipeline.cachedDisplay(page.readerKey))
    }

    @Test
    fun `super resolution preserves distinct pre-enhancement original URI and toggles cleanly back off without force reload`() =
        runTest {
            val sourceUri = fakeUri("file+zip", "file+zip:///tmp/fixture.cbz#001.png")
            val enhancedUri = fakeUri("file+zip", "file+zip:///tmp/sr_cache/001_2x.png")
            val page = testPage()
            var srEnabled = false

            val pageLoader = mockk<PageLoader>(relaxed = true) {
                every { loadPageIdentityAsync(any(), any(), any()) } answers {
                    val identity = if (srEnabled) {
                        PageLoader.PageUriIdentity(
                            sourceUri = sourceUri,
                            displayUri = enhancedUri,
                            isSuperResolution = true,
                        )
                    } else {
                        PageLoader.PageUriIdentity(
                            sourceUri = sourceUri,
                            displayUri = sourceUri,
                            isSuperResolution = false,
                        )
                    }
                    ProgressDeferred(CompletableDeferred(identity), MutableStateFlow(1f))
                }
            }
            val pipeline = DefaultComposeReaderImagePipeline(
                pageLoader = pageLoader,
                settings = mockk<AppSettings>(relaxed = true),
                enhancer = mockk<ComposeSuperResolutionEnhancer>(relaxed = true),
            )
            val rev0 = pipeline.cacheRevision.value

            // 1. Before enhancement: Original and Display both point to sourceUri.
            val before = pipeline.observe(page, force = false).first { it is ComposeReaderImageState.OriginalReady }
            assertEquals(sourceUri, (before as ComposeReaderImageState.OriginalReady).original)
            assertEquals(sourceUri, pipeline.cachedOriginalUri(page.readerKey))
            assertEquals(sourceUri, pipeline.cachedDisplay(page.readerKey))
            assertTrue(pipeline.cacheRevision.value > rev0)

            // 2. Enable SR on the same page without force=true (no network re-download).
            srEnabled = true
            pipeline.invalidateDisplayState(page.readerKey)
            val enhanced = pipeline.observe(page, force = false).first { it is ComposeReaderImageState.EnhancedReady }
            assertTrue(enhanced is ComposeReaderImageState.EnhancedReady)
            enhanced as ComposeReaderImageState.EnhancedReady
            assertEquals(sourceUri, enhanced.original)
            assertEquals(enhancedUri, enhanced.enhanced)
            assertEquals(sourceUri, pipeline.cachedOriginalUri(page.readerKey))
            assertEquals(enhancedUri, pipeline.cachedDisplay(page.readerKey))
            assertTrue(pipeline.isSpreadEnhanced(page.readerKey, null))
            assertFalse(pipeline.isSpreadEnhanced(page.readerKey + 1, null))
            assertFalse(pipeline.isSpreadEnhanced(page.readerKey, page.readerKey + 1))

            // 3. Toggle SR back OFF on the same page: display reverts to sourceUri while original never changed.
            srEnabled = false
            pipeline.invalidateDisplayState(page.readerKey)
            assertFalse(pipeline.isSpreadEnhanced(page.readerKey, null))
            val afterOff = pipeline.observe(page, force = false).first { it is ComposeReaderImageState.OriginalReady }
            assertFalse(pipeline.isSpreadEnhanced(page.readerKey, null))
            assertEquals(sourceUri, (afterOff as ComposeReaderImageState.OriginalReady).original)
            assertEquals(sourceUri, pipeline.cachedOriginalUri(page.readerKey))
            assertEquals(sourceUri, pipeline.cachedDisplay(page.readerKey))

            // Confirm no stage forced skipCache=true.
            verify(exactly = 0) { pageLoader.loadPageIdentityAsync(any(), true, any()) }
            verify(exactly = 3) { pageLoader.loadPageIdentityAsync(any(), false, any()) }
        }

    @Test
    fun `super resolution indicator requires both pages and clears during a failed retry`() = runTest {
        val first = testPage()
        val second = first.copy(id = 102L, index = 1)
        val source = fakeUri("file+zip", first.url)
        val output = fakeUri("file+zip", "file+zip:///tmp/sr_cache/001_2x.png")
        val ready = PageLoader.PageUriIdentity(source, output, true)
        val retry = CompletableDeferred<PageLoader.PageUriIdentity>()
        val loader = mockk<PageLoader>(relaxed = true) {
            every { loadPageIdentityAsync(any(), any(), any()) } returnsMany listOf(
                ProgressDeferred(CompletableDeferred(ready), MutableStateFlow(1f)),
                ProgressDeferred(CompletableDeferred(ready), MutableStateFlow(1f)),
                ProgressDeferred(retry, MutableStateFlow(0f)),
            )
        }
        val pipeline = DefaultComposeReaderImagePipeline(loader, mockk(relaxed = true), mockk(relaxed = true))
        pipeline.observe(first).last()
        pipeline.observe(second).last()
        assertTrue(pipeline.isSpreadEnhanced(first.readerKey, second.readerKey))
        val result = async { pipeline.observe(second, force = true).last() }
        testScheduler.runCurrent()
        assertFalse(pipeline.isSpreadEnhanced(first.readerKey, second.readerKey))
        retry.completeExceptionally(IllegalStateException("retry failed"))
        assertTrue(result.await() is ComposeReaderImageState.Failed)
        assertFalse(pipeline.isSpreadEnhanced(first.readerKey, second.readerKey))
        assertTrue(pipeline.isSpreadEnhanced(first.readerKey, null))
    }

    @Test
    fun `concurrent loads completing newer-then-older never overwrite active caches with superseded result`() =
        runTest {
            val sourceUri = fakeUri("file+zip", "file+zip:///tmp/fixture.cbz#003.png")
            val srUri = fakeUri("file+zip", "file+zip:///tmp/sr_cache/003_2x.png")
            val page = testPage(id = 103L)

            val olderDeferred = CompletableDeferred<PageLoader.PageUriIdentity>()
            val newerDeferred = CompletableDeferred<PageLoader.PageUriIdentity>()
            var callIndex = 0
            val pageLoader = mockk<PageLoader>(relaxed = true) {
                every { loadPageIdentityAsync(any(), any(), any()) } answers {
                    val d = if (callIndex++ == 0) olderDeferred else newerDeferred
                    ProgressDeferred(d, MutableStateFlow(0.5f))
                }
            }
            val pipeline = DefaultComposeReaderImagePipeline(
                pageLoader = pageLoader,
                settings = mockk<AppSettings>(relaxed = true),
                enhancer = mockk<ComposeSuperResolutionEnhancer>(relaxed = true),
            )

            // Launch older (SR ON) load, then supersede with newer (SR OFF) load before older completes.
            val olderJob = async {
                pipeline.observe(page, force = false).first {
                    it is ComposeReaderImageState.OriginalReady || it is ComposeReaderImageState.EnhancedReady
                }
            }
            testScheduler.runCurrent()

            pipeline.invalidateDisplayState(page.readerKey)
            val newerJob = async {
                pipeline.observe(page, force = false).first {
                    it is ComposeReaderImageState.OriginalReady || it is ComposeReaderImageState.EnhancedReady
                }
            }
            testScheduler.runCurrent()

            // Complete NEWER (SR OFF) first, then complete OLDER (SR ON) afterward.
            newerDeferred.complete(
                PageLoader.PageUriIdentity(sourceUri = sourceUri, displayUri = sourceUri, isSuperResolution = false),
            )
            val newerState = newerJob.await()
            assertTrue(newerState is ComposeReaderImageState.OriginalReady)
            assertEquals(sourceUri, pipeline.cachedOriginalUri(page.readerKey))
            assertEquals(sourceUri, pipeline.cachedDisplay(page.readerKey))

            olderDeferred.complete(
                PageLoader.PageUriIdentity(sourceUri = sourceUri, displayUri = srUri, isSuperResolution = true),
            )
            olderJob.await()

            // Active caches must still reflect the NEWER (SR OFF) setting, never overwritten by stale SR ON!
            assertEquals(sourceUri, pipeline.cachedOriginalUri(page.readerKey))
            assertEquals(sourceUri, pipeline.cachedDisplay(page.readerKey))
            assertTrue(pipeline.cachedState(page.readerKey) is ComposeReaderImageState.OriginalReady)
            verify(exactly = 2) { pageLoader.loadPageIdentityAsync(any(), false, any()) }
        }

    @Test
    fun `concurrent loads completing older-then-newer settle on latest signature while preserving original source`() =
        runTest {
            val sourceUri = fakeUri("file+zip", "file+zip:///tmp/fixture.cbz#004.png")
            val srUri = fakeUri("file+zip", "file+zip:///tmp/sr_cache/004_2x.png")
            val page = testPage(id = 104L)

            val olderDeferred = CompletableDeferred<PageLoader.PageUriIdentity>()
            val newerDeferred = CompletableDeferred<PageLoader.PageUriIdentity>()
            val olderTask = ProgressDeferred(olderDeferred, MutableStateFlow(0.5f))
            val newerTask = ProgressDeferred(newerDeferred, MutableStateFlow(0.5f))
            var callIndex = 0
            val pageLoader = mockk<PageLoader>(relaxed = true) {
                every { loadPageIdentityAsync(any(), any(), any()) } answers {
                    if (callIndex++ == 0) olderTask else newerTask
                }
            }
            val pipeline = DefaultComposeReaderImagePipeline(
                pageLoader = pageLoader,
                settings = mockk<AppSettings>(relaxed = true),
                enhancer = mockk<ComposeSuperResolutionEnhancer>(relaxed = true),
            )

            val olderJob = async {
                pipeline.observe(page, force = false).first {
                    it is ComposeReaderImageState.OriginalReady || it is ComposeReaderImageState.EnhancedReady
                }
            }
            testScheduler.runCurrent()

            pipeline.invalidateDisplayState(page.readerKey)
            val newerJob = async {
                pipeline.observe(page, force = false).first {
                    it is ComposeReaderImageState.OriginalReady || it is ComposeReaderImageState.EnhancedReady
                }
            }
            testScheduler.runCurrent()

            // Complete OLDER (SR OFF) first while newer (SR ON) is already registered, then complete NEWER.
            olderDeferred.complete(
                PageLoader.PageUriIdentity(sourceUri = sourceUri, displayUri = sourceUri, isSuperResolution = false),
            )
            testScheduler.runCurrent()
            newerDeferred.complete(
                PageLoader.PageUriIdentity(sourceUri = sourceUri, displayUri = srUri, isSuperResolution = true),
            )
            val newerState = newerJob.await()
            assertEquals(newerState, olderJob.await())

            assertTrue(newerState is ComposeReaderImageState.EnhancedReady)
            newerState as ComposeReaderImageState.EnhancedReady
            assertEquals(sourceUri, newerState.original)
            assertEquals(srUri, newerState.enhanced)
            assertEquals(sourceUri, pipeline.cachedOriginalUri(page.readerKey))
            assertEquals(srUri, pipeline.cachedDisplay(page.readerKey))
            verify(exactly = 3) { pageLoader.loadPageIdentityAsync(any(), false, any()) }
        }

    @Test
    fun `translated non-SR display preserves translation rendering while keeping original source URI`() = runTest {
        val sourceUri = fakeUri("file+zip", "file+zip:///tmp/fixture.cbz#002.png")
        val translatedUri = fakeUri("content", "content://kototoro/translated/002.png")
        val page = testPage(id = 102L)

        val pageLoader = mockk<PageLoader>(relaxed = true) {
            every { loadPageIdentityAsync(any(), any(), any()) } returns ProgressDeferred(
                CompletableDeferred(
                    PageLoader.PageUriIdentity(
                        sourceUri = sourceUri,
                        displayUri = translatedUri,
                        isSuperResolution = false,
                    ),
                ),
                MutableStateFlow(1f),
            )
        }
        val pipeline = DefaultComposeReaderImagePipeline(
            pageLoader = pageLoader,
            settings = mockk<AppSettings>(relaxed = true),
            enhancer = mockk<ComposeSuperResolutionEnhancer>(relaxed = true),
        )

        val state = pipeline.observe(page, force = false).first { it is ComposeReaderImageState.OriginalReady }
        assertEquals(translatedUri, (state as ComposeReaderImageState.OriginalReady).original)
        assertEquals(sourceUri, pipeline.cachedOriginalUri(page.readerKey))
        assertEquals(translatedUri, pipeline.cachedDisplay(page.readerKey))
    }

    @Test
    fun `enhanced ready decoded size triggers wide-page detection through onImageDecoded`() = runTest {
        val sourceUri = fakeUri("file+zip", "file+zip:///tmp/fixture.cbz#spread.png")
        val enhancedUri = fakeUri("file+zip", "file+zip:///tmp/sr_cache/spread_2x.png")
        val page = testPage(id = 105L)
        val wideEvents = MutableSharedFlow<Long>(replay = 4)
        val pageLoader = mockk<PageLoader>(relaxed = true) {
            every { widePageDetectedEvent } returns wideEvents
            every { loadPageIdentityAsync(any(), any(), any()) } returns ProgressDeferred(
                CompletableDeferred(
                    PageLoader.PageUriIdentity(
                        sourceUri = sourceUri,
                        displayUri = enhancedUri,
                        isSuperResolution = true,
                    ),
                ),
                MutableStateFlow(1f),
            )
        }
        val pipeline = DefaultComposeReaderImagePipeline(
            pageLoader = pageLoader,
            settings = mockk<AppSettings>(relaxed = true),
            enhancer = mockk<ComposeSuperResolutionEnhancer>(relaxed = true),
        )

        val state = pipeline.observe(page, force = false).first { it is ComposeReaderImageState.EnhancedReady }
        assertTrue(state is ComposeReaderImageState.EnhancedReady)

        // Portrait page must not emit a wide-page event.
        dispatchResolvedPageImageSize(pipeline, page, width = 1200, height = 1800) { _, _ -> }
        assertTrue(wideEvents.replayCache.isEmpty())

        // Wide spread must emit widePageDetectedEvent and still forward dimensions to the renderer.
        var forwarded: Pair<Int, Int>? = null
        dispatchResolvedPageImageSize(pipeline, page, width = 3200, height = 2000) { w, h ->
            forwarded = w to h
        }
        assertEquals(3200 to 2000, forwarded)
        assertEquals(listOf(page.id), wideEvents.replayCache)
    }

    @Test
    fun `page identity reuse validates displayUri only so evicting sourceUri does not redo SR`() {
        val evictedSource = fakeUri("file", "file:///tmp/cache/original.png")
        val cachedEnhanced = fakeUri("file", "file:///tmp/sr_cache/enhanced.png")
        val identity = PageLoader.PageUriIdentity(
            sourceUri = evictedSource,
            displayUri = cachedEnhanced,
            isSuperResolution = true,
        )

        assertTrue(isPageIdentityDisplayValid(identity) { uri -> uri === cachedEnhanced })
        assertFalse(isPageIdentityDisplayValid(identity) { uri -> uri === evictedSource })
    }

    @Test
    fun `resolveAvailableOriginalUri returns null when original file was evicted`() {
        val fileUri = fakeUri("file", "file:///tmp/cache/original.png")
        every { fileUri.path } returns "/tmp/cache/original.png"
        val zipUri = fakeUri("file+zip", "file+zip:///tmp/fixture.cbz#001.png")

        assertNull(resolveAvailableOriginalUri(fileUri, fileExists = { false }))
        assertEquals(fileUri, resolveAvailableOriginalUri(fileUri, fileExists = { true }))
        assertEquals(zipUri, resolveAvailableOriginalUri(zipUri, fileExists = { false }))
    }

    @Test
    fun supersededObserverWaitsForReplacementWhenAnOlderImageIsCached() = runTest {
        val page = testPage(id = 42L)
        val seed = fakeUri("file+zip", "file+zip:///book#seed")
        val replacement = fakeUri("file+zip", "file+zip:///book#replacement")
        val a = CompletableDeferred<PageLoader.PageUriIdentity>()
        val b = CompletableDeferred<PageLoader.PageUriIdentity>()
        val previous = CompletableDeferred(PageLoader.PageUriIdentity(seed, seed, false))
        val loader = mockk<PageLoader>(relaxed = true) {
            val taskB = ProgressDeferred(b, MutableStateFlow(0f))
            every { loadPageIdentityAsync(any(), any(), any()) } returnsMany listOf(
                ProgressDeferred(previous, MutableStateFlow(0f)),
                ProgressDeferred(a, MutableStateFlow(0f)),
                taskB,
                taskB,
            )
        }
        val pipeline = DefaultComposeReaderImagePipeline(loader, mockk(relaxed = true), mockk(relaxed = true))
        pipeline.observe(page).last()
        val viewerA = async { pipeline.observe(page, force = true).last() }
        testScheduler.runCurrent()
        val viewerB = async { pipeline.observe(page, force = true).last() }
        testScheduler.runCurrent()
        a.cancel()
        testScheduler.runCurrent()
        b.complete(PageLoader.PageUriIdentity(replacement, replacement, false))
        assertEquals(ComposeReaderImageState.OriginalReady(replacement), viewerB.await())
        assertEquals(viewerB.await(), viewerA.await())
    }

    @Test
    fun `paged and webtoon renderer bindings forward decoded dimensions for enhanced wide spreads`() = runTest {
        val sourceUri = fakeUri("file+zip", "file+zip:///tmp/fixture.cbz#spread.png")
        val enhancedUri = fakeUri("file+zip", "file+zip:///tmp/sr_cache/spread_2x.png")
        val enhancedState = ComposeReaderImageState.EnhancedReady(
            original = sourceUri,
            enhanced = enhancedUri,
        )

        // 1. Paged renderer binding
        val pagedWideEvents = MutableSharedFlow<Long>(replay = 4)
        val pagedPipeline = DefaultComposeReaderImagePipeline(
            pageLoader = mockk<PageLoader>(relaxed = true) { every { widePageDetectedEvent } returns pagedWideEvents },
            settings = mockk(relaxed = true),
            enhancer = mockk(relaxed = true),
        )
        val pagedPage = testPage(id = 201L)
        var pagedForwarded: Pair<Int, Int>? = null
        val pagedBinding = checkNotNull(
            resolvePagedReadyRenderBinding(enhancedState, pagedPipeline, pagedPage) { w, h ->
                pagedForwarded = w to h
            },
        )
        assertEquals(enhancedUri, pagedBinding.uri)
        pagedBinding.onImageSizeResolved(3200, 2000)
        assertEquals(3200 to 2000, pagedForwarded)
        assertEquals(listOf(pagedPage.id), pagedWideEvents.replayCache)

        // 2. Webtoon subsampling and Coil renderer bindings
        for ((index, canUseSubsampling) in listOf(true, false).withIndex()) {
            val webtoonWideEvents = MutableSharedFlow<Long>(replay = 4)
            val webtoonPipeline = DefaultComposeReaderImagePipeline(
                pageLoader = mockk<PageLoader>(relaxed = true) { every { widePageDetectedEvent } returns webtoonWideEvents },
                settings = mockk(relaxed = true),
                enhancer = mockk(relaxed = true),
            )
            val webtoonPage = testPage(id = 202L + index)
            var webtoonForwarded: Pair<Int, Int>? = null
            val webtoonBinding = checkNotNull(
                resolveWebtoonReadyRenderBinding(
                    state = enhancedState,
                    canUseSubsampling = canUseSubsampling,
                    imagePipeline = webtoonPipeline,
                    page = webtoonPage,
                ) { w, h ->
                    webtoonForwarded = w to h
                },
            )
            assertEquals(enhancedUri, webtoonBinding.uri)
            assertEquals(canUseSubsampling, webtoonBinding.useSubsampling)
            webtoonBinding.onImageSizeResolved(3200, 2000)
            assertEquals(3200 to 2000, webtoonForwarded)
            assertEquals(listOf(webtoonPage.id), webtoonWideEvents.replayCache)
        }
    }

    @Test
    fun `resolveAvailableOriginalUri updates cachedOriginalUri when backing file is evicted after load`() = runTest {
        val tempFile = java.io.File.createTempFile("kototoro-orig-", ".png").apply {
            writeBytes(byteArrayOf(1, 2, 3, 4))
            deleteOnExit()
        }
        val sourceUri = fakeUri("file", "file://${tempFile.absolutePath}")
        every { sourceUri.path } returns tempFile.absolutePath
        val enhancedUri = fakeUri("file+zip", "file+zip:///tmp/sr_cache/001_2x.png")
        val page = testPage(id = 301L)
        val loader = mockk<PageLoader>(relaxed = true) {
            every { loadPageIdentityAsync(any(), any(), any()) } returns ProgressDeferred(
                CompletableDeferred(
                    PageLoader.PageUriIdentity(
                        sourceUri = sourceUri,
                        displayUri = enhancedUri,
                        isSuperResolution = true,
                    ),
                ),
                MutableStateFlow(1f),
            )
        }
        val pipeline = DefaultComposeReaderImagePipeline(loader, mockk(relaxed = true), mockk(relaxed = true))
        try {
            pipeline.observe(page, force = false).last()
            assertEquals(sourceUri, pipeline.cachedOriginalUri(page.readerKey))
            assertEquals(enhancedUri, pipeline.cachedDisplayUri(page.readerKey))

            val revBefore = pipeline.cacheRevision.value
            assertTrue(tempFile.delete())

            // Async I/O verification catches eviction, clears cachedOriginalUri, keeps displayUri.
            assertNull(pipeline.resolveAvailableOriginalUri(page.readerKey))
            assertNull(pipeline.cachedOriginalUri(page.readerKey))
            assertEquals(enhancedUri, pipeline.cachedDisplayUri(page.readerKey))
            assertTrue(pipeline.cacheRevision.value > revBefore)
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun `appearance preview refresh handles EnhancedReady without NoSuchElementException`() = runTest {
        val sourceUri = fakeUri("file+zip", "file+zip:///tmp/fixture.cbz#010.png")
        val enhancedUri = fakeUri("file+zip", "file+zip:///tmp/sr_cache/010_2x.png")
        val page = testPage(id = 401L)
        val loader = mockk<PageLoader>(relaxed = true) {
            every { loadPageIdentityAsync(any(), true, any()) } returns ProgressDeferred(
                CompletableDeferred(
                    PageLoader.PageUriIdentity(
                        sourceUri = sourceUri,
                        displayUri = enhancedUri,
                        isSuperResolution = true,
                    ),
                ),
                MutableStateFlow(1f),
            )
        }
        val pipeline = DefaultComposeReaderImagePipeline(loader, mockk(relaxed = true), mockk(relaxed = true))

        val result = awaitAppearancePreviewImageState(pipeline.observe(page, force = true))
        assertTrue(result is ComposeReaderImageState.EnhancedReady)

        val initial = ComposeReaderOptionsState(
            appearancePreviewOriginalUri = enhancedUri.toString(),
            appearancePreviewProcessedUri = enhancedUri.toString(),
            appearancePreviewLoading = true,
        )
        // Without a verified source, EnhancedReady.original must not stand in for Original.
        val unverified = initial.applyAppearancePreviewImageState(result)
        assertNull(unverified.appearancePreviewOriginalUri)
        assertEquals(enhancedUri.toString(), unverified.appearancePreviewProcessedUri)
        assertFalse(unverified.appearancePreviewLoading)

        val verified = initial.applyAppearancePreviewImageState(
            result = result,
            verifiedOriginalUri = sourceUri.toString(),
            cachedDisplayUri = enhancedUri.toString(),
        )
        assertEquals(sourceUri.toString(), verified.appearancePreviewOriginalUri)
        assertEquals(enhancedUri.toString(), verified.appearancePreviewProcessedUri)
        assertFalse(verified.appearancePreviewLoading)
    }

    @Test
    fun `appearance preview refresh handles OriginalReady, Failed, and empty stream gracefully`() = runTest {
        val origUri = fakeUri("file+zip", "file+zip:///tmp/fixture.cbz#011.png")
        val existingUri = "file+zip:///tmp/fixture.cbz#existing.png"

        val fromOriginal = ComposeReaderOptionsState(appearancePreviewLoading = true)
            .applyAppearancePreviewImageState(ComposeReaderImageState.OriginalReady(origUri))
        assertEquals(origUri.toString(), fromOriginal.appearancePreviewOriginalUri)
        assertEquals(origUri.toString(), fromOriginal.appearancePreviewProcessedUri)
        assertFalse(fromOriginal.appearancePreviewLoading)

        val fromFailed = ComposeReaderOptionsState(
            appearancePreviewOriginalUri = existingUri,
            appearancePreviewProcessedUri = existingUri,
            appearancePreviewLoading = true,
        ).applyAppearancePreviewImageState(
            ComposeReaderImageState.Failed(original = null, cause = IllegalStateException("boom")),
        )
        // A failed load with no verified source clears the stale cells instead of posing as the page.
        assertNull(fromFailed.appearancePreviewOriginalUri)
        assertNull(fromFailed.appearancePreviewProcessedUri)
        assertFalse(fromFailed.appearancePreviewLoading)

        val emptyResult = awaitAppearancePreviewImageState(emptyFlow())
        assertNull(emptyResult)
        val fromEmpty = ComposeReaderOptionsState(
            appearancePreviewOriginalUri = existingUri,
            appearancePreviewProcessedUri = existingUri,
            appearancePreviewLoading = true,
        ).applyAppearancePreviewImageState(emptyResult)
        assertEquals(existingUri, fromEmpty.appearancePreviewOriginalUri)
        assertEquals(existingUri, fromEmpty.appearancePreviewProcessedUri)
        assertFalse(fromEmpty.appearancePreviewLoading)
    }

    @Test
    fun `external task cancellation retries when loaderScope is still active`() = runTest {
        val page = testPage(id = 402L)
        val sourceUri = fakeUri("file+zip", "file+zip:///tmp/fixture.cbz#012.png")
        val cancelledDeferred = CompletableDeferred<PageLoader.PageUriIdentity>()
        val retryDeferred = CompletableDeferred<PageLoader.PageUriIdentity>()
        val activeScope = CoroutineScope(SupervisorJob())
        val loader = mockk<PageLoader>(relaxed = true) {
            every { loaderScope } returns activeScope
            every { loadPageIdentityAsync(any(), any(), any()) } returnsMany listOf(
                ProgressDeferred(cancelledDeferred, MutableStateFlow(0f)),
                ProgressDeferred(retryDeferred, MutableStateFlow(0f)),
            )
        }
        val pipeline = DefaultComposeReaderImagePipeline(loader, mockk(relaxed = true), mockk(relaxed = true))
        try {
            val observer = async {
                pipeline.observe(page, force = false).first {
                    it is ComposeReaderImageState.OriginalReady || it is ComposeReaderImageState.Failed
                }
            }
            testScheduler.runCurrent()

            cancelledDeferred.cancel()
            testScheduler.runCurrent()
            assertFalse(observer.isCompleted)

            retryDeferred.complete(PageLoader.PageUriIdentity(sourceUri, sourceUri, isSuperResolution = false))
            assertEquals(ComposeReaderImageState.OriginalReady(sourceUri), observer.await())
            verify(exactly = 2) { loader.loadPageIdentityAsync(any(), false, any()) }
        } finally {
            activeScope.cancel()
        }
    }

    @Test
    fun `external task cancellation rethrows CancellationException when loaderScope is inactive`() = runTest {
        val page = testPage(id = 403L)
        val cancelledDeferred = CompletableDeferred<PageLoader.PageUriIdentity>()
        val deadScope = CoroutineScope(SupervisorJob()).apply { cancel() }
        val loader = mockk<PageLoader>(relaxed = true) {
            every { loaderScope } returns deadScope
            every { loadPageIdentityAsync(any(), any(), any()) } returns ProgressDeferred(
                cancelledDeferred,
                MutableStateFlow(0f),
            )
        }
        val pipeline = DefaultComposeReaderImagePipeline(loader, mockk(relaxed = true), mockk(relaxed = true))
        cancelledDeferred.cancel()

        val thrown = runCatching { pipeline.observe(page, force = false).last() }.exceptionOrNull()
        assertTrue(thrown is CancellationException)
    }

    @Test
    fun `metadata cache retries probe when the initial in-flight caller is cancelled`() = runTest {
        val cache = ReaderImageMetadataCache()
        val firstProbeStarted = CompletableDeferred<Unit>()
        val firstProbeGate = CompletableDeferred<Boolean>()
        var probeCalls = 0

        val firstCaller = async {
            cache.isAnimated("file:///tmp/anim.webp") {
                probeCalls++
                firstProbeStarted.complete(Unit)
                firstProbeGate.await()
            }
        }
        firstProbeStarted.await()

        val secondCaller = async {
            cache.isAnimated("file:///tmp/anim.webp") {
                probeCalls++
                true
            }
        }
        testScheduler.runCurrent()

        firstCaller.cancelAndJoin()
        assertTrue(secondCaller.await())
        assertEquals(2, probeCalls)
        // Cached result is reused on subsequent lookups without probing again.
        assertTrue(cache.isAnimated("file:///tmp/anim.webp") {
            probeCalls++
            false
        })
        assertEquals(2, probeCalls)
    }

    @Test
    fun `paged and webtoon renderer bindings forward isAnimated for EnhancedReady`() {
        val sourceUri = fakeUri("file+zip", "file+zip:///tmp/fixture.cbz#anim.webp")
        val enhancedUri = fakeUri("file+zip", "file+zip:///tmp/sr_cache/anim_2x.webp")
        val animatedEnhanced = ComposeReaderImageState.EnhancedReady(
            original = sourceUri,
            enhanced = enhancedUri,
            isAnimated = true,
        )
        val pipeline = mockk<ComposeReaderImagePipeline>(relaxed = true)
        val page = testPage(id = 404L)

        val pagedBinding = checkNotNull(
            resolvePagedReadyRenderBinding(animatedEnhanced, pipeline, page) { _, _ -> },
        )
        assertTrue(pagedBinding.isAnimated)

        val webtoonBinding = checkNotNull(
            resolveWebtoonReadyRenderBinding(
                state = animatedEnhanced,
                canUseSubsampling = true,
                imagePipeline = pipeline,
                page = page,
            ) { _, _ -> },
        )
        assertTrue(webtoonBinding.isAnimated)
        assertFalse(webtoonBinding.useSubsampling)
    }
}
