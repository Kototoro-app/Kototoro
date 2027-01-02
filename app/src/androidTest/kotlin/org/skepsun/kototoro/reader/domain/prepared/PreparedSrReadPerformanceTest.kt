package org.skepsun.kototoro.reader.domain.prepared

import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.core.util.ext.toZipUri

@RunWith(AndroidJUnit4::class)
class PreparedSrReadPerformanceTest {
    private fun root() = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
        "prepared-sr-readperf-${System.nanoTime()}").apply { mkdirs() }

    private val recipe = "a".repeat(64)
    private val owner = "b".repeat(64)

    private fun zip(file: File, pages: List<String>, unrelated: Int, changeFirst: Boolean = false) {
        ZipOutputStream(file.outputStream()).use { out ->
            for ((index, name) in pages.withIndex()) {
                out.putNextEntry(ZipEntry(name))
                out.write(byteArrayOf(if (changeFirst && index == 0) 99 else index.toByte()))
                out.closeEntry()
            }
            repeat(unrelated) {
                out.putNextEntry(ZipEntry("unrelated/$it.jpg"))
                out.write(byteArrayOf(1))
                out.closeEntry()
            }
        }
    }

    private suspend fun prepare(
        coordinator: PreparedSrArchiveCoordinator, pages: List<Uri>, ownerId: String = owner, value: Int = 3,
        outputBytes: Int = 128,
    ) {
        coordinator.prepare(ownerId, recipe, pages, pages.size * outputBytes.toLong() + 128 * 1024L) { _, id, tx ->
            tx.writePage(id, PreparedSrStore.Format.JPEG) { it.write(ByteArray(outputBytes) { value.toByte() }) }
        }
    }

    @Test fun reliableLocalArchiveOnlyScansOnceAndRevalidatesOnRewriteRenameAndRemoval() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = root()
        try {
            val archive = File(root, "big.cbz")
            val names = List(30) { "chapter/$it.jpg" }
            zip(archive, names, 10_000)
            val initialRevision = PreparedSrArchiveSource.LocalFile(archive).revision()
            val pages = names.map { archive.toZipUri(it) }
            val scans = AtomicInteger()
            val store = PreparedSrStore(File(root, "store"), { 8 * 1024 * 1024L }, 0L)
            val coordinator = PreparedSrArchiveCoordinator(context.contentResolver, store) { scans.incrementAndGet() }
            prepare(coordinator, pages, outputBytes = 128 * 1024)
            coordinator.openReadSession().use { session ->
                val timings = pages.map { page ->
                    val start = System.nanoTime()
                    assertNotNull(session.page(page, recipe))
                    (System.nanoTime() - start) / 1e6
                }
                val cold = timings.first()
                val warm = timings.drop(1).sorted()
                assertEquals(if (initialRevision == null) pages.size else 1, scans.get())
                Log.i("PreparedSrPerf", "10k entries, 128KiB outputs, local revision=${initialRevision != null}; scans=${scans.get()}; cold=${cold}ms; warmMedian=${warm[warm.size/2]}ms; warmP95=${warm[(warm.size*0.95).toInt()]}ms")
                val countBeforeAppend = scans.get()
                zip(archive, names, 10_001)
                assertNotNull(session.page(pages[0], recipe))
                assertTrue(scans.get() > countBeforeAppend)
                val mtime = archive.lastModified()
                val length = archive.length()
                zip(archive, names, 10_001, changeFirst = true)
                assertTrue(archive.setLastModified(mtime))
                assertEquals(length, archive.length())
                assertEquals(mtime, archive.lastModified())
                assertNull(session.page(pages[0], recipe))
                val replacement = File(root, "replacement.cbz")
                zip(replacement, names, 10_001)
                assertTrue(replacement.setLastModified(mtime))
                assertTrue(replacement.renameTo(archive))
                assertNotNull(session.page(pages[0], recipe))
                val moved = File(root, "moved.cbz")
                assertTrue(archive.renameTo(moved))
                assertNull(session.page(pages[0], recipe))
                assertTrue(moved.renameTo(archive))
                assertNotNull(session.page(pages[0], recipe))
                assertTrue(store.remove(owner))
                assertNull(session.page(pages[0], recipe))
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun providerAlwaysRevalidatesAndNeverUsesStaleProviderMetadata() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = root()
        try {
            val archive = File(root, "provider.cbz")
            val names = listOf("chapter/a.jpg", "chapter/b.jpg")
            zip(archive, names, 0)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", archive)
            val pages = names.map { uri.toZipUri(it) }
            val scans = AtomicInteger()
            val store = PreparedSrStore(File(root, "store"), { 8 * 1024 * 1024L }, 0L)
            val coordinator = PreparedSrArchiveCoordinator(context.contentResolver, store) { scans.incrementAndGet() }
            prepare(coordinator, pages)
            coordinator.openReadSession().use { session ->
                assertNotNull(session.page(pages[0], recipe))
                assertNotNull(session.page(pages[1], recipe))
                assertEquals(2, scans.get())
                assertTrue(archive.delete())
                assertNull(session.page(pages[0], recipe))
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun ownedFileProviderReopensAndUsesKernelRevisionNotProviderTimestamps() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = root()
        try {
            val archive = File(root, "owned-provider.cbz")
            val names = List(12) { "chapter/$it.jpg" }
            zip(archive, names, 10_000)
            val authority = "${context.packageName}.files"
            val uri = FileProvider.getUriForFile(context, authority, archive)
            val pages = names.map { uri.toZipUri(it) }
            val revision = PreparedSrArchiveSource.ContentDocument(uri).revision(context.contentResolver, authority)
            val scans = AtomicInteger()
            val store = PreparedSrStore(File(root, "store"), { 8 * 1024 * 1024L }, 0L)
            val coordinator = PreparedSrArchiveCoordinator(context.contentResolver, store, authority) { scans.incrementAndGet() }
            prepare(coordinator, pages, outputBytes = 128 * 1024)
            coordinator.openReadSession().use { session ->
                val times = pages.map { page ->
                    val start = System.nanoTime()
                    assertNotNull(session.page(page, recipe))
                    (System.nanoTime() - start) / 1e6
                }
                assertEquals(if (revision == null) pages.size else 1, scans.get())
                val warm = times.drop(1).sorted()
                Log.i("PreparedSrPerf", "10k entries, 128KiB outputs, owned FileProvider revision=${revision != null}; scans=${scans.get()}; cold=${times.first()}ms; warmMedian=${warm[warm.size/2]}ms")
                val mtime = archive.lastModified()
                val length = archive.length()
                zip(archive, names, 10_000, changeFirst = true)
                assertTrue(archive.setLastModified(mtime))
                assertEquals(length, archive.length())
                assertEquals(mtime, archive.lastModified())
                assertNull(session.page(pages[0], recipe))
                assertTrue(archive.delete())
                assertNull(session.page(pages[0], recipe))
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun blockedValidationDoesNotHoldSessionLockAndCloseDiscardsInFlightResult() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = root()
        val started = CountDownLatch(1)
        val finish = CountDownLatch(1)
        try {
            val first = File(root, "first.cbz")
            val second = File(root, "second.cbz")
            val names = listOf("1.jpg")
            zip(first, names, 0)
            zip(second, names, 0)
            val secondOwner = "c".repeat(64)
            val store = PreparedSrStore(File(root, "store"), { 8 * 1024 * 1024L }, 0L)
            val coordinator = PreparedSrArchiveCoordinator(context.contentResolver, store) { key ->
                if (key.owner == owner) {
                    started.countDown()
                    check(finish.await(10, TimeUnit.SECONDS))
                }
            }
            val firstPage = first.toZipUri(names[0])
            val secondPage = second.toZipUri(names[0])
            prepare(coordinator, listOf(firstPage))
            prepare(coordinator, listOf(secondPage), secondOwner)
            val session = coordinator.openReadSession()
            try {
                val pending = async { session.page(firstPage, recipe) }
                // Yield to the test coroutine before blocking for the IO-side latch.
                assertTrue(kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { started.await(5, TimeUnit.SECONDS) })
                val other = async { session.page(secondPage, recipe) }
                assertNotNull(withTimeout(3000) { other.await() })
                session.close()
                finish.countDown()
                assertNull(pending.await())
                assertNull(session.page(secondPage, recipe))
            } finally {
                finish.countDown()
                session.close()
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun replacementSameKeyUsesNewGenerationAndRemovalDoesNotReturnRetiredHit() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = root()
        try {
            val archive = File(root, "replace.cbz")
            val names = listOf("1.jpg")
            zip(archive, names, 0)
            val page = archive.toZipUri(names[0])
            val store = PreparedSrStore(File(root, "store"), { 8 * 1024 * 1024L }, 0L)
            val coordinator = PreparedSrArchiveCoordinator(context.contentResolver, store)
            prepare(coordinator, listOf(page), value = 3)
            var old: File? = null
            coordinator.openReadSession().use { session ->
                old = session.page(page, recipe)!!
                prepare(coordinator, listOf(page), value = 4)
                val replacement = session.page(page, recipe)!!
                assertNotEquals(old, replacement)
                assertEquals(4, replacement.readBytes().first().toInt())
                assertTrue(old!!.isFile)
                assertTrue(store.remove(owner))
                assertNull(session.page(page, recipe))
                assertTrue(replacement.isFile)
            }
            assertFalse(old!!.exists())
        } finally { root.deleteRecursively() }
    }
}
