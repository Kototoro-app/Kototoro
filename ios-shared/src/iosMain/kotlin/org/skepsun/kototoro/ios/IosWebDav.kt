@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package org.skepsun.kototoro.ios

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.plugins.HttpTimeout
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.writeFully
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.backups.webdav.WebDavBackupClient
import org.skepsun.kototoro.backups.webdav.parseWebDavResources
import org.skepsun.kototoro.core.library.WebDavLibrarySync
import org.skepsun.kototoro.core.library.WebDavSettings
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import platform.posix.SEEK_END
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fread
import platform.posix.fseeko
import platform.posix.ftello
import platform.posix.fwrite
import platform.posix.remove

/**
 * Android's WebDAV backups on iOS, over core-library's `WebDavLibrarySync` (the request shapes, remote names and
 * retention Windows and Android use): test the server, upload a library backup and retire old ones, list them, and
 * download one into a file the existing backup preview/restore reads.
 */
class IosWebDav internal constructor(private val library: IosLibrary) {

    private suspend fun <T> withSync(block: suspend (WebDavLibrarySync) -> T): T = withContext(Dispatchers.IO) {
        val client = HttpClient(Darwin) {
            install(HttpTimeout) { connectTimeoutMillis = 30_000; requestTimeoutMillis = 300_000 }
        }
        val webDav = WebDavBackupClient(client, client, ::parseWebDavResources)
        try { block(WebDavLibrarySync(webDav, library.webDavUploads)) } finally { client.close() }
    }

    @Throws(Exception::class)
    suspend fun probe(settings: WebDavSettings) = withSync { it.probe(settings) }

    /** The backups on the server, newest first. */
    @Throws(Exception::class)
    suspend fun list(settings: WebDavSettings): List<IosWebDavFile> = withSync { sync ->
        sync.list(settings).sortedByDescending { it.lastModifiedMillis }
            .map { IosWebDavFile(it.name, it.size, it.lastModifiedMillis) }
    }

    /**
     * Exports the library, uploads it under Android's v3 name stamped [timestamp], and retires this device's old
     * backups. [listener] hears the export's sections, then `upload` bytes.
     */
    @Throws(Exception::class)
    suspend fun upload(settings: WebDavSettings, timestamp: String, listener: IosProgressListener? = null): IosWebDavUpload {
        require(settings.configured) { localized("请先填写 WebDAV 服务器地址") }
        val path = temporaryFile("upload")
        try {
            library.exportBackup(path, listener)
            val size = fileSize(path)
            val progress = ProgressThrottle(listener)
            return withSync { sync ->
                val name = sync.remoteName(BACKUP_DATA_VERSION, timestamp)
                sync.upload(settings, name, size) { channel ->
                    // A retried PUT calls the writer again: the file is opened inside it.
                    val file = fopen(path, "rb") ?: error(localized("无法读取备份文件"))
                    try {
                        val buffer = ByteArray(BUFFER)
                        var sent = 0L
                        progress.report(STAGE_UPLOAD, 0, size)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = buffer.usePinned { fread(it.addressOf(0), 1u, BUFFER.convert(), file) }.toInt()
                            if (count <= 0) break
                            channel.writeFully(buffer, 0, count)
                            sent += count
                            progress.report(STAGE_UPLOAD, sent, size)
                        }
                    } finally { fclose(file) }
                }
                IosWebDavUpload(name, size, sync.trim(settings, uploadedName = name))
            }
        } finally { remove(path) }
    }

    /**
     * Downloads backup [name] into a temporary file and returns its path; nothing is left behind on failure.
     * [listener] hears `download` bytes out of [size], the listing's size (0 when unknown).
     */
    @Throws(Exception::class)
    suspend fun download(settings: WebDavSettings, name: String, size: Long = 0,
        listener: IosProgressListener? = null): String {
        val path = temporaryFile("download")
        val progress = ProgressThrottle(listener)
        try {
            withSync { sync ->
                sync.download(settings, name) { channel ->
                    val file = fopen(path, "wb") ?: error(localized("无法写入备份文件"))
                    try {
                        val buffer = ByteArray(BUFFER)
                        var received = 0L
                        progress.report(STAGE_DOWNLOAD, 0, size)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = channel.readAvailable(buffer, 0, BUFFER)
                            if (count < 0) break
                            if (count == 0) continue
                            val written = buffer.usePinned { fwrite(it.addressOf(0), 1u, count.convert(), file) }.toInt()
                            check(written == count) { localized("无法写入备份文件") }
                            received += count
                            progress.report(STAGE_DOWNLOAD, received, maxOf(size, received))
                        }
                    } finally { fclose(file) }
                }
            }
            return path
        } catch (error: Throwable) {
            remove(path)
            throw error
        }
    }

    private fun temporaryFile(kind: String) = NSTemporaryDirectory() + "webdav-$kind-${NSUUID().UUIDString}.zip"

    private fun fileSize(path: String): Long {
        val file = fopen(path, "rb") ?: error(localized("无法读取备份文件"))
        try { check(fseeko(file, 0, SEEK_END) == 0); return ftello(file) } finally { fclose(file) }
    }

    companion object {
        /** The data version in the remote name, as the Windows uploader writes it. */
        const val BACKUP_DATA_VERSION = 1
        private const val BUFFER = 64 * 1024
        private const val STAGE_UPLOAD = "upload"
        private const val STAGE_DOWNLOAD = "download"

        /** Settings as the iOS page edits them (Android's keys and defaults). */
        fun settings(serverUrl: String, remotePath: String, username: String, password: String, maxCount: Int,
                     intervalHours: Int) = WebDavSettings(serverUrl.trim(), remotePath.trim(), username, password,
            maxCount.coerceAtLeast(0), intervalHours.coerceAtLeast(0))
    }
}

data class IosWebDavFile(val name: String, val size: Long, val modifiedAt: Long)

data class IosWebDavUpload(val name: String, val size: Long, val removed: List<String>)
