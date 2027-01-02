package org.skepsun.kototoro.reader.domain.prepared

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class PreparedSrStoreTest {
    @TempDir lateinit var temp: Path
    private val root get() = temp.resolve("prepared").toFile()
    private var quota = 32_768L
    private var free = 1_000_000L

    private fun store() = PreparedSrStore(root, { quota }, 4096L) { free }
    private fun id(char: Char) = char.toString().repeat(64)
    private val a = id('a')
    private val b = id('b')
    private val key get() = PreparedSrStore.ChapterKey(id('1'), id('2'), id('3'))

    private fun PreparedSrStore.prepare(
        chapterKey: PreparedSrStore.ChapterKey = key,
        value: Int = 7,
    ) = begin(chapterKey, listOf(a, b), 4096).use { tx ->
        tx.writePage(a, PreparedSrStore.Format.JPEG) { it.write(ByteArray(128) { value.toByte() }) }
        tx.writePage(b, PreparedSrStore.Format.WEBP) { it.write(ByteArray(64) { value.toByte() }) }
        tx.commit()
    }

    @Test fun `original deletion uses exact archive entries keeps unrelated owners and respects active leases`() {
        val store = store()
        fun publish(owner: Char, archive: Char, entry: String): PreparedSrStore.ChapterKey {
            val k = key.copy(owner = id(owner))
            store.begin(k, listOf(a), 4096, PreparedSrStore.ArchiveLocator(id(archive), listOf(entry))).use { tx ->
                tx.writePage(a, PreparedSrStore.Format.JPEG) { it.write(7) }
                tx.commit()
            }
            return k
        }
        val first = publish('1', 'a', "one")
        val second = publish('2', 'a', "two")
        val other = publish('3', 'b', "one")
        fun receipt() = PreparedSrOriginalDeletion(store, store.deletionTickets(id('a')))

        receipt().skippedEntry("one") // failed ZIP write-back: never commit
        receipt().apply { skippedEntry("missing"); commit(whole = false) } // successful no-op
        val lease = store.open(first)!!
        val page = lease.page(a)!!
        receipt().apply { skippedEntry("one"); commit(whole = false) }
        assertNull(store.open(first))
        assertTrue(page.isFile)
        lease.close()
        assertFalse(page.exists())
        store.open(second)!!.close()
        store.open(other)!!.close()
        val stale = receipt()
        publish('2', 'a', "two") // same key, but a replacement generation
        stale.commit(whole = true)
        store.open(second)!!.close()
        publish('4', 'a', "three")
        receipt().commit(whole = true)
        assertNull(store.open(second))
        assertNull(store.open(key.copy(owner = id('4'))))
        store.open(other)!!.close()
    }

    @Test fun `staging invisible before complete atomic publish survives restart`() {
        var store = store()
        store.begin(key, listOf(a, b), 4096).use { tx ->
            tx.writePage(a, PreparedSrStore.Format.JPEG) { it.write(42) }
            assertNull(store.open(key))
            assertThrows(IllegalStateException::class.java) { tx.commit() }
            tx.writePage(b, PreparedSrStore.Format.WEBP) { it.write(43) }
            tx.commit()
        }
        assertEquals(0L, store.usage().reservedBytes)
        store = store() // Simulate new process after successful publication.
        store.open(key)!!.use { lease ->
            assertArrayEquals(byteArrayOf(42), lease.page(a)!!.readBytes())
            assertArrayEquals(byteArrayOf(43), lease.page(b)!!.readBytes())
        }
        assertNull(store.open(key.copy(recipe = id('4'))))
        assertNull(store.open(key.copy(archiveFingerprint = id('5'))))
    }

    @Test fun `old generation holds until last reader releases and new commit remains`() {
        val store = store()
        store.prepare()
        val old = store.open(key)!!
        val old2 = store.open(key)!!
        val oldPage = old.page(a)!!
        store.prepare(value = 9)
        store.open(key)!!.use { next ->
            assertEquals(9, next.page(a)!!.readBytes().first().toInt())
            assertNotEquals(next.page(a), oldPage)
        }
        assertEquals(7, oldPage.readBytes().first().toInt())
        old.close()
        assertTrue(oldPage.isFile)
        old2.close()
        assertFalse(oldPage.exists())
        assertNotNull(store.open(key)?.use { it.page(b) })
    }

    @Test fun `quota reservation exact writes failure and cancellation preserve previous generation`() {
        val store = store()
        store.prepare()
        val before = store.usage().onDiskBytes
        quota = before + 4096
        store.begin(key, listOf(a, b), 4096).use { tx ->
            assertThrows(PreparedSrStore.NoSpaceException::class.java) {
                store.begin(key.copy(owner = id('6')), listOf(a), 1)
            }
            assertThrows(PreparedSrStore.NoSpaceException::class.java) {
                tx.writePage(a, PreparedSrStore.Format.JPEG) { it.write(ByteArray(4097)) }
            }
        }
        assertEquals(before, store.usage().onDiskBytes)
        assertEquals(0, store.usage().reservedBytes)
        store.begin(key, listOf(a, b), 4096).use { tx ->
            assertThrows(CancellationException::class.java) {
                tx.writePage(a, PreparedSrStore.Format.JPEG) {
                    it.write(1)
                    throw CancellationException()
                }
            }
        }
        assertEquals(before, store.usage().onDiskBytes)
        store.open(key)!!.use { assertEquals(7, it.page(a)!!.readBytes().first().toInt()) }
    }

    @Test fun `zero opt in quota and an encoder IO failure never consume committed storage`() {
        val store = store()
        quota = 0
        assertThrows(PreparedSrStore.NoSpaceException::class.java) {
            store.begin(key, listOf(a), 1)
        }
        assertEquals(0L, store.usage().onDiskBytes)
        quota = 32768
        store.prepare()
        val occupied = store.usage().onDiskBytes
        store.begin(key, listOf(a), 4096).use { tx ->
            assertThrows(IOException::class.java) {
                tx.writePage(a, PreparedSrStore.Format.JPEG) {
                    it.write(1)
                    throw IOException("synthetic encoder/write failure")
                }
            }
        }
        assertEquals(occupied, store.usage().onDiskBytes)
        assertEquals(0L, store.usage().reservedBytes)
        assertNotNull(store.open(key)?.use { it.page(a) })
    }

    @Test fun `actual free space floor is enforced while writing`() {
        val store = store()
        store.prepare()
        store.begin(key, listOf(a, b), 4096).use { tx ->
            free = 4096L
            assertThrows(PreparedSrStore.NoSpaceException::class.java) {
                tx.writePage(a, PreparedSrStore.Format.JPEG) { it.write(1) }
            }
        }
        assertNotNull(store.open(key)?.use { it.page(a) })
    }

    @Test fun `interrupted generation reclaimed on restart but published one is kept`() {
        val store = store()
        store.prepare()
        val before = store.usage().onDiskBytes
        val abandoned = store.begin(key, listOf(a,b), 4096)
        abandoned.writePage(a, PreparedSrStore.Format.JPEG) { it.write(ByteArray(100)) }
        assertTrue(store.usage().onDiskBytes > before)
        // No close: simulate process death before publication. Never use old instance afterwards.
        val restarted = store()
        assertEquals(before, restarted.usage().onDiskBytes)
        assertNotNull(restarted.open(key)?.use { it.page(a) })
    }

    @Test fun `explicit removal never touches original and waits for reader`() {
        val original = temp.resolve("original.cbz").toFile().apply { writeText("synthetic original") }
        val store = store()
        store.prepare()
        val lease = store.open(key)!!
        val page = lease.page(a)!!
        assertTrue(store.remove(key.owner))
        assertNull(store.open(key))
        assertTrue(page.isFile)
        lease.close()
        assertFalse(page.exists())
        assertEquals("synthetic original", original.readText())
        assertEquals(0, store.usage().onDiskBytes)
        assertFalse(store.remove(key.owner))
    }

    @Test fun `missing or same length corrupted file cannot be used`() {
        val store = store()
        store.prepare()
        store.open(key)!!.use { lease ->
            val file = lease.page(a)!!
            file.writeBytes(ByteArray(file.length().toInt()))
            assertNull(lease.page(a))
            assertTrue(lease.page(b)!!.delete())
        }
        assertNull(store.open(key))
    }

    @Test fun `archive candidate index is atomically published and restored only for current recipe`() {
        val store = store()
        val descriptor = id('8')
        val names = listOf("chapter/a.jpg", "chapter/b.jpg")
        val locator = PreparedSrStore.ArchiveLocator(descriptor, names)
        store.begin(key, listOf(a, b), 4096, locator).use { tx ->
            tx.writePage(a, PreparedSrStore.Format.JPEG) { it.write(1) }
            assertTrue(store.candidates(descriptor, names[0], key.recipe).isEmpty())
            tx.writePage(b, PreparedSrStore.Format.WEBP) { it.write(2) }
            tx.commit()
        }
        val restarted = store()
        assertEquals(listOf(PreparedSrStore.ArchiveCandidate(key, locator)), restarted.candidates(descriptor, names[0], key.recipe))
        assertTrue(restarted.candidates(descriptor, names[0], id('9')).isEmpty())
        assertTrue(restarted.candidates(descriptor, "another chapter", key.recipe).isEmpty())
        val replacement = key.copy(recipe = id('9'))
        restarted.begin(replacement, listOf(a, b), 4096, locator).use { tx ->
            tx.writePage(a, PreparedSrStore.Format.JPEG) { it.write(3) }
            tx.writePage(b, PreparedSrStore.Format.WEBP) { it.write(4) }
            tx.commit()
        }
        assertTrue(restarted.candidates(descriptor, names[0], key.recipe).isEmpty())
        assertEquals(replacement, restarted.candidates(descriptor, names[1], replacement.recipe).single().key)
        assertTrue(restarted.remove(key.owner))
        assertTrue(restarted.candidates(descriptor, names[1], replacement.recipe).isEmpty())
    }

    @Test fun `blocked encoder does not block reader or unrelated chapter transaction`() {
        val store = store()
        store.prepare()
        val other = key.copy(owner = id('6'))
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(3)
        try {
            val encoder = pool.submit {
                store.begin(other, listOf(a), 4096).use { tx ->
                    tx.writePage(a, PreparedSrStore.Format.JPEG) {
                        it.write(9)
                        started.countDown()
                        check(release.await(10, TimeUnit.SECONDS))
                        it.write(8)
                    }
                    tx.commit()
                }
            }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            // Verify real hashing and whole-store accounting run while encoder awaits release.
            val reader = pool.submit<Int> { store.open(key)!!.use { it.page(a)!!.readBytes().first().toInt() } }
            assertEquals(7, reader.get(2, TimeUnit.SECONDS))
            val another = pool.submit { store.prepare(key.copy(owner = id('7')), 4) }
            another.get(2, TimeUnit.SECONDS)
            assertNull(store.open(other))
            assertTrue(store.usage().reservedBytes > 0)
            release.countDown()
            encoder.get(5, TimeUnit.SECONDS)
            assertArrayEquals(byteArrayOf(9, 8), store.open(other)!!.use { it.page(a)!!.readBytes() })
            assertEquals(0L, store.usage().reservedBytes)
            assertEquals(root.walkTopDown().filter(File::isFile).sumOf(File::length), store.usage().onDiskBytes)
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }

    @Test fun `cancelled replacement and racing close remove only the released generation`() {
        val store = store()
        store.prepare()
        val leased = store.open(key)!!
        val oldPage = leased.page(a)!!
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(3)
        try {
            val encoder = pool.submit {
                store.begin(key, listOf(a, b), 4096).use { tx ->
                    assertThrows(CancellationException::class.java) {
                        tx.writePage(a, PreparedSrStore.Format.JPEG) {
                            it.write(7)
                            started.countDown()
                            check(release.await(10, TimeUnit.SECONDS))
                            throw CancellationException()
                        }
                    }
                }
            }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            store.open(key)!!.use { second ->
                assertEquals(oldPage, second.page(a))
                pool.submit { leased.close() }.get(2, TimeUnit.SECONDS)
                assertTrue(oldPage.isFile)
                release.countDown()
                encoder.get(5, TimeUnit.SECONDS)
                assertTrue(store.remove(key.owner))
                assertNull(store.open(key))
                assertTrue(oldPage.isFile)
            }
            assertFalse(oldPage.exists())
            assertEquals(0L, store.usage().reservedBytes)
            assertEquals(0L, store.usage().onDiskBytes)
        } finally {
            release.countDown()
            leased.close()
            pool.shutdownNow()
        }
    }

    @Test fun `path traversal or symlink cannot delete linked original`() {
        val original = temp.resolve("original.cbz").toFile().apply { writeText("safe") }
        val store = store()
        assertThrows(IllegalArgumentException::class.java) {
            store.begin(key, listOf("../original.cbz"), 4096)
        }
        store.prepare()
        val page = store.open(key)!!.use { it.page(a)!! }
        page.delete()
        Files.createSymbolicLink(page.toPath(), original.toPath())
        assertNull(store.open(key))
        store.remove(key.owner)
        assertEquals("safe", original.readText())
        assertFalse(Files.isSymbolicLink(page.toPath()))
    }

    @Test fun `failed metadata publication leaves old data intact`() {
        val store = store()
        store.prepare()
        store.begin(key, listOf(a), 10).use { tx ->
            tx.writePage(a, PreparedSrStore.Format.JPEG) { it.write(1) }
            assertThrows(PreparedSrStore.NoSpaceException::class.java) { tx.commit() }
        }
        assertEquals(0, store.usage().reservedBytes)
        assertNotNull(store().open(key)?.use { it.page(a) })
    }

    @Test fun `corrupt active pointer fails closed before orphan cleanup`() {
        val store = store()
        store.prepare()
        val page = store.open(key)!!.use { it.page(a)!! }
        File(root, "owner-${key.owner}").writeText("not a generation")
        assertThrows(IllegalStateException::class.java) { store() }
        assertTrue(page.isFile)
    }
}
