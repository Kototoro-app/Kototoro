package org.skepsun.kototoro.reader.domain.prepared

import android.content.ContentResolver
import android.net.Uri
import android.os.Build
import android.system.Os
import android.system.OsConstants
import android.system.StructStat
import androidx.annotation.RequiresApi
import org.skepsun.kototoro.core.util.ContentZipArchive
import org.skepsun.kototoro.core.util.ext.isContentZipUri
import org.skepsun.kototoro.core.util.ext.isZipUri
import org.skepsun.kototoro.core.util.ext.toUnderlyingZipUri
import org.skepsun.kototoro.core.util.zip.readVerifiedZipEntries
import java.io.File
import java.io.IOException

/**
 * Verified chapter descriptor from actual local reader page URIs. File and SAF routes both read
 * central-directory metadata and require a single seekable archive. Missing/revoked permissions,
 * streamed SAF, ambiguous names and non-archive content are not persistent-ready.
 */
internal sealed class PreparedSrArchiveSource {
    abstract val descriptor: String
    // Null means no reliable change token: always re-read central-directory data.
    open fun revision(resolver: ContentResolver? = null, trustedLocalAuthority: String? = null): ArchiveRevision? = null

    data class ArchiveRevision(
        val device: Long,
        val inode: Long,
        val size: Long,
        val modifiedSeconds: Long,
        val modifiedNanos: Long,
        val changedSeconds: Long,
        val changedNanos: Long,
    )

    abstract fun read(resolver: ContentResolver, names: List<String>): PreparedSrIdentity.ChapterArchive

    data class LocalFile(val archive: File) : PreparedSrArchiveSource() {
        override val descriptor: String get() = "file:" + archive.canonicalPath

        override fun revision(resolver: ContentResolver?, trustedLocalAuthority: String?): ArchiveRevision? =
            if (Build.VERSION.SDK_INT >= 27) localRevision() else null

        @RequiresApi(27)
        private fun localRevision(): ArchiveRevision? {
            if (!archive.canRead()) return null
            return try {
                fromStat(Os.stat(archive.absolutePath))
            } catch (_: Exception) {
                null
            }
        }

        override fun read(resolver: ContentResolver, names: List<String>): PreparedSrIdentity.ChapterArchive =
            archive.inputStream().channel.use { channel ->
                readEntries(channel, names)
            }

        private fun readEntries(
            channel: java.nio.channels.SeekableByteChannel,
            names: List<String>,
        ) = PreparedSrIdentity.fromEntries(descriptor, readVerifiedZipEntries(channel, names).map {
            PreparedSrIdentity.Entry(it.name, it.size, it.crc)
        })
    }

    data class ContentDocument(val archive: Uri) : PreparedSrArchiveSource() {
        override val descriptor: String get() = archive.toString()
        // Only the application's own local FileProvider is known to expose the actual file.
        // All other SAF providers continue to revalidate their central directory, even if they
        // report a seemingly precise modified time or return a seekable proxy descriptor.
        override fun revision(resolver: ContentResolver?, trustedLocalAuthority: String?): ArchiveRevision? =
            if (Build.VERSION.SDK_INT >= 27 && trustedLocalAuthority != null &&
                archive.authority == trustedLocalAuthority && resolver != null
            ) localDescriptorRevision(resolver) else null

        @RequiresApi(27)
        private fun localDescriptorRevision(resolver: ContentResolver): ArchiveRevision? = try {
            resolver.openFileDescriptor(archive, "r")?.use { descriptor ->
                if (descriptor.statSize <= 0) null else fromStat(Os.fstat(descriptor.fileDescriptor))
            }
        } catch (_: Exception) {
            null
        }

        override fun read(resolver: ContentResolver, names: List<String>): PreparedSrIdentity.ChapterArchive {
            val document = ContentZipArchive.open(resolver, archive) ?: throw IOException("SAF archive unavailable or cannot seek")
            return document.use {
                PreparedSrIdentity.fromEntries(descriptor, it.verifiedChapterEntries(names).map { entry ->
                    PreparedSrIdentity.Entry(entry.name, entry.size, entry.crc)
                })
            }
        }
    }

    data class Chapter(val archive: PreparedSrArchiveSource, val names: List<String>)

    companion object {
        @RequiresApi(27)
        private fun fromStat(stat: StructStat): ArchiveRevision? {
            if (!OsConstants.S_ISREG(stat.st_mode) || stat.st_ino <= 0 || stat.st_size <= 0 ||
                stat.st_ctim.tv_sec <= 0 || stat.st_ctim.tv_nsec == 0L
            ) return null
            return ArchiveRevision(
                stat.st_dev, stat.st_ino, stat.st_size,
                stat.st_mtim.tv_sec, stat.st_mtim.tv_nsec,
                stat.st_ctim.tv_sec, stat.st_ctim.tv_nsec,
            )
        }

        fun page(uri: Uri): Pair<PreparedSrArchiveSource, String>? {
            val name = uri.fragment?.takeIf(String::isNotBlank) ?: return null
            val archive = when {
                uri.isContentZipUri() -> ContentDocument(uri.toUnderlyingZipUri())
                uri.isZipUri() -> {
                    val path = uri.path ?: uri.schemeSpecificPart ?: return null
                    LocalFile(File(path).canonicalFile)
                }
                else -> return null
            }
            return archive to name
        }

        fun chapter(uris: List<Uri>): Chapter? {
            if (uris.isEmpty() || uris.size > 10_000) return null
            val pages = uris.map { page(it) ?: return null }
            val archive = pages.first().first
            val names = pages.map { it.second }
            if (pages.any { it.first != archive } || names.toSet().size != names.size) return null
            return Chapter(archive, names)
        }
    }
}
