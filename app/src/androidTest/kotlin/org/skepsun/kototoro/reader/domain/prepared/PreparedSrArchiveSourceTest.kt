package org.skepsun.kototoro.reader.domain.prepared

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import okhttp3.OkHttpClient
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.reader.domain.ReaderSuperResolutionManager
import org.skepsun.kototoro.reader.translate.data.OnnxModelManager
import androidx.core.content.FileProvider
import kotlinx.coroutines.runBlocking
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.core.util.ext.toZipUri

@RunWith(AndroidJUnit4::class)
class PreparedSrArchiveSourceTest {
    @Test fun actualFileAndContentDescriptorReadSameOrderedEntries() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val fixture = File.createTempFile("prepared-sr-", ".cbz", context.cacheDir)
        try {
            val names = listOf("chapter/1.jpg", "chapter/画面.jpg")
            fun write(other: String) {
                ZipOutputStream(fixture.outputStream()).use { zip ->
                    (names + "other/1.jpg").forEach { name ->
                        zip.putNextEntry(ZipEntry(name))
                        zip.write((if (name.startsWith("other")) other else name).toByteArray())
                        zip.closeEntry()
                    }
                }
            }
            write("before")
            val contentUri = FileProvider.getUriForFile(context, "${context.packageName}.files", fixture)
            val fileChapter = PreparedSrArchiveSource.chapter(names.map { fixture.toZipUri(it) })!!
            val contentChapter = PreparedSrArchiveSource.chapter(names.map { contentUri.toZipUri(it) })!!
            val fileResult = fileChapter.archive.read(context.contentResolver, fileChapter.names)
            val contentResult = contentChapter.archive.read(context.contentResolver, contentChapter.names)
            assertEquals(fileResult.orderedPageIds, contentResult.orderedPageIds)
            assertNotEquals(fileResult.fingerprint, contentResult.fingerprint)
            write("unrelated rewritten")
            assertEquals(fileResult, fileChapter.archive.read(context.contentResolver, fileChapter.names))
            assertEquals(contentResult, contentChapter.archive.read(context.contentResolver, contentChapter.names))
            assertTrue(fixture.delete())
            try {
                contentChapter.archive.read(context.contentResolver, contentChapter.names)
                fail("Missing provider archive must not be treated as ready")
            } catch (_: IOException) {
                // Expected: no persistent ready result.
            }
        } finally {
            fixture.delete()
        }
    }
    @Test fun committedImageReadThroughFileAndProviderWithoutRenderingAgain() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir, "sr-contract-${System.nanoTime()}").apply { mkdirs() }
        try {
            val archive = File(root, "source.cbz")
            val names = listOf("chapter/a.jpg", "chapter/b.jpg")
            fun zip(secondColor: Int) {
                ZipOutputStream(archive.outputStream()).use { out ->
                    names.forEachIndexed { index, name ->
                        out.putNextEntry(ZipEntry(name))
                        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
                        try {
                            bitmap.eraseColor(if (index == 0) 0xff123456.toInt() else secondColor)
                            check(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out))
                        } finally { bitmap.recycle() }
                        out.closeEntry()
                    }
                }
            }
            val originalColor = 0xff654321.toInt()
            zip(originalColor)
            val original = archive.readBytes()
            val providerUri = FileProvider.getUriForFile(context, "${context.packageName}.files", archive)
            val storeRoot = File(root, "store")
            fun newStore() = PreparedSrStore(storeRoot, { 1024 * 1024L }, 0L)
            val store = newStore()
            val coordinator = PreparedSrArchiveCoordinator(context.contentResolver, store)
            val filePages = names.map { archive.toZipUri(it) }
            val contentPages = names.map { providerUri.toZipUri(it) }
            val recipe = PreparedSrIdentity.recipe("test-encoder", "v1", 2, 0, 92, "jpeg")
            val fileOwner = PreparedSrIdentity.owner("fixture", 1, 1)
            val safOwner = PreparedSrIdentity.owner("fixture", 2, 1)
            var renders = 0
            for ((owner, pages) in listOf(fileOwner to filePages, safOwner to contentPages)) {
                coordinator.prepare(owner, recipe, pages, 128 * 1024L) { _, id, tx ->
                    renders++
                    val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
                    try {
                        tx.writePage(id, PreparedSrStore.Format.JPEG) {
                            bitmap.eraseColor(0xff345678.toInt())
                            check(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it))
                        }
                    } finally { bitmap.recycle() }
                }
            }
            assertEquals(4, renders)
            assertArrayEquals(original, archive.readBytes())
            val restartedStore = newStore()
            val read = PreparedSrArchiveCoordinator(context.contentResolver, restartedStore)
            read.openReadSession().use { session ->
                val file = session.page(filePages[0], recipe)!!
                val provider = session.page(contentPages[0], recipe)!!
                assertTrue(file.isFile)
                assertTrue(provider.isFile)
                assertEquals(4, renders)
                zip(0xff000000.toInt())
                assertNull(session.page(filePages[0], recipe))
                assertNull(session.page(contentPages[0], recipe))
                zip(originalColor)
                assertNotNull(session.page(filePages[0], recipe))
                assertTrue(restartedStore.remove(fileOwner))
                assertTrue(file.isFile) // Lease still pins output after removal.
                assertNull(session.page(filePages[0], recipe))
                assertTrue(archive.isFile)
            }
        } finally {
            root.deleteRecursively()
        }
    }
    @Test fun realAnime4kPreparedOutputCanBeReopenedAfterEngineReleased() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir, "sr-native-${System.nanoTime()}").apply { mkdirs() }
        val noNetwork = OkHttpClient.Builder().addInterceptor { throw IOException("Fixture must stay offline") }.build()
        val manager = ReaderSuperResolutionManager(context, OnnxModelManager(context, noNetwork, AppSettings(context)))
        try {
            val archive = File(root, "source.cbz")
            ZipOutputStream(archive.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("1.jpg"))
                val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
                try {
                    bitmap.eraseColor(0xff224488.toInt())
                    check(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, zip))
                } finally { bitmap.recycle() }
                zip.closeEntry()
            }
            val original = archive.readBytes()
            val page = archive.toZipUri("1.jpg")
            val model = "ANIME4K_C"
            val recipe = manager.preparedRecipe(model, -1, 92)!!
            val storeRoot = File(root, "prepared")
            val store = PreparedSrStore(storeRoot, { 4 * 1024 * 1024L }, 0L)
            val coordinator = PreparedSrArchiveCoordinator(context.contentResolver, store)
            var inferenceRequests = 0
            coordinator.prepare(PreparedSrIdentity.owner("fixture-native", 1L, 1L), recipe, listOf(page), 2 * 1024 * 1024L) { uri, id, tx ->
                inferenceRequests++
                check(manager.prepareImage(uri, model, -1, 92, tx, id, recipe))
            }
            manager.release()
            val restarted = PreparedSrArchiveCoordinator(
                context.contentResolver, PreparedSrStore(storeRoot, { 4 * 1024 * 1024L }, 0L),
            )
            restarted.openReadSession().use { session ->
                val file = session.page(page, recipe)!!
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                assertTrue(bounds.outWidth > 0 && bounds.outHeight > 0)
                assertEquals(1, inferenceRequests)
                assertArrayEquals(original, archive.readBytes())
                assertNotNull(session.page(page, recipe))
            }
        } finally {
            manager.release()
            root.deleteRecursively()
        }
    }
}
