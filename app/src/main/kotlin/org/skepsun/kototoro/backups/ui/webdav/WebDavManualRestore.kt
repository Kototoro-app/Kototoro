package org.skepsun.kototoro.backups.ui.webdav

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import org.skepsun.kototoro.R
import org.skepsun.kototoro.backups.data.BackupRepository
import org.skepsun.kototoro.backups.data.model.BackupEdition
import org.skepsun.kototoro.backups.domain.BackupSection
import org.skepsun.kototoro.backups.domain.BackupWebDavRestoreCoordinator
import org.skepsun.kototoro.backups.domain.CrossEditionRestore
import org.skepsun.kototoro.backups.domain.ownBackupEdition
import org.skepsun.kototoro.backups.domain.ownRemoteNamespace
import org.skepsun.kototoro.backups.ui.periodical.BackupFileInfo
import org.skepsun.kototoro.backups.ui.periodical.WebDavBackupUploader
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import java.io.File
import java.util.zip.ZipInputStream
import javax.inject.Inject

/** The restores the user starts: the latest remote backup, or one picked from the list. */
class WebDavManualRestore @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val repository: BackupRepository,
    private val uploader: WebDavBackupUploader,
    private val coordinator: BackupWebDavRestoreCoordinator,
    private val syncState: WebDavSyncState,
) {

    private val backups = WebDavEditionBackups(
        createFile = { File.createTempFile("webdav_backup_manual", ".bk.zip", appContext.cacheDir) },
        download = { info, file -> uploader.downloadBackup(info.name, file, info.namespace) },
    )

    /**
     * Restores this app's newest backup, or the other edition's when this app has none.
     * Returns the message to show, or null when the server holds no backup.
     */
    suspend fun restoreLatest(
        mode: BackupRepository.RestoreMode,
        includeOldGenerations: Boolean,
        includeSources: Boolean,
    ): Int? = syncState.exclusive {
        val backup = backups.newestFor(ownBackupEdition, uploader.listAllBackupFiles(), includeOldGenerations)
            ?: return@exclusive null
        restore(backup, mode, includeSources)
    }

    suspend fun restore(file: BackupFileInfo, mode: BackupRepository.RestoreMode): Int = syncState.exclusive {
        restore(backups.fetch(file), mode, includeSources = true)
    }

    private suspend fun restore(
        backup: FetchedWebDavBackup,
        mode: BackupRepository.RestoreMode,
        includeSources: Boolean,
    ): Int {
        try {
            val sections = if (includeSources) SECTIONS + BackupSection.SOURCES else SECTIONS
            Log.d(TAG, "restore: name=${backup.info.name} size=${backup.file.length()}b edition=${backup.edition}")
            val effectiveMode = CrossEditionRestore.mode(mode, backup.edition)
            if (effectiveMode == BackupRepository.RestoreMode.SNAPSHOT_REPLACE) syncState.forgetMerged()
            val result = ZipInputStream(backup.file.inputStream()).use { input ->
                repository.restoreBackup(
                    input = input,
                    sections = CrossEditionRestore.sections(sections, backup.edition),
                    progress = null,
                    restoreMode = effectiveMode,
                    isFromWebDav = true,
                )
            }
            val isComplete = result.result.isAllSuccess
            if (isComplete) {
                syncState.addMerged(backup.info.name)
                settleProblem(backup.info)
            }
            val context = repository.resolveRestoreSemanticContext(result.backupIndex)
            coordinator.commitManualRestore(
                state = BackupWebDavRestoreCoordinator.RestoreSemanticState(
                    semanticSchemaVersion = context.semanticSchemaVersion,
                    transportGeneration = context.transportGeneration,
                ),
            )
            return when {
                !isComplete -> if (result.legacyJarReposImported) {
                    R.string.data_restored_with_errors_legacy_jar_hint
                } else {
                    R.string.data_restored_with_errors
                }
                CrossEditionRestore.isForeign(backup.edition) -> when (backup.edition) {
                    BackupEdition.FULL -> R.string.webdav_restore_success_from_full
                    BackupEdition.PURE -> R.string.webdav_restore_success_from_pure
                }
                result.legacyJarReposImported -> R.string.webdav_restore_success_legacy_jar_hint
                else -> R.string.webdav_restore_success
            }
        } finally {
            backup.delete()
        }
    }

    /** The automatic upload waits for this app's newest backup, which is now restored completely. */
    private suspend fun settleProblem(restored: BackupFileInfo) {
        when (syncState.problem) {
            WebDavSyncProblem.RECORDS_NOT_RESTORED, WebDavSyncProblem.NEWEST_DAMAGED -> Unit
            else -> return
        }
        val newest = runCatchingCancellable { uploader.listAllBackupFiles() }.getOrNull()
            ?.newestIn(ownRemoteNamespace)?.firstOrNull() ?: return
        if (newest.name == restored.name) syncState.setProblem(null)
    }

    private companion object {
        const val TAG = "WebDavManualRestore"

        val SECTIONS = setOf(
            BackupSection.INDEX,
            BackupSection.HISTORY,
            BackupSection.TRACKING_BINDINGS,
            BackupSection.GLOSSARIES,
            BackupSection.CATEGORIES,
            BackupSection.FAVOURITES,
            BackupSection.BOOKMARKS,
            BackupSection.STATS,
            BackupSection.WORK_HISTORY,
            BackupSection.WORK_FAVOURITES,
            BackupSection.WORK_STATS,
            BackupSection.EXTENSION_REPOS,
            BackupSection.EXTENSION_GROUPS,
            BackupSection.SETTINGS,
            BackupSection.SETTINGS_READER_GRID,
            BackupSection.ENTITY_GRAPH_ENTITIES,
            BackupSection.ENTITY_GRAPH_BINDINGS,
            BackupSection.ENTITY_GRAPH_RELATIONS,
            BackupSection.ENTITY_GRAPH_PREFS,
        )
    }
}
