package org.skepsun.kototoro.core.dictionary

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.CountDownLatch

class StarDictLibraryTest {
    @TempDir lateinit var root: File
    private val library get() = StarDictLibrary(root)

    @Test
    fun unicodeExactLookupAndSafeDisplay() = runBlocking {
        val entries = listOf("Apple" to "large", "apple" to "small", "é" to "accent", "猫" to
            "<b>cat</b><script>untrusted()</script><img src='https://example.invalid/image'>")
        library.import(book(entries, types = "h").documents())
        for ((word, expected) in entries.take(3)) assertEquals(expected, library.lookup(word)?.definition?.text)
        assertEquals("cat", library.lookup("猫")?.definition?.text)
        for (miss in listOf("APPLE", "ap", "e\u0301", "猫猫", "x".repeat(256))) {
            assertEquals(OfflineLookup(null), library.lookup(miss))
        }
    }

    @Test
    fun typedAndImplicitFields() = runBlocking {
        val implicit = book(listOf("猫" to "neko\u0000<b>cat</b>"), types = "th")
        library.import(implicit.documents())
        assertEquals("neko\ncat", library.lookup("猫")?.definition?.text)
        library.remove(library.dictionaries().single().id)
        library.import(book(listOf("猫" to "tneko\u0000h<b>cat</b>\u0000"), types = null).documents())
        assertEquals("neko\ncat", library.lookup("猫")?.definition?.text)
    }

    @Test
    fun identityIsContentBasedAndPrioritySurvivesReopen() = runBlocking {
        val first = book(listOf("猫" to "one"))
        val second = book(listOf("a" to "other", "猫" to "two"))
        library.import(first.documents())
        assertThrows(Exception::class.java) { runBlocking { library.import(first.documents("renamed")) } }
        library.import(second.documents())
        val (a, b) = library.dictionaries()
        assertNotEquals(a.id, b.id)
        assertEquals("one", library.lookup("猫")?.definition?.text)
        assertEquals("other", library.lookup("a")?.definition?.text)
        library.move(b.id, -1)
        assertEquals(listOf(b, a), library.dictionaries())
        assertEquals("two", library.lookup("猫")?.definition?.text)
        library.setEnabled(b.id, false)
        assertEquals("one", library.lookup("猫")?.definition?.text)
        library.remove(a.id)
        assertNull(library.lookup("猫"))
        assertFalse(File(root, a.id).exists())
    }

    @Test
    fun malformedImportsNeverPublishOrDamageInstalledDictionary() = runBlocking {
        val good = book(listOf("a" to "ok"))
        library.import(good.documents())
        val before = library.dictionaries()
        fun rejected(parts: Map<String, ByteArray>) {
            assertThrows(Exception::class.java) { runBlocking { library.import(parts.documents()) } }
        }
        val idx = good.getValue("idx")
        val info = good.getValue("ifo").decodeToString()
        fun invalidInfo(value: String) = rejected(good + ("ifo" to value.encodeToByteArray()))
        for (bad in listOf(
            info.replace("2.4.2", "9.0"), info + "wordcount=1\n", info + "idxoffsetbits=64\n",
            info.replace("wordcount=1", "wordcount=-1"), info.replace("idxfilesize=10", "idxfilesize=12"),
            info.replace("sametypesequence=m", "sametypesequence=P"), "bogus", "x".repeat(StarDict.MAX_INFO + 1),
        )) invalidInfo(bad)
        rejected(good + ("ifo" to byteArrayOf(-1)))
        rejected(good + ("idx" to idx.copyOf(9)))
        rejected(good + ("idx" to idx.clone().apply { this[2] = -1 })) // unsigned offset
        rejected(good + ("idx" to idx.clone().apply { this[6] = -1 })) // unsigned size
        rejected(good + ("idx" to idx.clone().apply { this[0] = -1 })) // malformed UTF-8 key
        rejected(good + ("dict" to byteArrayOf(-1, -1)))
        rejected(good + ("dict" to byteArrayOf(65, 0)))
        rejected(book(listOf("a" to "ok", "a" to "other")))
        rejected(book(listOf("b" to "ok", "a" to "other")))
        rejected(book(listOf("x".repeat(256) to "ok")))
        rejected(book(listOf("a" to "x".repeat(65537))))
        rejected(book(listOf("a" to "mtruncated"), types = null))
        rejected(book(listOf("a" to "m\u0000".repeat(17)), types = null))
        assertEquals(before, library.dictionaries())
        assertEquals("ok", library.lookup("a")?.definition?.text)
        assertFalse(File(root, "incoming").exists())
    }

    @Test
    fun rejectsAmbiguousFilesAndCompressedInputsBeforeOpeningStreams() {
        for (names in listOf(listOf("a.ifo", "b.idx", "a.dict"), listOf("a.ifo", "a.idx", "a.dict.dz"),
            listOf("a.ifo", "a.idx", "a.idx"), listOf("../a.ifo", "../a.idx", "../a.dict"))) {
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { library.import(names.map { DictionaryDocument(it) { throw AssertionError("opened") } }) }
            }
        }
    }

    @Test
    fun cancelledCopyClosesSourceAndCanBeRetried() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val closed = CompletableDeferred<Unit>()
        val files = book(listOf("a" to "definition")).documents()
        val blocked = DictionaryDocument("sample.dict") {
            object : InputStream() {
                override fun read(): Int = error("Expected buffered reads")
                override fun read(data: ByteArray): Int {
                    started.complete(Unit)
                    CountDownLatch(1).await()
                    return -1
                }
                override fun close() { closed.complete(Unit) }
            }
        }
        val job = launch(Dispatchers.Default) { library.import(files.dropLast(1) + blocked) }
        withTimeout(5000) {
            started.await()
            job.cancelAndJoin()
            closed.await()
        }
        assertFalse(File(root, "incoming").exists())
        assertTrue(library.dictionaries().isEmpty())
        library.import(files)
        assertEquals("definition", library.lookup("a")?.definition?.text)
    }

    @Test
    fun concurrentImportsAcrossInstancesPublishOnce() = runBlocking {
        val documents = book(listOf("a" to "ok")).documents()
        val attempts = List(2) { async(Dispatchers.Default) { runCatching { library.import(documents) } } }
        assertEquals(1, attempts.awaitAll().count { it.isSuccess })
        assertEquals(1, library.dictionaries().size)
    }

    private fun Map<String, ByteArray>.documents(stem: String = "sample") =
        map { (ext, bytes) -> DictionaryDocument("$stem.$ext") { bytes.inputStream() } }

    private fun book(entries: List<Pair<String, String>>, types: String? = "m"): Map<String, ByteArray> {
        val index = ByteArrayOutputStream()
        val data = ByteArrayOutputStream()
        DataOutputStream(index).use { out ->
            for ((key, value) in entries) {
                val bytes = value.encodeToByteArray()
                out.write(key.encodeToByteArray())
                out.writeByte(0)
                out.writeInt(data.size())
                out.writeInt(bytes.size)
                data.write(bytes)
            }
        }
        val info = "StarDict's dict ifo file\nversion=2.4.2\nbookname=Sample\nwordcount=${entries.size}\n" +
            "idxfilesize=${index.size()}\n" + (types?.let { "sametypesequence=$it\n" } ?: "")
        return mapOf("ifo" to info.encodeToByteArray(), "idx" to index.toByteArray(), "dict" to data.toByteArray())
    }
}
