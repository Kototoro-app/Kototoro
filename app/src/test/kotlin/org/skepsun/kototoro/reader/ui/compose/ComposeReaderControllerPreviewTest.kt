package org.skepsun.kototoro.reader.ui.compose

import android.net.Uri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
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
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.reader.ui.ReaderContent
import org.skepsun.kototoro.reader.ui.ReaderState
import org.skepsun.kototoro.reader.ui.ReaderViewModel
import org.skepsun.kototoro.reader.ui.pager.ReaderPage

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

    private fun uri(label: String): Uri = mockk {
        every { this@mockk.scheme } returns "file+zip"
        every { this@mockk.toString() } returns "file+zip:///book#$label"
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
            every { cachedDisplay(pageA.readerKey) } returns uriA
            every { cachedDisplay(pageB.readerKey) } returns uriB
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
            every { cachedDisplay(pageA.readerKey) } returns uriA
            every { cachedDisplay(pageB.readerKey) } returns null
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
            every { cachedDisplay(pageA.readerKey) } returns null
            every { cachedDisplay(pageB.readerKey) } returns uriB
            every { observe(pageA, false) } returns flow {
                emit(ComposeReaderImageState.LoadingOriginal)
                emit(delayedA.await())
            }
        }
        val controller = ComposeReaderController(testLifecycleOwner(), model, pipeline, mockk(), mockk(), false)

        controller.showOptions(ComposeReaderOptionsState())
        val syncA = launch { controller.syncAppearancePreview(pageA.readerKey, listOf(pageA, pageB)) }
        testScheduler.runCurrent()

        // Switch to cached page B before page A finishes loading.
        currentState = ReaderState(chapterId = 1L, page = 1, scroll = 0)
        controller.syncAppearancePreview(pageB.readerKey, listOf(pageA, pageB))
        assertEquals(uriB.toString(), readOptions(controller).appearancePreviewOriginalUri)
        assertEquals(uriB.toString(), readOptions(controller).appearancePreviewProcessedUri)

        // Late completion for A must never clobber B.
        delayedA.complete(ComposeReaderImageState.OriginalReady(uriA))
        syncA.join()

        val finalState = readOptions(controller)
        assertEquals(uriB.toString(), finalState.appearancePreviewOriginalUri)
        assertEquals(uriB.toString(), finalState.appearancePreviewProcessedUri)
        assertFalse(finalState.appearancePreviewLoading)
    }

    @Test
    fun `reprocessing the same page preserves genuine original while updating result`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val uriOrig = uri("pageA-orig")
            val uriEnhanced = uri("pageA-enhanced")
            val refreshDeferred = CompletableDeferred<ComposeReaderImageState>()
            val model = mockk<ReaderViewModel> {
                every { getCurrentState() } returns ReaderState(chapterId = 1L, page = 0, scroll = 0)
                every { readerMode } returns MutableStateFlow(ReaderMode.STANDARD)
                every { content } returns MutableStateFlow(ReaderContent(listOf(pageA, pageB), null))
            }
            val pipeline = mockk<DefaultComposeReaderImagePipeline>(relaxed = true) {
                every { cachedDisplay(pageA.readerKey) } returns uriOrig
                every { observe(pageA, true) } returns flow {
                    emit(ComposeReaderImageState.LoadingOriginal)
                    emit(refreshDeferred.await())
                }
            }
            val controller = ComposeReaderController(testLifecycleOwner(), model, pipeline, mockk(), mockk(), false)

            controller.showOptions(ComposeReaderOptionsState())
            controller.refreshAppearancePreview()
            testScheduler.runCurrent()

            val whileRefreshing = readOptions(controller)
            assertEquals(uriOrig.toString(), whileRefreshing.appearancePreviewOriginalUri)
            assertTrue(whileRefreshing.appearancePreviewLoading)

            refreshDeferred.complete(ComposeReaderImageState.OriginalReady(uriEnhanced))
            testScheduler.runCurrent()

            val afterRefresh = readOptions(controller)
            assertEquals(uriOrig.toString(), afterRefresh.appearancePreviewOriginalUri)
            assertEquals(uriEnhanced.toString(), afterRefresh.appearancePreviewProcessedUri)
            assertFalse(afterRefresh.appearancePreviewLoading)
        } finally {
            Dispatchers.resetMain()
        }
    }
}
