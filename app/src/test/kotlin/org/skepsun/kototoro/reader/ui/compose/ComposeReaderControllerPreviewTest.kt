package org.skepsun.kototoro.reader.ui.compose

import android.net.Uri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.prefs.ReaderMode
import org.skepsun.kototoro.core.util.progress.ProgressDeferred
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.reader.domain.PageLoader
import org.skepsun.kototoro.reader.ui.ReaderContent
import org.skepsun.kototoro.reader.ui.ReaderState
import org.skepsun.kototoro.reader.ui.ReaderViewModel
import org.skepsun.kototoro.reader.ui.pager.ReaderPage
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class ComposeReaderControllerPreviewTest {

    private val source = mockk<ContentSource> { every { name } returns "LOCAL" }
    private val pageA = ReaderPage(
        id = 101L,
        url = "file+zip:///book#pageA",
        preview = null,
        headers = null,
        chapterId = 1L,
        index = 0,
        source = source,
    )
    private val pageB = ReaderPage(
        id = 102L,
        url = "file+zip:///book#pageB",
        preview = null,
        headers = null,
        chapterId = 1L,
        index = 1,
        source = source,
    )

    private fun uri(label: String, scheme: String = "file+zip"): Uri = mockk {
        every { this@mockk.scheme } returns scheme
        every { this@mockk.toString() } returns "$scheme:///book#$label"
    }

    private fun fileUri(file: File): Uri = mockk {
        every { this@mockk.scheme } returns "file"
        every { this@mockk.path } returns file.absolutePath
        every { this@mockk.toString() } returns "file://${file.absolutePath}"
    }

    private fun testLifecycleOwner(): LifecycleOwner = object : LifecycleOwner {
        private val registry = LifecycleRegistry.createUnsafe(this).apply {
            currentState = Lifecycle.State.RESUMED
        }
        override val lifecycle: Lifecycle get() = registry
    }

    private fun readOptions(controller: ComposeReaderController): ComposeReaderOptionsState {
        lateinit var snapshot: ComposeReaderOptionsState
        controller.updateOptions { also { snapshot = it } }
        return snapshot
    }

    @Test
    fun openingOptionsWithOnlyEnhancedOutputPreservesMissingOriginal() {
        val page = ReaderPage(
            id = 42,
            url = "file+zip:///book#page",
            preview = null,
            headers = null,
            chapterId = 1,
            index = 0,
            source = source,
        )
        val enhanced = uri("enhanced")
        val model = mockk<ReaderViewModel> {
            every { getCurrentState() } returns null
            every { readerMode } returns MutableStateFlow(ReaderMode.STANDARD)
            every { content } returns MutableStateFlow(ReaderContent(listOf(page), null))
        }
        val pipeline = mockk<DefaultComposeReaderImagePipeline>(relaxed = true) {
            every { cachedOriginalUri(any()) } returns null
            every { cachedDisplayUri(any()) } returns enhanced
            every { cachedSourceDimensions(any()) } returns null
        }
        val controller = ComposeReaderController(mockk(), model, pipeline, mockk(), mockk(), false)
        controller.showOptions(ComposeReaderOptionsState())
        lateinit var observed: ComposeReaderOptionsState
        controller.updateOptions { also { observed = it } }
        assertEquals(enhanced.toString(), observed.appearancePreviewProcessedUri)
        assertNull(observed.appearancePreviewOriginalUri)
    }

    @Test
    fun `switching to cached page B while options stay open updates both Original and Result to B`() = runTest {
        val uriA = uri("pageA")
        val uriB = uri("pageB")
        var currentState = ReaderState(chapterId = 1L, page = 0, scroll = 0)
        val model = mockk<ReaderViewModel> {
            every { getCurrentState() } answers { currentState }
            every { readerMode } returns MutableStateFlow(ReaderMode.STANDARD)
            every { content } returns MutableStateFlow(ReaderContent(listOf(pageA, pageB), null))
        }
        val pipeline = mockk<DefaultComposeReaderImagePipeline>(relaxed = true) {
            every { cachedOriginalUri(pageA.readerKey) } returns uriA
            every { cachedDisplayUri(pageA.readerKey) } returns uriA
            coEvery { resolveAvailableOriginalUri(pageA.readerKey) } returns uriA
            every { cachedOriginalUri(pageB.readerKey) } returns uriB
            every { cachedDisplayUri(pageB.readerKey) } returns uriB
            coEvery { resolveAvailableOriginalUri(pageB.readerKey) } returns uriB
        }
        val controller = ComposeReaderController(testLifecycleOwner(), model, pipeline, mockk(), mockk(), false)

        controller.showOptions(ComposeReaderOptionsState())
        val onA = readOptions(controller)
        assertEquals(uriA.toString(), onA.appearancePreviewOriginalUri)
        assertEquals(uriA.toString(), onA.appearancePreviewProcessedUri)
        assertFalse(onA.appearancePreviewLoading)

        currentState = ReaderState(chapterId = 1L, page = 1, scroll = 0)
        controller.syncAppearancePreview(pageB.readerKey, listOf(pageA, pageB))

        val onB = readOptions(controller)
        assertEquals(uriB.toString(), onB.appearancePreviewOriginalUri)
        assertEquals(uriB.toString(), onB.appearancePreviewProcessedUri)
        assertFalse(onB.appearancePreviewLoading)
    }

    @Test
    fun `switching to delayed page B clears stale page A preview immediately and populates B when ready`() = runTest {
        val uriA = uri("pageA")
        val uriB = uri("pageB")
        val delayedB = CompletableDeferred<ComposeReaderImageState>()
        var currentState = ReaderState(chapterId = 1L, page = 0, scroll = 0)
        val model = mockk<ReaderViewModel> {
            every { getCurrentState() } answers { currentState }
            every { readerMode } returns MutableStateFlow(ReaderMode.STANDARD)
            every { content } returns MutableStateFlow(ReaderContent(listOf(pageA, pageB), null))
        }
        val pipeline = mockk<DefaultComposeReaderImagePipeline>(relaxed = true) {
            every { cachedOriginalUri(pageA.readerKey) } returns uriA
            every { cachedDisplayUri(pageA.readerKey) } returns uriA
            coEvery { resolveAvailableOriginalUri(pageA.readerKey) } returns uriA
            every { cachedOriginalUri(pageB.readerKey) } returns null
            every { cachedDisplayUri(pageB.readerKey) } returns null
            coEvery { resolveAvailableOriginalUri(pageB.readerKey) } returns null
            every { observe(pageB, false) } returns flow {
                emit(ComposeReaderImageState.LoadingOriginal)
                emit(delayedB.await())
            }
        }
        val controller = ComposeReaderController(testLifecycleOwner(), model, pipeline, mockk(), mockk(), false)

        controller.showOptions(ComposeReaderOptionsState())
        assertEquals(uriA.toString(), readOptions(controller).appearancePreviewOriginalUri)

        currentState = ReaderState(chapterId = 1L, page = 1, scroll = 0)
        val syncJob = launch { controller.syncAppearancePreview(pageB.readerKey, listOf(pageA, pageB)) }
        testScheduler.runCurrent()

        val whileLoadingB = readOptions(controller)
        assertNull(whileLoadingB.appearancePreviewOriginalUri)
        assertNull(whileLoadingB.appearancePreviewProcessedUri)
        assertTrue(whileLoadingB.appearancePreviewLoading)

        delayedB.complete(ComposeReaderImageState.OriginalReady(uriB))
        syncJob.join()

        val afterB = readOptions(controller)
        assertEquals(uriB.toString(), afterB.appearancePreviewOriginalUri)
        assertEquals(uriB.toString(), afterB.appearancePreviewProcessedUri)
        assertFalse(afterB.appearancePreviewLoading)
    }

    @Test
    fun `late completion for page A is ignored after switching to page B`() = runTest {
        val uriA = uri("pageA-late")
        val uriB = uri("pageB")
        val delayedA = CompletableDeferred<ComposeReaderImageState>()
        var currentState = ReaderState(chapterId = 1L, page = 0, scroll = 0)
        val model = mockk<ReaderViewModel> {
            every { getCurrentState() } answers { currentState }
            every { readerMode } returns MutableStateFlow(ReaderMode.STANDARD)
            every { content } returns MutableStateFlow(ReaderContent(listOf(pageA, pageB), null))
        }
        val pipeline = mockk<DefaultComposeReaderImagePipeline>(relaxed = true) {
            every { cachedOriginalUri(pageA.readerKey) } returns null
            every { cachedDisplayUri(pageA.readerKey) } returns null
            coEvery { resolveAvailableOriginalUri(pageA.readerKey) } returns null
            every { cachedOriginalUri(pageB.readerKey) } returns uriB
            every { cachedDisplayUri(pageB.readerKey) } returns uriB
            coEvery { resolveAvailableOriginalUri(pageB.readerKey) } returns uriB
            every { observe(pageA, false) } returns flow {
                emit(ComposeReaderImageState.LoadingOriginal)
                emit(delayedA.await())
            }
        }
        val controller = ComposeReaderController(testLifecycleOwner(), model, pipeline, mockk(), mockk(), false)

        controller.showOptions(ComposeReaderOptionsState())
        val syncA = launch { controller.syncAppearancePreview(pageA.readerKey, listOf(pageA, pageB)) }
        testScheduler.runCurrent()

        currentState = ReaderState(chapterId = 1L, page = 1, scroll = 0)
        controller.syncAppearancePreview(pageB.readerKey, listOf(pageA, pageB))
        assertEquals(uriB.toString(), readOptions(controller).appearancePreviewOriginalUri)
        assertEquals(uriB.toString(), readOptions(controller).appearancePreviewProcessedUri)

        delayedA.complete(ComposeReaderImageState.OriginalReady(uriA))
        syncA.join()

        val finalState = readOptions(controller)
        assertEquals(uriB.toString(), finalState.appearancePreviewOriginalUri)
        assertEquals(uriB.toString(), finalState.appearancePreviewProcessedUri)
        assertFalse(finalState.appearancePreviewLoading)
    }

    @Test
    fun `real pipeline keeps genuine original, handles evicted original across open recovery refresh, and shares unenhanced URI`() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            val origFile = File.createTempFile("kototoro-preview-orig-", ".png").apply {
                writeBytes(byteArrayOf(1, 2, 3, 4))
                deleteOnExit()
            }
            val enhancedUri = uri("enhanced-2x")
            val origUri = fileUri(origFile)
            try {
                var srEnabled = false
                val loader = mockk<PageLoader>(relaxed = true) {
                    every { loadPageIdentityAsync(any(), any(), any()) } answers {
                        val identity = if (srEnabled) {
                            PageLoader.PageUriIdentity(origUri, enhancedUri, isSuperResolution = true)
                        } else {
                            PageLoader.PageUriIdentity(origUri, origUri, isSuperResolution = false)
                        }
                        ProgressDeferred(CompletableDeferred(identity), MutableStateFlow(1f))
                    }
                }
                val pipeline = DefaultComposeReaderImagePipeline(loader, mockk(relaxed = true), mockk(relaxed = true))
                val model = mockk<ReaderViewModel> {
                    every { getCurrentState() } returns ReaderState(chapterId = 1L, page = 0, scroll = 0)
                    every { readerMode } returns MutableStateFlow(ReaderMode.STANDARD)
                    every { content } returns MutableStateFlow(ReaderContent(listOf(pageA), null))
                }
                val controller = ComposeReaderController(testLifecycleOwner(), model, pipeline, mockk(), mockk(), false)

                // 1. Ordinary unenhanced page shares one URI across Original and Result.
                pipeline.observe(pageA, force = false).last()
                controller.showOptions(ComposeReaderOptionsState())
                val unenhanced = readOptions(controller)
                assertEquals(origUri.toString(), unenhanced.appearancePreviewOriginalUri)
                assertEquals(origUri.toString(), unenhanced.appearancePreviewProcessedUri)

                // 2. Enable SR and refresh: genuine Original stays origUri while Result becomes enhancedUri.
                srEnabled = true
                controller.refreshAppearancePreview()
                controller.awaitAppearanceRefreshForTest()
                val withGenuineOrig = readOptions(controller)
                assertEquals(origUri.toString(), withGenuineOrig.appearancePreviewOriginalUri)
                assertEquals(enhancedUri.toString(), withGenuineOrig.appearancePreviewProcessedUri)
                assertFalse(withGenuineOrig.appearancePreviewLoading)

                // 3. Evict original cache file while enhanced output remains valid:
                // syncAppearancePreview verifies on IO and clears Original while keeping Result.
                assertTrue(origFile.delete())
                controller.syncAppearancePreview(pageA.readerKey, listOf(pageA))
                val afterEvictionSync = readOptions(controller)
                assertNull(afterEvictionSync.appearancePreviewOriginalUri)
                assertEquals(enhancedUri.toString(), afterEvictionSync.appearancePreviewProcessedUri)
                assertFalse(afterEvictionSync.appearancePreviewLoading)

                // 4. Refresh with evicted original still keeps Result and never substitutes enhanced or unverified original.
                controller.refreshAppearancePreview()
                controller.awaitAppearanceRefreshForTest()
                val afterEvictionRefresh = readOptions(controller)
                assertNull(afterEvictionRefresh.appearancePreviewOriginalUri)
                assertEquals(enhancedUri.toString(), afterEvictionRefresh.appearancePreviewProcessedUri)
                assertFalse(afterEvictionRefresh.appearancePreviewLoading)
            } finally {
                origFile.delete()
                Dispatchers.resetMain()
            }
        }

    @Test
    fun `cacheRevision-driven sync during an in-flight refresh keeps Result loading instead of falling back`() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            val origFile = File.createTempFile("kototoro-preview-refresh-", ".png").apply {
                writeBytes(byteArrayOf(1, 2, 3, 4))
                deleteOnExit()
            }
            val enhancedUri = uri("enhanced-refresh")
            val origUri = fileUri(origFile)
            try {
                var srEnabled = false
                val enhancedGate = CompletableDeferred<PageLoader.PageUriIdentity>()
                val loader = mockk<PageLoader>(relaxed = true) {
                    every { loadPageIdentityAsync(any(), any(), any()) } answers {
                        val deferred = if (srEnabled) {
                            enhancedGate
                        } else {
                            CompletableDeferred(PageLoader.PageUriIdentity(origUri, origUri, isSuperResolution = false))
                        }
                        ProgressDeferred(deferred, MutableStateFlow(1f))
                    }
                }
                val pipeline = DefaultComposeReaderImagePipeline(loader, mockk(relaxed = true), mockk(relaxed = true))
                val model = mockk<ReaderViewModel> {
                    every { getCurrentState() } returns ReaderState(chapterId = 1L, page = 0, scroll = 0)
                    every { readerMode } returns MutableStateFlow(ReaderMode.STANDARD)
                    every { content } returns MutableStateFlow(ReaderContent(listOf(pageA), null))
                }
                val controller = ComposeReaderController(testLifecycleOwner(), model, pipeline, mockk(), mockk(), false)
                pipeline.observe(pageA, force = false).last()
                controller.showOptions(ComposeReaderOptionsState())

                srEnabled = true
                val revisionBefore = pipeline.cacheRevision.value
                controller.refreshAppearancePreview()
                testScheduler.runCurrent()
                // refresh invalidates the display state, which re-triggers the LaunchedEffect sync.
                assertTrue(pipeline.cacheRevision.value > revisionBefore)
                controller.syncAppearancePreview(pageA.readerKey, listOf(pageA))

                val duringRefresh = readOptions(controller)
                assertTrue(duringRefresh.appearancePreviewLoading)
                assertEquals(origUri.toString(), duringRefresh.appearancePreviewOriginalUri)
                // Result keeps the pre-refresh image under the loading indicator; it is never reset to a
                // settled "processed = null, loading = false" state that renders the original as Result.
                assertEquals(origUri.toString(), duringRefresh.appearancePreviewProcessedUri)

                enhancedGate.complete(PageLoader.PageUriIdentity(origUri, enhancedUri, isSuperResolution = true))
                controller.awaitAppearanceRefreshForTest()
                val afterRefresh = readOptions(controller)
                assertEquals(origUri.toString(), afterRefresh.appearancePreviewOriginalUri)
                assertEquals(enhancedUri.toString(), afterRefresh.appearancePreviewProcessedUri)
                assertFalse(afterRefresh.appearancePreviewLoading)
            } finally {
                origFile.delete()
                Dispatchers.resetMain()
            }
        }

    @Test
    fun `production controller distinguishes delayed source dimension lookup from terminal absence while keeping Displayed`() =
        runTest {
            val origUri = uri("pageA-orig")
            val enhancedB = uri("pageB-enhanced")
            val delayedBounds = CompletableDeferred<androidx.compose.ui.unit.IntSize?>()
            val model = mockk<ReaderViewModel> {
                every { getCurrentState() } returns ReaderState(chapterId = 1L, page = 0, scroll = 0)
                every { readerMode } returns MutableStateFlow(ReaderMode.STANDARD)
                every { content } returns MutableStateFlow(ReaderContent(listOf(pageA, pageB), null))
            }
            val pipeline = mockk<DefaultComposeReaderImagePipeline>(relaxed = true) {
                every { cachedOriginalUri(pageA.readerKey) } returns origUri
                every { cachedDisplayUri(pageA.readerKey) } returns origUri
                every { cachedSourceDimensions(pageA.readerKey) } returns null
                coEvery { resolveAvailableOriginalUri(pageA.readerKey) } returns origUri
                coEvery { resolveSourceDimensions(pageA.readerKey) } coAnswers { delayedBounds.await() }

                // Page B: original evicted, enhanced display still cached, source dimensions never cached.
                every { cachedOriginalUri(pageB.readerKey) } returns null
                every { cachedDisplayUri(pageB.readerKey) } returns enhancedB
                every { cachedSourceDimensions(pageB.readerKey) } returns null
                coEvery { resolveAvailableOriginalUri(pageB.readerKey) } returns null
                coEvery { resolveSourceDimensions(pageB.readerKey) } returns null
            }
            val controller = ComposeReaderController(testLifecycleOwner(), model, pipeline, mockk(), mockk(), false)
            controller.pageMetricsStoreForTest.acquireObserver()
            controller.pageMetricsStoreForTest.report(
                ReaderPageResolutionInfo(
                    pageKey = pageA.readerKey,
                    displayedWidthPx = 1080,
                    displayedHeightPx = 1550,
                    rendererName = "ScenePaged",
                ),
            )
            controller.pageMetricsStoreForTest.report(
                ReaderPageResolutionInfo(
                    pageKey = pageB.readerKey,
                    displayedWidthPx = 1080,
                    displayedHeightPx = 1550,
                    rendererName = "ScenePaged",
                ),
            )

            controller.showOptions(ComposeReaderOptionsState())

            // 1. Page A starts Pending while header probe is still in flight; Displayed is live.
            val syncA = launch { controller.syncPageSourceDimensions(pageA.readerKey) }
            testScheduler.runCurrent()
            val pendingA = checkNotNull(controller.resolveLivePageResolutionForTest(pageA.readerKey))
            assertFalse(pendingA.hasOriginalDimensions)
            assertFalse(pendingA.isOriginalUnavailable)
            assertEquals(1080, pendingA.displayedWidthPx)

            // Delayed probe completes -> Original resolves and Displayed % becomes available.
            delayedBounds.complete(androidx.compose.ui.unit.IntSize(1725, 2475))
            syncA.join()
            val resolvedA = checkNotNull(controller.resolveLivePageResolutionForTest(pageA.readerKey))
            assertEquals(1725, resolvedA.originalWidthPx)
            assertEquals(2475, resolvedA.originalHeightPx)
            assertFalse(resolvedA.isOriginalUnavailable)
            assertEquals(63, resolveDisplayedScalePercent(resolvedA))

            // 2. Page B has evicted original + valid enhanced output -> transitions to Unavailable, NOT stuck Pending.
            controller.syncPageSourceDimensions(pageB.readerKey)
            val unavailableB = checkNotNull(controller.resolveLivePageResolutionForTest(pageB.readerKey))
            assertFalse(unavailableB.hasOriginalDimensions)
            assertTrue(unavailableB.isOriginalUnavailable)
            assertEquals(1080, unavailableB.displayedWidthPx)
            assertEquals(1550, unavailableB.displayedHeightPx)
        }
}
