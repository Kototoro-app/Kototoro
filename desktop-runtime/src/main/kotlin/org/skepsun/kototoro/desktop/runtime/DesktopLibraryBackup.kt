package org.skepsun.kototoro.desktop.runtime

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import org.skepsun.kototoro.backups.domain.BackupSection
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.library.LibraryBackup
import org.skepsun.kototoro.core.library.LibraryBackupOutput
import java.nio.file.Files
import java.nio.file.Path
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * The data version a Windows export carries: the archive's own `data_version` and the `v<n>` segment of a WebDAV file
 * name both read it, so an uploaded backup still says which library format it is.
 */
const val DESKTOP_BACKUP_DATA_VERSION = 1

/**
 * The extension groups section of a backup, in Android's wire format: what is installed on this host going out, and
 * the packages a restored archive names (written by Android or by this host) coming back in. The host owns the
 * installation, so the runtime only moves the JSON.
 */
interface DesktopExtensionBackup {
    /** The section's JSON array, or null when nothing is installed and the section is left out. */
    suspend fun export(): String?

    /**
     * Installs what [groups] name and this host is missing; failures are the implementation's to report. With
     * [keepsLocal] the switches and the order of what is here already stay as they are.
     */
    suspend fun restore(groups: List<JsonObject>, keepsLocal: Boolean)
}

/** Library transport over shared backup DTOs and the existing v84 tables; merge never clears local tables. */
class DesktopLibraryBackup(database: MangaDatabase, private val extensions: DesktopExtensionBackup? = null) {
    private val shared = LibraryBackup(database)

    suspend fun preview(path: Path): DesktopBackupArchive {
        var acquired: DesktopBackupArchive? = null
        try { return withContext(Dispatchers.IO) { DesktopBackupArchive.open(path).also { acquired = it } } }
        catch (error: Throwable) {
            withContext(NonCancellable + Dispatchers.IO) {
                try { acquired?.close() } catch (cleanup: Throwable) { error.addSuppressed(cleanup) }
            }
            throw error
        }
    }

    suspend fun export(path: Path) = withContext(Dispatchers.IO) {
        val target = path.toAbsolutePath().normalize()
        require(!Files.exists(target)) { DesktopRuntimeStrings.text("runtime.backup.targetExists", "the backup file already exists; choose a new name") }
        val temporary = Files.createTempFile(requireNotNull(target.parent), ".kototoro-backup-", ".tmp")
        try {
            ZipOutputStream(BackupLimitedOutput(Files.newOutputStream(temporary), DesktopBackupArchive.MAX_ARCHIVE_BYTES)).use { zip ->
                val writer = BackupZipWriter(zip)
                shared.export(writer, "org.skepsun.kototoro", DESKTOP_BACKUP_DATA_VERSION, System.currentTimeMillis())
                extensions?.export()?.let { section ->
                    writer.beginSection(BackupSection.EXTENSION_GROUPS)
                    writer.write(section)
                    writer.endSection()
                }
            }
            currentCoroutineContext().ensureActive()
            Files.move(temporary, target)
        } finally { Files.deleteIfExists(temporary) }
    }

    /** [keepsLocal]: see [LibraryBackup.restore]. */
    suspend fun restore(archive: DesktopBackupArchive, keepsLocal: Boolean = false): Int = withContext(Dispatchers.IO) {
        val restored = shared.restore(archive, keepsLocal)
        if (extensions != null) {
            val groups = mutableListOf<JsonObject>()
            archive.rows(BackupSection.EXTENSION_GROUPS, JsonObject.serializer()) { groups += it }
            // The library is already merged; a package that cannot be installed must not undo or fail that.
            if (groups.isNotEmpty()) extensions.restore(groups, keepsLocal)
        }
        restored
    }
}

private class BackupZipWriter(private val zip: ZipOutputStream) : LibraryBackupOutput {
    private val payload = BackupLimitedOutput(zip, DesktopBackupArchive.MAX_EXPANDED_BYTES)
    override fun beginSection(section: BackupSection) = zip.putNextEntry(ZipEntry(section.entryName))
    override fun write(text: String) = payload.write(text.encodeToByteArray())
    override fun endSection() = zip.closeEntry()
}

/** Enforces the same limits as import before publishing an archive, including ZIP metadata bytes. */
internal class BackupLimitedOutput(private val output: OutputStream, private val limit: Long) : OutputStream() {
    private var count = 0L
    override fun write(value: Int) {
        require(count < limit) { DesktopRuntimeStrings.text("runtime.backup.tooLarge", "the backup data exceeds the size limit; no file was written") }
        output.write(value)
        count++
    }
    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        require(length.toLong() <= limit - count) { DesktopRuntimeStrings.text("runtime.backup.tooLarge", "the backup data exceeds the size limit; no file was written") }
        output.write(bytes, offset, length)
        count += length
    }
    override fun flush() = output.flush()
    override fun close() = output.close()
}
