package org.skepsun.kototoro.list.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.prefs.ProgressIndicatorMode
import org.skepsun.kototoro.parsers.model.ContentState
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblingStatus

class ReadingStatusFallbackTest {

    private fun progress(percent: Float) = ReadingProgress(percent, 30, ProgressIndicatorMode.PERCENT_READ)

    @Test
    fun `ongoing publication stays reading when caught up`() {
        assertEquals(ScrobblingStatus.READING, deriveReadingStatus(null, progress(1f), ContentState.ONGOING))
        assertEquals(ScrobblingStatus.READING, deriveReadingStatus(null, progress(.5f), ContentState.ONGOING))
        assertNull(deriveReadingStatus(null, progress(0f), ContentState.ONGOING))
        assertNull(deriveReadingStatus(null, null, ContentState.ONGOING))
    }

    @Test
    fun `finished and unknown publication retain their fallback`() {
        for (state in listOf(ContentState.FINISHED, null)) {
            assertEquals(ScrobblingStatus.COMPLETED, deriveReadingStatus(null, progress(1f), state))
        }
    }

    @Test
    fun `persisted status always wins including explicitly completed ongoing titles`() {
        for (status in ScrobblingStatus.entries) {
            assertEquals(status, deriveReadingStatus(status, progress(1f), ContentState.ONGOING))
        }
    }
}
