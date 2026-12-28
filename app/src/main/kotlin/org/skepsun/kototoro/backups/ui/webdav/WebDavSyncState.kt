package org.skepsun.kototoro.backups.ui.webdav

import android.content.Context
import android.util.Log
import androidx.annotation.StringRes
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.skepsun.kototoro.R
import org.skepsun.kototoro.backups.webdav.WebDavEndpoint
import org.skepsun.kototoro.core.prefs.AppSettings
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/** Why the automatic WebDAV upload is waiting; the backups page and a notification tell the user. */
enum class WebDavSyncProblem(@StringRes val messageRes: Int) {
    /** Records of this app's newest backup could not be stored here. */
    RECORDS_NOT_RESTORED(R.string.webdav_sync_problem_records),

    /** This app's newest backup cannot be read. */
    NEWEST_DAMAGED(R.string.webdav_sync_problem_damaged),

    /** The upload is due but the server did not cooperate. */
    UPLOAD_FAILED(R.string.webdav_sync_problem_upload),
}

/**
 * What this device knows about the WebDAV directory, and the lock around everything that changes it.
 *
 * Stored in the no-backup directory: another device, or this one after its data was restored from elsewhere, has
 * merged different backups. Losing the file is safe, since unknown backups are merged again and not removed.
 */
@Singleton
class WebDavSyncState @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: AppSettings,
) {

    @Serializable
    private data class Data(
        /** The hashed address and account that [merged], [failed] and [problem] belong to. */
        val directory: String = "",
        /** Oldest entry first. */
        val merged: List<String> = emptyList(),
        /** The one tried last comes last. */
        val failed: List<String> = emptyList(),
        val problem: WebDavSyncProblem? = null,
        val problemTime: Long = 0L,
        val lastOtherCopyTime: Long = 0L,
    )

    private val mutex = Mutex()
    private var cached: Data? = null

    private val file: File
        get() = File(context.noBackupFilesDir, FILE_NAME)

    /**
     * Runs one WebDAV upload or restore at a time, from creating or fetching the snapshot to storing the outcome.
     * Not reentrant: [block] must not call another entry point that takes the lock.
     */
    suspend fun <T> exclusive(block: suspend () -> T): T = mutex.withLock { block() }

    /**
     * Restores a backup file from outside WebDAV with [block]. One that replaces the library needs the lock, or a sync
     * running meanwhile would record a backup as merged whose data is replaced right after.
     */
    suspend fun <T> restoringFile(isLibraryReplaced: Boolean, block: suspend () -> T): T =
        if (isLibraryReplaced) {
            exclusive {
                forgetMerged()
                block()
            }
        } else {
            block()
        }

    /** Whether everything in the remote backup [name] is in this library: it was merged, or uploaded from here. */
    fun isMerged(name: String): Boolean = name in read().merged

    /**
     * A name is not dropped when a listing lacks it: some servers show an upload late, and a backup forgotten here is
     * never cleaned up. The length is limited instead.
     */
    fun addMerged(name: String) = update {
        it.copy(merged = (it.merged - name + name).takeLast(MAX_NAMES), failed = it.failed - name)
    }

    /** Names of backups that could not be merged, the one that waits longest for another try first. */
    val failed: List<String>
        get() = read().failed

    fun addFailed(name: String) = update { it.copy(failed = (it.failed - name + name).takeLast(MAX_NAMES)) }

    /**
     * Call before the library is replaced: what was merged into it is gone then. Throws when the old names would come
     * back after a restart, because the cleanup would delete backups by them.
     */
    @Synchronized
    fun forgetMerged() {
        val new = read().copy(merged = emptyList(), failed = emptyList())
        cached = new
        if (!write(new) && file.exists() && !file.delete()) {
            throw IOException("Cannot reset the WebDAV sync state")
        }
    }

    val problem: WebDavSyncProblem?
        get() = read().problem

    val problemTime: Long
        get() = read().problemTime

    fun setProblem(value: WebDavSyncProblem?, now: Long = System.currentTimeMillis()) = update {
        it.copy(problem = value, problemTime = if (value == null) 0L else now)
    }

    /** When the periodical backup last wrote a copy that does not go to WebDAV. */
    var lastOtherCopyTime: Long
        get() = read().lastOtherCopyTime
        set(value) = update { it.copy(lastOtherCopyTime = value) }

    @Synchronized
    private fun read(): Data {
        val stored = cached ?: runCatching {
            json.decodeFromString<Data>(file.readText())
        }.getOrDefault(Data()).also { cached = it }
        val directory = directoryId()
        return if (stored.directory == directory) {
            stored
        } else {
            Data(directory = directory, lastOtherCopyTime = stored.lastOtherCopyTime)
        }
    }

    /** A failed write only costs knowledge after a restart, so it must not stop a backup. */
    @Synchronized
    private fun update(transform: (Data) -> Data) {
        val new = transform(read())
        if (new == cached) return
        cached = new
        write(new)
    }

    private fun write(data: Data): Boolean = try {
        val temp = File(file.path + ".tmp")
        temp.outputStream().use {
            it.write(json.encodeToString(data).toByteArray())
            it.fd.sync()
        }
        temp.renameTo(file) || throw IOException("Cannot rename")
    } catch (e: IOException) {
        Log.w(TAG, "Cannot store the WebDAV sync state: ${e.javaClass.simpleName}")
        false
    }

    private fun directoryId(): String {
        val url = WebDavEndpoint(
            serverUrl = settings.backupWebDavServerUrl.orEmpty(),
            remotePath = settings.backupWebDavRemotePath.orEmpty(),
        ).url()
        // Lowercases the scheme and host and drops the default port.
        val normalized = url.toHttpUrlOrNull()?.toString() ?: url
        return MessageDigest.getInstance("SHA-256")
            .digest("$normalized\n${settings.backupWebDavUsername.orEmpty()}".toByteArray())
            .toHexString()
    }

    private companion object {
        const val TAG = "WebDavSyncState"
        const val FILE_NAME = "webdav_sync_state.json"

        /** Far more than a directory holds: every device keeps at most 32. */
        const val MAX_NAMES = 1000
        val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
        }
    }
}
