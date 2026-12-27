package org.skepsun.kototoro.desktop.app

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** A page the reader reaches while it is being prefetched keeps its running download (issue #1272). */
internal class DesktopPrefetchHandoffTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun continuousReaderKeepsTheRunningDownload() =
        DesktopProbes.run("reader-prefetch-handoff-continuous", directory.resolve("strip"), 150)

    @Test
    fun pagedReaderKeepsTheRunningDownload() =
        DesktopProbes.run("reader-prefetch-handoff-paged", directory.resolve("paged"), 150)
}
