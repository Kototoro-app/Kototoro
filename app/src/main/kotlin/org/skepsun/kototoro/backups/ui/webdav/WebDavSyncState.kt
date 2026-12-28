package org.skepsun.kototoro.backups.ui.webdav

import android.content.Context
import androidx.annotation.StringRes
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.skepsun.kototoro.R
import java.io.File
import java.io.IOException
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
) {

    @Serializable
    private data class Data(
        val merged: Set<String> = emptySet(),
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

    /** Whether everything in the remote backup [name] is in this library: it was merged, or uploaded from here. */
    fun isMerged(name: String): Boolean = name in read().merged

    fun addMerged(name: String) = update { it.copy(merged = it.merged + name) }

    /** Forgets backups that are no longer on the server. */
    fun retainMerged(names: Set<String>) = update { it.copy(merged = it.merged intersect names) }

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
    private fun read(): Data = cached ?: runCatching {
        json.decodeFromString<Data>(file.readText())
    }.getOrDefault(Data()).also { cached = it }

    @Synchronized
    private fun update(transform: (Data) -> Data) {
        val old = read()
        val new = transform(old)
        if (new == old) return
        val temp = File(file.path + ".tmp")
        temp.writeText(json.encodeToString(new))
        if (!temp.renameTo(file)) throw IOException("Cannot store the WebDAV sync state")
        cached = new
    }

    private companion object {
        const val FILE_NAME = "webdav_sync_state.json"
        val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
        }
    }
}
