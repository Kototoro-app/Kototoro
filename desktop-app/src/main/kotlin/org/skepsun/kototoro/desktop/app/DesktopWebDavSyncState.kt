package org.skepsun.kototoro.desktop.app

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest

/** Why the automatic WebDAV upload is waiting; the backups page tells the user. */
internal enum class DesktopWebDavProblem {
    /** The newest backup could not be merged into this library. */
    RECORDS_NOT_RESTORED,

    /** The newest backup cannot be read. */
    NEWEST_DAMAGED,
}

/** The WebDAV directory and account of [settings]. One operation works on one of these, whatever the user changes. */
internal class DesktopWebDavConnection(val settings: DesktopWebDavSettings) {
    /** Tells directories apart without giving away the address. */
    val directoryId: String by lazy {
        val url = desktopWebDavEndpoint(settings).url()
        // Lowercases the scheme and host and drops the default port.
        val normalized = url.toHttpUrlOrNull()?.toString() ?: url
        MessageDigest.getInstance("SHA-256").digest("$normalized\n${settings.username}".toByteArray())
            .joinToString("") { "%02x".format(it) }
    }
}

/**
 * What this computer knows about the WebDAV directory, as Android's `WebDavSyncState`: it belongs to this library and is
 * part of no backup or sync. Losing the file is safe, since unknown backups are merged again and not removed.
 *
 * Only the directory used last is remembered; every call names the one it is about.
 */
internal class DesktopWebDavSyncState(private val file: Path) {
    @Serializable
    private data class Data(
        /** The [DesktopWebDavConnection.directoryId] that everything else belongs to. */
        val directory: String = "",
        /** Oldest entry first. */
        val merged: List<String> = emptyList(),
        /** The one tried last comes last. */
        val failed: List<String> = emptyList(),
        val problem: DesktopWebDavProblem? = null,
    )

    private var cached: Data? = null

    /** Whether everything in the remote backup [name] is in this library: it was merged, or uploaded from here. */
    fun isMerged(directory: String, name: String): Boolean = name in read(directory).merged

    /** A name is not dropped when a listing lacks it, because some servers show an upload late. */
    fun addMerged(directory: String, name: String) = update(directory) {
        it.copy(merged = (it.merged - name + name).takeLast(MAX_NAMES), failed = it.failed - name)
    }

    /** Names of backups that could not be merged, the one that waits longest for another try first. */
    fun failed(directory: String): List<String> = read(directory).failed

    fun addFailed(directory: String, name: String) = update(directory) {
        it.copy(failed = (it.failed - name + name).takeLast(MAX_NAMES))
    }

    fun problem(directory: String): DesktopWebDavProblem? = read(directory).problem

    fun setProblem(directory: String, value: DesktopWebDavProblem?) = update(directory) { it.copy(problem = value) }

    @Synchronized
    private fun read(directory: String): Data {
        val stored = cached
            ?: runCatching { json.decodeFromString<Data>(Files.readString(file)) }.getOrDefault(Data()).also { cached = it }
        return if (stored.directory == directory) stored else Data(directory)
    }

    /** A failed write only costs knowledge after a restart, so it must not stop a backup. */
    @Synchronized
    private fun update(directory: String, transform: (Data) -> Data) {
        val new = transform(read(directory))
        if (new == cached) return
        cached = new
        try {
            val temp = file.resolveSibling("${file.fileName}.tmp")
            FileChannel.open(
                temp, StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING,
            ).use { channel ->
                val bytes = ByteBuffer.wrap(json.encodeToString(new).toByteArray())
                while (bytes.hasRemaining()) channel.write(bytes)
                channel.force(true)
            }
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: IOException) {
            // Kept in memory until the next start.
        }
    }

    private companion object {
        /** Far more than a directory holds. */
        const val MAX_NAMES = 1000
        val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
        }
    }
}
