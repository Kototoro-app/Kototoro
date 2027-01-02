package org.skepsun.kototoro.reader.domain.prepared

import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest
import java.util.UUID

/**
 * App-private, device-local storage for explicit chapter preparation. One instance in the app process;
 * callers perform all disk work on an IO dispatcher. No paths supplied by archive entries are used for
 * filesystem operations. An independent quota must be explicitly granted before begin() is called.
 */
internal class PreparedSrStore(
    private val root: File,
    private val quotaBytes: () -> Long,
    private val minimumFreeBytes: Long,
    private val freeBytes: () -> Long = { root.usableSpace },
) {
    private val lock = Any()
    private val active = mutableMapOf<String, Manifest>()
    private val archiveOwners = mutableMapOf<String, MutableSet<String>>()
    private var clearingAll = false
    private val stages = mutableMapOf<String, Transaction>()
    private val leases = mutableMapOf<String, Int>()
    private var reserved = 0L
    private var accountedBytes = 0L
    private var inFlightBytes = 0L
    // A generation remains charged until deletion completes, even after losing its owner.
    private val generationCharges = mutableMapOf<String, Long>()

    data class ChapterKey(val owner: String, val archiveFingerprint: String, val recipe: String) {
        init {
            require(listOf(owner, archiveFingerprint, recipe).all { HASH.matches(it) })
        }
    }

    data class Usage(val onDiskBytes: Long, val reservedBytes: Long, val quotaBytes: Long)

    class NoSpaceException : IOException("Not enough dedicated prepared-image storage")

    internal data class Page(val id: String, val format: Format, val length: Long, val hash: String)
    data class ArchiveLocator(val descriptorHash: String, val orderedEntryNames: List<String>) {
        init {
            require(HASH.matches(descriptorHash))
            require(orderedEntryNames.isNotEmpty() && orderedEntryNames.size <= MAX_PAGES)
            require(orderedEntryNames.toSet().size == orderedEntryNames.size)
            require(orderedEntryNames.all { it.isNotEmpty() && it.toByteArray(Charsets.UTF_8).size <= 4096 })
            require(orderedEntryNames.sumOf { it.toByteArray(Charsets.UTF_8).size.toLong() } <= MAX_MANIFEST_BYTES / 2)
        }
    }

    data class ArchiveCandidate(val key: ChapterKey, val locator: ArchiveLocator)

    internal data class Manifest(
        val key: ChapterKey,
        val generation: String,
        val pages: List<Page>,
        val locator: ArchiveLocator?,
    ) {
        val byId = pages.associateBy { it.id }
        val entryNames = locator?.orderedEntryNames?.toSet().orEmpty()
    }

    enum class Format(val extension: String) { JPEG("jpg"), WEBP("webp") }

    init {
        require(minimumFreeBytes >= 0)
        check(root.mkdirs() || isDirectory(root))
        check(isDirectory(root))
        // A corrupt active pointer/manifest must stop cleanup, never cause loss of a published chapter.
        for (file in children(root)) {
            if (!POINTER.matches(file.name)) continue
            val owner = file.name.removePrefix("owner-")
            check(isFile(file) && file.length() == GENERATION_LENGTH.toLong()) { "Invalid prepared chapter pointer" }
            val generation = file.readText(Charsets.US_ASCII)
            check(GENERATION.matches(generation))
            val manifest = readManifest(generation)
            check(manifest.key.owner == owner)
            active[owner] = manifest
            addArchiveIndexLocked(manifest)
        }
        for (file in children(root)) {
            if (GENERATION.matches(file.name) && active.values.none { it.generation == file.name }) {
                deleteGeneration(file.name)
            }
        }
        accountedBytes = diskBytes()
        for (manifest in active.values) generationCharges[manifest.generation] = generationBytes(manifest.generation)
    }

    fun committedOwners(): Set<String> = synchronized(lock) { active.keys.toSet() }

    /** A running transaction must not republish after the settings screen reports success. */
    fun clearCommitted(): Int {
        val owners = synchronized(lock) {
            check(!clearingAll && stages.isEmpty()) { "Chapter preparation is still running" }
            clearingAll = true
            active.keys.toList()
        }
        return try { owners.count(::remove) }
        finally { synchronized(lock) { clearingAll = false } }
    }

    fun committedKey(owner: String): ChapterKey? = synchronized(lock) { active[owner]?.key }

    fun usage(): Usage = synchronized(lock) {
        // In-flight writes are represented by their outstanding reservation until they succeed.
        Usage(accountedBytes, reserved, quotaBytes())
    }

    /**
     * reservationBytes is the maximum extra on-disk size (including metadata and replacement overlap),
     * not an estimate of eventual output. Failure leaves any currently committed generation untouched.
     */
    fun begin(
        key: ChapterKey,
        orderedPageIds: List<String>,
        reservationBytes: Long,
        locator: ArchiveLocator? = null,
    ): Transaction = synchronized(lock) {
        require(orderedPageIds.isNotEmpty() && orderedPageIds.size <= MAX_PAGES)
        require(orderedPageIds.all { HASH.matches(it) } && orderedPageIds.toSet().size == orderedPageIds.size)
        require(reservationBytes > 0)
        require(locator == null || locator.orderedEntryNames.size == orderedPageIds.size)
        check(!clearingAll) { "Offline copies are being removed" }
        check(stages[key.owner] == null) { "Chapter preparation already in progress" }
        val remaining = remainingQuota()
        if (reservationBytes > remaining || reservationBytes > availableFree() - reserved) throw NoSpaceException()
        val generation = "gen-${UUID.randomUUID()}"
        check(directory(generation).mkdir())
        val transaction = Transaction(key, orderedPageIds.toList(), generation, reservationBytes, locator?.copy(orderedEntryNames = locator.orderedEntryNames.toList()))
        stages[key.owner] = transaction
        reserved += reservationBytes
        transaction
    }

    fun hasArchiveCandidate(descriptorHash: String, entryName: String): Boolean = synchronized(lock) {
        archiveOwners[descriptorHash].orEmpty().any { owner -> entryName in active[owner]?.entryNames.orEmpty() }
    }

    /** Non-IO generation token for an already matched owner/recipe/verified archive key. */
    fun currentGeneration(key: ChapterKey): String? = synchronized(lock) {
        active[key.owner]?.takeIf { it.key == key }?.generation
    }

    /** Index lookup is not proof of freshness: the reader revalidates the archive before opening. */
    fun candidates(descriptorHash: String, entryName: String, recipe: String): List<ArchiveCandidate> = synchronized(lock) {
        archiveOwners[descriptorHash].orEmpty().mapNotNull { owner ->
            val manifest = active[owner]?.takeIf { it.key.recipe == recipe && entryName in it.entryNames } ?: return@mapNotNull null
            manifest.locator?.let { ArchiveCandidate(manifest.key, it) }
        }
    }

    private fun addArchiveIndexLocked(manifest: Manifest) {
        manifest.locator?.let { archiveOwners.getOrPut(it.descriptorHash) { mutableSetOf() }.add(manifest.key.owner) }
    }

    private fun removeArchiveIndexLocked(manifest: Manifest) {
        manifest.locator?.let { locator ->
            archiveOwners[locator.descriptorHash]?.let { owners ->
                owners.remove(manifest.key.owner)
                if (owners.isEmpty()) archiveOwners.remove(locator.descriptorHash)
            }
        }
    }

    /** Only use an exact, independently verified archive/recipe identity; hold the lease while rendering. */
    fun open(key: ChapterKey): Lease? {
        val lease = synchronized(lock) {
            val manifest = active[key.owner]?.takeIf { it.key == key } ?: return null
            leases[manifest.generation] = (leases[manifest.generation] ?: 0) + 1
            Lease(manifest)
        }
        // A replacement can happen during this validation, but the lease pins its generation.
        try {
            if (lease.hasAllPages()) return lease
        } catch (_: Exception) {
            // Storage became unreadable while opening; let the reader fall back to the original.
        }
        lease.close()
        return null
    }

    /** Capture the actual owner and generation recorded at preparation, not a reconstructed local ID. */
    internal fun hasPublishedArchives(): Boolean = synchronized(lock) { archiveOwners.isNotEmpty() }

    internal fun deletionTickets(descriptorHash: String): List<DeletionTicket> = synchronized(lock) {
        archiveOwners[descriptorHash].orEmpty().mapNotNull { owner ->
            active[owner]?.let { DeletionTicket(owner, it.generation, it.entryNames) }
        }
    }

    internal class DeletionTicket(val owner: String, val generation: String, val entries: Set<String>)

    internal fun removeDeleted(ticket: DeletionTicket): Boolean =
        remove(ticket.owner, ticket.generation)

    /** Deletes only the app-owned derived generation. Originals are never passed to this class. */
    fun remove(owner: String): Boolean = remove(owner, null)

    private fun remove(owner: String, expectedGeneration: String?): Boolean {
        require(HASH.matches(owner))
        val previous = synchronized(lock) {
            check(stages[owner] == null) { "Chapter preparation still running" }
            val manifest = active[owner] ?: return false
            if (expectedGeneration != null && manifest.generation != expectedGeneration) return false
            Files.delete(pointer(owner).toPath())
            active.remove(owner)
            removeArchiveIndexLocked(manifest)
            accountedBytes -= GENERATION_LENGTH
            manifest
        }
        collect(previous.generation)
        return true
    }

    inner class Transaction internal constructor(
        private val key: ChapterKey,
        private val orderedIds: List<String>,
        private val generation: String,
        private var remaining: Long,
        private val locator: ArchiveLocator?,
    ) : Closeable {
        private val ioLock = Any()
        private val pages = mutableListOf<Page>()
        private var charged = 0L
        private var closed = false

        /**
         * Caller must validate actual encoded image/geometry and throw if encoding fails.
         * The store enforces byte limits while streaming, and checks full-file hashes on reads.
         */
        fun writePage(id: String, format: Format, write: (OutputStream) -> Unit) = synchronized(ioLock) {
            check(!closed && orderedIds.getOrNull(pages.size) == id)
            val file = File(directory(generation), "$id.${format.extension}")
            check(file.createNewFile())
            var written = 0L
            try {
                val digest = MessageDigest.getInstance("SHA-256")
                FileOutputStream(file).use { output ->
                    write(object : OutputStream() {
                        override fun write(value: Int) = write(byteArrayOf(value.toByte()), 0, 1)
                        override fun write(bytes: ByteArray, offset: Int, length: Int) {
                            require(offset >= 0 && length >= 0 && offset <= bytes.size - length)
                            chargeWrite(length.toLong()) { output.write(bytes, offset, length) }
                            digest.update(bytes, offset, length)
                            written += length
                        }
                    })
                    output.fd.sync()
                }
                check(written > 0 && file.length() == written) { "No complete prepared image" }
                pages += Page(id, format, written, digest.digest().hex())
            } catch (failure: Throwable) {
                // Keep quotas accurate after partial writes; end the transaction rather than reuse its reservation.
                abort()
                throw failure
            }
        }

        fun commit() = synchronized(ioLock) {
            check(!closed && pages.map { it.id } == orderedIds) { "Chapter preparation is incomplete" }
            val manifest = Manifest(key, generation, pages.toList(), locator)
            val previous = try {
                // Count exact metadata bytes (source/recipe identifiers are fixed-size digests).
                val bytes = java.io.ByteArrayOutputStream().apply {
                    DataOutputStream(this).use { output ->
                        output.writeInt(VERSION)
                        output.writeUTF(key.owner)
                        output.writeUTF(key.archiveFingerprint)
                        output.writeUTF(key.recipe)
                        output.writeInt(pages.size)
                        for (page in pages) {
                            output.writeUTF(page.id)
                            output.writeByte(page.format.ordinal)
                            output.writeLong(page.length)
                            output.writeUTF(page.hash)
                        }
                        output.writeBoolean(locator != null)
                        locator?.let {
                            output.writeUTF(it.descriptorHash)
                            for (name in it.orderedEntryNames) output.writeUTF(name)
                        }
                    }
                }.toByteArray()
                require(bytes.size <= MAX_MANIFEST_BYTES)
                writeMetadata(File(directory(generation), "manifest"), bytes)
                val stagedPointer = File(directory(generation), "publish")
                writeMetadata(stagedPointer, generation.toByteArray(Charsets.US_ASCII))
                // Same-volume, atomic replacement: before it only the old generation is visible;
                // after it only the newly complete generation is visible (including after restart).
                synchronized(lock) {
                    if (remainingQuota() < 0) throw NoSpaceException()
                    Files.move(stagedPointer.toPath(), pointer(key.owner).toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
                    val old = active.put(key.owner, manifest)
                    old?.let(::removeArchiveIndexLocked)
                    addArchiveIndexLocked(manifest)
                    // Staged pointer moved out of the generation. Any previous pointer was replaced.
                    generationCharges[generation] = charged - GENERATION_LENGTH
                    if (old != null) accountedBytes -= GENERATION_LENGTH
                    finishLocked()
                    old
                }
            } catch (failure: Throwable) {
                abort()
                throw failure
            }
            previous?.let { collect(it.generation) }
            Unit
        }

        override fun close() = synchronized(ioLock) {
            if (!closed) abort()
        }

        private fun writeMetadata(file: File, bytes: ByteArray) {
            check(file.createNewFile())
            FileOutputStream(file).use { output ->
                chargeWrite(bytes.size.toLong()) { output.write(bytes) }
                output.fd.sync()
            }
        }

        private fun chargeWrite(length: Long, write: () -> Unit) {
            synchronized(lock) {
                check(!closed)
                if (length > remaining || length > availableFree() - inFlightBytes || remainingQuota() < 0) {
                    throw NoSpaceException()
                }
                inFlightBytes += length
            }
            // Remain reserved until the I/O finishes. No global lock during encoding, IO or fsync.
            try {
                write()
            } catch (failure: Throwable) {
                synchronized(lock) { inFlightBytes -= length }
                throw failure
            }
            synchronized(lock) {
                inFlightBytes -= length
                remaining -= length
                reserved -= length
                charged += length
                accountedBytes += length
            }
        }

        private fun finishLocked() {
            closed = true
            stages.remove(key.owner)
            reserved -= remaining
            remaining = 0
        }

        private fun abort() {
            if (closed) return
            // Keep the reservation until cleanup completes, even if a partially written chunk failed.
            val retained = cleanGeneration(generation) ?: Math.addExact(charged, remaining)
            synchronized(lock) {
                accountedBytes = accountedBytes - charged + retained
                finishLocked()
            }
        }
    }

    inner class Lease internal constructor(private val manifest: Manifest) : Closeable {
        internal val generation: String get() = manifest.generation
        private val ioLock = Any()
        private var closed = false

        internal fun hasAllPages(): Boolean = synchronized(ioLock) {
            check(!closed)
            manifest.pages.all { page ->
                val file = imageFile(manifest.generation, page)
                isFile(file) && file.length() == page.length
            }
        }

        /** A missing, shortened or corrupted image is not a cache hit. */
        fun page(id: String): File? = synchronized(ioLock) {
            check(!closed)
            val page = manifest.byId[id] ?: return@synchronized null
            val file = try {
                imageFile(manifest.generation, page)
            } catch (_: Exception) {
                return@synchronized null
            }
            if (!isFile(file) || file.length() != page.length) return@synchronized null
            val digest = MessageDigest.getInstance("SHA-256")
            try {
                file.inputStream().use { input ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        digest.update(buffer, 0, count)
                    }
                }
            } catch (_: IOException) {
                return@synchronized null
            }
            file.takeIf { digest.digest().hex() == page.hash }
        }

        override fun close() = synchronized(ioLock) {
            if (closed) return@synchronized
            closed = true
            synchronized(lock) {
                val count = checkNotNull(leases[manifest.generation])
                if (count == 1) leases.remove(manifest.generation) else leases[manifest.generation] = count - 1
            }
            collect(manifest.generation)
        }
    }

    private fun readManifest(generation: String): Manifest {
        val file = File(directory(generation), "manifest")
        check(isFile(file) && file.length() in 1..MAX_MANIFEST_BYTES.toLong())
        return DataInputStream(file.inputStream().buffered()).use { input ->
            val version = input.readInt()
            check(version == 1 || version == VERSION)
            val key = ChapterKey(input.readUTF(), input.readUTF(), input.readUTF())
            val count = input.readInt()
            check(count in 1..MAX_PAGES)
            val pages = List(count) {
                val id = input.readUTF()
                val format = Format.entries[input.readUnsignedByte()]
                val length = input.readLong()
                val hash = input.readUTF()
                check(HASH.matches(id) && HASH.matches(hash) && length > 0L)
                Page(id, format, length, hash)
            }
            val locator = if (version >= 2 && input.readBoolean()) {
                ArchiveLocator(input.readUTF(), List(count) { input.readUTF() })
            } else null
            check(input.read() == -1 && pages.map { it.id }.toSet().size == count)
            Manifest(key, generation, pages, locator)
        }
    }

    private fun remainingQuota() = quotaBytes().coerceAtLeast(0) - accountedBytes - reserved
    private fun availableFree() = (freeBytes() - minimumFreeBytes).coerceAtLeast(0)
    private fun pointer(owner: String) = File(root, "owner-$owner")

    private fun directory(generation: String): File {
        check(GENERATION.matches(generation))
        val dir = File(root, generation)
        check(!Files.isSymbolicLink(dir.toPath()))
        return dir
    }

    private fun imageFile(generation: String, page: Page) = File(directory(generation), "${page.id}.${page.format.extension}")

    private fun diskBytes(): Long {
        var bytes = 0L
        for (file in children(root)) {
            if (isFile(file)) bytes = Math.addExact(bytes, file.length())
            else if (isDirectory(file) && GENERATION.matches(file.name)) {
                for (child in children(file)) {
                    check(isFile(child)) { "Unexpected prepared-image directory entry" }
                    bytes = Math.addExact(bytes, child.length())
                }
            } else error("Unexpected prepared-image root entry")
        }
        return bytes
    }

    // Called only outside global lock. Claim once so racing remove/lease close cannot double-reclaim.
    private fun collect(generation: String) {
        val charged = synchronized(lock) {
            if (leases.containsKey(generation) || active.values.any { it.generation == generation }) return
            generationCharges.remove(generation) ?: return
        }
        val retained = cleanGeneration(generation) ?: charged
        synchronized(lock) { accountedBytes = accountedBytes - charged + retained }
    }

    private fun cleanGeneration(generation: String): Long? = try {
        deleteGeneration(generation)
        generationBytes(generation)
    } catch (_: Exception) {
        // A failed reclamation never turns a successful publication into a false failure.
        // Conservatively retain its charge until the next startup reconciliation.
        null
    }

    private fun generationBytes(generation: String): Long {
        val dir = directory(generation)
        if (!isDirectory(dir)) return 0L
        return children(dir).sumOf { file ->
            check(isFile(file)) { "Unexpected prepared-image directory entry" }
            file.length()
        }
    }

    private fun deleteGeneration(generation: String) {
        val dir = directory(generation)
        if (!isDirectory(dir)) return
        // Never follow symlinks or descend into arbitrary subdirectories.
        for (file in children(dir)) {
            if (FILE_NAME.matches(file.name) && !isDirectory(file)) file.delete()
        }
        dir.delete()
    }

    companion object {
        private const val VERSION = 2
        private const val GENERATION_LENGTH = 40 // gen- + UUID
        private const val MAX_PAGES = 10_000
        private const val MAX_MANIFEST_BYTES = 2 * 1024 * 1024
        private val HASH = Regex("[a-f0-9]{64}")
        private val POINTER = Regex("owner-[a-f0-9]{64}")
        private val GENERATION = Regex("gen-[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")
        private val FILE_NAME = Regex("(manifest|publish|[a-f0-9]{64}\\.(jpg|webp))")
        private fun isDirectory(file: File) = Files.isDirectory(file.toPath(), NOFOLLOW_LINKS)
        private fun isFile(file: File) = Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS)
        private fun children(file: File): Array<File> = checkNotNull(file.listFiles())
        private fun ByteArray.hex() = joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    }
}
