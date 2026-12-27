package org.skepsun.kototoro.reader.translate.domain

import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import androidx.compose.ui.geometry.Rect as Clip
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.BuildConfig
import org.skepsun.kototoro.core.dictionary.BookDictionary
import org.skepsun.kototoro.core.dictionary.DictPair
import org.skepsun.kototoro.core.dictionary.TranslationDictionaryRepository
import org.skepsun.kototoro.reader.ui.compose.visiblePageFraction

class ReaderNameReviewTest {
    @Test
    fun onlyStandardReaderOutsideIncognito() {
        assertEquals(BuildConfig.FLAVOR == "standard", nameReviewAllowed(false))
        assertEquals(false, nameReviewAllowed(null))
        assertEquals(false, nameReviewAllowed(true))
    }

    @Test
    fun invalidatedPageOrBookNeverPublishes() = runTest {
        val book = BookDictionary("book", listOf(DictPair("春", "小春")))
        val review = NameReview.prepare(
            NameReviewPage(
                "rev", "book", book, "ja", "zh",
                translated = true, focused = true, visible = true, incognito = false, pure = false, gemmaReady = true,
                lines = listOf(NameReviewLine(3, "春、こっちだよ！", "春天，这边！", true, false)),
            ),
        )
        val engine = mockk<OnnxReaderTranslationEngine>()
        val repository = mockk<TranslationDictionaryRepository>()
        var focused = false
        var sameImage = true
        var dictionary = book
        every { engine.canReviewNames() } returns true
        coEvery { repository.get("book") } answers { dictionary }
        coEvery { engine.reviewName(any(), any()) } coAnswers {
            dictionary = book.copy(updatedAt = 1)
            """{"decision":"keep","evidence":[1]}"""
        }
        val session = ReaderNameReview(
            review, engine, mockk(), MutableStateFlow(0L), repository, book, { focused }, { sameImage },
        )
        assertNull(session.check(0))
        focused = true
        sameImage = false
        assertNull(session.check(0))
        coVerify(exactly = 0) { engine.reviewName(any(), any()) }
        sameImage = true
        assertNull(session.check(0))
        assertNull(session.check(0))
        coVerify(exactly = 1) { engine.reviewName(any(), any()) }
    }

    @Test
    fun clippedLongStripAndSplitPage() {
        val full = IntSize(400, 800)
        val right = IntRect(200, 0, 400, 800)
        val image = Clip(0f, -200f, 200f, 600f)
        assertEquals(
            Clip(.5f, .25f, 1f, .5f),
            visiblePageFraction(Clip(0f, 0f, 200f, 200f), image, right, full),
        )
        assertNull(visiblePageFraction(Clip(0f, 600f, 200f, 700f), image, right, full))
        assertNull(visiblePageFraction(Clip.Zero, image, right, full))
    }

    private fun box(x: Int, y: Int) = mockk<Rect> {
        left = x
        top = y
        right = x + 10
        bottom = y + 10
        every { isEmpty } returns false
        every { centerX() } returns x + 5
        every { centerY() } returns y + 5
        every { height() } returns 10
    }

    @Test
    fun onlyFullyVisibleDrawnBubblesInJapaneseOrderWithEffectiveTranslations() {
        val uri = mockk<Uri>()
        val frame = ReviewFrame(4, uri, "stamp", 0f, 0f, 1f, .5f)
        val boxes = listOf(box(20, 10), box(70, 10), box(10, 45), box(40, 30), box(60, 25))
        val page = EditableTranslationPage(
            uri, "base", "ja", "zh", boxes.map { BubbleInput(it, "春", false) },
            mapOf("春" to " 春天 "), corrections = mapOf(1 to "手改", 4 to ""),
            drawn = DrawnPage(uri, "stamp", "edit", 100, 100, boxes.indices.filter { it != 3 }.associateWith { boxes[it] }),
        )
        val lines = page.visibleLines(frame)
        assertEquals(listOf(1, 0, 4), lines.map { it.index })
        assertEquals(listOf("手改", "春天", ""), lines.map { it.shown })
        assertEquals(listOf(true, false, true), lines.map { it.edited })
        assertTrue(page.copy(drawn = null).visibleLines(frame).isEmpty())
    }

    @Test
    fun rejectedLayoutsAndSuppressedDuplicatesKeepOriginalIndex() {
        val bitmap = mockk<Bitmap> {
            every { width } returns 100
            every { height } returns 100
        }
        val renderer = ReaderBubbleRenderCoordinator(
            isLikelyGarbledText = { it == "garbled" },
            shouldSuppressRenderedBubble = { _, shown, _ -> shown == "hidden" },
            isLikelySpeechBubbleRegion = { _, _ -> true },
            prepareTranslatedBubble = { input, shown, _, _, _ ->
                if (shown == "no layout") null else PreparedBubble(input.rect, 0, 10, 10, null, null)
            },
            qualityFilterEnabled = { true },
            log = {},
        )
        val inputs = List(5) { BubbleInput(box(10, 10), "春", false) }
        val prepared = renderer.prepareBubbles(
            inputs, mapOf("春" to "春天"), "zh", bitmap,
            mapOf(0 to "", 1 to "garbled", 2 to "hidden", 3 to "no layout"),
        )
        assertEquals(4, prepared.preparedBubbles.single().inputIndex)
    }
}
