package org.skepsun.kototoro.reader.domain

import android.content.Context
import android.net.Uri
import androidx.core.net.toFile
import coil3.ImageLoader
import dagger.hilt.android.ActivityRetainedLifecycle
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.network.imageproxy.ImageProxyInterceptor
import org.skepsun.kototoro.core.parser.CachingContentRepository
import org.skepsun.kototoro.core.parser.ContentRepository
import org.skepsun.kototoro.core.parser.ContentRepositoryFactory
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.ReaderOcrEngine
import org.skepsun.kototoro.core.prefs.ReaderTranslationMode
import org.skepsun.kototoro.core.util.RetainedLifecycleCoroutineScope
import org.skepsun.kototoro.core.util.ext.isPowerSaveMode
import org.skepsun.kototoro.core.util.ext.lifecycleScope
import org.skepsun.kototoro.core.util.ext.ramAvailable
import org.skepsun.kototoro.download.ui.worker.DownloadSlowdownDispatcher
import org.skepsun.kototoro.local.data.LocalStorageCache
import org.skepsun.kototoro.parsers.model.ContentPage
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.reader.translate.domain.ReaderPageTranslationProcessor
import org.skepsun.kototoro.reader.domain.prepared.PreparedSrRuntime
import org.skepsun.kototoro.reader.domain.prepared.PreparedSrArchiveCoordinator
import org.skepsun.kototoro.reader.ui.pager.ReaderPage
import java.io.File
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class PageLoaderTranslationReuseTest {

    private lateinit var tempDir: File
    private lateinit var originalFile: File
    private lateinit var translatedFile: File
    private lateinit var originalUri: Uri
    private lateinit var translatedUri: Uri
    private lateinit var remoteUri: Uri

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        tempDir = Files.createTempDirectory("pageloader-test").toFile()
        originalFile = File(tempDir, "original.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        translatedFile = File(tempDir, "translated.jpg").apply { writeBytes(byteArrayOf(4, 5, 6)) }
        originalUri = fileUri(originalFile)
        translatedUri = fileUri(translatedFile)
        remoteUri = mockk {
            every { scheme } returns "https"
        }
        mockkStatic(Uri::class)
        mockkStatic("androidx.core.net.UriKt")
        mockkStatic("org.skepsun.kototoro.core.util.ext.CoroutinesKt")
        mockkStatic("org.skepsun.kototoro.core.util.ext.AndroidKt")
        every { Uri.fromFile(originalFile) } returns originalUri
        every { Uri.fromFile(translatedFile) } returns translatedUri
        every { Uri.parse(any()) } returns remoteUri
        every { originalUri.toFile() } returns originalFile
        every { translatedUri.toFile() } returns translatedFile
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic("org.skepsun.kototoro.core.util.ext.AndroidKt")
        unmockkStatic("org.skepsun.kototoro.core.util.ext.CoroutinesKt")
        unmockkStatic("androidx.core.net.UriKt")
        unmockkStatic(Uri::class)
        Dispatchers.resetMain()
        tempDir.deleteRecursively()
    }

    @Test
    fun `identity reuse entry rejects stale task created during active retranslation`() = runBlocking<Unit> {
        withTimeout(TEST_TIMEOUT_MS) {
            val page = page(id = 101L)
            val h = createHarness(coroutineContext)
            try {
                h.runStaleRetranslationFlow(this, page) {
                    withTimeout(STEP_TIMEOUT_MS) { h.loader.loadPageIdentity(page, force = false) }.displayUri shouldBe originalUri
                }
                withTimeout(STEP_TIMEOUT_MS) { h.loader.loadPageIdentity(page, force = false) }.displayUri shouldBe translatedUri
            } finally {
                h.close()
            }
        }
    }

    @Test
    fun `uri reuse entry rejects stale task created during active retranslation`() = runBlocking<Unit> {
        withTimeout(TEST_TIMEOUT_MS) {
            val page = page(id = 102L)
            val h = createHarness(coroutineContext)
            try {
                h.runStaleRetranslationFlow(this, page) {
                    val uriTask = h.loader.loadPageAsync(page, force = false)
                    val loaded = withTimeout(STEP_TIMEOUT_MS) { uriTask.await() }
                    h.loader.releasePageTask(page, uriTask)
                    loaded shouldBe originalUri
                }
                // Directly call loadPageAsync without calling loadPageIdentity first.
                val refreshedTask = h.loader.loadPageAsync(page, force = false)
                val refreshed = withTimeout(STEP_TIMEOUT_MS) { refreshedTask.await() }
                h.loader.releasePageTask(page, refreshedTask)
                refreshed shouldBe translatedUri
            } finally {
                h.close()
            }
        }
    }

    @Test
    fun `prefetch reuse entry rejects stale task created during active retranslation`() = runBlocking<Unit> {
        withTimeout(TEST_TIMEOUT_MS) {
            val page = page(id = 103L)
            val blockerPage = page(id = 903L)
            val h = createHarness(coroutineContext)
            val blockerStarted = CompletableDeferred<Unit>()
            val releaseBlocker = CompletableDeferred<Unit>()
            h.blockerStarted[blockerPage.id] = blockerStarted
            h.blockerRelease[blockerPage.id] = releaseBlocker
            try {
                // Keep counter > 0 so prefetch() checks canReuseTask and enqueues without immediately invoking onIdle().
                val blockerJob = async { h.loader.loadPageIdentity(blockerPage, force = false) }
                withTimeout(STEP_TIMEOUT_MS) { blockerStarted.await() }

                h.runStaleRetranslationFlow(this, page) {
                    withTimeout(STEP_TIMEOUT_MS) { h.loader.loadPageIdentity(page, force = false) }.displayUri shouldBe originalUri
                }
                val peeksBeforePrefetch = h.peekCount(page.id)
                val refetched = CompletableDeferred<Unit>()
                h.onPeekAfter[page.id] = { if (h.peekCount(page.id) > peeksBeforePrefetch) refetched.complete(Unit) }

                withTimeout(STEP_TIMEOUT_MS) { h.loader.prefetch(listOf(readerPage(page))).join() }
                // Release blocker so onIdle drains the queue prefetch() populated; skipped entry would leave queue empty.
                releaseBlocker.complete(Unit)
                withTimeout(STEP_TIMEOUT_MS) { blockerJob.await() }
                withTimeout(STEP_TIMEOUT_MS) { refetched.await() }

                (h.peekCount(page.id) > peeksBeforePrefetch) shouldBe true
                h.lastPeekResult[page.id] shouldBe translatedUri
            } finally {
                releaseBlocker.complete(Unit)
                h.close()
            }
        }
    }

    @Test
    fun `onIdle reuse entry rejects stale task created after page was already queued`() = runBlocking<Unit> {
        withTimeout(TEST_TIMEOUT_MS) {
            val page = page(id = 104L)
            val blockerPage = page(id = 904L)
            val h = createHarness(coroutineContext)
            val blockerStarted = CompletableDeferred<Unit>()
            val releaseBlocker = CompletableDeferred<Unit>()
            h.blockerStarted[blockerPage.id] = blockerStarted
            h.blockerRelease[blockerPage.id] = releaseBlocker
            try {
                // Keep counter > 0 and enqueue page while tasks[page] is still empty (onIdle has not run yet).
                val blockerJob = async { h.loader.loadPageIdentity(blockerPage, force = false) }
                withTimeout(STEP_TIMEOUT_MS) { blockerStarted.await() }
                withTimeout(STEP_TIMEOUT_MS) { h.loader.prefetch(listOf(readerPage(page))).join() }

                // Now create stale task B while retranslation is active and finish retranslation (bumps renderVersion).
                h.runStaleRetranslationFlow(this, page) {
                    withTimeout(STEP_TIMEOUT_MS) { h.loader.loadPageIdentity(page, force = false) }.displayUri shouldBe originalUri
                }
                val peeksBeforeIdle = h.peekCount(page.id)
                val idleRefetched = CompletableDeferred<Unit>()
                h.onPeekAfter[page.id] = { if (h.peekCount(page.id) > peeksBeforeIdle) idleRefetched.complete(Unit) }

                // Releasing blocker drops counter to 0, triggering onIdle() directly against the stale record.
                releaseBlocker.complete(Unit)
                withTimeout(STEP_TIMEOUT_MS) { blockerJob.await() }
                withTimeout(STEP_TIMEOUT_MS) { idleRefetched.await() }

                (h.peekCount(page.id) > peeksBeforeIdle) shouldBe true
                h.lastPeekResult[page.id] shouldBe translatedUri
            } finally {
                releaseBlocker.complete(Unit)
                h.close()
            }
        }
    }

    @Test
    fun `completed READY and FAILED pages keep state and progress when leaving chapter and returning to reused tasks`() = runBlocking<Unit> {
        withTimeout(TEST_TIMEOUT_MS) {
            val pageReady = page(id = 201L)
            val pageFailed = page(id = 202L)
            val pageOtherChapter = page(id = 203L)
            val h = createHarness(coroutineContext)
            h.failPageIds += pageFailed.id
            val pagesByChapter = mapOf(
                1L to listOf(pageReady.id, pageFailed.id),
                2L to listOf(pageOtherChapter.id),
            )
            val store = ReaderTranslationStateStore { chapterId -> pagesByChapter[chapterId].orEmpty() }
            try {
                // First load schedules translation for pageReady (succeeds) and pageFailed (returns sourceUri -> FAILED).
                withTimeout(STEP_TIMEOUT_MS) { h.loader.loadPageIdentity(pageReady, force = false) }.displayUri shouldBe originalUri
                withTimeout(STEP_TIMEOUT_MS) { h.loader.loadPageIdentity(pageFailed, force = false) }.displayUri shouldBe originalUri
                withTimeout(STEP_TIMEOUT_MS) { h.waitForState(pageReady.id, TranslationLayerState.READY) }
                withTimeout(STEP_TIMEOUT_MS) { h.waitForState(pageFailed.id, TranslationLayerState.FAILED) }

                // Reload pageReady once so its completed PageTaskRecord holds translatedUri (pageFailed's already holds originalUri).
                withTimeout(STEP_TIMEOUT_MS) { h.loader.loadPageIdentity(pageReady, force = false) }.displayUri shouldBe translatedUri

                store.applySnapshot(
                    snapshot = h.controller.observeTranslationStateSnapshot().value,
                    chapterId = 1L,
                    currentPageId = pageReady.id,
                    contextVersion = 1L,
                )
                store.state.value.currentPageState shouldBe TranslationLayerState.READY
                store.state.value.chapterProgress?.readyCount shouldBe 1
                store.state.value.chapterProgress?.failedCount shouldBe 1
                store.state.value.chapterProgress?.totalCount shouldBe 2

                // Switch to chapter 2 and load another page.
                store.syncContext { 2L to pageOtherChapter.id }
                withTimeout(STEP_TIMEOUT_MS) { h.loader.loadPageIdentity(pageOtherChapter, force = false) }
                store.state.value.chapterId shouldBe 2L

                // Record peekRendered counts: returning to chapter 1 must reuse completed PageTaskRecords without re-running preparePage.
                val readyPeeksBefore = h.peekCount(pageReady.id)
                val failedPeeksBefore = h.peekCount(pageFailed.id)

                val returnedReady = withTimeout(STEP_TIMEOUT_MS) { h.loader.loadPageIdentity(pageReady, force = false) }
                val returnedFailed = withTimeout(STEP_TIMEOUT_MS) { h.loader.loadPageIdentity(pageFailed, force = false) }
                returnedReady.displayUri shouldBe translatedUri
                returnedFailed.displayUri shouldBe originalUri
                h.peekCount(pageReady.id) shouldBe readyPeeksBefore
                h.peekCount(pageFailed.id) shouldBe failedPeeksBefore

                // Store restores READY, FAILED, and chapter 1 progress together.
                val restoredReady = store.syncContext { 1L to pageReady.id }
                restoredReady.currentPageState shouldBe TranslationLayerState.READY
                restoredReady.chapterProgress?.readyCount shouldBe 1
                restoredReady.chapterProgress?.failedCount shouldBe 1
                restoredReady.chapterProgress?.totalCount shouldBe 2

                val restoredFailed = store.syncContext { 1L to pageFailed.id }
                restoredFailed.currentPageState shouldBe TranslationLayerState.FAILED
                restoredFailed.chapterProgress?.readyCount shouldBe 1
                restoredFailed.chapterProgress?.failedCount shouldBe 1
            } finally {
                h.close()
            }
        }
    }

    @Test
    fun `invalidate clears tasks and renderVersions without breaking subsequent retranslate invalidation`() = runBlocking<Unit> {
        withTimeout(TEST_TIMEOUT_MS) {
            val page = page(id = 301L)
            val h = createHarness(coroutineContext)
            try {
                withTimeout(STEP_TIMEOUT_MS) { h.loader.retranslate(page) }
                withTimeout(STEP_TIMEOUT_MS) { h.loader.loadPageIdentity(page, force = false) }.displayUri shouldBe translatedUri

                h.cachedRendered.remove(page.id)
                withTimeout(STEP_TIMEOUT_MS) { h.loader.invalidate(clearCache = false) }

                // After invalidate clears tasks and renderVersions, a fresh stale load during retranslation is still invalidated.
                h.runStaleRetranslationFlow(this, page) {
                    withTimeout(STEP_TIMEOUT_MS) { h.loader.loadPageIdentity(page, force = false) }.displayUri shouldBe originalUri
                }
                withTimeout(STEP_TIMEOUT_MS) { h.loader.loadPageIdentity(page, force = false) }.displayUri shouldBe translatedUri
            } finally {
                h.close()
            }
        }
    }

    @Test
    fun `prepared archive hit uses stored image without inference even in power save`() = runBlocking<Unit> {
        val url = "file+zip:///fixture.cbz#chapter/1.jpg"
        val page = page(id = 405L).copy(url = url)
        val archiveUri = mockk<Uri>(relaxed = true) { every { scheme } returns "file+zip" }
        every { Uri.parse(url) } returns archiveUri
        val session = mockk<PreparedSrArchiveCoordinator.ReadSession>(relaxed = true)
        val h = Harness(coroutineContext, superResolution = true, translation = false, powerSave = true)
        try {
            every { h.preparedRuntime.readable } returns true
            every { h.preparedRuntime.openReadSession() } returns session
            every { session.hasCandidate(archiveUri) } returns true
            coEvery { h.srManager.preparedRecipe(any(), any(), any()) } returns "fixture-recipe"
            coEvery { session.page(archiveUri, "fixture-recipe") } returns translatedFile
            val identity = withTimeout(TEST_TIMEOUT_MS) { h.loader.loadPageIdentity(page, force = false) }
            identity.sourceUri shouldBe archiveUri
            identity.displayUri shouldBe translatedUri
            identity.isSuperResolution shouldBe true
            coVerify(exactly = 0) { h.srManager.processImage(any(), any(), any(), any(), any(), any()) }
        } finally { h.close() }
    }

    @Test
    fun `super resolution upscales the original page and redraws the translation on it`() = runBlocking<Unit> {
        val page = page(id = 401L)
        val upscaled = mockk<Uri>()
        val redrawn = mockk<Uri>()
        val h = createHarness(coroutineContext, superResolution = true)
        try {
            h.cachedRendered[page.id] = translatedUri
            coEvery { h.srManager.processImage(originalUri, any(), any(), any(), any(), any()) } returns upscaled
            h.redraw = { background -> if (background() == upscaled) redrawn else null }

            val identity = withTimeout(STEP_TIMEOUT_MS) { h.loader.loadPageIdentity(page, force = false) }

            identity.displayUri shouldBe redrawn
            identity.isSuperResolution shouldBe true
            coVerify(exactly = 0) { h.srManager.processImage(translatedUri, any(), any(), any(), any(), any()) }
        } finally {
            h.close()
        }
    }

    @Test
    fun `translated page stays as it is when the original is not upscaled`() = runBlocking<Unit> {
        val page = page(id = 402L)
        val h = createHarness(coroutineContext, superResolution = true)
        try {
            h.cachedRendered[page.id] = translatedUri
            coEvery { h.srManager.processImage(any(), any(), any(), any(), any(), any()) } returns null
            h.redraw = { background -> background() ?: translatedUri }

            val identity = withTimeout(STEP_TIMEOUT_MS) { h.loader.loadPageIdentity(page, force = false) }

            identity.displayUri shouldBe translatedUri
            identity.isSuperResolution shouldBe false
            coVerify(exactly = 1) { h.srManager.processImage(originalUri, any(), any(), any(), any(), any()) }
        } finally {
            h.close()
        }
    }

    @Test
    fun `translation that cannot be redrawn is upscaled as it is`() = runBlocking<Unit> {
        val page = page(id = 403L)
        val upscaled = mockk<Uri>()
        val h = createHarness(coroutineContext, superResolution = true)
        try {
            h.cachedRendered[page.id] = translatedUri
            coEvery { h.srManager.processImage(translatedUri, any(), any(), any(), any(), any()) } returns upscaled
            h.redraw = { null }

            withTimeout(STEP_TIMEOUT_MS) { h.loader.loadPageIdentity(page, force = false) }.displayUri shouldBe upscaled
            coVerify(exactly = 0) { h.srManager.processImage(originalUri, any(), any(), any(), any(), any()) }
        } finally {
            h.close()
        }
    }

    @Test
    fun `reusing a loaded archive page does not open the archive again`() = runBlocking<Unit> {
        val page = page(id = 501L)
        // Strict mock: anything beyond the scheme, such as the path of the archive, fails the test.
        val archivePage = mockk<Uri> { every { scheme } returns "zip" }
        val h = createHarness(coroutineContext)
        try {
            h.cachedRendered[page.id] = archivePage
            withTimeout(STEP_TIMEOUT_MS) { h.loader.loadPageIdentity(page, force = false) }.displayUri shouldBe archivePage
            val peeks = h.peekCount(page.id)

            withTimeout(STEP_TIMEOUT_MS) { h.loader.loadPageIdentity(page, force = false) }.displayUri shouldBe archivePage
            h.peekCount(page.id) shouldBe peeks
        } finally {
            h.close()
        }
    }

    @Test
    fun `a cached page evicted from disk is loaded again`() = runBlocking<Unit> {
        val page = page(id = 502L)
        val h = createHarness(coroutineContext)
        try {
            h.cachedRendered[page.id] = translatedUri
            withTimeout(STEP_TIMEOUT_MS) { h.loader.loadPageIdentity(page, force = false) }.displayUri shouldBe translatedUri
            val peeks = h.peekCount(page.id)

            translatedFile.delete()
            withTimeout(STEP_TIMEOUT_MS) { h.loader.loadPageIdentity(page, force = false) }
            h.peekCount(page.id) shouldBe peeks + 1
        } finally {
            h.close()
        }
    }

    private fun page(id: Long) = ContentPage(
        id = id,
        url = "https://example.invalid/page-$id.jpg",
        preview = null,
        source = TestSource,
    )

    private fun readerPage(page: ContentPage) = ReaderPage(
        id = page.id,
        url = page.url,
        preview = page.preview,
        headers = page.headers,
        chapterId = 1L,
        index = 0,
        source = page.source,
    )

    private inner class Harness(
        parentContext: kotlin.coroutines.CoroutineContext,
        superResolution: Boolean = false,
        translation: Boolean = true,
        powerSave: Boolean = false,
    ) {
        val preparedRuntime = mockk<PreparedSrRuntime>(relaxed = true)
        val srManager = mockk<ReaderSuperResolutionManager>(relaxed = true)
        var redraw: suspend (suspend () -> Uri?) -> Uri? = { null }
        val job = SupervisorJob(parentContext[kotlinx.coroutines.Job])
        val cachedRendered = ConcurrentHashMap<Long, Uri>()
        val peekCounts = ConcurrentHashMap<Long, AtomicInteger>()
        val lastPeekResult = ConcurrentHashMap<Long, Uri>()
        val onPeekAfter = ConcurrentHashMap<Long, () -> Unit>()
        val failPageIds = ConcurrentHashMap.newKeySet<Long>()
        val retranslateStarted = ConcurrentHashMap<Long, CompletableDeferred<Unit>>()
        val retranslateAllowFinish = ConcurrentHashMap<Long, CompletableDeferred<Unit>>()
        val blockerStarted = ConcurrentHashMap<Long, CompletableDeferred<Unit>>()
        val blockerRelease = ConcurrentHashMap<Long, CompletableDeferred<Unit>>()

        val controller: ReaderPageEnhancementController
        val loader: PageLoader

        init {
            val retainedScope = mockk<RetainedLifecycleCoroutineScope> {
                every { coroutineContext } returns (parentContext + job)
            }
            val lifecycle = mockk<ActivityRetainedLifecycle>(relaxed = true)
            val context = mockk<Context>(relaxed = true) {
                every { applicationContext } returns this
            }
            every { lifecycle.lifecycleScope } returns retainedScope
            // Upscaling is skipped on a device short of memory.
            every { context.ramAvailable } returns Long.MAX_VALUE
            every { context.isPowerSaveMode() } returns powerSave

            val settings = mockk<AppSettings>(relaxed = true) {
                every { isReaderTranslationEnabled } returns translation
                every { isReaderTranslationShowTranslated } returns true
                every { isReaderSuperResolutionEnabled } returns superResolution
                every { isPagesPreloadEnabled } returns true
                every { readerThreads } returns 2
                every { readerPrefetchLimit } returns 6
                every { readerTranslationOcrEngine } returns ReaderOcrEngine.PADDLE
                every { readerTranslationMode } returns ReaderTranslationMode.LOCAL_ONLY
                every { readerTranslationOnnxModelId } returns "nllb_rtranslator_2_0_0"
                every { remoteTranslationConsentedEndpoints } returns emptySet()
            }

            val processor = mockk<ReaderPageTranslationProcessor> {
                coEvery { peekRendered(any(), any(), any(), any()) } coAnswers {
                    val p = firstArg<ContentPage>()
                    blockerStarted[p.id]?.let { started ->
                        started.complete(Unit)
                        blockerRelease[p.id]?.await()
                    }
                    val rendered = cachedRendered[p.id]
                    peekCounts.computeIfAbsent(p.id) { AtomicInteger(0) }.incrementAndGet()
                    if (rendered != null) {
                        lastPeekResult[p.id] = rendered
                    }
                    onPeekAfter[p.id]?.invoke()
                    rendered
                }
                coEvery { redrawOnUpscaledPage(any(), any(), any(), any()) } coAnswers {
                    redraw(arg<suspend () -> Uri?>(3))
                }
                every { clearPageCaches(any()) } returns Unit
                coEvery { clearAllCaches() } returns Unit
                coEvery { process(any(), any(), any(), any(), any(), any()) } coAnswers {
                    val p = firstArg<ContentPage>()
                    val sourceUri = secondArg<Uri>()
                    retranslateStarted[p.id]?.complete(Unit)
                    retranslateAllowFinish[p.id]?.await()
                    if (p.id in failPageIds) {
                        sourceUri
                    } else {
                        cachedRendered[p.id] = translatedUri
                        translatedUri
                    }
                }
            }
            controller = ReaderPageEnhancementController(settings, processor)
            val cache = mockk<LocalStorageCache>(relaxed = true) {
                coEvery { this@mockk[any()] } returns originalFile
            }
            val repo = mockk<CachingContentRepository>(relaxed = true) {
                every { source } returns TestSource
                coEvery { getPageUrl(any()) } answers { firstArg<ContentPage>().url }
            }
            val creationResult = mockk<ContentRepositoryFactory.CreationResult>(relaxed = true) {
                every { repository } returns repo
            }
            val repoFactory = mockk<ContentRepository.Factory> {
                every { createWithDiagnostics(TestSource) } returns creationResult
                every { create(TestSource) } returns repo
            }
            loader = PageLoader(
                context = context,
                lifecycle = lifecycle,
                okHttp = OkHttpClient(),
                cache = cache,
                imageLoader = mockk<ImageLoader>(relaxed = true),
                settings = settings,
                mangaRepositoryFactory = repoFactory,
                imageProxyInterceptor = mockk<ImageProxyInterceptor>(relaxed = true),
                downloadSlowdownDispatcher = mockk<DownloadSlowdownDispatcher>(relaxed = true),
                enhancementController = controller,
                srManager = srManager,
                preparedSrRuntime = preparedRuntime,
            )
        }

        fun peekCount(pageId: Long): Int = peekCounts[pageId]?.get() ?: 0

        suspend fun waitForState(pageId: Long, expected: TranslationLayerState) {
            while (controller.observeTranslationStateSnapshot().value.states[pageId]?.state != expected) {
                kotlinx.coroutines.delay(10L)
            }
        }

        suspend fun runStaleRetranslationFlow(
            scope: CoroutineScope,
            page: ContentPage,
            loadWhileInFlight: suspend () -> Unit,
        ) {
            val started = CompletableDeferred<Unit>()
            val allowFinish = CompletableDeferred<Unit>()
            retranslateStarted[page.id] = started
            retranslateAllowFinish[page.id] = allowFinish
            val retranslateJob = scope.async { loader.retranslate(page) }
            retranslateJob.invokeOnCompletion { cause ->
                if (!started.isCompleted) {
                    started.completeExceptionally(
                        AssertionError("retranslate finished before starting process (cause=$cause, state=${controller.observeTranslationStateSnapshot().value.states[page.id]})"),
                    )
                }
            }
            try {
                withTimeout(STEP_TIMEOUT_MS) { started.await() }
                loadWhileInFlight()
                allowFinish.complete(Unit)
                withTimeout(STEP_TIMEOUT_MS) { retranslateJob.await() }
            } finally {
                allowFinish.complete(Unit)
                retranslateStarted.remove(page.id)
                retranslateAllowFinish.remove(page.id)
            }
        }

        fun close() {
            blockerRelease.values.forEach { it.complete(Unit) }
            retranslateAllowFinish.values.forEach { it.complete(Unit) }
            job.cancel()
        }
    }

    private fun createHarness(
        parentContext: kotlin.coroutines.CoroutineContext,
        superResolution: Boolean = false,
    ) = Harness(parentContext, superResolution)

    private fun fileUri(file: File): Uri = mockk {
        every { scheme } returns "file"
        every { path } returns file.absolutePath
        every { schemeSpecificPart } returns file.absolutePath
        every { fragment } returns null
    }

    private data object TestSource : ContentSource {
        override val name: String = "TEST"
        override val locale: String = "en"
        override val contentType: ContentType = ContentType.MANGA
    }

    private companion object {
        // Only there to end a hung test. The first test of the class also pays for loading the mocked classes,
        // which took more than three seconds on a busy CI runner.
        const val STEP_TIMEOUT_MS = 15_000L
        const val TEST_TIMEOUT_MS = 60_000L
    }
}
