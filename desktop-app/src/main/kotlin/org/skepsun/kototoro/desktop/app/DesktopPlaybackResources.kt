package org.skepsun.kototoro.desktop.app

import org.skepsun.kototoro.core.source.SourcePage
import java.io.Closeable

internal fun Iterable<SourcePage>.desktopPlaybackLeaseIds(): Set<String> =
    mapNotNullTo(linkedSetOf()) { it.playbackLeaseId }

/** libmpv treats a non-http proxy value as direct, overriding an inherited HTTP proxy for this player only. */
internal fun desktopManagedMpvOptions(managed: Boolean): Map<String, String> =
    if (managed) mapOf("http-proxy" to "none") else emptyMap()

/** A native consumer may still be reading after the selected episode has been replaced in UI state. */
internal class DesktopPlaybackResource<T : Closeable>(
    val value: T,
    private val lease: Closeable?,
    private val removed: (DesktopPlaybackResource<T>) -> Unit,
) : Closeable {
    private var closed = false

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        try {
            value.close()
        } finally {
            try { lease?.close() } finally { removed(this) }
        }
    }
}

/** Own only proxy-backed native windows, so session shutdown finishes those readers before closing the host. */
internal class DesktopPlaybackResources : Closeable {
    private val managed = mutableSetOf<DesktopPlaybackResource<*>>()
    private var closing = false

    fun <T : Closeable> create(lease: Closeable?, construct: () -> T): DesktopPlaybackResource<T> {
        val resource = runCatching {
            DesktopPlaybackResource(construct(), lease) { synchronized(this) { managed.remove(it) } }
        }.getOrElse { error ->
            try { lease?.close() } catch (cleanup: Throwable) { error.addSuppressed(cleanup) }
            throw error
        }
        if (lease != null) {
            val registered = synchronized(this) { !closing && managed.add(resource) }
            if (!registered) {
                resource.close()
                error("Playback session is closing")
            }
        }
        return resource
    }

    override fun close() {
        val pending = synchronized(this) {
            closing = true
            managed.toList()
        }
        var failure: Throwable? = null
        for (resource in pending) {
            try { resource.close() } catch (error: Throwable) {
                if (failure == null) failure = error else failure.addSuppressed(error)
            }
        }
        failure?.let { throw it }
    }
}
