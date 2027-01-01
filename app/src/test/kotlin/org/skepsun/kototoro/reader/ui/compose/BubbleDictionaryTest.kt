package org.skepsun.kototoro.reader.ui.compose

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class BubbleDictionaryTest {
    @Test
    fun `uses separate CJK models instead of passing regional tags to the Latin recognizer`() {
        assertEquals("zh", normalizeBubbleScript("zh-Hant-TW"))
        assertEquals("ja", normalizeBubbleScript("ja_JP"))
        assertEquals("ko", normalizeBubbleScript("ko-KR"))
        assertEquals("en", normalizeBubbleScript("fr-FR"))
    }

    @Test
    fun `lens inside visible right half maps to original cropped page coordinates`() {
        val page = IntSize(1000, 800)
        val croppedRight = IntRect(500, 100, 900, 700)
        val display = Rect(-100f, 50f, 700f, 1250f)
        assertEquals(Rect(.55f, .1875f, .65f, .3125f),
            visiblePageFraction(Rect(0f,150f,200f,350f), display, croppedRight, page))
        assertNull(visiblePageFraction(Rect(800f,0f,900f,150f), display, croppedRight, page))
    }
}
