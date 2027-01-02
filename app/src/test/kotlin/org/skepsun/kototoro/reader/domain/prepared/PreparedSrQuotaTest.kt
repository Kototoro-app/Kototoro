package org.skepsun.kototoro.reader.domain.prepared

import java.nio.file.Path
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class PreparedSrQuotaTest {
    @TempDir lateinit var dir: Path
    private val file get() = dir.resolve("prepared-sr-quota-mb").toFile()

    @Test fun `absent or bad standalone budget fails closed and never creates files on read`() {
        assertEquals(0, PreparedSrQuota(file).get())
        assertFalse(file.exists())
        for (value in listOf("abc", "-1", "16385", "123456", "")) {
            file.writeText(value)
            assertEquals(0, PreparedSrQuota(file).get())
        }
    }

    @Test fun `clear refuses pending first generation on empty store`() {
        val store = PreparedSrStore(dir.resolve("outputs").toFile(), { 8192 }, 0)
        val key = PreparedSrStore.ChapterKey("1".repeat(64), "2".repeat(64), "3".repeat(64))
        val id = "4".repeat(64)
        store.begin(key, listOf(id), 4096).use { tx ->
            assertThrows(IllegalStateException::class.java) { store.clearCommitted() }
            tx.writePage(id, PreparedSrStore.Format.JPEG) { it.write(1) }
            tx.commit()
        }
        assertEquals(1, store.clearCommitted())
        assertEquals(0, store.clearCommitted())
    }

    @Test fun `budget is explicitly persisted and zero never deletes original or committed copies`() {
        val owner = "1".repeat(64)
        val page = "2".repeat(64)
        val key = PreparedSrStore.ChapterKey(owner, "3".repeat(64), "4".repeat(64))
        val original = dir.resolve("original.cbz").toFile().apply { writeText("original") }
        var budget = PreparedSrQuota(file)
        budget.set(512)
        assertThrows(IllegalArgumentException::class.java) { budget.set(-1) }
        val outputs = dir.resolve("prepared").toFile()
        var store = PreparedSrStore(outputs, { budget.get() * 1048576L }, 0)
        store.begin(key, listOf(page), 4096).use { tx ->
            tx.writePage(page, PreparedSrStore.Format.JPEG) { it.write(7) }
            tx.commit()
        }
        budget.set(0)
        budget = PreparedSrQuota(file)
        store = PreparedSrStore(outputs, { budget.get() * 1048576L }, 0)
        assertEquals(0, budget.get())
        assertEquals(key, store.committedKey(owner))
        assertEquals(setOf(owner), store.committedOwners())
        assertThrows(PreparedSrStore.NoSpaceException::class.java) { store.begin(key, listOf(page), 4096) }
        store.open(key)!!.use { lease ->
            val held = lease.page(page)!!
            assertTrue(store.remove(owner))
            assertTrue(held.exists())
            assertNull(store.committedKey(owner))
        }
        assertEquals(0L, store.usage().onDiskBytes)
        assertEquals("original", original.readText())
        assertEquals(0, PreparedSrQuota(file).get())
    }
}
