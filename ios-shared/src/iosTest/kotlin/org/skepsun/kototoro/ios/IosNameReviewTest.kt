package org.skepsun.kototoro.ios

import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.skepsun.kototoro.core.dictionary.BookDictionary
import org.skepsun.kototoro.core.dictionary.DictPair
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class IosNameReviewTest {
    private fun page(
        incognito: Boolean = false,
        pure: Boolean = false,
        ready: Boolean = true,
        unchanged: suspend () -> Boolean = { true },
    ) = IosNameReview(
        "session-secret", BookDictionary("book-secret", listOf(DictPair("春", "小春"), DictPair("秋", "小秋", true))),
        "ja", "zh-Hans",
        listOf(
            IosReviewLine(6, "春、手直し", "edited-secret", true),
            IosReviewLine(3, "秋だ。", "秋天到了。", false),
            IosReviewLine(9, "春、こっちだよ！", "春天，这边！", false),
        ),
        incognito, pure, ready, emptyFlow(), unchanged,
    )

    private class Fake(val reply: () -> String) : IosLanguageModel {
        var calls = 0
        override fun answer(prompt: String, completion: (String?, String?) -> Unit) {
            calls++
            assertFalse("secret" in prompt)
            assertFalse("手直し" in prompt)
            completion(reply(), null)
        }
    }

    @Test
    fun onlySelectedBubbleAndRealEvidenceAreReturned() = runBlocking {
        val review = page()
        assertEquals(128, review.maxOutputTokens)
        assertEquals(9, review.candidates.single().focus.index)
        val model = Fake { """{"decision":"replace","old":"春天","evidence":[1,2]}""" }
        val result = review.check(0, model)
        assertEquals("PREVIEW", result.status)
        assertEquals("小春，这边！", result.proposed)
        assertEquals(listOf(3, 9), result.evidence.map { it.index })
        assertEquals(1, model.calls)
    }

    @Test
    fun unavailableClosedOrChangedPagesCannotPublish() = runBlocking {
        val model = Fake { error("Must not run") }
        for (blocked in listOf(page(incognito = true), page(pure = true), page(ready = false))) {
            assertEquals("NOT_READY", blocked.check(0, model).status)
        }
        assertEquals("STALE", page().apply { close() }.check(0, model).status)
        assertEquals("STALE", page { false }.check(0, model).status)
        assertEquals(0, model.calls)
        var current = true
        val review = page { current }
        val result = review.check(0, Fake {
            current = false
            """{"decision":"replace","old":"春天","evidence":[2]}"""
        })
        assertEquals("STALE", result.status)
        assertNull(result.proposed)
    }
}
