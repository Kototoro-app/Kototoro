package org.skepsun.kototoro.reader.translate.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReaderTextMergeTest {
    private val androidOptions = ReaderTextMerge.androidOptions(gapAllowance = 3f, columnBucketWidth = 24f)
    private val iosOptions = ReaderTextMerge.iosOptions(ReaderTextMerge.DEFAULT_SPACING)

    private fun rect(left: Int, top: Int, right: Int, bottom: Int) =
        TextRect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())

    private fun fragment(left: Int, top: Int, right: Int, bottom: Int, text: String) =
        TextMergeFragment(rect(left, top, right, bottom), text)

    @Test
    fun `default iOS spacing is Android 0_85 plus 3px and 24px column bucket`() {
        assertEquals(androidOptions, iosOptions)
        assertEquals(0.85f, iosOptions.spacing, 0f)
        assertEquals(3f, iosOptions.gapAllowance, 0f)
        assertEquals(24f, iosOptions.columnBucketWidth, 0f)
    }

    @Test
    fun `parallel vertical columns with 14px gap and 170px offset stay separate`() {
        val a = fragment(0, 0, 22, 200, "あ")
        val b = fragment(36, 170, 58, 370, "い")

        assertFalse(ReaderTextMerge.shouldMerge(a, b, androidOptions))
        assertFalse(ReaderTextMerge.shouldMerge(a, b, iosOptions))
        assertEquals(2, ReaderTextMerge.mergeFragments(listOf(a, b), "ja", androidOptions).size)
        assertEquals(2, ReaderTextMerge.mergeFragments(listOf(a, b), "ja", iosOptions).size)
    }

    @Test
    fun `independent 22 by 201 boxes with 21px gap stay separate`() {
        val a = fragment(0, 0, 22, 201, "あ")
        val b = fragment(43, 0, 65, 201, "い")

        assertFalse(ReaderTextMerge.shouldMerge(a, b, androidOptions))
        assertFalse(ReaderTextMerge.shouldMerge(a, b, iosOptions))
        assertEquals(2, ReaderTextMerge.mergeFragments(listOf(a, b), "ja", iosOptions).size)
    }

    @Test
    fun `same bubble vertical columns merge right to left`() {
        val left = fragment(0, 100, 30, 300, "左")
        val right = fragment(40, 100, 70, 300, "右")
        val merged = ReaderTextMerge.mergeFragments(listOf(left, right), "ja", iosOptions).single()

        assertEquals(rect(0, 100, 70, 300), merged.rect)
        assertEquals("右\n左", merged.text)
        assertEquals(TextDirectionHint.VERTICAL, merged.directionHint)
        assertEquals(listOf(0, 1), merged.indices)
    }

    @Test
    fun `same bubble horizontal rows merge top to bottom`() {
        val top = fragment(100, 100, 300, 122, "top")
        val bottom = fragment(100, 132, 300, 154, "bottom")
        val merged = ReaderTextMerge.mergeFragments(listOf(top, bottom), "en", iosOptions).single()

        assertEquals(rect(100, 100, 300, 154), merged.rect)
        assertEquals("top bottom", merged.text)
        assertEquals(TextDirectionHint.HORIZONTAL, merged.directionHint)
        assertEquals(listOf(0, 1), merged.indices)
    }

    @Test
    fun `mixed vertical and horizontal fragments do not merge`() {
        val vertical = fragment(0, 0, 22, 200, "あ")
        val horizontal = fragment(30, 90, 230, 112, "hello")

        assertFalse(ReaderTextMerge.shouldMerge(vertical, horizontal, iosOptions))
        assertEquals(2, ReaderTextMerge.mergeFragments(listOf(vertical, horizontal), "ja", iosOptions).size)
    }

    @Test
    fun `non-default spacing keeps adjusting the merge distance`() {
        val a = fragment(0, 100, 30, 300, "あ")
        val b = fragment(50, 100, 80, 300, "い")

        assertTrue(ReaderTextMerge.shouldMerge(a, b, iosOptions))
        assertFalse(ReaderTextMerge.shouldMerge(a, b, ReaderTextMerge.iosOptions(0.5f)))
        assertTrue(ReaderTextMerge.shouldMerge(a, b, ReaderTextMerge.iosOptions(1.5f)))
    }

    @Test
    fun `edge pruning splits a chain while touching columns stay together`() {
        val columns = listOf(
            fragment(200, 100, 230, 300, "a"),
            fragment(169, 100, 199, 300, "b"),
            fragment(135, 100, 165, 300, "c"),
            fragment(104, 100, 134, 300, "d"),
        )

        assertEquals(2, ReaderTextMerge.groupFragments(columns.map(::withSharedRect), iosOptions, keepDistance = 0f).size)
        assertEquals(1, ReaderTextMerge.groupFragments(columns.map(::withSharedRect), iosOptions, keepDistance = 0.1f).size)
    }

    @Test
    fun `direction inference falls back to shared rule instead of a vertical threshold`() {
        assertEquals(TextDirectionHint.UNKNOWN, inferTextDirectionHint(rect(0, 0, 10, 13)))
        assertEquals(TextDirectionHint.VERTICAL, inferTextDirectionHint(rect(0, 0, 10, 14)))
        assertEquals(TextDirectionHint.HORIZONTAL, inferTextDirectionHint(rect(0, 0, 14, 10)))
        assertEquals(TextDirectionHint.VERTICAL, inferTextDirectionHint(rect(0, 0, 10, 10), "a\nb"))
        assertEquals(TextDirectionHint.UNKNOWN, inferTextDirectionHint(null))

        val a = TextMergeFragment(rect(0, 100, 22, 300), "あ", directionHint = TextDirectionHint.UNKNOWN)
        val b = TextMergeFragment(rect(36, 100, 58, 300), "い", directionHint = TextDirectionHint.UNKNOWN)
        assertTrue(ReaderTextMerge.shouldMerge(a, b, iosOptions))
    }

    @Test
    fun `text rect centers keep Android floor pixel precision`() {
        val rect = TextRect(0f, 0f, 5f, 11f)

        assertEquals(2f, rect.centerX)
        assertEquals(5f, rect.centerY)
        assertEquals(2.5f, rect.exactCenterX)
        assertEquals(5.5f, rect.exactCenterY)
    }

    @Test
    fun `floor centers keep borderline columns merging like Android`() {
        val a = fragment(0, 100, 24, 300, "あ")
        val b = fragment(44, 100, 69, 300, "い")

        assertTrue(kotlin.math.abs(a.rect.exactCenterX - b.rect.exactCenterX) > 24f * 1.85f)
        assertTrue(ReaderTextMerge.shouldMerge(a, b, iosOptions))
    }

    @Test
    fun `degenerate and empty boxes are safe`() {
        val zero = TextMergeFragment(rect(10, 10, 10, 50), "a")
        val valid = fragment(10, 10, 32, 210, "b")
        assertFalse(ReaderTextMerge.shouldMerge(zero, valid, iosOptions))
        assertFalse(
            ReaderTextMerge.shouldMerge(
                TextMergeFragment(TextRect(10f, 10f, 5f, 50f), "a"),
                valid,
                iosOptions,
            ),
        )
        assertFalse(
            ReaderTextMerge.shouldMerge(
                TextMergeFragment(TextRect(Float.NaN, 0f, 10f, 10f), "a"),
                valid,
                iosOptions,
            ),
        )
        assertTrue(ReaderTextMerge.mergeFragments(emptyList(), "ja", iosOptions).isEmpty())
        val single = ReaderTextMerge.mergeFragments(listOf(zero), "ja", iosOptions).single()
        assertEquals("a", single.text)
    }

    @Test
    fun `noisy blocks are dropped as shared source noise while short dialogue is kept`() {
        assertTrue(ReaderTextFilter.isNoiseSourceText("......"))
        assertTrue(ReaderTextFilter.isNoiseSourceText("ああああああ"))
        assertFalse(ReaderTextFilter.isNoiseSourceText("今"))
        assertFalse(ReaderTextFilter.isNoiseSourceText("あっ..."))
        assertFalse(ReaderTextFilter.isNoiseSourceText("卒......"))
        assertFalse(ReaderTextFilter.isNoiseSourceText("......か......"))
    }

    private fun withSharedRect(fragment: TextMergeFragment): TextMergeFragment = fragment
}
