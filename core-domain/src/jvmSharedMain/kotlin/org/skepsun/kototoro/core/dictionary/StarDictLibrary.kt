package org.skepsun.kototoro.core.dictionary

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.jsoup.Jsoup
import java.io.Closeable
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlin.coroutines.CoroutineContext

data class DictionaryDocument(val name: String, val open: () -> InputStream)

/** Immutable, content-addressed private copies. Only the atomically replaced catalog makes an import visible. */
class StarDictLibrary(private val directory: File) : OfflineDictionaryLibrary {
    private val catalog get() = File(directory, "catalog.json")

    private suspend fun <T> locked(block: (CoroutineContext) -> T): T = withContext(Dispatchers.IO) {
        gate.withLock {
            val context = coroutineContext
            runInterruptible {
                Files.createDirectories(directory.toPath())
                RandomAccessFile(File(directory, "catalog.lock"), "rw").use { file ->
                    file.channel.lock().use { block(context) }
                }
            }
        }
    }

    private fun list(): List<OfflineDictionary> {
        if (!catalog.exists()) return emptyList()
        require(catalog.length() in 1..64 * 1024)
        return Json.decodeFromString<List<OfflineDictionary>>(catalog.readText()).also { items ->
            require(items.size <= MAX_BOOKS && items.all { idPattern.matches(it.id) })
        }
    }

    private fun save(items: List<OfflineDictionary>) {
        val next = File(directory, "catalog.tmp")
        next.writeText(Json.encodeToString(items))
        Files.move(next.toPath(), catalog.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    override suspend fun dictionaries() = locked { list() }

    suspend fun import(documents: List<DictionaryDocument>) = locked { context ->
        require(documents.size == 3)
        for (document in documents) {
            val name = document.name
            require(name.length in 5..512 && name.first() != '.')
            require(name.none { it.isISOControl() || it == '/' || it == '\\' })
        }
        val parts = documents.associateBy { it.name.substringAfterLast('.', "") }
        require(parts.keys == extensions && documents.map { it.name.substringBeforeLast('.') }.distinct().size == 1)
        val books = list()
        require(books.size < MAX_BOOKS)
        // A killed importer may leave either the fixed staging directory or an unpublished complete directory.
        directory.listFiles()?.filter { it.isDirectory && (it.name == "incoming" || idPattern.matches(it.name)) }
            ?.filter { dir -> books.none { it.id == dir.name } }?.forEach(::discard)
        val stage = File(directory, "incoming")
        check(stage.mkdir())
        try {
            val used = books.sumOf { book -> extensions.sumOf { File(File(directory, book.id), it).length() } }
            val digest = MessageDigest.getInstance("SHA-256")
            var available = MAX_LIBRARY_BYTES - used
            fun copy(extension: String, limit: Int): Long {
                val target = File(stage, extension)
                val hash = copyPart(parts.getValue(extension), target, minOf(limit.toLong(), available), context)
                digest.update(hash)
                return target.length().also { available -= it }
            }
            copy("ifo", StarDict.MAX_INFO)
            val info = metadata(stage)
            require(copy("idx", info.indexSize) == info.indexSize.toLong())
            copy("dict", StarDict.MAX_DATA)
            val id = digest.digest().toHexString()
            require(books.none { it.id == id }) { "Already imported" }
            withFiles(stage) { index, data ->
                DataOutputStream(File(stage, "positions").outputStream().buffered()).use { positions ->
                    StarDict.validate(info, index, data, context::ensureActive, positions::writeInt)
                }
            }
            context.ensureActive()
            val destination = File(directory, id)
            Files.move(stage.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
            try {
                save(books + OfflineDictionary(id, info.name))
            } catch (error: Exception) {
                discard(destination)
                throw error
            }
        } finally {
            if (stage.exists()) discard(stage)
        }
    }

    private fun copyPart(document: DictionaryDocument, target: File, limit: Long, context: CoroutineContext): ByteArray {
        val hash = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(32 * 1024)
        var total = 0L
        document.open().use { input ->
            target.outputStream().use { out ->
                while (true) {
                    context.ensureActive()
                    val count = input.read(buffer)
                    if (count == -1) break
                    total += count
                    require(count > 0 && total <= limit)
                    hash.update(buffer, 0, count)
                    out.write(buffer, 0, count)
                }
            }
        }
        return hash.digest()
    }

    override suspend fun setEnabled(id: String, enabled: Boolean) = locked {
        save(list().map { if (it.id == id) it.copy(enabled = enabled) else it })
    }

    override suspend fun move(id: String, delta: Int) = locked {
        require(delta == 1 || delta == -1)
        val books = list().toMutableList()
        val from = books.indexOfFirst { it.id == id }
        if (from >= 0 && from + delta in books.indices) {
            books.add(from + delta, books.removeAt(from))
            save(books)
        }
    }

    override suspend fun remove(id: String) = locked {
        val books = list()
        if (books.any { it.id == id }) {
            save(books.filterNot { it.id == id })
            discard(File(directory, id))
        }
    }

    override suspend fun lookup(word: String): OfflineLookup? = locked { context ->
        val enabled = list().filter { it.enabled }
        if (enabled.isEmpty()) return@locked null
        for (book in enabled) {
            context.ensureActive()
            val dir = File(directory, book.id)
            val info = metadata(dir)
            val text = withFiles(dir) { index, data ->
                LocalFile(File(dir, "positions")).use { positions ->
                    StarDict.lookup(info, index, data, positions, word) { Jsoup.parseBodyFragment(it).text() }
                }
            }
            if (!text.isNullOrBlank()) return@locked OfflineLookup(OfflineDefinition(book.name, text))
        }
        OfflineLookup(null)
    }

    private fun metadata(dir: File): StarDictInfo {
        return LocalFile(File(dir, "ifo")).use { file ->
            require(file.size in 1..StarDict.MAX_INFO.toLong())
            StarDict.info(file.read(0, file.size.toInt()))
        }
    }

    private inline fun <T> withFiles(dir: File, block: (LocalFile, LocalFile) -> T): T =
        LocalFile(File(dir, "idx")).use { index -> LocalFile(File(dir, "dict")).use { data -> block(index, data) } }

    private fun discard(dir: File) {
        if (!Files.isSymbolicLink(dir.toPath())) {
            for (part in extensions + "positions") Files.deleteIfExists(File(dir, part).toPath())
        }
        Files.deleteIfExists(dir.toPath())
    }

    private companion object {
        val gate = Mutex()
        val extensions = setOf("ifo", "idx", "dict")
        val idPattern = Regex("[0-9a-f]{64}")
        const val MAX_BOOKS = 16
        const val MAX_LIBRARY_BYTES = 768L * 1024 * 1024
    }
}

/** Small read-ahead for sequential validation. Cap physical reads too, including adversarial offset orders. */
private class LocalFile(file: File) : DictionaryFile, Closeable {
    private val input = RandomAccessFile(file, "r")
    override val size = input.length()
    private val buffer = ByteArray(8192)
    private var start = -1L
    private var buffered = 0
    private var budget = 2L * StarDict.MAX_DATA

    override fun read(offset: Long, length: Int): ByteArray {
        require(length >= 0 && offset in 0..size - length)
        if (length > buffer.size) {
            return ByteArray(length).also { fetch(offset, it, length) }
        }
        if (start < 0 || offset < start || offset + length > start + buffered) {
            buffered = minOf(buffer.size.toLong(), size - offset).toInt()
            fetch(offset, buffer, buffered)
            start = offset
        }
        val relative = (offset - start).toInt()
        return buffer.copyOfRange(relative, relative + length)
    }

    private fun fetch(offset: Long, target: ByteArray, count: Int) {
        budget -= count
        require(budget >= 0)
        input.seek(offset)
        input.readFully(target, 0, count)
    }

    override fun close() = input.close()
}
