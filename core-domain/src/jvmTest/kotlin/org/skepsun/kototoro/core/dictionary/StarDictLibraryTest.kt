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
        rejected(book(listOf("b" to "ok", "a" to "other")))
        rejected(book(listOf("x".repeat(StarDict.MAX_WORD_BYTES + 1) to "ok")))
        rejected(book(listOf("a" to "x".repeat(65537))))
        rejected(book(listOf("a" to "mtruncated"), types = null))
        rejected(book(listOf("a" to "m\u0000".repeat(17)), types = null))
        assertEquals(before, library.dictionaries())
        assertEquals("ok", library.lookup("a")?.definition?.text)
        assertFalse(File(root, "incoming").exists())
    }

    @Test
    fun rejectsAmbiguousSelectionsBeforeOpeningStreams() {
        for (names in listOf(listOf("a.ifo", "b.idx", "a.dict"), listOf("a.ifo", "a.idx", "a.dict", "a.dict.dz"),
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

    private fun aliases(rows: List<Pair<String, Int>>) = ByteArrayOutputStream().also { bytes ->
        DataOutputStream(bytes).use { out ->
            rows.forEach { (word, n) -> out.write(word.encodeToByteArray()); out.writeByte(0); out.writeInt(n) }
        }
    }.toByteArray()

    private fun Map<String, ByteArray>.withSyn(rows: List<Pair<String, Int>>) = this + mapOf(
        "ifo" to (getValue("ifo") + "synwordcount=${rows.size}\n".encodeToByteArray()),
        "syn" to aliases(rows),
    )

    private fun gzip(data: ByteArray) = ByteArrayOutputStream().also { bytes ->
        java.util.zip.GZIPOutputStream(bytes).use { it.write(data) }
    }.toByteArray()

    private fun dictzip(data: ByteArray): ByteArray {
        val gz = gzip(data)
        val chunk = gz.size - 18
        // Dictzip RA v1 extra field for one compressed chunk (all short fields little endian).
        val field = byteArrayOf(12, 0, 82, 65, 8, 0, 1, 0, 0, 64, 1, 0, chunk.toByte(), (chunk ushr 8).toByte())
        return gz.copyOfRange(0, 10).also { it[3] = 4 } + field + gz.copyOfRange(10, gz.size)
    }

    @Test
    fun allDistinctPrimaryAndAliasMeaningsInOrder() = runBlocking {
        val rows = listOf("Apple" to "capital", "apple" to "first", "apple" to "second", "別" to "third")
        val pack = book(rows).withSyn(listOf("apple" to 1, "apple" to 3, "よみ" to 2, "よみ" to 3, "よみ" to 3))
        library.import((pack - "dict" + ("dict.dz" to dictzip(pack.getValue("dict")))).documents())
        assertEquals("first\n\nsecond\n\nthird", library.lookup("apple")?.definition?.text)
        assertEquals("second\n\nthird", library.lookup("よみ")?.definition?.text)
        assertEquals("capital", library.lookup("Apple")?.definition?.text)
        assertNull(library.lookup("APPLE")?.definition)
        // The normalized data has the same content identity regardless of compression.
        assertThrows(IllegalArgumentException::class.java) { runBlocking { library.import(pack.documents()) } }
        assertFalse(File(root, "incoming").exists())
    }

    @Test
    fun malformedAliasesDoNotPublish() = runBlocking {
        val plain = book(listOf("a" to "ok"))
        val good = plain.withSyn(listOf("b" to 0))
        assertThrows(MissingStarDictSynonymsException::class.java) { runBlocking { library.import((good - "syn").documents()) } }
        for (bad in listOf(
            plain + ("syn" to good.getValue("syn")), good + ("syn" to byteArrayOf(97, 0, 0)),
            good + ("syn" to aliases(listOf("b" to -1))), good + ("syn" to aliases(listOf("b" to 1))),
            good + ("syn" to good.getValue("syn").clone().also { it[0] = -1 }),
            good + ("syn" to aliases(listOf("b" to 0, "c" to 0))),
            plain.withSyn(listOf("z" to 0, "a" to 0)),
        )) assertThrows(Exception::class.java) { runBlocking { library.import(bad.documents()) } }
        assertTrue(library.dictionaries().isEmpty())
        assertFalse(File(root, "incoming").exists())
    }

    @Test
    fun rejectsBrokenAndOversizeGzipWithoutPartialInstall() = runBlocking {
        val plain = book(listOf("abc" to "value"))
        val gz = gzip(plain.getValue("dict"))
        for (bad in listOf(gz.copyOf(9), gz.copyOf(gz.size - 1), gz.clone().also { it[it.lastIndex - 7] = 99 },
            gz.clone().also { it[it.lastIndex] = 99 }, gz + gz, gz + byteArrayOf(0), gz.clone().also { it[3] = 32 },
            gz.copyOf(10).also { it[3] = 8 } + ByteArray(128 * 1024) { 65 },
        )) assertThrows(Exception::class.java) {
            runBlocking { library.import((plain - "dict" + ("dict.dz" to bad)).documents()) }
        }
        assertThrows(Exception::class.java) { dictionaryGzip(gzip(ByteArray(1024)).inputStream(), 100) {}.use { it.readBytes() } }
        assertTrue(library.dictionaries().isEmpty())
        assertFalse(File(root, "incoming").exists())
    }

    @Test
    fun cappedLookupsSignalTruncationAndLegacyImportsStillOpen() = runBlocking {
        val pack = book((1..40).map { "x" to it.toString() })
        library.import(pack.documents())
        assertEquals(((1..32).map { it.toString() } + "…").joinToString("\n\n"), library.lookup("x")?.definition?.text)
        val dir = File(root, library.dictionaries().single().id)
        // Previous versions ignored a .ifo synonym count when importing only the three core files.
        File(dir, "ifo").appendText("synwordcount=1\n")
        assertTrue(StarDictLibrary(root).lookup("x")!!.definition!!.text.startsWith("1\n\n2"))
    }

    @Test
    fun aliasScansAndCombinedDefinitionTextAreBounded() = runBlocking {
        val pack = book(listOf("x" to "first")).withSyn(List(257) { "alias" to 0 })
        library.import(pack.documents())
        assertEquals("first\n\n…", library.lookup("alias")!!.definition!!.text)
        library.remove(library.dictionaries().single().id)
        val long = "a".repeat(60 * 1024)
        library.import(book(listOf("other" to long + "1", "other" to long + "2", "other" to long + "3")).documents())
        val text = library.lookup("other")!!.definition!!.text
        assertEquals(listOf(long + "1", long + "2", "…"), text.split("\n\n"))
        assertTrue(text.length <= 128 * 1024)
    }

    @Test
    fun pinnedJMdictPackageWhenSupplied() = runBlocking {
        val fixture = System.getenv("KOTOTORO_JMDICT_DIR")
        org.junit.jupiter.api.Assumptions.assumeTrue(!fixture.isNullOrBlank(), "Optional external JMdict fixture")
        val files = listOf("ifo", "idx", "dict.dz", "syn").map { File(fixture, "JMdict-ja-en.$it") }
        library.import(files.map { DictionaryDocument(it.name, it::inputStream) })
        assertEquals("JMdict-ja-en", library.dictionaries().single().name)
        // SHA-256 of exact joined plain text, computed independently from raw .idx/.syn ordinals
        // and zlib data in cyphar/jpn-stardicts JMdict-ja-en, release archive d2dd82f4…61f75d6.
        val checks = mapOf(
            "JMdict-ja-en" to "2c39ec4850f5f857c61b15b0aeb116c814ad4bdfe4556f09a5156f8643c08755",
            "偲ん" to "631a200d44c652f657138052de4415adedb97d2bad76e908c77e1d02391ff699",
            "〆" to "6db038b08748a367664d99bc187b892de1fc33d0c3d5de5c84d610375e948f0d",
            "かしめ" to "29cc4c2b4827159d7906b597ce59d80e6aa96dd6e6f41a743f895fa9a1aa281c",
        )
        for ((word, expected) in checks) {
            val result = requireNotNull(library.lookup(word)?.definition)
            assertEquals(expected, java.security.MessageDigest.getInstance("SHA-256")
                .digest(result.text.encodeToByteArray()).toHexString(), word)
        }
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
