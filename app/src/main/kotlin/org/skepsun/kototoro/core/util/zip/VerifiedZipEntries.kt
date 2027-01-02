package org.skepsun.kototoro.core.util.zip

import org.apache.commons.compress.archivers.zip.ZipFile
import java.io.IOException
import java.nio.channels.SeekableByteChannel

internal data class VerifiedZipEntry(val name: String, val size: Long, val crc: Long)

/**
 * Seekable ZIP central-directory metadata, using the same raw UTF-8 entry names that
 * ContentZipArchive's okio filesystem exposes. No page data is decompressed.
 */
internal fun readVerifiedZipEntries(
    channel: SeekableByteChannel,
    orderedNames: List<String>,
): List<VerifiedZipEntry> {
    require(orderedNames.isNotEmpty() && orderedNames.size <= 10_000 && orderedNames.toSet().size == orderedNames.size)
    val previousPosition = channel.position()
    val requested = orderedNames.toHashSet()
    val found = HashMap<String, VerifiedZipEntry>()
    try {
        ZipFile.builder()
            .setSeekableByteChannel(NonClosingChannel(channel))
            .setCharset(Charsets.UTF_8)
            .setUseUnicodeExtraFields(false)
            .setIgnoreLocalFileHeader(true)
            .get().use { zip ->
                val entries = zip.entries
                var count = 0
                while (entries.hasMoreElements()) {
                    if (++count > 100_000) throw IOException("Archive has too many entries for preparation")
                    val entry = entries.nextElement()
                    val rawName = entry.rawName ?: continue
                    val name = rawName.toString(Charsets.UTF_8)
                    if (name !in requested) continue
                    if (!name.toByteArray(Charsets.UTF_8).contentEquals(rawName) ||
                        entry.isDirectory || entry.size < 0 || entry.crc !in 0..0xffff_ffffL
                    ) throw IOException("Ambiguous ZIP entry metadata")
                    if (found.put(name, VerifiedZipEntry(name, entry.size, entry.crc)) != null) {
                        throw IOException("Duplicate ZIP entry")
                    }
                }
            }
        return orderedNames.map { found[it] ?: throw IOException("Missing chapter ZIP entry") }
    } finally {
        channel.position(previousPosition)
    }
}
