package org.skepsun.kototoro.backups.ui.webdav

import android.content.Context
import android.net.Uri
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableSharedFlow
import okhttp3.OkHttpClient
import org.skepsun.kototoro.backups.data.BackupRepository
import org.skepsun.kototoro.backups.data.OlderBackupsMerge
import org.skepsun.kototoro.backups.data.model.BackupIndex
import org.skepsun.kototoro.backups.domain.BackupFlowPolicy
import org.skepsun.kototoro.backups.domain.BackupSection
import org.skepsun.kototoro.backups.domain.BackupWebDavRestoreCoordinator
import org.skepsun.kototoro.backups.domain.BackupWebDavUploadCoordinator
import org.skepsun.kototoro.backups.domain.ExternalBackupStorage
import org.skepsun.kototoro.backups.ui.periodical.PeriodicalBackupRunner
import org.skepsun.kototoro.backups.ui.periodical.TelegramBackupUploader
import org.skepsun.kototoro.backups.ui.periodical.WebDavBackupUploader
import org.skepsun.kototoro.backups.ui.periodical.createWebDavHttpClient
import org.skepsun.kototoro.backups.ui.periodical.parseWebDavResponse
import org.skepsun.kototoro.backups.webdav.WebDavBackupClient
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.util.CompositeResult
import java.io.File
import java.util.Collections
import java.util.Date
import java.util.TreeSet
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * One installation of the app: the real backup classes over a real HTTP client. Only the preferences, the database
 * ([library]) and the local folder are replaced.
 */
internal class WebDavTestDevice(
    server: FakeWebDavServer,
    directory: File,
    vararg works: String,
    var dataVersion: Int,
    var retention: Int = 1,
    var isAutoRestoreEnabled: Boolean = true,
    var isUploadEnabled: Boolean = true,
    /** Whether the interval of the periodical backup has passed when the test starts and after every [nextDay]. */
    var isUploadDue: Boolean = true,
    keepsLocalCopy: Boolean = false,
    sendsToTelegram: Boolean = false,
) {

    val library: MutableSet<String> = Collections.synchronizedSet(TreeSet(works.toList()))

    /** Works this device cannot store, such as one whose number belongs to another work here. */
    val rejected = HashSet<String>()
    val restoredSections = ArrayList<Set<BackupSection>>()

    /** For every restore, the round of older backups it belonged to; null when it was the latest word. */
    val olderBackups = ArrayList<OlderBackupsMerge?>()

    /** The format of the backups that are restored. */
    var schema = BackupRepository.RestoreSemanticContext(3, 4)
    var serverUrl = server.url

    /** Emits the key of a changed preference. */
    val changes = MutableSharedFlow<String?>(extraBufferCapacity = 1)
    val localCopies = ArrayList<Set<String>>()
    val telegramCopies = ArrayList<Set<String>>()

    /** Runs while a snapshot is being created, before the library is read. */
    var onSnapshot: suspend () -> Unit = {}

    /** Runs while a backup is being merged. */
    var onRestore: suspend () -> Unit = {}

    var lastUploadTime = previousUploadTime()
    var lastCheckTime = 0L
    private var lastLocalCopy: Date? = null

    val settings: AppSettings = mockk(relaxed = true) {
        every { backupWebDavServerUrl } answers { serverUrl }
        every { observe(*anyVararg()) } returns changes
        every { backupWebDavRemotePath } returns ""
        every { backupWebDavUsername } returns "fixture"
        every { backupWebDavPassword } returns "fixture-password"
        every { isPeriodicalBackupEnabled } answers { isUploadEnabled }
        every { isBackupWebDavUploadEnabled } answers { isUploadEnabled }
        every { isBackupWebDavAutoRestoreEnabled } answers { isAutoRestoreEnabled }
        every { isBackupWebDavKeepLocalCopyEnabled } returns keepsLocalCopy
        every { periodicalBackupDirectory } returns if (keepsLocalCopy) mockk<Uri>() else null
        every { isBackupTelegramUploadEnabled } returns sendsToTelegram
        every { periodicalBackupFrequencyMillis } returns 7 * DAY
        every { periodicalBackupMaxCount } returns Int.MAX_VALUE
        every { periodicalBackupRemoteMaxCount } answers { retention }
        every { backupWebDavDataVersion } answers { dataVersion }
        every { backupWebDavDataVersion = any() } answers { dataVersion = firstArg() }
        every { backupWebDavLastUploadTime } answers { lastUploadTime }
        every { backupWebDavLastUploadTime = any() } answers { lastUploadTime = firstArg() }
        every { backupWebDavLastAutoRestoreCheckTime } answers { lastCheckTime }
        every { backupWebDavLastAutoRestoreCheckTime = any() } answers { lastCheckTime = firstArg() }
    }

    val context: Context = mockk(relaxed = true) {
        every { cacheDir } returns File(directory, "cache").apply { mkdirs() }
        every { noBackupFilesDir } returns File(directory, "no_backup").apply { mkdirs() }
        every { getExternalFilesDir(any()) } returns File(directory, "backups").apply { mkdirs() }
        every { getString(any()) } returns "Kototoro"
    }

    val repository: BackupRepository = mockk {
        every { resolveRestoreSemanticContext(any()) } answers { schema }
        coEvery { createBackup(any(), any(), any()) } coAnswers {
            onSnapshot()
            val zip = firstArg<ZipOutputStream>()
            ZipInputStream(FakeWebDavServer.archive(library.toList()).inputStream()).use { source ->
                generateSequence { source.nextEntry }.forEach { entry ->
                    zip.putNextEntry(entry)
                    source.copyTo(zip)
                    zip.closeEntry()
                }
            }
        }
        coEvery { restoreBackup(any(), any(), any(), any(), any(), any(), any(), any()) } coAnswers {
            onRestore()
            restoredSections += secondArg<Set<BackupSection>>()
            olderBackups += arg<OlderBackupsMerge?>(7)
            var result = CompositeResult.EMPTY
            for (work in FakeWebDavServer.readLibrary(firstArg<ZipInputStream>())) {
                result += runCatching {
                    require(work !in rejected) { "conflict" }
                    library += work
                }
            }
            BackupRepository.RestoreBackupResult(result, false, null as BackupIndex?)
        }
    }

    private val storage: ExternalBackupStorage = mockk(relaxed = true) {
        coEvery { getLastBackupDate() } answers { lastLocalCopy }
        coEvery { put(any()) } answers {
            localCopies += FakeWebDavServer.readLibrary(firstArg<File>().readBytes())
            lastLocalCopy = Date()
            mockk()
        }
    }

    private val telegram: TelegramBackupUploader = mockk(relaxed = true) {
        every { isAvailable } returns sendsToTelegram
        coEvery { uploadBackup(any()) } answers {
            telegramCopies += FakeWebDavServer.readLibrary(firstArg<File>().readBytes())
        }
    }

    private val client = OkHttpClient().let { base ->
        WebDavBackupClient(createWebDavHttpClient(base, 30), createWebDavHttpClient(base, 120), ::parseWebDavResponse)
    }

    val state = WebDavSyncState(context, settings)
    val policy = BackupFlowPolicy(settings)
    val uploader = WebDavBackupUploader(settings, client, state)
    val uploads = BackupWebDavUploadCoordinator(settings, uploader, state)
    private val restores = BackupWebDavRestoreCoordinator(settings)
    val manualRestore = WebDavManualRestore(context, repository, uploader, restores, state)
    private val autoRestore =
        WebDavAutoRestoreRunner(context, settings, repository, uploader, restores, uploads, policy, state)
    private val periodical = PeriodicalBackupRunner(context, storage, telegram, repository, settings, policy, uploads, state)

    suspend fun autoRestore() = autoRestore.run()

    suspend fun periodicalBackup() = periodical.run()

    /** What "Upload backup now" does. */
    suspend fun uploadNow() = uploads.exclusive {
        val file = File.createTempFile("manual", ".zip", context.cacheDir)
        try {
            ZipOutputStream(file.outputStream()).use { repository.createBackup(it, null) }
            uploads.uploadAndCommit(file, "manual")
        } finally {
            file.delete()
        }
    }

    /** The next calendar day, with the periodical backup due again unless [isUploadDue] says otherwise. */
    fun nextDay() {
        lastCheckTime = 0L
        state.lastSyncUploadTime = 0L
        lastUploadTime = previousUploadTime()
    }

    private fun previousUploadTime() = System.currentTimeMillis() - if (isUploadDue) 30 * DAY else 0L

    companion object {
        const val DAY = 24L * 60 * 60 * 1000
    }
}
