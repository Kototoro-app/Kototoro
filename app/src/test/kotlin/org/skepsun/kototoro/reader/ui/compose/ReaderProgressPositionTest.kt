package org.skepsun.kototoro.reader.ui.compose

import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.prefs.ReaderMode
import org.skepsun.kototoro.core.prefs.ReaderProgressPosition
import org.skepsun.kototoro.core.prefs.ReaderSideProgressSettings

class ReaderProgressPositionTest {

    @Test
    fun `only selected reading modes use the side bar`() {
        val selected = setOf(ReaderMode.STANDARD, ReaderMode.CONTINUOUS_HORIZONTAL)
        ReaderMode.entries.forEach { mode ->
            assertEquals(mode in selected, shouldUseReaderSideProgress(mode, selected, 300.dp, isTv = false))
        }
    }

    @Test
    fun `an empty selection uses the bottom bar in every mode`() {
        ReaderMode.entries.forEach { mode ->
            assertFalse(shouldUseReaderSideProgress(mode, emptySet(), 300.dp, isTv = false))
        }
    }

    @Test
    fun `short windows and TV still use the bottom bar`() {
        val selected = setOf(ReaderMode.WEBTOON)
        assertTrue(shouldUseReaderSideProgress(ReaderMode.WEBTOON, selected, 300.dp, isTv = false))
        assertFalse(shouldUseReaderSideProgress(ReaderMode.WEBTOON, selected, 120.dp, isTv = false))
        assertFalse(shouldUseReaderSideProgress(ReaderMode.WEBTOON, selected, 300.dp, isTv = true))
    }

    @Test
    fun `default webtoon layout reserves space for both chapter buttons and the wheel`() {
        val defaults = ReaderSideProgressSettings()
        assertEquals(ReaderProgressPosition.RIGHT, defaults.position)
        for (mode in listOf(ReaderMode.WEBTOON, ReaderMode.VERTICAL)) {
            assertTrue(shouldUseReaderSideProgress(mode, defaults.modes, 200.dp, isTv = false))
            assertFalse(shouldUseReaderSideProgress(mode, defaults.modes, 199.dp, isTv = false))
        }
    }

    @Test
    fun `old horizontal or vertical choices preserve the corresponding modes`() {
        assertEquals(emptySet<ReaderMode>(), ReaderSideProgressSettings.modesFromLegacyPosition("BOTTOM"))
        assertEquals(ReaderMode.entries.toSet(), ReaderSideProgressSettings.modesFromLegacyPosition("LEFT"))
        assertEquals(ReaderSideProgressSettings.defaultModes, ReaderSideProgressSettings.modesFromLegacyPosition("AUTO"))
    }

    @Test
    fun `without a side bar the floating column and the title keep their place`() {
        ReaderProgressPosition.entries.forEach { position ->
            val placement = resolveReaderFloatingPlacement(sideProgressActive = false, sideProgressPosition = position)
            assertFalse(placement.onStart)
            assertEquals(62.dp, placement.titleBottomInset)
        }
    }

    @Test
    fun `a visible ruler raises the title and floating tools together above both rows`() {
        val placement = resolveReaderFloatingPlacement(
            sideProgressActive = false,
            sideProgressPosition = ReaderProgressPosition.RIGHT,
            horizontalProgressVisible = true,
        )
        assertEquals(104.dp, placement.titleBottomInset)
        assertEquals(placement.titleBottomInset, placement.controlsBottomInset)
    }

    @Test
    fun `a side bar moves the floating column to the opposite side and drops the title`() {
        val barOnRight = resolveReaderFloatingPlacement(sideProgressActive = true, sideProgressPosition = ReaderProgressPosition.RIGHT)
        assertTrue(barOnRight.onStart)
        assertEquals(16.dp, barOnRight.titleBottomInset)
        val barOnLeft = resolveReaderFloatingPlacement(sideProgressActive = true, sideProgressPosition = ReaderProgressPosition.LEFT)
        assertFalse(barOnLeft.onStart)
        assertEquals(16.dp, barOnLeft.titleBottomInset)
    }
}
