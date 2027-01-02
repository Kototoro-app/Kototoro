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
    private val stages = mutableMapOf<String, Transaction>()
    private val leases = mutableMapOf<String, Int>()
    private var reserved = 0L
    private var accountedBytes = 0L

    data class ChapterKey(val owner: String, val archiveFingerprint: String, val recipe: String) {
        init {
            require(listOf(owner, archiveFingerprint, recipe).all { HASH.matches(it) })
        }
    }

    data class Usage(val onDiskBytes: Long, val reservedBytes: Long, val quotaBytes: Long)

    class NoSpaceException : IOException("Not enough dedicated prepared-image storage")

    internal data class Page(val id: String, val format: Format, val length: Long, val hash: String)
    internal data class Manifest(val key: ChapterKey, val generation: String, val pages: List<Page>)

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
        }
        for (file in children(root)) {
            if (GENERATION.matches(file.name) && active.values.none { it.generation == file.name }) {
                deleteGeneration(file.name)
            }
        }
        accountedBytes = diskBytes()
    }

    fun usage(): Usage = synchronized(lock) {
        accountedBytes = diskBytes()
        Usage(accountedBytes, reserved, quotaBytes())
    }

    /**
     * reservationBytes is the maximum extra on-disk size (including metadata and replacement overlap),
     * not an estimate of eventual output. Failure leaves any currently committed generation untouched.
     */
    fun begin(key: ChapterKey, orderedPageIds: List<String>, reservationBytes: Long): Transaction = synchronized(lock) {
        require(orderedPageIds.isNotEmpty() && orderedPageIds.size <= MAX_PAGES)
        require(orderedPageIds.all { HASH.matches(it) } && orderedPageIds.toSet().size == orderedPageIds.size)
        require(reservationBytes > 0)
        check(stages[key.owner] == null) { "Chapter preparation already in progress" }
        accountedBytes = diskBytes()
        val remaining = remainingQuota()
        if (reservationBytes > remaining || reservationBytes > availableFree() - reserved) throw NoSpaceException()
        val generation = "gen-${UUID.randomUUID()}"
        check(directory(generation).mkdir())
        val transaction = Transaction(key, orderedPageIds.toList(), generation, reservationBytes)
        stages[key.owner] = transaction
        reserved += reservationBytes
        transaction
    }

    /** Only use an exact, independently verified archive/recipe identity; hold the lease while rendering. */
    fun open(key: ChapterKey): Lease? = synchronized(lock) {
        val manifest = active[key.owner]?.takeIf { it.key == key } ?: return@synchronized null
        if (manifest.pages.any { page ->
                val file = imageFile(manifest.generation, page)
                !isFile(file) || file.length() != page.length
            }) return@synchronized null
        leases[manifest.generation] = (leases[manifest.generation] ?: 0) + 1
        Lease(manifest)
    }

    /** Deletes only the app-owned derived generation. Originals are never passed to this class. */
    fun remove(owner: String): Boolean = synchronized(lock) {
        require(HASH.matches(owner))
        check(stages[owner] == null) { "Chapter preparation still running" }
        val previous = active[owner] ?: return@synchronized false
        Files.delete(pointer(owner).toPath())
        active.remove(owner)
        collect(previous.generation)
        accountedBytes = diskBytes()
        true
    }

    inner class Transaction internal constructor(
        private val key: ChapterKey,
        private val orderedIds: List<String>,
        private val generation: String,
        private var remaining: Long,
    ) : Closeable {
        private val pages = mutableListOf<Page>()
        private var closed = false

        /**
         * Caller must validate actual encoded image/geometry and throw if encoding fails.
         * The store enforces byte limits while streaming, and checks full-file hashes on reads.
         */
        fun writePage(id: String, format: Format, write: (OutputStream) -> Unit) = synchronized(lock) {
            check(!closed && orderedIds.getOrNull(pages.size) == id)
            if (remainingQuota() < 0) throw NoSpaceException()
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
                            checkSpace(length.toLong())
                            output.write(bytes, offset, length)
                            digest.update(bytes, offset, length)
                            written += length
                            remaining -= length
                            reserved -= length
                            accountedBytes += length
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

        fun commit() = synchronized(lock) {
            check(!closed && pages.map { it.id } == orderedIds) { "Chapter preparation is incomplete" }
            if (remainingQuota() < 0) throw NoSpaceException()
            val manifest = Manifest(key, generation, pages.toList())
            try {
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
                    }
                }.toByteArray()
                require(bytes.size <= MAX_MANIFEST_BYTES)
                writeMetadata(File(directory(generation), "manifest"), bytes)
                val stagedPointer = File(directory(generation), "publish")
                writeMetadata(stagedPointer, generation.toByteArray(Charsets.US_ASCII))
                // Same-volume, atomic replacement: before it only the old generation is visible;
                // after it only the newly complete generation is visible (including after restart).
                Files.move(stagedPointer.toPath(), pointer(key.owner).toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            } catch (failure: Throwable) {
                abort()
                throw failure
            }
            val previous = active.put(key.owner, manifest)
            finish()
            previous?.let { collect(it.generation) }
            accountedBytes = diskBytes()
        }

        override fun close() = synchronized(lock) {
            if (!closed) abort()
        }

        private fun writeMetadata(file: File, bytes: ByteArray) {
            checkSpace(bytes.size.toLong())
            check(file.createNewFile())
            FileOutputStream(file).use {
                it.write(bytes)
                it.fd.sync()
            }
            remaining -= bytes.size
            reserved -= bytes.size
            accountedBytes += bytes.size
        }

        private fun checkSpace(length: Long) {
            check(!closed)
            if (length > remaining || length > availableFree() || remainingQuota() < 0) throw NoSpaceException()
        }

        private fun finish() {
            closed = true
            stages.remove(key.owner)
            reserved -= remaining
            remaining = 0
        }

        private fun abort() {
            finish()
            // Deletion may fail; retained bytes remain included in diskBytes until restart reconciliation.
            deleteGeneration(generation)
            accountedBytes = diskBytes()
        }
    }

    inner class Lease internal constructor(private val manifest: Manifest) : Closeable {
        private var closed = false

        /** A missing, shortened or corrupted image is not a cache hit. */
        fun page(id: String): File? = synchronized(lock) {
            check(!closed)
            val page = manifest.pages.firstOrNull { it.id == id } ?: return@synchronized null
            val file = imageFile(manifest.generation, page)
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

        override fun close() = synchronized(lock) {
            if (closed) return@synchronized
            closed = true
            val count = checkNotNull(leases[manifest.generation])
            if (count == 1) leases.remove(manifest.generation) else leases[manifest.generation] = count - 1
            collect(manifest.generation)
        }
    }

    private fun readManifest(generation: String): Manifest {
        val file = File(directory(generation), "manifest")
        check(isFile(file) && file.length() in 1..MAX_MANIFEST_BYTES.toLong())
        return DataInputStream(file.inputStream().buffered()).use { input ->
            check(input.readInt() == VERSION)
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
            check(input.read() == -1 && pages.map { it.id }.toSet().size == count)
            Manifest(key, generation, pages)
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

    private fun collect(generation: String) {
        if (leases.containsKey(generation) || active.values.any { it.generation == generation }) return
        deleteGeneration(generation)
        accountedBytes = diskBytes()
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
        private const val VERSION = 1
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
