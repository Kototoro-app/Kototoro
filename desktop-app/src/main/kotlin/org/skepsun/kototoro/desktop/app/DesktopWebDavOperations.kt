package org.skepsun.kototoro.desktop.app

import io.ktor.client.HttpClient
import io.ktor.client.engine.java.Java
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.skepsun.kototoro.backups.data.model.BackupEdition
import org.skepsun.kototoro.backups.ui.periodical.RemoteNamespace
import org.skepsun.kototoro.backups.webdav.WebDavBackupCatalog
import org.skepsun.kototoro.backups.webdav.WebDavBackupClient
import org.skepsun.kototoro.backups.webdav.WebDavBackupFile
import org.skepsun.kototoro.backups.webdav.parseWebDavResources
import org.skepsun.kototoro.core.source.SourcePreferenceEdit
import org.skepsun.kototoro.core.source.SourcePreferenceValue
import org.skepsun.kototoro.desktop.runtime.DESKTOP_BACKUP_DATA_VERSION
import org.skepsun.kototoro.desktop.runtime.DesktopBackupArchive
import org.skepsun.kototoro.desktop.runtime.DesktopLibraryBackup
import org.skepsun.kototoro.desktop.runtime.DesktopLocalBackups
import org.skepsun.kototoro.desktop.runtime.DesktopRuntime
import org.skepsun.kototoro.desktop.runtime.desktopBackupDirectory
import java.nio.file.Files
import java.nio.file.Path
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What the backups page shows about the WebDAV side: saved settings, reachability and the last listing. */
internal data class DesktopWebDavUi(
    val settings: DesktopWebDavSettings = DesktopWebDavSettings(),
    val reachable: Boolean? = null,
    val files: List<WebDavBackupFile> = emptyList(),
    /** True once a listing was read, so "no files" can be told apart from "not checked yet". */
    val listed: Boolean = false,
    val error: String? = null,
    /** When the last successful upload happened, in epoch millis; `0` means none yet. */
    val lastUploadMillis: Long = 0L,
    /** The local copies Android writes beside the library, newest first. */
    val localFiles: List<Path> = emptyList(),
    /** When the last local copy was written, in epoch millis; `0` means none since this field was added. */
    val lastLocalMillis: Long = 0L,
    /** The directory the local copies live in, so the page can show where they are. */
    val localDirectory: Path? = null,
    /** The day of the last automatic restore check, in epoch millis; `0` means no check since this field was added. */
    val lastAutoRestoreCheckMillis: Long = 0L,
    /** Why the automatic upload to the directory in [settings] is paused. */
    val problem: DesktopWebDavProblem? = null,
) {
    val latest: WebDavBackupFile? get() = WebDavBackupCatalog.latest(files)
}

/** What one tick of the automatic backup did, so the caller can decide whether to wait or retry sooner. */
internal sealed interface DesktopAutoBackup {
    /** The timer is off: neither a server nor a local copy is configured. */
    data object Disabled : DesktopAutoBackup
    data object NotDue : DesktopAutoBackup
    data object Uploaded : DesktopAutoBackup

    /** Other devices' backups were merged into the library before it was uploaded. */
    data class Merged(val result: DesktopAutoRestore.Restored) : DesktopAutoBackup

    /** Written to the local directory only: Android's periodical backup without a WebDAV destination. */
    data object Saved : DesktopAutoBackup
    data object Failed : DesktopAutoBackup

    /** See [DesktopAutoRestore.Paused]. */
    data object Paused : DesktopAutoBackup
}

/**
 * What one pass of Android's "auto restore on startup" did. Android runs it once per calendar day, so every answer
 * other than [Failed] and [Paused] settles that day: a start that found nothing must not query the server again until
 * tomorrow, unless a timed upload is due.
 */
internal sealed interface DesktopAutoRestore {
    /** The switch is off or the destination is incomplete: nothing was requested. */
    data object Disabled : DesktopAutoRestore

    /** Already checked today; the server was not contacted. */
    data object NotDue : DesktopAutoRestore

    /** The server has no compatible backup to merge; the day counts as checked. */
    data object Nothing : DesktopAutoRestore

    /** [merged] rows came over from the backups [names], and the merged snapshot went back up as [uploaded]. */
    data class Restored(val names: List<String>, val merged: Int, val uploaded: String) : DesktopAutoRestore

    /** The server had nothing new; the library went up as [name]. */
    data class Uploaded(val name: String) : DesktopAutoRestore

    /** Listing, downloading or uploading failed; the day stays unchecked so the next start tries again. */
    data object Failed : DesktopAutoRestore

    /** The newest backup cannot be merged, see [DesktopWebDavUi.problem]. Nothing was uploaded that would hide it. */
    data object Paused : DesktopAutoRestore
}

/**
 * Android's periodic WebDAV backup for the Windows client: the backups page edits the destination, tests it, uploads
 * the library it would otherwise export to a file, and offers the newest remote file as a preview. The page can also
 * let a timer upload on a saved interval, which is the same rule Android's periodic worker applies: upload once the
 * interval has passed since the last successful upload, never two at a time, and never retry in a tight loop. With the
 * automatic restore on, what the server has and this library lacks is merged before any automatic upload.
 *
 * Merging is not duplicated here: a download goes to a staging file and the existing
 * [DesktopLibraryBackup.preview]/restore flow takes over, so a remote restore and a local restore cannot drift apart.
 */
internal class DesktopWebDavOperations(
    private val storage: DesktopRuntime,
    private val backups: DesktopLibraryBackup,
    /** Replaced in tests; the app builds the Java engine here so no other module owns a Ktor engine. */
    client: DesktopWebDavClient? = null,
    /** Replaced in tests so the timer can be driven instead of waited on. */
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val preferences = storage.preferences.open("desktop_webdav")
    private val http = if (client == null) {
        HttpClient(Java) {
            install(HttpTimeout) {
                // A backup is a whole library: generous, but a stalled server must still end the action.
                connectTimeoutMillis = 30_000
                socketTimeoutMillis = 10 * 60_000
                requestTimeoutMillis = 30 * 60_000
            }
        }
    } else null
    private val client = client ?: DesktopWebDavClient(
        WebDavBackupClient(requireNotNull(http), requireNotNull(http), ::parseWebDavResources),
    )
    private val staging: Path = storage.paths.root.resolve("webdav")

    /**
     * Android's local periodical copies: the same export the upload sends is written here first, so a server that
     * refuses the file still leaves a restorable backup on this machine. The directory is Android's
     * `periodicalBackupDirectory` — the one the page picked, or the data root's `backups` when it picked none or the
     * picked one stopped being usable — so it is resolved per call instead of being frozen at construction.
     */
    private fun localBackups(settings: DesktopWebDavSettings) =
        DesktopLocalBackups(localDirectory(settings), clock)

    /** Where the copies of [settings] go; the page shows this path, so both sides resolve it the same way. */
    private fun localDirectory(settings: DesktopWebDavSettings): Path =
        desktopBackupDirectory(settings.outputDirectory, storage.paths.backups)

    private val syncState = DesktopWebDavSyncState(storage.paths.webDavSyncState)
    private val mutableUi = MutableStateFlow(DesktopWebDavUi())
    val ui = mutableUi.asStateFlow()

    private val lock = Mutex()

    /** The preview that came from the server, so that confirming it marks that backup as merged. */
    @Volatile
    private var previewed: RemotePreview? = null

    private class RemotePreview(val archive: DesktopBackupArchive, val directoryId: String, val file: WebDavBackupFile)

    /**
     * Runs one upload, restore or deletion at a time, from creating or fetching the snapshot to storing the outcome.
     * Not reentrant. All of [block] talks to the connection that is set when it starts.
     */
    private suspend fun <T> exclusive(block: suspend (DesktopWebDavConnection) -> T): T =
        lock.withLock { block(DesktopWebDavConnection(mutableUi.value.settings)) }

    /** Shows the outcome of an operation on [connection], unless the page is about another directory by now. */
    private fun publish(connection: DesktopWebDavConnection, change: (DesktopWebDavUi) -> DesktopWebDavUi): Boolean {
        val shown = mutableUi.updateAndGet { if (it.isAbout(connection)) change(it) else it }
        return shown.isAbout(connection)
    }

    private fun DesktopWebDavUi.isAbout(connection: DesktopWebDavConnection) =
        DesktopWebDavConnection(settings).directoryId == connection.directoryId

    /** Reads the saved destination once, at start-up; a copy that never configured one simply stays empty. */
    fun restore() {
        val values = preferences.snapshot()
        val settings = DesktopWebDavSettings.from(values)
        mutableUi.value = DesktopWebDavUi(
            settings = settings,
            problem = syncState.problem(DesktopWebDavConnection(settings).directoryId),
            lastUploadMillis = (values[KEY_LAST_UPLOAD] as? SourcePreferenceValue.Text)?.value?.toLongOrNull() ?: 0L,
            lastLocalMillis = (values[KEY_LAST_LOCAL] as? SourcePreferenceValue.Text)?.value?.toLongOrNull() ?: 0L,
            lastAutoRestoreCheckMillis =
                (values[KEY_LAST_AUTO_RESTORE_CHECK] as? SourcePreferenceValue.Text)?.value?.toLongOrNull() ?: 0L,
        )
        refreshLocal()
    }

    /** Re-reads the local copies; cheap, because retention only ever keeps a handful of files. */
    fun refreshLocal() {
        val directory = localDirectory(mutableUi.value.settings)
        val files = runCatching { DesktopLocalBackups(directory, clock).list() }.getOrDefault(emptyList())
        mutableUi.update { it.copy(localFiles = files, localDirectory = directory) }
    }

    fun settings(value: DesktopWebDavSettings) {
        val saved = preferences.edit(SourcePreferenceEdit(changes = value.toPreferences()))
        val connection = DesktopWebDavConnection(value)
        mutableUi.update {
            // The listing of another directory must not be offered for this one.
            val kept = if (it.isAbout(connection)) it else it.copy(files = emptyList(), listed = false, reachable = null)
            kept.copy(
                settings = value,
                error = if (saved) null else desktopText("webdav.settingsSaveFailed"),
                problem = syncState.problem(connection.directoryId),
            )
        }
        // A new output directory is a different set of local copies, so the row must not keep the old listing.
        refreshLocal()
    }

    /** Sends a `PROPFIND` with depth 0 so "reachable" means the directory answers, not that a download works. */
    suspend fun probe() {
        val connection = connection()
        try {
            client.probe(connection.settings)
            publish(connection) { it.copy(reachable = true, error = null) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            publish(connection) { it.copy(reachable = false, error = desktopWebDavError(error)) }
        }
    }

    /** Reads the remote directory; a failed refresh keeps the previous listing instead of pretending it is empty. */
    suspend fun refresh(): List<WebDavBackupFile> = list(connection())

    private fun connection() = DesktopWebDavConnection(mutableUi.value.settings).also(::requireConfigured)

    private fun requireConfigured(connection: DesktopWebDavConnection) =
        require(connection.settings.configured) { desktopText("webdav.notConfigured") }

    private suspend fun list(connection: DesktopWebDavConnection): List<WebDavBackupFile> = try {
        val files = client.list(connection.settings)
        publish(connection) { it.copy(files = files, listed = true, reachable = true, error = null) }
        files
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        publish(connection) { it.copy(reachable = false, error = desktopWebDavError(error)) }
        throw error
    }

    /**
     * The upload the user asks for: it merges nothing, and what other devices uploaded stays on the server until some
     * device has merged it.
     */
    suspend fun upload(): WebDavUploadResult = exclusive { connection ->
        requireConfigured(connection)
        withExport { upload(connection, it, clock()) }
    }

    /**
     * How long the timer should wait before the next automatic backup, `null` when there is nothing to wait for because
     * the interval is off or nothing can receive the file. `0` means "back up now", which is also what a fresh install
     * does: it has no previous backup to measure the interval against.
     *
     * The baseline is the last successful *upload* when a server is configured, so a refused upload is retried on the
     * caller's backoff instead of waiting a whole interval for a copy the user believes is in the cloud. Without a
     * server the baseline is the last local copy, which is Android's rule for a local-only destination.
     */
    fun autoBackupDelay(
        now: Long = clock(),
        settings: DesktopWebDavSettings = mutableUi.value.settings,
    ): Long? {
        if (!settings.autoBackupEnabled) return null
        val interval = settings.intervalMillis
        val last = if (settings.configured) mutableUi.value.lastUploadMillis else mutableUi.value.lastLocalMillis
        return if (last <= 0L) 0L else (last + interval - now).coerceAtLeast(0L)
    }

    /**
     * One tick of the timer. It waits for a running operation and looks at the settings and the interval again then. An
     * interval that has not passed and a disabled timer leave the remote alone; a failed upload keeps the previous
     * "last upload" so the retry happens after the caller's backoff.
     */
    suspend fun autoBackup(): DesktopAutoBackup {
        if (autoBackupDelay() == null) return DesktopAutoBackup.Disabled
        return exclusive { connection ->
            val settings = connection.settings
            val now = clock()
            when (autoBackupDelay(now, settings)) {
                null -> return@exclusive DesktopAutoBackup.Disabled
                0L -> Unit
                else -> return@exclusive DesktopAutoBackup.NotDue
            }
            if (settings.configured && settings.autoRestore) {
                return@exclusive when (val result = sync(connection, now, isUploadDue = true)) {
                    is DesktopAutoRestore.Restored -> DesktopAutoBackup.Merged(result)
                    is DesktopAutoRestore.Uploaded -> DesktopAutoBackup.Uploaded
                    DesktopAutoRestore.Paused -> DesktopAutoBackup.Paused
                    else -> DesktopAutoBackup.Failed
                }
            }
            try {
                if (settings.configured) {
                    withExport { upload(connection, it, now) }
                    DesktopAutoBackup.Uploaded
                } else {
                    keepLocalOnly(settings, now)
                    DesktopAutoBackup.Saved
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                publish(connection) { it.copy(error = desktopWebDavError(error)) }
                DesktopAutoBackup.Failed
            }
        }
    }

    /** A tick with no server: the same export Android's local-only destination writes, and nothing else. */
    private suspend fun keepLocalOnly(settings: DesktopWebDavSettings, now: Long) = withExport { file ->
        check(keepLocal(settings, file, now) != null) {
            desktopText("webdav.localFailed", localDirectory(settings))
        }
    }

    /** Exports the library to a staging file that never outlives [block]. */
    private suspend fun <T> withExport(block: suspend (Path) -> T): T {
        Files.createDirectories(staging)
        val file = Files.createTempFile(staging, "upload-", ".zip")
        try {
            Files.deleteIfExists(file)
            backups.export(file)
            return block(file)
        } finally {
            Files.deleteIfExists(file)
        }
    }

    /**
     * Android's `WebDavAutoRestoreRunner`: once per calendar day, merge the backups on the server this library does not
     * have yet and push the merged snapshot back so the next device sees the union.
     *
     * A day is settled whenever the check itself finished — finding no backup counts as checked, exactly like
     * Android, so a machine that is offline for a week does not hit the server on every start. A failure is *not*
     * settled, because the switch exists to reconcile with the server and a transient error should be retried.
     */
    suspend fun autoRestore(): DesktopAutoRestore {
        if (!mutableUi.value.settings.let { it.autoRestore && it.configured }) return DesktopAutoRestore.Disabled
        return exclusive { connection ->
            val settings = connection.settings
            val now = clock()
            val isUploadDue = autoBackupDelay(now, settings) == 0L
            when {
                // It may have been switched off while this waited for the lock.
                !settings.autoRestore || !settings.configured -> DesktopAutoRestore.Disabled
                isCheckedToday(now) && !isUploadDue -> DesktopAutoRestore.NotDue
                else -> sync(connection, now, isUploadDue)
            }
        }
    }

    private fun isCheckedToday(now: Long) = isSameDay(mutableUi.value.lastAutoRestoreCheckMillis, now)

    /** What one sync has looked at and merged so far, across its passes. */
    private class Progress(
        /** The day's first check also retries the older backups that could not be merged before. */
        val retriesFailed: Boolean,
    ) {
        val handled = HashSet<String>()
        val merged = ArrayList<String>()
        var rows = 0
    }

    private class SyncIncompleteException(val problem: DesktopWebDavProblem, cause: Exception) :
        Exception(cause.message, cause)

    /** Merges what the server has and this library has not seen, then uploads the result. */
    private suspend fun sync(
        connection: DesktopWebDavConnection,
        now: Long,
        isUploadDue: Boolean,
    ): DesktopAutoRestore = try {
        val files = listOwn(connection)
        val progress = Progress(retriesFailed = !isCheckedToday(now))
        merge(connection, files, progress, isFirstPass = true)
        val result = if (files.isEmpty() && !isUploadDue) {
            DesktopAutoRestore.Nothing
        } else {
            val name = uploadUnlessChanged(connection, progress, now)
            if (progress.merged.isEmpty()) {
                DesktopAutoRestore.Uploaded(name)
            } else {
                DesktopAutoRestore.Restored(progress.merged, progress.rows, name)
            }
        }
        setProblem(connection, null)
        rememberAutoRestoreCheck(connection, now)
        result
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        val problem = (error as? SyncIncompleteException)?.problem
        if (problem != null) setProblem(connection, problem)
        // The local copy does not depend on the server.
        if (isUploadDue && isLocalCopyDue(connection.settings, now)) {
            optional { keepLocalOnly(connection.settings, now) }
        }
        publish(connection) { it.copy(error = if (problem == null) desktopWebDavError(error) else null) }
        if (problem == null) DesktopAutoRestore.Failed else DesktopAutoRestore.Paused
    }

    private suspend fun listOwn(connection: DesktopWebDavConnection) =
        list(connection).filter { it.namespace == RemoteNamespace.V3 }

    /**
     * Merges the backups of [files] (newest first) that this library does not have yet. The newest one goes first and
     * has the last word: the older ones then only add what is still missing, each before the ones older than itself.
     * They can hold data the newest lacks when a device uploaded without merging. One that is in this library already
     * is not restored again, because it would undo what the user changed since.
     *
     * Only the newest one can fail the sync, after the older ones had their turn. An older one that cannot be merged
     * stays on the server, because the cleanup leaves alone what is not merged. It is tried again after all the others,
     * so that a few broken ones cannot take up every pass.
     */
    private suspend fun merge(
        connection: DesktopWebDavConnection,
        files: List<WebDavBackupFile>,
        progress: Progress,
        isFirstPass: Boolean,
    ) {
        val newest = files.firstOrNull() ?: return
        val directory = connection.directoryId
        val failedBefore = syncState.failed(directory)
        val (open, skipped) = files.filter { isUnknown(connection, it, progress) }
            .partition { it == newest || progress.retriesFailed || it.name !in failedBefore }
        val candidates = open.sortedBy { if (it == newest) -1 else failedBefore.indexOf(it.name) }
            .take(MAX_BACKUPS_PER_PASS).toSet()
        // The rest of a long backlog is left for the next syncs.
        (if (isFirstPass) files else candidates + skipped).mapTo(progress.handled) { it.name }
        var newestFailure: Exception? = null
        for (file in files) {
            if (file !in candidates) continue
            try {
                progress.rows += merge(connection, file, keepsLocal = file != newest)
                syncState.addMerged(directory, file.name)
                progress.merged += file.name
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                syncState.addFailed(directory, file.name)
                if (file == newest) newestFailure = error
            }
        }
        newestFailure?.let { throw it }
    }

    private fun isUnknown(connection: DesktopWebDavConnection, file: WebDavBackupFile, progress: Progress) =
        file.name !in progress.handled && !syncState.isMerged(connection.directoryId, file.name)

    private suspend fun merge(connection: DesktopWebDavConnection, file: WebDavBackupFile, keepsLocal: Boolean): Int =
        withDownload(connection, file) { path ->
            incompleteOnError(DesktopWebDavProblem.NEWEST_DAMAGED) { backups.preview(path) }.use { archive ->
                // Early Kototoro Pure builds uploaded under the full app's names. Their settings are not for this app.
                val isPure = BackupEdition.ofAppId(archive.index.appId) == BackupEdition.PURE
                incompleteOnError(DesktopWebDavProblem.RECORDS_NOT_RESTORED) {
                    backups.restore(archive, keepsLocal || isPure)
                }
            }
        }

    private suspend fun <T> incompleteOnError(problem: DesktopWebDavProblem, block: suspend () -> T): T = try {
        block()
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        throw SyncIncompleteException(problem, error)
    }

    /**
     * Uploads the library unless the backups on the server changed since they were merged; new ones are merged first.
     * WebDAV has no transactions, so another device can still upload after the last look. Its backup then stays on the
     * server, being unknown here, and is merged by the next sync.
     */
    private suspend fun uploadUnlessChanged(
        connection: DesktopWebDavConnection,
        progress: Progress,
        now: Long,
    ): String {
        repeat(MAX_UPLOAD_PASSES) {
            var files = emptyList<WebDavBackupFile>()
            val uploaded = withExport { export ->
                files = listOwn(connection)
                if (files.any { isUnknown(connection, it, progress) }) null else upload(connection, export, now)
            }
            if (uploaded != null) return uploaded.name
            merge(connection, files, progress, isFirstPass = false)
        }
        error("The WebDAV directory keeps changing")
    }

    /** Marks today as checked; Android persists it so a restart later the same day stays quiet. */
    private fun rememberAutoRestoreCheck(connection: DesktopWebDavConnection, now: Long) {
        if (!publish(connection) { it.copy(lastAutoRestoreCheckMillis = now) }) return
        preferences.edit(
            SourcePreferenceEdit(
                changes = mapOf(KEY_LAST_AUTO_RESTORE_CHECK to SourcePreferenceValue.Text(now.toString())),
            ),
        )
    }

    private fun setProblem(connection: DesktopWebDavConnection, problem: DesktopWebDavProblem?) {
        syncState.setProblem(connection.directoryId, problem)
        publish(connection) { it.copy(problem = problem) }
    }

    /** Uploads [file] under the shared naming scheme, then applies the retention count. */
    private suspend fun upload(connection: DesktopWebDavConnection, file: Path, now: Long): WebDavUploadResult {
        val settings = connection.settings
        // Android writes the local copy before it uploads: a server that answers 500 must not cost the backup.
        val local = keepLocal(settings, file, now)
        val name = client.remoteName(
            dataVersion = DESKTOP_BACKUP_DATA_VERSION,
            timestamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(now)),
        )
        // Before the request, because a failed one may leave a partial file that is still this computer's own.
        syncState.addMerged(connection.directoryId, name)
        client.upload(settings, file, name)
        rememberUpload(connection, now)
        setProblem(connection, null)
        // The backup is on the server: what follows is only tidying up and must not make it look failed.
        val removed = optional {
            client.trim(settings, uploadedName = name) { syncState.isMerged(connection.directoryId, it) }
        }.orEmpty()
        optional { list(connection) }
        return WebDavUploadResult(name, Files.size(file), removed, local)
    }

    private suspend fun <T> optional(block: suspend () -> T): T? = try {
        block()
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        null
    }

    private fun isLocalCopyDue(settings: DesktopWebDavSettings, now: Long): Boolean {
        val last = mutableUi.value.lastLocalMillis
        return settings.keepLocalCopy && (last <= 0L || last + settings.intervalMillis <= now)
    }

    /** The local copy of [file], when the page asks for one; a failing disk keeps the upload going, like Android's. */
    private fun keepLocal(settings: DesktopWebDavSettings, file: Path, now: Long): String? {
        if (!settings.keepLocalCopy) return null
        val copies = localBackups(settings)
        val kept = runCatching { copies.keep(file, now) }.getOrNull()
        if (kept != null) {
            preferences.edit(
                SourcePreferenceEdit(changes = mapOf(KEY_LAST_LOCAL to SourcePreferenceValue.Text(now.toString()))),
            )
            mutableUi.update { it.copy(lastLocalMillis = now) }
        }
        if (settings.trimLocal) runCatching { copies.trim(settings.localCount) }
        refreshLocal()
        return kept?.fileName?.toString()
    }

    /** A successful upload is the only thing that moves the timer's baseline, so a failed one is retried. */
    private fun rememberUpload(connection: DesktopWebDavConnection, now: Long) {
        if (!publish(connection) { it.copy(lastUploadMillis = now, error = null) }) return
        preferences.edit(
            SourcePreferenceEdit(changes = mapOf(KEY_LAST_UPLOAD to SourcePreferenceValue.Text(now.toString()))),
        )
    }

    /** Downloads [file] into the staging directory for the time of [block]. */
    private suspend fun <T> withDownload(
        connection: DesktopWebDavConnection,
        file: WebDavBackupFile,
        block: suspend (Path) -> T,
    ): T {
        Files.createDirectories(staging)
        val destination = staging.resolve(file.name)
        try {
            client.download(connection.settings, file.name, destination)
            return block(destination)
        } finally {
            Files.deleteIfExists(destination)
        }
    }

    /** Downloads the listed [file] for the user to look at; [restore] merges it. */
    suspend fun preview(file: WebDavBackupFile): DesktopBackupArchive = exclusive { connection ->
        requireListed(connection, file)
        withDownload(connection, file) { backups.preview(it) }
            .also { previewed = RemotePreview(it, connection.directoryId, file) }
    }

    /** Merges a previewed backup, which may also be a local file; only one from the server concerns the lock. */
    suspend fun restore(archive: DesktopBackupArchive): Int {
        val remote = previewed?.takeIf { it.archive === archive } ?: return backups.restore(archive)
        previewed = null
        return exclusive { connection ->
            val rows = backups.restore(archive)
            if (remote.directoryId == connection.directoryId) {
                syncState.addMerged(connection.directoryId, remote.file.name)
                // The automatic upload waits for the newest backup, which may be in this library now.
                if (syncState.problem(connection.directoryId) != null &&
                    optional { listOwn(connection) }?.firstOrNull()?.name == remote.file.name
                ) {
                    setProblem(connection, null)
                }
            }
            rows
        }
    }

    suspend fun delete(file: WebDavBackupFile) = exclusive { connection ->
        requireListed(connection, file)
        client.delete(connection.settings, file.name)
        publish(connection) { it.copy(files = it.files - file) }
        optional { list(connection) }
        Unit
    }

    /** The listing is emptied when the directory changes, where the same name may stand for something else. */
    private fun requireListed(connection: DesktopWebDavConnection, file: WebDavBackupFile) {
        requireConfigured(connection)
        val ui = mutableUi.value
        check(ui.isAbout(connection) && file in ui.files) { desktopText("webdav.listOutdated") }
    }

    internal fun close() {
        http?.close()
    }
}

internal data class WebDavUploadResult(
    val name: String,
    val size: Long,
    val removed: List<String>,
    /** The local copy written before the upload, `null` when the page has "keep a local copy" off. */
    val local: String? = null,
)

/** As on Android. */
private const val MAX_BACKUPS_PER_PASS = 5
private const val MAX_UPLOAD_PASSES = 3

/** Epoch millis of the last successful upload, kept next to the destination it belongs to. */
private const val KEY_LAST_UPLOAD = "webdav_last_upload_millis"

/** Epoch millis of the last local copy; Android shows it as "last successful backup" on the periodical page. */
private const val KEY_LAST_LOCAL = "webdav_last_local_backup_millis"

/** Epoch millis of the last automatic restore check, which Android's runner compares as a calendar day. */
private const val KEY_LAST_AUTO_RESTORE_CHECK = "webdav_last_auto_restore_check_millis"

/**
 * Android compares the two instants as `yyyy-MM-dd` in the device zone, so "today" is the user's day rather than a
 * rolling 24 hours: a start at 23:59 and one at 00:01 are two different days.
 */
private fun isSameDay(previous: Long, now: Long): Boolean {
    if (previous <= 0L) return false
    val format = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    return format.format(Date(previous)) == format.format(Date(now))
}

/** A server's own message is the useful part ("401 Unauthorized"); the exception name is the last resort. */
private fun desktopWebDavError(error: Exception): String =
    error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
