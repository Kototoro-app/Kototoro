package org.skepsun.kototoro.download.ui.worker

import java.io.File

/** A task may finish after the shared LRU has evicted files that earlier pages produced. */
internal class PreparedSuperResolutionOutputs {
    private val files = mutableSetOf<File>()

    fun record(file: File?): Boolean {
        if (file == null || !file.isFile || file.length() == 0L) return false
        files += file
        return true
    }

    /** This is a point-in-time verification, not a promise about the lifetime of cache files. */
    fun missingCount(): Int = files.count { !it.isFile || it.length() == 0L }
}
