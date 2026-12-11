package org.skepsun.kototoro.main.domain

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.reader.ui.FULLY_READ_CHAPTER_ID

class ReadingResumeAvailabilityTest {

    @Test
    fun `another downloaded chapter does not enable resume`() = runTest {
        val local = mapOf(2L to "file:///download/2.cbz")
        assertNull(resolveOfflineResume(3L, false, { null }, local::get))
        assertEquals(ResumeDestination(null), resolveOfflineResume(2L, false, { null }, local::get))
    }

    @Test
    fun `the exact downloaded episode supplies a direct player URL`() = runTest {
        val videos = mapOf(7L to "content://downloads/episode7")
        assertEquals(
            ResumeDestination(null, "content://downloads/episode7"),
            resolveOfflineResume(7L, true, videos::get) { error("Must prefer the download index") },
        )
        assertNull(resolveOfflineResume(8L, true, videos::get) { null })
    }

    @Test
    fun `a linked local episode can be resumed without the video download index`() = runTest {
        val local = mapOf(-4L to "file:///imports/ep4.mkv")
        assertEquals(
            ResumeDestination(null, "file:///imports/ep4.mkv"),
            resolveOfflineResume(-4L, true, { null }, local::get),
        )
    }

    @Test
    fun `unknown and fully read targets do not fall back to the first download`() = runTest {
        for (id in listOf(null, 0L, FULLY_READ_CHAPTER_ID)) {
            assertNull(
                resolveOfflineResume(id, true, { error("Invalid target") }) { error("Invalid target") },
            )
        }
    }

    @Test
    fun `a missing file hides the only resume target`() = runTest {
        val local = mutableMapOf(2L to "file:///download/2.cbz")
        assertEquals(ResumeDestination(null), resolveOfflineResume(2L, false, { null }, local::get))
        local.remove(2L)
        assertNull(resolveOfflineResume(2L, false, { null }, local::get))
    }
}
