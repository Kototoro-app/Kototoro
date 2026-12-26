package org.skepsun.kototoro.bookmarks.domain

import android.content.Context
import java.io.File

/** Locates and removes local bookmark page snapshots using exact canonical and legacy chapter IDs only. */
object BookmarkSnapshotFiles {

    private fun dir(context: Context): File = File(context.filesDir, "bookmarks")

    fun primary(context: Context, mangaId: Long, chapterId: Long, page: Int): File =
        File(dir(context), "manga_${mangaId}_chapter_${chapterId}_page_${page}.jpg")

    fun find(
        context: Context,
        mangaId: Long,
        chapterId: Long,
        page: Int,
        fallbackChapterIds: Collection<Long> = emptyList(),
    ): File {
        val exact = primary(context, mangaId, chapterId, page)
        if (exact.exists() && exact.length() > 0L) return exact
        val folder = dir(context)
        for (fallbackId in fallbackChapterIds) {
            if (fallbackId == chapterId) continue
            val candidate = File(folder, "manga_${mangaId}_chapter_${fallbackId}_page_${page}.jpg")
            if (candidate.exists() && candidate.length() > 0L) return candidate
        }
        return exact
    }

    fun delete(
        context: Context,
        mangaId: Long,
        chapterId: Long,
        page: Int,
        fallbackChapterIds: Collection<Long> = emptyList(),
    ) {
        val exact = primary(context, mangaId, chapterId, page)
        if (exact.exists()) exact.delete()
        val folder = dir(context)
        for (fallbackId in fallbackChapterIds) {
            if (fallbackId == chapterId) continue
            val candidate = File(folder, "manga_${mangaId}_chapter_${fallbackId}_page_${page}.jpg")
            if (candidate.exists()) candidate.delete()
        }
    }
}
