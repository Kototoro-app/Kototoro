package org.skepsun.kototoro.reader.domain.prepared

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.zip.ZipFile

/** Stable digest framing; never use user-supplied archive names directly as paths. */
internal object PreparedSrIdentity {
    private const val MAX_ARCHIVE_ENTRIES = 100_000
    private const val MAX_CHAPTER_PAGES = 10_000

    data class Entry(val name: String, val size: Long, val crc: Long) {
        init {
            require(name.isNotEmpty() && size >= 0 && crc in 0..0xffff_ffffL)
        }

        val pageId: String get() = digest("entry:v1", name, size.toString(), crc.toString())
    }

    data class ChapterArchive(val fingerprint: String, val orderedPageIds: List<String>)

    fun descriptorHash(descriptor: String): String = digest("descriptor:v1", descriptor)

    fun owner(source: String, workId: Long, chapterId: Long): String {
        require(source.isNotBlank())
        return digest("owner:v1", source, workId.toString(), chapterId.toString())
    }

    fun recipe(engine: String, modelRevision: String, scale: Int, noise: Int, quality: Int, encoderRevision: String): String {
        require(engine.isNotBlank() && modelRevision.isNotBlank() && encoderRevision.isNotBlank())
        require(scale > 0 && quality in 1..100)
        return digest("recipe:v1", engine, modelRevision, scale.toString(), noise.toString(), quality.toString(), encoderRevision)
    }

    /**
     * Only selected chapter entries contribute to the fingerprint. Adding an unrelated chapter to a
     * SINGLE_CBZ archive does not invalidate this chapter. Callers revalidate on archive replacement.
     */
    fun fromFileZip(archive: File, orderedNames: List<String>): ChapterArchive {
        require(orderedNames.isNotEmpty() && orderedNames.size <= MAX_CHAPTER_PAGES && orderedNames.toSet().size == orderedNames.size)
        val requested = orderedNames.toHashSet()
        val results = HashMap<String, Entry>()
        ZipFile(archive).use { zip ->
            if (zip.size() > MAX_ARCHIVE_ENTRIES) throw IOException("Prepared chapter archive has too many entries")
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.name !in requested) continue
                check(!entry.isDirectory && entry.size >= 0 && entry.crc >= 0)
                check(results.put(entry.name, Entry(entry.name, entry.size, entry.crc)) == null) { "Ambiguous archive entry" }
            }
        }
        return fromEntries("file:" + archive.canonicalPath, orderedNames.map { checkNotNull(results[it]) })
    }

    /**
     * For a persisted SAF URI, the Android integration supplies a canonical descriptor and verified
     * central-directory entry metadata. It must fail closed if metadata cannot be read or is ambiguous.
     */
    fun fromEntries(archiveDescriptor: String, orderedEntries: List<Entry>): ChapterArchive {
        require(archiveDescriptor.isNotBlank() && orderedEntries.isNotEmpty() && orderedEntries.size <= MAX_CHAPTER_PAGES)
        require(orderedEntries.map { it.name }.toSet().size == orderedEntries.size)
        val pageIds = orderedEntries.map { it.pageId }
        val fingerprint = digest("archive:v1", archiveDescriptor, *pageIds.toTypedArray())
        return ChapterArchive(fingerprint, pageIds)
    }

    private fun digest(vararg fields: String): String {
        val hash = MessageDigest.getInstance("SHA-256")
        fields.forEach { field ->
            val bytes = field.toByteArray(Charsets.UTF_8)
            hash.update(ByteBuffer.allocate(4).putInt(bytes.size).array())
            hash.update(bytes)
        }
        return hash.digest().joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    }
}
