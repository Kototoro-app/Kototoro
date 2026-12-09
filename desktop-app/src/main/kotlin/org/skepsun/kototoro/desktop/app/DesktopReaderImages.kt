package org.skepsun.kototoro.desktop.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.skepsun.kototoro.core.source.*
import org.skepsun.kototoro.reader.core.IntSize
import org.skepsun.kototoro.reader.domain.PriorityPermitPool
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

@Serializable
private data class DesktopReaderRecord(
    val artifact: SourceImageArtifact,
    val storedAt: Long,
    val width: Int = 0,
    val height: Int = 0,
)

internal data class DesktopReaderFile(val image: DesktopReaderImage, val artifact: SourceImageArtifact)

/** Bounded persisted artifact index; requests and cancellation remain owned by the caller. */
internal class DesktopReaderImages(
    private val directory: Path,
    private val preferences: SourcePreferences,
    private val maximumRecords: Int = 1024,
    /** Android's `readerThreads` default: how many pages download at once. */
    permits: Int = 3,
    private val fetch: suspend (SourcePage) -> SourceImageArtifact,
) {
    private val gate = Mutex()
    init { require(maximumRecords > 0) }

    /**
     * The persisted index, decoded once and kept here: every page used to re-decode the whole document and sort it for
     * eviction. Access order makes the first entry the least recently read one, the order [cachedFile] maintains, so
     * eviction is O(1) and a page turn that already has a record writes nothing.
     */
    private val indexLock = Any()
    private val index = LinkedHashMap<String, DesktopReaderRecord>(256, .75f, true)
    /** Keys whose stored value no longer decodes: never served, and the first to go when the index has to shrink. */
    private val undecodable = LinkedHashSet<String>()
    private var indexLoaded = false

    /** Decodes the store once; a value that no longer decodes stays known so eviction can drop it. */
    private fun ensureIndexLocked() {
        if (indexLoaded) return
        val records = mutableListOf<Pair<String, DesktopReaderRecord>>()
        for ((key, value) in preferences.snapshot()) {
            val decoded = record(value)
            if (decoded != null) records += key to decoded else undecodable += key
        }
        // Oldest first: insertion order is the eviction order until records are read again.
        records.sortedBy { it.second.storedAt }.forEach { (key, decoded) -> index[key] = decoded }
        indexLoaded = true
    }

    private fun indexedRecord(key: String): DesktopReaderRecord? = synchronized(indexLock) {
        ensureIndexLocked()
        index[key]
    }

    /** Writes [entry] to the in-memory index and returns the store edit that mirrors it, evictions included. */
    private fun rememberRecord(key: String, entry: DesktopReaderRecord): SourcePreferenceEdit = synchronized(indexLock) {
        ensureIndexLocked()
        undecodable.remove(key)
        index.remove(key)
        index[key] = entry
        val removals = LinkedHashSet<String>()
        // A value that no longer decodes goes before a readable record, as the old storedAt sort put it first.
        val stale = undecodable.iterator()
        while (index.size + undecodable.size > maximumRecords && stale.hasNext()) {
            removals += stale.next()
            stale.remove()
        }
        val eldest = index.entries.iterator()
        while (index.size + undecodable.size > maximumRecords && eldest.hasNext()) {
            removals += eldest.next().key
            eldest.remove()
        }
        SourcePreferenceEdit(changes = removals.associateWith { null } +
            mapOf(key to SourcePreferenceValue.Text(SourceProtocolJson.encodeToString(entry))))
    }

    /**
     * [priority] is Android's `PageLoader` scale ([PRIORITY_PREFETCH] < [PRIORITY_VISIBLE] < [PRIORITY_RETRY]): a page
     * on screen is served before queued prefetches, and asking for a page that is already queued as a prefetch
     * promotes that request instead of waiting behind it.
     */
    suspend fun load(page: SourcePage, extensionRevision: String, refresh: Boolean = false,
        priority: Int = if (refresh) PRIORITY_RETRY else PRIORITY_VISIBLE): DesktopReaderImage =
        prepare(page, extensionRevision, refresh, priority).image

    suspend fun openArtifact(page: SourcePage, artifact: SourceImageArtifact): DesktopReaderImage? =
        withContext(Dispatchers.IO) {
            require(artifact.pageId == page.id && artifact.source.name == page.source.name)
            verifiedImagePath(directory, artifact.relativePath, artifact.sha256, artifact.byteSize)?.let(::header)
        }

    /** Downloads own their manifest; never hold the foreground cache gate during a background transfer. */
    suspend fun prepareDownload(page: SourcePage, extensionRevision: String,
        known: SourceImageArtifact?): DesktopReaderFile = withContext(Dispatchers.IO) {
        val key = imageKey((extensionRevision + "\u0000" + SourceProtocolJson.encodeToString(page)).toByteArray())
        val cached = known ?: indexedRecord(key)?.artifact
            ?.takeIf { it.pageId == page.id && it.source.name == page.source.name }
        cached?.let { artifact ->
            openArtifact(page, artifact)?.let { return@withContext DesktopReaderFile(it, artifact) }
        }
        val artifact = fetch(page)
        val image = requireNotNull(openArtifact(page, artifact)) { desktopText("error.cacheFileChecksum") }
        currentCoroutineContext().ensureActive()
        DesktopReaderFile(image, artifact)
    }

    /** One fetch per page at a time: a second request for the same page waits and then finds it in the index. */
    private val pageLocks = java.util.concurrent.ConcurrentHashMap<String, Mutex>()
    private val downloadPermits = PriorityPermitPool(permits)
    private val pageTickets = java.util.concurrent.ConcurrentHashMap<String, PriorityPermitPool.Ticket>()

    /**
     * The index [gate] is held only for reading and writing records. The network fetch runs outside it, so a page that
     * is already cached never queues behind another page's download (the reader and the prefetch worker share this).
     */
    private suspend fun prepare(page: SourcePage, extensionRevision: String, refresh: Boolean,
        priority: Int): DesktopReaderFile =
        withContext(Dispatchers.IO) {
            val key = imageKey((extensionRevision + "\u0000" + SourceProtocolJson.encodeToString(page)).toByteArray())
            val pageLock = pageLocks.computeIfAbsent(key) { Mutex() }
            // A prefetch of this page may already wait for a download slot: the reader now needs it, so it moves up.
            pageTickets[key]?.let { downloadPermits.promote(it, priority) }
            try {
                pageLock.withLock {
                    if (!refresh) cachedFile(key, page)?.let { return@withLock it }
                    val ticket = downloadPermits.ticket(priority)
                    pageTickets[key] = ticket
                    val artifact = try {
                        downloadPermits.withPermit(ticket) { fetch(page) }
                    } finally { pageTickets.remove(key, ticket) }
                    require(artifact.pageId == page.id && artifact.source.name == page.source.name) {
                        desktopText("error.pageIdentityMismatch")
                    }
                    gate.withLock {
                        val path = requireNotNull(
                            verifiedImagePath(directory, artifact.relativePath, artifact.sha256, artifact.byteSize)) {
                            desktopText("error.cacheFileChecksum")
                        }
                        val image = header(path)
                        currentCoroutineContext().ensureActive()
                        preferences.edit(rememberRecord(key, DesktopReaderRecord(
                            artifact, System.currentTimeMillis(), image.width, image.height)))
                        DesktopReaderFile(image, artifact)
                    }
                }
            } finally {
                if (!pageLock.isLocked) pageLocks.remove(key, pageLock)
            }
        }

    /** The indexed page when its blob still passes the integrity check, else null. */
    private suspend fun cachedFile(key: String, page: SourcePage): DesktopReaderFile? = gate.withLock {
        val cachedRecord = indexedRecord(key)?.takeIf { cached ->
            cached.artifact.let { it.pageId == page.id && it.source.name == page.source.name }
        } ?: return@withLock null
        val cached = cachedRecord.artifact
        val cachedPath = verifiedImagePath(directory, cached.relativePath, cached.sha256, cached.byteSize)
            ?: return@withLock null
        val image = header(cachedPath)
        // A hit refreshes the record's age (at most every few minutes, so reading does not rewrite the index per
        // page): eviction drops the least recently read page, as Android's disk LRU does, not the oldest stored one.
        val now = System.currentTimeMillis()
        val stale = now - cachedRecord.storedAt > TOUCH_INTERVAL_MILLIS
        val touched = cachedRecord.copy(storedAt = if (stale) now else cachedRecord.storedAt,
            width = image.width, height = image.height)
        synchronized(indexLock) {
            ensureIndexLocked()
            index[key] = touched
        }
        if (stale || cachedRecord.width != image.width || cachedRecord.height != image.height) {
            currentCoroutineContext().ensureActive()
            preferences.edit(SourcePreferenceEdit(changes = mapOf(key to SourcePreferenceValue.Text(
                SourceProtocolJson.encodeToString(touched)))))
        }
        DesktopReaderFile(image, cached)
    }

    /**
     * Android's "clear pages cache" on this data root: the index forgets which pages it once fetched, while the blobs
     * stay where they are. An orphaned blob only costs disk space, and the budget sweeper already reclaims the ones no
     * saved chapter holds, so dropping the directory here would break offline reading for nothing.
     */
    suspend fun clearIndex(): Int = withContext(Dispatchers.IO) {
        gate.withLock {
            val keys = synchronized(indexLock) {
                ensureIndexLocked()
                (index.keys + undecodable).toList().also {
                    index.clear()
                    undecodable.clear()
                }
            }
            if (keys.isNotEmpty()) {
                preferences.edit(SourcePreferenceEdit(changes = keys.associateWith { null }))
            }
            keys.size
        }
    }

    /** How many pages the index remembers; the cleanup page shows it next to the clear action. */
    fun size(): Int = synchronized(indexLock) {
        ensureIndexLocked()
        index.size + undecodable.size
    }

    /** Geometry is only a hint; the visible artifact still passes load's full integrity check. */
    suspend fun geometry(pages: List<SourcePage>, extensionRevision: String): Map<Long, IntSize> = withContext(Dispatchers.IO) {
        gate.withLock {
            val records = synchronized(indexLock) {
                ensureIndexLocked()
                LinkedHashMap(index)
            }
            buildMap {
                for (page in pages) {
                    val key = imageKey((extensionRevision + "\u0000" + SourceProtocolJson.encodeToString(page)).toByteArray())
                    val record = records[key] ?: continue
                    val artifact = record.artifact
                    val path = directory.resolve(artifact.relativePath)
                    if (record.width > 0 && record.height > 0 && artifact.pageId == page.id &&
                        artifact.source.name == page.source.name && hasExpectedSize(path, artifact.byteSize)) {
                        put(page.id, IntSize(record.width, record.height))
                    }
                }
            }
        }
    }

    private fun hasExpectedSize(path: Path, byteSize: Long): Boolean = try {
        Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && Files.size(path) == byteSize
    } catch (_: IOException) { false }

    private fun header(path: Path) = DesktopImageDecoder.header(path)

    private fun record(value: SourcePreferenceValue?): DesktopReaderRecord? = try {
        (value as? SourcePreferenceValue.Text)?.let { SourceProtocolJson.decodeFromString<DesktopReaderRecord>(it.value) }
    } catch (_: IllegalArgumentException) { null }
}

internal const val PRIORITY_PREFETCH = 0
internal const val PRIORITY_VISIBLE = 1
internal const val PRIORITY_RETRY = 2

private const val TOUCH_INTERVAL_MILLIS = 5 * 60 * 1000L
