package org.skepsun.kototoro.backups.ui.webdav

import kotlinx.coroutines.CancellationException
import org.skepsun.kototoro.backups.data.model.BackupEdition
import org.skepsun.kototoro.backups.domain.BackupPayloadGuard
import org.skepsun.kototoro.backups.domain.BackupSection
import org.skepsun.kototoro.backups.domain.edition
import org.skepsun.kototoro.backups.ui.periodical.BackupFileInfo
import org.skepsun.kototoro.backups.ui.periodical.RemoteNamespace
import java.io.File
import java.util.zip.ZipFile

/** A downloaded and checked remote backup; whoever receives it deletes [file]. */
internal class FetchedWebDavBackup(val info: BackupFileInfo, val file: File, val edition: BackupEdition) {
    fun delete() {
        file.delete()
    }
}

/** A remote backup that arrived but cannot be restored. */
internal class DamagedWebDavBackupException(cause: Exception) : Exception(cause.message, cause)

/**
 * Picks remote backups by the edition that wrote them. The name only orders the candidates: early Kototoro Pure builds
 * uploaded under the full app's names, so the application id inside the archive decides.
 */
internal class WebDavEditionBackups(
    private val createFile: () -> File,
    private val download: suspend (BackupFileInfo, File) -> Unit,
) {

    suspend fun fetch(info: BackupFileInfo): FetchedWebDavBackup = check(info, downloaded(info))

    /** For the automatic restore, which treats a damaged backup differently from an unreachable server. */
    suspend fun fetchForMerge(info: BackupFileInfo): FetchedWebDavBackup {
        val file = downloaded(info)
        return try {
            check(info, file)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw DamagedWebDavBackupException(e)
        }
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
        // Needs the directory at the end of the archive. Reading it as a stream, as everything else does, only finds
        // fewer sections in a file cut off between two of them.
        ZipFile(file).close()
        BackupPayloadGuard.requireRestorableWorkSnapshot(file = file, operation = "WebDAV restore")
        FetchedWebDavBackup(info, file, BackupPayloadGuard.detectEdition(file) ?: info.namespace.edition)
    } catch (e: Throwable) {
        file.delete()
        throw e
    }

    private companion object {
        /** Enough to step over backups uploaded under the other edition's name. */
        const val MAX_CANDIDATES = 5
    }
}

internal fun List<BackupFileInfo>.newestIn(namespace: RemoteNamespace): List<BackupFileInfo> =
    filter { it.namespace == namespace }.sortedWith(NEWEST_FIRST)

internal val NEWEST_FIRST: Comparator<BackupFileInfo> = compareByDescending<BackupFileInfo> { it.lastModified.time }
    .thenByDescending { it.dataVersion ?: Int.MIN_VALUE }
    .thenByDescending { it.name }

/**
 * What makes a remote backup count as merged. The automatic and the manual restore read the same sections, because the
 * one does not look again at what the other has merged.
 */
internal fun mergedSections(isForeign: Boolean): Set<BackupSection> = buildSet {
    add(BackupSection.INDEX)
    add(BackupSection.HISTORY)
    add(BackupSection.CATEGORIES)
    add(BackupSection.FAVOURITES)
    add(BackupSection.BOOKMARKS)
    add(BackupSection.STATS)
    add(BackupSection.EXTENSION_REPOS)
    add(BackupSection.EXTENSION_GROUPS)
    add(BackupSection.TRACKS)
    add(BackupSection.TRACK_LOGS)
    add(BackupSection.TRACKING_BINDINGS)
    add(BackupSection.GLOSSARIES)
    add(BackupSection.ENTITY_GRAPH_ENTITIES)
    add(BackupSection.ENTITY_GRAPH_BINDINGS)
    add(BackupSection.ENTITY_GRAPH_RELATIONS)
    add(BackupSection.ENTITY_GRAPH_PREFS)
    add(BackupSection.WORK_HISTORY)
    add(BackupSection.WORK_FAVOURITES)
    add(BackupSection.WORK_STATS)
    if (isForeign) add(BackupSection.SOURCE_ORIGINS)
}

/** Replaced as a whole, so of several backups only the newest may bring them. */
internal val SETTINGS_SECTIONS = setOf(BackupSection.SETTINGS, BackupSection.SETTINGS_READER_GRID)
