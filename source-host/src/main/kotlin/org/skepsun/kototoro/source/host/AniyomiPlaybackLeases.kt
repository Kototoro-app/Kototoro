package org.skepsun.kototoro.source.host

import org.skepsun.kototoro.core.source.AniyomiHttpServerPlaceholder
import org.skepsun.kototoro.core.source.SourcePage
import java.io.Closeable
import java.io.IOException
import java.util.IdentityHashMap
import java.util.UUID
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Implemented only by the parent-owned compatibility ABI, not Android/Dex or extension-defined adapters. */
interface AniyomiManagedHttpServer {
    fun startManaged(): Int
    fun stopManaged()
}

internal class AniyomiPlaybackLeases(private val claimTimeoutMillis: Long = 120_000L) : Closeable {
    private class Live(val source: Any, val server: AniyomiManagedHttpServer, val pin: Closeable, val port: Int) {
        var owners: Int = 0
    }

    private data class Owner(val live: Live, val expiry: ScheduledFuture<*>?)
    private val active = IdentityHashMap<Any, Live>()
    private val owners = HashMap<String, Owner>()
    private val reaper = ScheduledThreadPoolExecutor(1) { job ->
        Thread(job, "Aniyomi unclaimed playback cleanup").apply { isDaemon = true }
    }.apply {
        removeOnCancelPolicy = true
        setExecuteExistingDelayedTasksAfterShutdownPolicy(false)
    }
    private var closed = false

    /**
     * Only results with the v17 placeholder may start a server. The registry pin keeps the exact extension generation
     * alive after getPages returns and while a plugin is uninstalled or replaced during playback.
     */
    @Synchronized
    fun open(source: Any, pin: () -> Closeable, factory: () -> AniyomiManagedHttpServer?): Pair<String, Int> {
        check(!closed) { "Aniyomi playback is closed" }
        check(owners.size < MAX_OWNERS) { "Too many active Aniyomi playback requests" }
        val live = active[source] ?: create(source, pin, factory).also { active[source] = it }
        return register(live, unclaimed = true) to live.port
    }

    private fun create(source: Any, pin: () -> Closeable, factory: () -> AniyomiManagedHttpServer?): Live {
        val keep = pin()
        var server: AniyomiManagedHttpServer? = null
        try {
            server = factory() ?: throw IOException("Aniyomi source did not provide its loopback server")
            val port = server.startManaged()
            if (port !in 1024..65535) throw IOException("Aniyomi loopback did not bind an ephemeral port")
            return Live(source, server, keep, port)
        } catch (failure: Throwable) {
            // Bind failures and partially initialized servers must not keep the loader pinned.
            try { server?.stopManaged() } catch (cleanup: Throwable) { failure.addSuppressed(cleanup) }
            try { keep.close() } catch (cleanup: Throwable) { failure.addSuppressed(cleanup) }
            throw failure
        }
    }

    @Synchronized
    fun retain(token: String): String? = owners[token]?.takeIf { owners.size < MAX_OWNERS }
        ?.let { register(it.live, unclaimed = false) }

    private fun register(live: Live, unclaimed: Boolean): String {
        val token = generateSequence { UUID.randomUUID().toString() }.first { it !in owners }
        // A dropped transport response must not pin a listener forever. Active consumers explicitly retain a
        // separate unexpired ID; timing out this offer never interrupts a retained stream.
        val expiry = if (unclaimed) reaper.schedule({ release(token) }, claimTimeoutMillis, TimeUnit.MILLISECONDS) else null
        owners[token] = Owner(live, expiry)
        live.owners++
        return token
    }

    @Synchronized
    fun release(token: String): Boolean {
        val owner = owners.remove(token) ?: return false
        owner.expiry?.cancel(false)
        val live = owner.live
        if (--live.owners == 0) {
            active.remove(live.source)
            stop(live)
        }
        return true
    }

    private fun stop(live: Live) {
        try { live.server.stopManaged() } finally { live.pin.close() }
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        reaper.shutdown()
        owners.clear()
        val live = active.values.toList()
        active.clear()
        var first: Throwable? = null
        for (record in live) {
            try { stop(record) } catch (failure: Throwable) {
                if (first == null) first = failure else first.addSuppressed(failure)
            }
        }
        first?.let { throw it }
    }

    private companion object {
        const val MAX_OWNERS = 256
    }
}

internal fun SourcePage.needsAniyomiLoopback(): Boolean =
    AniyomiHttpServerPlaceholder.isPlaceholder(url) ||
        externalSubtitleTracks.any { AniyomiHttpServerPlaceholder.isPlaceholder(it.url) } ||
        externalAudioTracks.any { AniyomiHttpServerPlaceholder.isPlaceholder(it.url) }

internal fun SourcePage.withAniyomiLoopback(token: String, port: Int): SourcePage =
    if (!needsAniyomiLoopback()) this else copy(
        url = AniyomiHttpServerPlaceholder.rewrite(url, port),
        externalSubtitleTracks = externalSubtitleTracks.map { it.copy(url = AniyomiHttpServerPlaceholder.rewrite(it.url, port)) },
        externalAudioTracks = externalAudioTracks.map { it.copy(url = AniyomiHttpServerPlaceholder.rewrite(it.url, port)) },
        playbackLeaseId = token,
    )
