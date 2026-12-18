package org.skepsun.kototoro.reader.ui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderSeekPreviewTest {
    @Test
    fun localThumbnailDoesNotWaitForNetworkSettle() = runTest {
        val image = resolveSeekPreview(true, { "cached" }, { error("unexpected download") })
        assertEquals("cached", image)
        assertEquals(0L, currentTime)
    }

    @Test
    fun pagerPlaceholderNeverDownloadsOnMiss() = runTest {
        assertNull(resolveSeekPreview<String>(false, { null }, { error("unexpected download") }))
        assertEquals(0L, currentTime)
    }

    @Test
    fun skippedRemotePagesAreCancelledBeforeDownloading() = runTest {
        val requests = mutableListOf<Int>()
        val skipped = launch { resolveSeekPreview(true, { null }, { requests.add(1) }) }
        advanceTimeBy(80)
        skipped.cancel()
        resolveSeekPreview(true, { null }, { requests.add(2) })
        assertEquals(listOf(2), requests)
    }
}
