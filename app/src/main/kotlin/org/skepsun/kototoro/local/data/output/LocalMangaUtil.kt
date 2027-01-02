package org.skepsun.kototoro.local.data.output

import com.hippo.unifile.UniFile
import org.skepsun.kototoro.local.data.input.LocalContentParser
import org.skepsun.kototoro.local.data.output.LocalContentOutput.Companion.ENTRY_NAME_INDEX
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.reader.domain.prepared.PreparedSrOriginalDeletion
import java.io.File

class LocalContentUtil(
    private val manga: Content,
    private val file: UniFile,
    private val cacheDir: File,
) {

    suspend fun deleteChapters(ids: Set<Long>) = deleteChapters(ids) { null }

    internal suspend fun deleteChapters(ids: Set<Long>, capture: (UniFile) -> PreparedSrOriginalDeletion?) {
        if (ids.isEmpty()) return
        if (file.isDirectory) {
            if (file.findFile(ENTRY_NAME_INDEX) == null) {
                LocalContentParser(file, cacheDir).getContent(withDetails = true)
                checkNotNull(file.findFile(ENTRY_NAME_INDEX)) { "Cannot index chapters at ${file.uri}" }
            }
            LocalContentDirOutput(file, manga, cacheDir, updateContentInfo = false).use { output ->
                try {
                    output.deleteChapters(ids, capture)
                } finally {
                    // Persist the chapters that were removed even when another one failed,
                    // otherwise the index keeps pointing at files that are already gone.
                    output.finish()
                }
            }
        } else {
            val receipt = capture(file)
            LocalContentZipOutput.filterChapters(file, manga, ids, cacheDir, receipt?.let { it::skippedEntry })
            receipt?.commit(whole = false) // after the original document stream closed successfully
        }
    }
}
