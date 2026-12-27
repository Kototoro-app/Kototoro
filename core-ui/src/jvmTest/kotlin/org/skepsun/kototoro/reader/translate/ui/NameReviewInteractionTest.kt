package org.skepsun.kototoro.reader.translate.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.skepsun.kototoro.core.dictionary.BookDictionary
import org.skepsun.kototoro.core.dictionary.DictPair
import org.skepsun.kototoro.reader.translate.domain.NameReview
import org.skepsun.kototoro.reader.translate.domain.NameReviewLine
import org.skepsun.kototoro.reader.translate.domain.NameReviewPage
import org.skepsun.kototoro.reader.translate.domain.NameReviewStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NameReviewInteractionTest {
    private fun snapshot(id: String) = NameReview.prepare(
        NameReviewPage(
            id, "book", BookDictionary("book", listOf(DictPair("春", "小春"))), "ja", "zh",
            translated = true, focused = true, visible = true, incognito = false, pure = false, gemmaReady = true,
            lines = listOf(
                NameReviewLine(7, "春、こっちだよ！", "春天，这边！", true, false),
                NameReviewLine(3, "春、待って！", "春天，等等！", true, false),
            ),
        ),
    )

    @Test
    fun singleRequestAndPreview() = runBlocking {
        val review = snapshot("a")
        val state = NameReviewInteraction(review)
        var calls = 0
        repeat(2) {
            state.start(this, { index ->
                review.review(index, { "a" }) {
                    calls++
                    """{"decision":"replace","old":"春天","evidence":[1]}"""
                }
            }, { error("unexpected close") })
        }
        yield()
        assertEquals(1, calls)
        assertEquals("小春，这边！", state.result?.proposed)
        assertEquals("春天，这边！", review.candidates.first().focus.shown)
        assertEquals(7, state.result?.evidence?.single()?.index)
        state.select(1)
        assertNull(state.result)
        state.cancel()
        assertFalse(state.running)
    }

    @Test
    fun changingCandidateDropsLateAnswerEvenAfterReturn() = runBlocking {
        val review = snapshot("a")
        val state = NameReviewInteraction(review)
        val late = review.review(0, { "a" }) { """{"decision":"keep","evidence":[1]}""" }
        val release = CompletableDeferred<Unit>()
        state.start(this, { withContext(NonCancellable) { release.await() }; late }, { error("unexpected close") })
        yield()
        state.select(1)
        state.select(0)
        release.complete(Unit)
        yield()
        assertNull(state.result)
        assertFalse(state.running)
    }

    @Test
    fun cancellationAndStaleRepliesNeverPublish() = runBlocking {
        val state = NameReviewInteraction(snapshot("a"))
        var closed = false
        state.start(this, { awaitCancellation() }, { closed = true })
        yield()
        state.cancel()
        yield()
        assertTrue(state.cancelled)
        assertFalse(closed)
        state.start(this, { snapshot("b").review(it, { "b" }) { """{"decision":"unknown"}""" } }, { closed = true })
        yield()
        assertTrue(closed)
        assertNull(state.result)
    }

    @Test
    fun cancellationFromTranslationCanBeRetried() = runBlocking {
        val review = snapshot("a")
        val state = NameReviewInteraction(review)
        state.start(this, { throw kotlinx.coroutines.CancellationException() }, {})
        yield()
        assertTrue(state.cancelled)
        state.start(this, { review.review(it, { "a" }) { """{"decision":"unknown"}""" } }, {})
        yield()
        assertFalse(state.cancelled)
        assertEquals(NameReviewStatus.INSUFFICIENT_EVIDENCE, state.result?.status)
    }
}
