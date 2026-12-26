package org.skepsun.kototoro.backups.ui.webdav

import kotlinx.coroutines.CancellationException
import org.skepsun.kototoro.backups.data.model.BackupEdition
import org.skepsun.kototoro.backups.domain.BackupPayloadGuard
import org.skepsun.kototoro.backups.domain.edition
import org.skepsun.kototoro.backups.ui.periodical.BackupFileInfo
import org.skepsun.kototoro.backups.ui.periodical.RemoteNamespace
import java.io.File
import java.util.EnumMap

/** A downloaded and checked remote backup; whoever receives it deletes [file]. */
internal class FetchedWebDavBackup(val info: BackupFileInfo, val file: File, val edition: BackupEdition) {
    fun delete() {
        file.delete()
    }
}

/** The newest usable backup of each edition, and why there may be fewer than expected. */
internal class NewestWebDavBackups(
    private val byEdition: Map<BackupEdition, FetchedWebDavBackup>,
    /** The server could not be read; what is missing may still be there. */
    val downloadFailure: Exception?,
    /** The newest file that arrived but cannot be restored. */
    val damaged: Exception?,
) {
    operator fun get(edition: BackupEdition) = byEdition[edition]

    fun delete() = byEdition.values.forEach(FetchedWebDavBackup::delete)
}

/**
 * Picks remote backups by the edition that wrote them. The name only orders the candidates: early Kototoro Pure builds
 * uploaded under the full app's names, so the application id inside the archive decides.
 */
internal class WebDavEditionBackups(
    private val createFile: () -> File,
    private val download: suspend (BackupFileInfo, File) -> Unit,
) {

    suspend fun fetch(info: BackupFileInfo): FetchedWebDavBackup = check(info, downloaded(info))

    /** For the automatic restore. A damaged file is skipped, so that neither edition can block the other. */
    suspend fun newestOfEach(files: List<BackupFileInfo>): NewestWebDavBackups {
        val found = EnumMap<BackupEdition, FetchedWebDavBackup>(BackupEdition::class.java)
        var downloadFailure: Exception? = null
        var damaged: Exception? = null
        try {
            for (namespace in listOf(RemoteNamespace.PURE, RemoteNamespace.V3)) {
                for (info in files.newestIn(namespace).take(MAX_CANDIDATES)) {
                    val file = try {
                        downloaded(info)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        downloadFailure = downloadFailure ?: e
                        break
                    }
                    val backup = try {
                        check(info, file)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        damaged = damaged ?: e
                        continue
                    }
                    if (found.putIfAbsent(backup.edition, backup) != null) backup.delete()
                    if (backup.edition == namespace.edition) break
                }
            }
        } catch (e: Throwable) {
            found.values.forEach(FetchedWebDavBackup::delete)
            throw e
        }
        return NewestWebDavBackups(found, downloadFailure, damaged)
    }

    /**
     * For "restore the latest backup": the newest one of [own], or of the other edition when there is none. Unlike the
     * automatic restore it reports a damaged file instead of quietly restoring an older one.
     */
    suspend fun newestFor(
        own: BackupEdition,
        files: List<BackupFileInfo>,
        includeOldGenerations: Boolean,
    ): FetchedWebDavBackup? {
        val current = files.newestIn(RemoteNamespace.V3).take(MAX_CANDIDATES)
        val pure = files.newestIn(RemoteNamespace.PURE).take(1)
        val old = if (includeOldGenerations) {
            listOf(RemoteNamespace.V2, RemoteNamespace.V1).mapNotNull { files.newestIn(it).firstOrNull() }.take(1)
        } else {
            emptyList()
        }
        val candidates = if (own == BackupEdition.PURE) pure + current + old else current + old + pure
        var other: FetchedWebDavBackup? = null
        try {
            for (info in candidates) {
                if (other != null && own == BackupEdition.PURE && info in old) break
                val backup = fetch(info)
                if (backup.edition == own) {
                    other?.delete()
                    return backup
                }
                if (other == null) other = backup else backup.delete()
            }
        } catch (e: Throwable) {
            other?.delete()
            throw e
        }
        return other
    }

    private suspend fun downloaded(info: BackupFileInfo): File {
        val file = createFile()
        try {
            download(info, file)
        } catch (e: Throwable) {
            file.delete()
            throw e
        }
        return file
    }

    private fun check(info: BackupFileInfo, file: File): FetchedWebDavBackup = try {
        BackupPayloadGuard.requireRestorableWorkSnapshot(file = file, operation = "WebDAV restore")
        FetchedWebDavBackup(info, file, BackupPayloadGuard.detectEdition(file) ?: info.namespace.edition)
    } catch (e: Throwable) {
        file.delete()
        throw e
    }

    private fun List<BackupFileInfo>.newestIn(namespace: RemoteNamespace) = filter { it.namespace == namespace }
        .sortedWith(
            compareByDescending<BackupFileInfo> { it.lastModified.time }
                .thenByDescending { it.dataVersion ?: Int.MIN_VALUE },
        )

    private companion object {
        /** Enough to step over damaged files and backups uploaded under the other edition's name. */
        const val MAX_CANDIDATES = 5
    }
}
