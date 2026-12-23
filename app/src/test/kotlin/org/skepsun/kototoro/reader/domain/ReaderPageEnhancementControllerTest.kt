package org.skepsun.kototoro.reader.domain

import android.net.Uri
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.ReaderOcrEngine
import org.skepsun.kototoro.core.prefs.ReaderTranslationMode
import org.skepsun.kototoro.core.prefs.ReaderTranslationPipelineMode
import org.skepsun.kototoro.parsers.model.ContentPage
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.reader.translate.domain.ReaderPageTranslationProcessor
import org.skepsun.kototoro.reader.translate.domain.RemoteTranslationConsentRequest

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderPageEnhancementControllerTest {

    private var consentedEndpoints: Set<String> = setOf("CUSTOM|translation.invalid")
    private var apiEndpoint: String = "https://translation.invalid/v1/chat/completions"

    private val settings = mockk<AppSettings>(relaxed = true) {
        every { isReaderTranslationEnabled } returns true
        every { readerTranslationOcrEngine } returns ReaderOcrEngine.PADDLE
        every { readerTranslationPipelineMode } returns ReaderTranslationPipelineMode.TWO_STAGE
        every { readerTranslationMode } returns ReaderTranslationMode.API_ONLY
        every { readerTranslationApiProviderPreset } returns "CUSTOM"
        every { readerTranslationApiEndpoint } answers { apiEndpoint }
        every { remoteTranslationConsentedEndpoints } answers { consentedEndpoints }
    }
    private val translationProcessor = mockk<ReaderPageTranslationProcessor> {
        coEvery { peekRendered(any(), any(), any(), any()) } returns null
    }
    private val controller = ReaderPageEnhancementController(settings, translationProcessor)

    @Test
    fun `content zip page is converted before translation`() = runTest {
        val sourceUri = uri("content+zip")
        val convertedUri = uri("file")

        val prepared = controller.preparePage(page, sourceUri) { convertedUri }

        prepared.translationSourceUri shouldBe convertedUri
        prepared.displayUri shouldBe convertedUri
        prepared.shouldScheduleTranslation shouldBe true
    }

    @Test
    fun `file zip page is converted before translation`() = runTest {
        val convertedUri = uri("file")

        val prepared = controller.preparePage(page, uri("file+zip")) { convertedUri }

        prepared.translationSourceUri shouldBe convertedUri
    }

    @Test
    fun `plain file page is not converted`() = runTest {
        val sourceUri = uri("file")

        val prepared = controller.preparePage(page, sourceUri) { error("must not convert $it") }

        prepared.translationSourceUri shouldBe sourceUri
    }

    @Test
    fun `translation bookKey is forwarded to processor and reflected in work signature`() = runTest {
        val sourceUri = uri("file")
        val renderedUri = uri("file")
        val bookKey = "TEST:42"
        coEvery { translationProcessor.process(any(), any(), any(), any(), any()) } returns renderedUri
        coEvery { translationProcessor.retranslateBubble(any(), any(), any(), any(), any()) } returns true

        val beforeSignature = controller.currentWorkSignature()
        controller.setTranslationLanguageContext(
            translatedLanguage = "en",
            sourceLanguage = "ja",
            branch = null,
            bookKey = bookKey,
        )
        val afterSignature = controller.currentWorkSignature()
        afterSignature shouldNotBe beforeSignature

        controller.preparePage(page, sourceUri) { error("must not convert $it") }
        controller.scheduleTranslation(page, this, source = { sourceUri }) {}
        advanceUntilIdle()
        controller.retranslateBubble(page.id, 0, "orig", "corrected") shouldBe true

        coVerify { translationProcessor.peekRendered(page, sourceUri, any(), bookKey) }
        coVerify { translationProcessor.process(page, sourceUri, any(), any(), bookKey) }
        coVerify { translationProcessor.retranslateBubble(page.id, 0, "orig", "corrected", bookKey) }
    }

    @Test
    fun `auto translation with switch on and unconsented remote host blocks send and emits consent request`() = runTest {
        consentedEndpoints = emptySet()
        val sourceUri = uri("file")
        val requests = mutableListOf<RemoteTranslationConsentRequest>()
        val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            controller.observeRemoteTranslationConsentRequired().collect { requests += it }
        }

        val prepared = controller.preparePage(page, sourceUri) { error("must not convert $it") }
        prepared.shouldScheduleTranslation shouldBe false
        prepared.state shouldBe TranslationLayerState.IDLE
        requests.size shouldBe 1
        requests.single().consentKey shouldBe "CUSTOM|translation.invalid"

        controller.scheduleTranslation(page, this, source = { sourceUri }) {}
        advanceUntilIdle()
        coVerify(exactly = 0) { translationProcessor.process(any(), any(), any(), any(), any()) }
        collectJob.cancel()
    }

    @Test
    fun `switching to a new host while switch is on blocks sending and re-requests consent`() = runTest {
        val sourceUri = uri("file")
        val renderedUri = uri("file")
        coEvery { translationProcessor.process(any(), any(), any(), any(), any()) } returns renderedUri

        val initialPrepared = controller.preparePage(page, sourceUri) { error("must not convert $it") }
        initialPrepared.shouldScheduleTranslation shouldBe true

        apiEndpoint = "https://new-host.example/v1/chat/completions"
        val requests = mutableListOf<RemoteTranslationConsentRequest>()
        val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            controller.observeRemoteTranslationConsentRequired().collect { requests += it }
        }

        val afterSwitch = controller.preparePage(page, sourceUri) { error("must not convert $it") }
        afterSwitch.shouldScheduleTranslation shouldBe false
        afterSwitch.state shouldBe TranslationLayerState.IDLE
        requests.size shouldBe 1
        requests.single().normalizedHost shouldBe "new-host.example"
        requests.single().consentKey shouldBe "CUSTOM|new-host.example"

        controller.scheduleTranslation(page, this, source = { sourceUri }) {}
        advanceUntilIdle()
        coVerify(exactly = 0) { translationProcessor.process(any(), any(), any(), any(), any()) }
        collectJob.cancel()
    }

    @Test
    fun `already consented provider and host proceeds immediately without emitting consent request`() = runTest {
        val sourceUri = uri("file")
        val renderedUri = uri("file")
        coEvery { translationProcessor.process(any(), any(), any(), any(), any()) } returns renderedUri
        val requests = mutableListOf<RemoteTranslationConsentRequest>()
        val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            controller.observeRemoteTranslationConsentRequired().collect { requests += it }
        }

        val prepared = controller.preparePage(page, sourceUri) { error("must not convert $it") }
        prepared.shouldScheduleTranslation shouldBe true
        requests.size shouldBe 0

        controller.scheduleTranslation(page, this, source = { sourceUri }) {}
        advanceUntilIdle()
        coVerify(exactly = 1) { translationProcessor.process(page, sourceUri, any(), any(), any()) }
        requests.size shouldBe 0
        collectJob.cancel()
    }

    @Test
    fun `explicit translation refresh reuses supplied source and requests new text`() = runTest {
        val original = uri("file")
        val rendered = uri("file")
        every { translationProcessor.clearPageCaches(page.id) } returns Unit
        coEvery { translationProcessor.process(page, original, any(), any(), any(), true) } returns rendered
        var updates = 0
        controller.scheduleTranslation(page, this, forceRefresh = true, source = { original }) { updates++ }?.join()
        updates shouldBe 1
        coVerify(exactly = 1) { translationProcessor.process(page, original, false, any(), null, true) }
    }

    @Test
    fun `refresh does not fetch original before consent`() = runTest {
        consentedEndpoints = emptySet()
        var loaded = false
        controller.scheduleTranslation(page, this, forceRefresh = true, source = {
            loaded = true
            uri("file")
        }) {} shouldBe null
        loaded shouldBe false
    }

    @Test
    fun `replacing a running translation keeps the new job registered and only publishes its result`() = runTest {
        val original = uri("file")
        val rendered = uri("file")
        every { translationProcessor.clearPageCaches(page.id) } returns Unit
        coEvery { translationProcessor.process(page, original, false, any(), null, true) } returns rendered
        var updates = 0
        val first = controller.scheduleTranslation(page, this, source = { kotlinx.coroutines.awaitCancellation() }) {
            updates++
        }
        advanceUntilIdle()
        val replacement = controller.scheduleTranslation(page, this, true, { original }) { updates++ }
        controller.scheduleTranslation(page, this, source = { original }) { updates++ } shouldBe replacement
        advanceUntilIdle()
        first?.isCancelled shouldBe true
        updates shouldBe 1
    }

    @Test
    fun `work signature ignores unused backend settings for the active translation mode`() {
        var mode = ReaderTranslationMode.API_ONLY
        var pipelineMode = ReaderTranslationPipelineMode.TWO_STAGE
        var onnx = "nllb_rtranslator_2_0_0"
        var preset = "CUSTOM"
        var model = "gpt-4o-mini"
        var e2ePreset = "GEMINI"
        var e2eEndpoint = "https://e2e.invalid/v1"
        var e2eModel = "gemini-2.0-flash"
        var ocrEngine = ReaderOcrEngine.PADDLE
        var apiKey = "secret-std-key"
        var e2eKey = "secret-e2e-key"
        every { settings.readerTranslationPipelineMode } answers { pipelineMode }
        every { settings.readerTranslationMode } answers { mode }
        every { settings.readerTranslationOnnxModelId } answers { onnx }
        every { settings.readerTranslationApiProviderPreset } answers { preset }
        every { settings.readerTranslationApiModel } answers { model }
        every { settings.readerTranslationApiKey } answers { apiKey }
        every { settings.readerE2eApiProviderPreset } answers { e2ePreset }
        every { settings.readerE2eApiEndpoint } answers { e2eEndpoint }
        every { settings.readerE2eApiModel } answers { e2eModel }
        every { settings.readerE2eApiKey } answers { e2eKey }
        every { settings.readerTranslationOcrEngine } answers { ocrEngine }

        val apiBaseline = controller.currentWorkSignature()
        apiBaseline.contains(apiKey) shouldBe false
        apiKey = "secret-std-key-changed"
        controller.currentWorkSignature() shouldBe apiBaseline
        e2eEndpoint = "https://e2e-unused.invalid/v1"
        controller.currentWorkSignature() shouldBe apiBaseline
        onnx = "hy_mt_v1_0_0_beta"
        controller.currentWorkSignature() shouldBe apiBaseline
        model = "gemini-2.5-flash"
        controller.currentWorkSignature() shouldNotBe apiBaseline

        mode = ReaderTranslationMode.LOCAL_ONLY
        val localBaseline = controller.currentWorkSignature()
        preset = "GEMINI"
        apiEndpoint = "https://other.invalid/v1/chat/completions"
        model = "other-model"
        controller.currentWorkSignature() shouldBe localBaseline
        onnx = "nllb_rtranslator_2_0_0"
        controller.currentWorkSignature() shouldNotBe localBaseline

        mode = ReaderTranslationMode.LOCAL_FIRST
        val localFirstBaseline = controller.currentWorkSignature()
        apiEndpoint = "https://fallback.invalid/v1/chat/completions"
        controller.currentWorkSignature() shouldNotBe localFirstBaseline
        val afterEndpoint = controller.currentWorkSignature()
        onnx = "hy_mt_v1_0_0_beta"
        controller.currentWorkSignature() shouldNotBe afterEndpoint

        pipelineMode = ReaderTranslationPipelineMode.END_TO_END_API
        consentedEndpoints = setOf("GEMINI|e2e-unused.invalid")
        val e2eBaseline = controller.currentWorkSignature()
        e2eBaseline shouldNotBe afterEndpoint
        e2eBaseline.contains(e2eKey) shouldBe false
        e2eKey = "secret-e2e-key-changed"
        controller.currentWorkSignature() shouldBe e2eBaseline
        // Unrelated TWO_STAGE backend and OCR settings must not change the E2E work signature.
        mode = ReaderTranslationMode.API_ONLY
        onnx = "unrelated_onnx"
        preset = "OTHER"
        apiEndpoint = "https://unrelated.invalid/v1"
        model = "unrelated-model"
        ocrEngine = ReaderOcrEngine.MLKIT
        controller.currentWorkSignature() shouldBe e2eBaseline
        // Actual E2E fields must invalidate the work signature.
        e2eModel = "gemini-2.5-pro"
        controller.currentWorkSignature() shouldNotBe e2eBaseline
        val afterE2eModel = controller.currentWorkSignature()
        e2eEndpoint = "https://e2e-new.invalid/v1"
        controller.currentWorkSignature() shouldNotBe afterE2eModel
    }

    @Test
    fun `cancelAllTranslationTasks emits IDLE for generating jobs and never overwrites a replacement`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val original = uri("file")
        val rendered = uri("file")
        val events = mutableListOf<TranslationLayerState>()
        val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            controller.observeTranslationStatusUpdates().collect { events += it.state }
        }
        var attempt = 0
        coEvery { translationProcessor.process(page, original, any(), any(), any(), any()) } coAnswers {
            if (++attempt == 1) gate.await()
            rendered
        }

        val first = controller.scheduleTranslation(page, this, source = { original }) {}
        testScheduler.runCurrent()
        events shouldBe listOf(TranslationLayerState.GENERATING)

        controller.cancelAllTranslationTasks()
        first?.isCancelled shouldBe true
        events shouldBe listOf(TranslationLayerState.GENERATING, TranslationLayerState.IDLE)

        // Scheduling a replacement immediately after cancelAll must transition cleanly IDLE -> GENERATING -> READY.
        controller.scheduleTranslation(page, this, source = { original }) {}
        advanceUntilIdle()
        events shouldBe listOf(
            TranslationLayerState.GENERATING,
            TranslationLayerState.IDLE,
            TranslationLayerState.GENERATING,
            TranslationLayerState.READY,
        )
        collectJob.cancel()
    }

    @Test
    fun `rapid replacement cancels superseded jobs without emitting stale IDLE over the latest job`() = runTest {
        val original = uri("file")
        val rendered = uri("file")
        val events = mutableListOf<TranslationLayerState>()
        val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            controller.observeTranslationStatusUpdates().collect { events += it.state }
        }
        every { translationProcessor.clearPageCaches(page.id) } returns Unit
        var updates = 0
        var calls = 0
        coEvery { translationProcessor.process(page, original, any(), any(), any(), any()) } coAnswers {
            if (++calls < 3) awaitCancellation()
            rendered
        }

        val j1 = controller.scheduleTranslation(page, this, forceRefresh = true, source = { original }) { updates++ }
        testScheduler.runCurrent()
        val j2 = controller.scheduleTranslation(page, this, forceRefresh = true, source = { original }) { updates++ }
        testScheduler.runCurrent()
        val j3 = controller.scheduleTranslation(page, this, forceRefresh = true, source = { original }) { updates++ }
        advanceUntilIdle()

        j1?.isCancelled shouldBe true
        j2?.isCancelled shouldBe true
        j3?.isCompleted shouldBe true
        j3?.isCancelled shouldBe false
        updates shouldBe 1
        events.last() shouldBe TranslationLayerState.READY
        events.contains(TranslationLayerState.IDLE) shouldBe false
        collectJob.cancel()
    }

    @Test
    fun `slow consumer observes GENERATING blocks past 128 updates and still ends with zero runningCount after cancelAll`() = runTest {
        val resumeConsumer = CompletableDeferred<Unit>()
        val sawGenerating = CompletableDeferred<Unit>()
        val lastReloadVersions = HashMap<Long, Long>()
        var latestStates: Map<Long, TranslationLayerState> = emptyMap()

        fun runningCount(): Int = latestStates.values.count { it == TranslationLayerState.GENERATING }

        val collectorJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            controller.observeTranslationStateSnapshot().collect { snapshot ->
                val reconciled = reconcileTranslationSnapshot(snapshot, lastReloadVersions)
                latestStates = reconciled.statesByPageId
                if (reconciled.statesByPageId[1L] == TranslationLayerState.GENERATING && !sawGenerating.isCompleted) {
                    sawGenerating.complete(Unit)
                    resumeConsumer.await()
                }
            }
        }

        val original = uri("file")
        coEvery { translationProcessor.process(any(), any(), any(), any(), any(), any()) } coAnswers {
            kotlinx.coroutines.awaitCancellation()
        }

        // First page enters GENERATING and the consumer blocks immediately after observing it.
        controller.scheduleTranslation(ContentPage(1L, "p1.jpg", null, TestSource), this, source = { original }) {}
        testScheduler.runCurrent()
        sawGenerating.isCompleted shouldBe true
        runningCount() shouldBe 1

        // Accumulate 150 active pages (> SharedFlow capacity 128) while the consumer is blocked, then cancel all.
        for (id in 2L..150L) {
            controller.scheduleTranslation(ContentPage(id, "p$id.jpg", null, TestSource), this, source = { original }) {}
        }
        testScheduler.runCurrent()
        controller.cancelAllTranslationTasks()

        // Resume the slow consumer: authoritative conflated snapshot must leave every page out of GENERATING.
        resumeConsumer.complete(Unit)
        advanceUntilIdle()
        runningCount() shouldBe 0
        for (id in 1L..150L) {
            latestStates[id] shouldBe TranslationLayerState.IDLE
        }
        collectorJob.cancel()
    }

    @Test
    fun `mock processor fails with wrong fake API key and retries cleanly after key fix without changing work signature`() = runTest {
        val original = uri("file")
        val rendered = uri("file")
        var fakeApiKey = "bad-fake-key"
        every { settings.readerTranslationApiKey } answers { fakeApiKey }
        every { translationProcessor.clearPageCaches(page.id) } returns Unit
        coEvery { translationProcessor.process(page, original, any(), any(), any(), any()) } coAnswers {
            if (fakeApiKey == "bad-fake-key") original else rendered
        }

        val sigBefore = controller.currentWorkSignature()
        val lastReloadVersions = HashMap<Long, Long>()

        // First attempt with wrong fake API key fails cleanly.
        controller.scheduleTranslation(page, this, forceRefresh = true, source = { original }) {}?.join()
        val failedSnap = controller.observeTranslationStateSnapshot().value
        reconcileTranslationSnapshot(failedSnap, lastReloadVersions).statesByPageId[page.id] shouldBe TranslationLayerState.FAILED

        // Fixing the fake API key must not change the work signature (no secret in keys).
        fakeApiKey = "good-fake-key"
        controller.currentWorkSignature() shouldBe sigBefore

        // Retry succeeds and triggers reload version 1.
        controller.scheduleTranslation(page, this, forceRefresh = true, source = { original }) {}?.join()
        val firstReady = controller.observeTranslationStateSnapshot().value
        val rec1 = reconcileTranslationSnapshot(firstReady, lastReloadVersions)
        rec1.statesByPageId[page.id] shouldBe TranslationLayerState.READY
        rec1.reloadedPageIds shouldBe listOf(page.id)
        firstReady.reloadVersions[page.id] shouldBe 1L

        // A second refresh returning READY must bump reloadVersion to 2 so the UI reloads again.
        controller.scheduleTranslation(page, this, forceRefresh = true, source = { original }) {}?.join()
        val secondReady = controller.observeTranslationStateSnapshot().value
        val rec2 = reconcileTranslationSnapshot(secondReady, lastReloadVersions)
        rec2.statesByPageId[page.id] shouldBe TranslationLayerState.READY
        rec2.reloadedPageIds shouldBe listOf(page.id)
        secondReady.reloadVersions[page.id] shouldBe 2L
    }

    @Test
    fun `conditional task removal preserves replaced tasks and onRendered runs outside translationLock on another thread`() = runTest {
        val tasks = androidx.collection.LongSparseArray<String>()
        val firstRecord = "task-1"
        val secondRecord = "task-2"

        // expected == null must never remove a task installed later.
        tasks.put(1L, firstRecord)
        removeTaskIfMatches(tasks, 1L, null) shouldBe false
        tasks[1L] shouldBe firstRecord

        // Replaced task must not be removed by stale completion.
        tasks.put(1L, secondRecord)
        removeTaskIfMatches(tasks, 1L, firstRecord) shouldBe false
        tasks[1L] shouldBe secondRecord

        // Matching task is removed.
        removeTaskIfMatches(tasks, 1L, secondRecord) shouldBe true
        tasks[1L] shouldBe null

        // Cross-thread barrier proof: thread 1 blocks inside onRendered while thread 2 calls
        // cancelAllTranslationTasks() (which acquires translationLock). Would deadlock if locked.
        val original = uri("file")
        val rendered = uri("file")
        coEvery { translationProcessor.process(page, original, any(), any(), any(), any()) } returns rendered
        val onRenderedEntered = java.util.concurrent.CountDownLatch(1)
        val otherThreadAcquiredLock = java.util.concurrent.CountDownLatch(1)
        var onRenderedThreadName = ""
        var otherThreadName = ""
        val callbackJob = launch(kotlinx.coroutines.Dispatchers.IO) {
            controller.scheduleTranslation(page, this, source = { original }) {
                onRenderedThreadName = Thread.currentThread().name
                onRenderedEntered.countDown()
                check(otherThreadAcquiredLock.await(5, java.util.concurrent.TimeUnit.SECONDS)) {
                    "Timed out waiting for another thread to acquire translationLock"
                }
            }?.join()
        }
        try {
            check(onRenderedEntered.await(5, java.util.concurrent.TimeUnit.SECONDS)) {
                "onRendered did not run"
            }
            val otherThread = Thread {
                otherThreadName = Thread.currentThread().name
                controller.cancelAllTranslationTasks()
                otherThreadAcquiredLock.countDown()
            }
            otherThread.start()
            otherThread.join(5_000L)
            otherThreadAcquiredLock.count shouldBe 0L
            (onRenderedThreadName != otherThreadName) shouldBe true
        } finally {
            otherThreadAcquiredLock.countDown()
            callbackJob.join()
        }
    }

    @Test
    fun `disabled translation skips redundant IDLE snapshot updates`() = runTest {
        every { settings.isReaderTranslationEnabled } returns false
        val beforeVersion = controller.observeTranslationStateSnapshot().value.version
        controller.preparePage(ContentPage(10L, "p10.jpg", null, TestSource), uri("file")) { error("no convert") }
        controller.preparePage(ContentPage(11L, "p11.jpg", null, TestSource), uri("file")) { error("no convert") }
        controller.observeTranslationStateSnapshot().value.version shouldBe beforeVersion
    }

    @Test
    fun `reconcile handles coalesced READY false GENERATING multiple renders duplicate reads and invalidation without ABA`() = runTest {
        val lastReloadVersions = HashMap<Long, Long>()
        val original = uri("file")
        val rendered = uri("file")

        // 1. READY(true) -> READY(false) coalesced while consumer is paused still reloads once.
        val snapCoalescedCached = TranslationLayerStateSnapshot(
            states = mapOf(1L to TranslationLayerStateEvent(1L, TranslationLayerState.READY, producedNewImage = false)),
            reloadVersions = mapOf(1L to 1L),
            version = 2L,
        )
        reconcileTranslationSnapshot(snapCoalescedCached, lastReloadVersions).reloadedPageIds shouldBe listOf(1L)
        // Re-reading the same snapshot does not reload again.
        reconcileTranslationSnapshot(snapCoalescedCached, lastReloadVersions).reloadedPageIds shouldBe emptyList()

        // 2. READY(true) v2 -> GENERATING defers consumption; READY(false) v2 then triggers reload once.
        val snapGenerating = TranslationLayerStateSnapshot(
            states = mapOf(1L to TranslationLayerStateEvent(1L, TranslationLayerState.GENERATING)),
            reloadVersions = mapOf(1L to 2L),
            version = 3L,
        )
        reconcileTranslationSnapshot(snapGenerating, lastReloadVersions).reloadedPageIds shouldBe emptyList()
        lastReloadVersions[1L] shouldBe 1L
        val snapReadyAfterGen = TranslationLayerStateSnapshot(
            states = mapOf(1L to TranslationLayerStateEvent(1L, TranslationLayerState.READY, producedNewImage = false)),
            reloadVersions = mapOf(1L to 2L),
            version = 4L,
        )
        reconcileTranslationSnapshot(snapReadyAfterGen, lastReloadVersions).reloadedPageIds shouldBe listOf(1L)

        // 3. Multiple renders coalesced (v2 -> v5) reload only once.
        val snapMultiRender = TranslationLayerStateSnapshot(
            states = mapOf(1L to TranslationLayerStateEvent(1L, TranslationLayerState.READY, producedNewImage = false)),
            reloadVersions = mapOf(1L to 5L),
            version = 9L,
        )
        reconcileTranslationSnapshot(snapMultiRender, lastReloadVersions).reloadedPageIds shouldBe listOf(1L)
        reconcileTranslationSnapshot(snapMultiRender, lastReloadVersions).reloadedPageIds shouldBe emptyList()

        // 4. FAILED / IDLE advances marker without reloading.
        val snapFailed = TranslationLayerStateSnapshot(
            states = mapOf(1L to TranslationLayerStateEvent(1L, TranslationLayerState.FAILED)),
            reloadVersions = mapOf(1L to 6L),
            version = 10L,
        )
        reconcileTranslationSnapshot(snapFailed, lastReloadVersions).reloadedPageIds shouldBe emptyList()
        lastReloadVersions[1L] shouldBe 6L
        val snapReadyAfterFail = snapFailed.copy(
            states = mapOf(1L to TranslationLayerStateEvent(1L, TranslationLayerState.READY, producedNewImage = false)),
            version = 11L,
        )
        reconcileTranslationSnapshot(snapReadyAfterFail, lastReloadVersions).reloadedPageIds shouldBe emptyList()

        // 5. Real controller prune + invalidate never rolls back reloadVersion (no ABA).
        every { translationProcessor.clearPageCaches(page.id) } returns Unit
        coEvery { translationProcessor.process(page, original, any(), any(), any(), any()) } returns rendered
        coEvery { translationProcessor.clearAllCaches() } returns Unit
        val j1 = requireNotNull(controller.scheduleTranslation(page, this, source = { original }) {})
        j1.join()
        val snap1 = controller.observeTranslationStateSnapshot().value
        snap1.states[page.id]?.state shouldBe TranslationLayerState.READY
        val v1 = snap1.reloadVersions.getValue(page.id)
        controller.invalidateTranslationCaches()
        val j2 = requireNotNull(controller.scheduleTranslation(page, this, forceRefresh = true, source = { original }) {})
        j2.join()
        val snap2 = controller.observeTranslationStateSnapshot().value
        snap2.states[page.id]?.state shouldBe TranslationLayerState.READY
        val v2 = snap2.reloadVersions.getValue(page.id)
        (v2 > v1) shouldBe true
    }

    private fun uri(scheme: String) = mockk<Uri> {
        every { this@mockk.scheme } returns scheme
    }

    private val page = ContentPage(
        id = 1L,
        url = "page.jpg",
        preview = null,
        source = TestSource,
    )

    private data object TestSource : ContentSource {
        override val name: String = "TEST"
        override val locale: String = "en"
        override val contentType: ContentType = ContentType.MANGA
    }
}
