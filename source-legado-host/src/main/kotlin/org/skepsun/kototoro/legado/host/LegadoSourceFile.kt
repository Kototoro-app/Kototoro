package org.skepsun.kototoro.legado.host

import org.skepsun.kototoro.core.model.jsonsource.LegadoSourceCatalog
import org.skepsun.kototoro.core.model.jsonsource.LegadoStoredSource
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime

/**
 * Book sources another process owns and publishes as one file ([LegadoSourceCatalog.encodeStored]); iOS keeps them
 * in its shared `json_sources` table and writes this file for its embedded JVM. Re-read whenever the file changes, so
 * an import shows up without reopening the host. A missing or unreadable file means no sources.
 */
class LegadoSourceFile(private val path: Path) {
    private var stamp: Pair<FileTime, Long>? = null
    private var cached: List<LegadoHostSource> = emptyList()

    @Synchronized
    fun sources(): List<LegadoHostSource> {
        val current = runCatching { Files.getLastModifiedTime(path) to Files.size(path) }.getOrNull()
        if (current == null) {
            stamp = null
            cached = emptyList()
        } else if (current != stamp) {
            cached = runCatching { LegadoSourceCatalog.decodeStored(Files.readString(path)) }.getOrElse { emptyList() }
                .mapNotNull(LegadoHostSourceRuntime::source)
            stamp = current
        }
        return cached
    }

    /** Display names by wire name, for the host's management replies. */
    fun titles(): Map<String, String> = sources().associate { it.id to it.config.bookSourceName }

    companion object {
        /** Where iOS publishes the list: `legado/sources.json` beside the host's preference directory. */
        const val RELATIVE_PATH = "legado/sources.json"

        fun write(path: Path, sources: List<LegadoStoredSource>) {
            Files.createDirectories(path.parent)
            val temporary = Files.createTempFile(path.parent, ".sources", ".json")
            Files.writeString(temporary, LegadoSourceCatalog.encodeStored(sources))
            Files.move(temporary, path, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        }
    }
}
