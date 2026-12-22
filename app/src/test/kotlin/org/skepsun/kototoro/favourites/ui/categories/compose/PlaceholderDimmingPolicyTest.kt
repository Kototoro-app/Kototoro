package org.skepsun.kototoro.favourites.ui.categories.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.details.ui.pager.chapters.compose.chapterThumbnailAsyncPlaceholderColor
import org.skepsun.kototoro.details.ui.pager.chapters.compose.chapterThumbnailWaitingPlaceholderColor

class PlaceholderDimmingPolicyTest {

    @Test
    fun `cover stack dims the backing and transparent artwork in one layer`() {
        val base = Color(0xFF405060)
        for (opacity in listOf(0.6f, 0.3f, 1f)) {
            val expected = Modifier.alpha(opacity).clip(RoundedCornerShape(4.dp)).background(base)
            assertEquals(expected, Modifier.stackCoverSurface(base, opacity))
        }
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
