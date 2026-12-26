package org.skepsun.kototoro.bookmarks.domain

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.core.source.MihonModelRules
import java.io.File

class BookmarkSnapshotFilesTest {

    @TempDir
    lateinit var tempDir: File

    @Test
    fun `finds and deletes exact legacy snapshots without leaking or removing another chapter on the same page`() {
        val context = mockk<Context> {
            every { filesDir } returns tempDir
        }
        val source = "MIHON_6903152116398407246"
        val seriesUrl = "https://komga.example/api/v1/series/0S5MR89VZZ4XE"
        val ch1Url = "https://komga.example/api/v1/books/0S5MR89VZZ001"
        val ch2Url = "https://komga.example/api/v1/books/0S5MR89VZZ002"
        val legacy1 = MihonModelRules.legacyChapterId(ch1Url, source, seriesUrl)
        val legacy2 = MihonModelRules.legacyChapterId(ch2Url, source, seriesUrl)
        val new1 = MihonModelRules.chapterId(ch1Url, source, seriesUrl)
        val new2 = MihonModelRules.chapterId(ch2Url, source, seriesUrl)
        val legacyIds1 = MihonModelRules.legacyChapterIds(ch1Url, source, seriesUrl)
        val legacyIds2 = MihonModelRules.legacyChapterIds(ch2Url, source, seriesUrl)

        val bookmarksDir = File(tempDir, "bookmarks").apply { mkdirs() }
        val file1 = File(bookmarksDir, "manga_42_chapter_${legacy1}_page_5.jpg").apply {
            writeBytes(byteArrayOf(1, 2, 3, 4))
        }
        val file2 = File(bookmarksDir, "manga_42_chapter_${legacy2}_page_5.jpg").apply {
            writeBytes(byteArrayOf(5, 6, 7, 8))
        }

        // Exact fallback IDs resolve each chapter to its own snapshot on the same page number.
        assertEquals(file1, BookmarkSnapshotFiles.find(context, 42L, new1, 5, legacyIds1))
        assertEquals(file2, BookmarkSnapshotFiles.find(context, 42L, new2, 5, legacyIds2))

        // Without fallback IDs, never guess another chapter's snapshot on the same page.
        val missingNew1 = BookmarkSnapshotFiles.find(context, 42L, new1, 5)
        assertEquals(BookmarkSnapshotFiles.primary(context, 42L, new1, 5), missingNew1)
        assertFalse(missingNew1.exists())

        // Deleting with empty fallback IDs must never touch another chapter's legacy file.
        BookmarkSnapshotFiles.delete(context, 42L, new1, 5)
        assertTrue(file1.exists())
        assertTrue(file2.exists())

        // Deleting chapter 1 with its exact fallback IDs removes only chapter 1's snapshot, keeping chapter 2 intact.
        BookmarkSnapshotFiles.delete(context, 42L, new1, 5, legacyIds1)
        assertFalse(file1.exists())
        assertTrue(file2.exists())
    }
}
