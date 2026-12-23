package org.skepsun.kototoro.reader.domain

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class ReaderTranslationStateStoreTest {

    @Test
    fun `stale page switch and progress calculation never write back runningCount after cancelAll`() = runTest {
        val pagesByChapter = mapOf(
            1L to listOf(10L, 11L),
            2L to listOf(20L, 21L),
        )
        val store = ReaderTranslationStateStore { chapterId -> pagesByChapter[chapterId].orEmpty() }

        // Initial snapshot: page 10 is GENERATING on chapter 1.
        store.applySnapshot(
            snapshot = TranslationLayerStateSnapshot(
                states = mapOf(10L to TranslationLayerStateEvent(10L, TranslationLayerState.GENERATING)),
                version = 1L,
            ),
            chapterId = 1L,
            currentPageId = 10L,
            contextVersion = 1L,
        )
        store.state.value.chapterProgress?.runningCount shouldBe 1
        store.state.value.currentPageState shouldBe TranslationLayerState.GENERATING

        // A newer context switches to page 11 on chapter 1 before cancelAll arrives.
        val newerContext = store.updateContext(chapterId = 1L, currentPageId = 11L, contextVersion = 2L)
        newerContext.currentPageId shouldBe 11L
        newerContext.chapterProgress?.runningCount shouldBe 1

        // cancelAll snapshot arrives (version 2): page 10 is IDLE.
        store.applySnapshot(
            snapshot = TranslationLayerStateSnapshot(
                states = mapOf(10L to TranslationLayerStateEvent(10L, TranslationLayerState.IDLE)),
                version = 2L,
            ),
            chapterId = null,
            currentPageId = null,
        )
        store.state.value.chapterProgress shouldBe null
        store.state.value.currentPageState shouldBe TranslationLayerState.IDLE

        // A delayed older context computation (contextVersion = 1) is ignored.
        val staleResult = store.updateContext(chapterId = 1L, currentPageId = 10L, contextVersion = 1L)
        staleResult.currentPageId shouldBe 11L
        staleResult.chapterProgress shouldBe null
        staleResult.currentPageState shouldBe TranslationLayerState.IDLE

        // A newer context update (contextVersion = 3) recomputes from the store's latest IDLE snapshot.
        val freshResult = store.updateContext(chapterId = 1L, currentPageId = 10L, contextVersion = 3L)
        freshResult.currentPageState shouldBe TranslationLayerState.IDLE
        freshResult.chapterProgress shouldBe null

        // A delayed older snapshot (version = 1) is ignored and cannot restore runningCount = 1.
        store.applySnapshot(
            snapshot = TranslationLayerStateSnapshot(
                states = mapOf(10L to TranslationLayerStateEvent(10L, TranslationLayerState.GENERATING)),
                version = 1L,
            ),
            chapterId = 1L,
            currentPageId = 10L,
        )
        store.state.value.currentPageState shouldBe TranslationLayerState.IDLE
        store.state.value.chapterProgress shouldBe null
    }

    @Test
    fun `settled READY and FAILED states and reload nonces are retained across chapter switches`() = runTest {
        val pagesByChapter = mapOf(
            1L to listOf(1L, 2L),
            2L to listOf(3L),
        )
        val store = ReaderTranslationStateStore { chapterId -> pagesByChapter[chapterId].orEmpty() }
        store.applySnapshot(
            snapshot = TranslationLayerStateSnapshot(
                states = mapOf(
                    1L to TranslationLayerStateEvent(1L, TranslationLayerState.READY, producedNewImage = true),
                    2L to TranslationLayerStateEvent(2L, TranslationLayerState.FAILED),
                ),
                reloadVersions = mapOf(1L to 1L),
                version = 1L,
            ),
            chapterId = 1L,
            currentPageId = 1L,
            contextVersion = 1L,
        )
        store.reloadNonce(1L) shouldBe 1L
        store.state.value.chapterProgress?.readyCount shouldBe 1
        store.state.value.chapterProgress?.failedCount shouldBe 1

        // Leave chapter 1 for chapter 2.
        store.syncContext { 2L to 3L }
        store.state.value.chapterId shouldBe 2L
        store.state.value.currentPageState shouldBe TranslationLayerState.IDLE

        // Return to chapter 1: READY, FAILED, reloadNonce, and progress all remain intact.
        store.syncContext { 1L to 1L }
        store.state.value.currentPageState shouldBe TranslationLayerState.READY
        store.state.value.chapterProgress?.readyCount shouldBe 1
        store.state.value.chapterProgress?.failedCount shouldBe 1
        store.reloadNonce(1L) shouldBe 1L

        store.syncContext { 1L to 2L }
        store.state.value.currentPageState shouldBe TranslationLayerState.FAILED
    }

    @Test
    fun `captureContext and syncContext preserve P2 across threads when A pauses after reading P1`() {
        val pagesByChapter = mapOf(
            1L to listOf(10L),
            2L to listOf(20L),
        )
        val store = ReaderTranslationStateStore { chapterId -> pagesByChapter[chapterId].orEmpty() }
        store.applySnapshot(
            snapshot = TranslationLayerStateSnapshot(
                states = mapOf(
                    10L to TranslationLayerStateEvent(10L, TranslationLayerState.GENERATING),
                    20L to TranslationLayerStateEvent(20L, TranslationLayerState.FAILED),
                ),
                version = 1L,
            ),
            chapterId = null,
            currentPageId = null,
        )

        val currentState = AtomicReference(1L to 10L)
        val threadAReadCount = AtomicInteger(0)
        val aCapturedP1 = CountDownLatch(1)
        val bPublishedP2 = CountDownLatch(1)
        val aFailure = AtomicReference<Throwable?>(null)
        val aCaptured = AtomicReference<TranslationContextSnapshot?>(null)
        val aApplied = AtomicReference<ReaderTranslationDerivedState?>(null)

        val threadA = Thread {
            try {
                val captured = store.captureContext {
                    threadAReadCount.incrementAndGet()
                    currentState.get()
                }
                aCaptured.set(captured)
                aCapturedP1.countDown()
                check(bPublishedP2.await(5, TimeUnit.SECONDS)) { "Timed out waiting for thread B to publish P2" }
                aApplied.set(store.applyContext(captured))
            } catch (t: Throwable) {
                aFailure.set(t)
                aCapturedP1.countDown()
            }
        }

        threadA.start()
        try {
            check(aCapturedP1.await(5, TimeUnit.SECONDS)) { "Timed out waiting for thread A to capture P1" }
            threadAReadCount.get() shouldBe 1
            aCaptured.get()?.chapterId shouldBe 1L
            aCaptured.get()?.currentPageId shouldBe 10L

            // Thread B switches to chapter 2 / page 20 and publishes through the production syncContext entry.
            currentState.set(2L to 20L)
            val bDerived = store.syncContext { currentState.get() }
            bDerived.chapterId shouldBe 2L
            bDerived.currentPageId shouldBe 20L
            bDerived.currentPageState shouldBe TranslationLayerState.FAILED
            bDerived.chapterProgress?.chapterId shouldBe 2L
            bDerived.chapterProgress?.failedCount shouldBe 1
            bDerived.chapterProgress?.runningCount shouldBe 0
            (bDerived.contextVersion > checkNotNull(aCaptured.get()).contextVersion) shouldBe true
        } finally {
            bPublishedP2.countDown()
        }

        threadA.join(5_000L)
        aFailure.get() shouldBe null

        // Thread A's delayed applyContext for P1 must not overwrite P2 or chapter 2 progress.
        val afterA = aApplied.get()
        afterA?.chapterId shouldBe 2L
        afterA?.currentPageId shouldBe 20L
        afterA?.currentPageState shouldBe TranslationLayerState.FAILED
        afterA?.chapterProgress?.chapterId shouldBe 2L
        afterA?.chapterProgress?.failedCount shouldBe 1
        afterA?.chapterProgress?.runningCount shouldBe 0

        // A subsequent snapshot without contextVersion must keep chapter 2 / page 20 and its progress.
        val (afterSnap, _) = store.applySnapshot(
            snapshot = TranslationLayerStateSnapshot(
                states = mapOf(
                    10L to TranslationLayerStateEvent(10L, TranslationLayerState.GENERATING),
                    20L to TranslationLayerStateEvent(20L, TranslationLayerState.READY),
                ),
                version = 2L,
            ),
            chapterId = 1L,
            currentPageId = 10L,
        )
        afterSnap.chapterId shouldBe 2L
        afterSnap.currentPageId shouldBe 20L
        afterSnap.currentPageState shouldBe TranslationLayerState.READY
        afterSnap.chapterProgress?.chapterId shouldBe 2L
        afterSnap.chapterProgress?.readyCount shouldBe 1
        afterSnap.chapterProgress?.runningCount shouldBe 0
    }
}
