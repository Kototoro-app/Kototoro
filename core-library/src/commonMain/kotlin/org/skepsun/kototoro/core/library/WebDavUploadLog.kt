package org.skepsun.kototoro.core.library

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The names of the WebDAV backups this device uploaded, so that its cleanup can leave the others alone. Every name has
 * a random part, so one list serves all servers.
 *
 * [load] and [save] keep the names, oldest first, with the library they were made from. Losing them is safe: an unknown
 * backup stays on the server.
 */
class WebDavUploadLog(
    private val load: () -> List<String>,
    private val save: (List<String>) -> Unit,
) {
    private val mutex = Mutex()
    private var names: List<String>? = null

    suspend fun add(name: String) = mutex.withLock {
        val updated = (current() - name + name).takeLast(MAX_NAMES)
        names = updated
        save(updated)
    }

    suspend fun contains(name: String): Boolean = mutex.withLock { name in current() }

    private fun current(): List<String> = names ?: load().also { names = it }

    private companion object {
        /** Far more than one device keeps on a server. */
        const val MAX_NAMES = 1000
    }
}
