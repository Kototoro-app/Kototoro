package org.skepsun.kototoro.favourites.ui.categories.compose

import androidx.compose.ui.graphics.Color
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.details.ui.pager.chapters.compose.chapterThumbnailAsyncPlaceholderColor
import org.skepsun.kototoro.details.ui.pager.chapters.compose.chapterThumbnailWaitingPlaceholderColor

class PlaceholderDimmingPolicyTest {

    @Test
    fun `cover stack placeholder avoids double-dimming when rendered through AsyncImage alpha`() {
        val base = Color(0xFF405060)

        assertNull(coverStackPlaceholderColor(base, 1f))

        val rear = requireNotNull(coverStackPlaceholderColor(base, 0.6f))
        assertEquals(base, rear)
        assertEquals(0.6f, rear.alpha * 0.6f, 1e-5f)

        val middle = requireNotNull(coverStackPlaceholderColor(base, 0.3f))
        assertEquals(base, middle)
        assertEquals(0.3f, middle.alpha * 0.3f, 1e-5f)
    }

    @Test
    fun `chapter thumbnail AsyncImage placeholder matches plain waiting box opacity on dimmed read cards`() {
        val surfaceVariant = Color(0xFF282A30)

        assertNull(chapterThumbnailAsyncPlaceholderColor(surfaceVariant, 1f))
        assertNull(chapterThumbnailWaitingPlaceholderColor(surfaceVariant, 1f))

        val readAlpha = 0.6f
        val asyncColor = requireNotNull(chapterThumbnailAsyncPlaceholderColor(surfaceVariant, readAlpha))
        val waitingColor = requireNotNull(chapterThumbnailWaitingPlaceholderColor(surfaceVariant, readAlpha))

        // AsyncImage multiplies painter alpha by `readAlpha`; waiting Box draws directly with alpha = 1f.
        // Compose Color quantizes sRGB alpha to 8-bit channels (1/255 ≈ 0.004).
        assertEquals(0.5f, asyncColor.alpha, 0.005f)
        assertEquals(0.30f, asyncColor.alpha * readAlpha, 0.005f)
        assertEquals(0.30f, waitingColor.alpha, 0.005f)
        assertEquals(waitingColor.alpha, asyncColor.alpha * readAlpha, 0.005f)
    }
}
