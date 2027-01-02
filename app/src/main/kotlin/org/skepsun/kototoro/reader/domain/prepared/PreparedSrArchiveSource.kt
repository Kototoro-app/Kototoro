package org.skepsun.kototoro.reader.domain.prepared

import android.content.ContentResolver
import android.net.Uri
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
    abstract fun read(resolver: ContentResolver, names: List<String>): PreparedSrIdentity.ChapterArchive

    data class LocalFile(val archive: File) : PreparedSrArchiveSource() {
        override val descriptor: String get() = "file:" + archive.canonicalPath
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
