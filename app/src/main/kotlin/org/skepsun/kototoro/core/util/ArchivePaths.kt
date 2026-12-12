package org.skepsun.kototoro.core.util

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path

/**
 * Resolve [entryName] below [destDir], rejecting paths that leave the destination or contain unresolved links.
 * Callers must control the extraction directory until the write completes. Checking a path cannot prevent a
 * concurrent writer from replacing a component after this function returns.
 */
fun archiveEntryFile(destDir: File, entryName: String): File {
    val base = destDir.toPath().toAbsolutePath().resolveExistingPrefix()
    var current = base
    for (segment in entryName.replace('\\', '/').split('/')) {
        if (segment.isEmpty() || segment == ".") continue
        val next = try {
            if (segment == "..") current.parent else current.resolve(segment)
        } catch (e: InvalidPathException) {
            throw SecurityException("Invalid archive entry: $entryName", e)
        }
        if (next == null || !next.startsWith(base)) {
            throw SecurityException("Archive entry escapes the destination directory: $entryName")
        }
        // Only an absent component may be appended as-is. Broken links and unknown status must fail closed.
        current = try {
            if (Files.notExists(next, NOFOLLOW_LINKS)) next else next.toRealPath()
        } catch (e: IOException) {
            throw SecurityException("Cannot resolve archive entry: $entryName", e)
        }
        if (!current.startsWith(base)) {
            throw SecurityException("Archive entry escapes the destination directory: $entryName")
        }
    }
    return current.toFile()
}

private fun Path.resolveExistingPrefix(): Path {
    var existing = this
    while (Files.notExists(existing, NOFOLLOW_LINKS)) {
        existing = existing.parent ?: throw IOException("Missing filesystem root for $this")
    }
    return existing.toRealPath().resolve(existing.relativize(this)).normalize()
}
