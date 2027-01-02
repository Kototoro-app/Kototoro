package org.skepsun.kototoro.reader.domain.prepared

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import androidx.core.net.toUri
import androidx.test.platform.app.InstrumentationRegistry
import com.github.tvbox.osc.base.App
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test
import org.skepsun.kototoro.core.model.LocalMangaSource
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.util.ext.toZipUri
import org.skepsun.kototoro.local.data.input.LocalContentParser
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.reader.domain.ReaderSuperResolutionManager
import org.skepsun.kototoro.reader.translate.data.OnnxModelManager
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PreparedSrControlsTest {
    @Test fun retainedOriginalOfflineStatusAndReadOnlyReopen() = runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(base.cacheDir, "srmgr-test-${System.nanoTime()}").apply { mkdirs() }
        val context = object : ContextWrapper(base) {
            override fun getNoBackupFilesDir() = File(root, "noBackup").apply { mkdirs() }
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                base.getSharedPreferences("${root.name}-$name", mode)
        }
        val bridge = App::class.java.getDeclaredField("bridgeContext").apply { isAccessible = true }
        val old = bridge.get(null)
        val instance = App::class.java.getDeclaredField("instance").apply { isAccessible = true }
        val oldInstance = instance.get(null)
        // HiltTestApplication replaces the target Application in instrumentation. Give the
        // real parser bridge an attached Android context, including its real ContentResolver.
        val testApp = App()
        App::class.java.getDeclaredMethod("attach", Context::class.java).apply { isAccessible = true }.invoke(testApp, context)
        bridge.set(null, context)
        val settings = AppSettings(context)
        val client = OkHttpClient.Builder().addInterceptor { throw IOException("No network in offline test") }.build()
        val manager = ReaderSuperResolutionManager(context, OnnxModelManager(context, client, settings))
        val archive = File(root, "book.cbz")
        fun make(color: Int) {
            ZipOutputStream(archive.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("1.jpg"))
                val bmp = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
                try { bmp.eraseColor(color); check(bmp.compress(Bitmap.CompressFormat.JPEG, 92, zip)) }
                finally { bmp.recycle() }
                zip.closeEntry()
            }
        }
        try {
            val rt = PreparedSrRuntime(context, settings, manager)
            assertEquals(0, rt.space().quotaMb)
            val source = LocalMangaSource
            val key = PreparedSrIdentity.owner(source.name, 42, 17)
            make(0xff224488.toInt())
            // As with a restarted local WorkManager task, no Room chapter rows are available.
            val catalogue = LocalContentParser(archive).getContent(withDetails = true).manga
            val reloaded = LocalContentParser(catalogue.url.toUri()).getPersistentPreparationCatalogue()
            assertEquals(catalogue.chapters!!.map { it.id to it.url }, reloaded.map { it.id to it.url })
            assertFalse(reloaded.isEmpty())
            val document = androidx.core.content.FileProvider.getUriForFile(base, "${base.packageName}.files", archive)
            // HiltTestApplication isn't the production Application. Hand the parser the same
            // real provider-backed UniFile using the attached Android instrumentation context.
            val providerFile = requireNotNull(com.hippo.unifile.UniFile.fromUri(base, document))
            val selectedViaDocument = LocalContentParser(providerFile, base.cacheDir).getContent(withDetails = true).manga.chapters!!
            assertEquals(selectedViaDocument.map { it.id to it.url },
                LocalContentParser(providerFile, base.cacheDir).getPersistentPreparationCatalogue().map { it.id to it.url })
            val dir = File(root, "readonly-scan").apply { mkdirs() }
            val fileName = "chapter #%2F 集.cbz"
            archive.copyTo(File(dir, fileName))
            val filesBefore = dir.list()!!.toSet()
            val dirUri = dir.toURI().toString().toUri()
            val child = LocalContentParser(dirUri).getPersistentPreparationCatalogue().single()
            assertEquals(fileName, child.url.toUri().fragment)
            val expectedPage = File(dir, fileName).toZipUri("1.jpg")
            val actualPage = LocalContentParser(child.url.toUri()).getSeekableArchivePages(child).single().url.toUri()
            assertEquals(expectedPage.scheme, actualPage.scheme)
            assertEquals(File(requireNotNull(expectedPage.path)).canonicalPath, File(requireNotNull(actualPage.path)).canonicalPath)
            assertEquals("1.jpg", actualPage.fragment)
            val ordinary = LocalContentParser(child.url.toUri()).getPages(child).single().url.toUri()
            assertNotNull(PreparedSrArchiveSource.page(actualPage))
            assertEquals(PreparedSrArchiveSource.page(ordinary), PreparedSrArchiveSource.page(actualPage))
            val normalDir = File(root, "normal-catalogue").apply { mkdirs() }
            archive.copyTo(File(normalDir, fileName))
            assertEquals(fileName, LocalContentParser(normalDir).getContent(withDetails = true)
                .manga.chapters!!.single().url.toUri().fragment)
            val escape = child.copy(url = dirUri.buildUpon().fragment("../book.cbz").build().toString())
            assertTrue(runCatching { LocalContentParser(escape.url.toUri()).getSeekableArchivePages(escape) }.isFailure)
            val symlink = File(dir, "outside.cbz")
            android.system.Os.symlink(archive.absolutePath, symlink.absolutePath)
            try {
                val escapedLink = child.copy(url = dirUri.buildUpon().fragment(symlink.name).build().toString())
                assertTrue(runCatching { LocalContentParser(escapedLink.url.toUri()).getSeekableArchivePages(escapedLink) }.isFailure)
            } finally { symlink.delete() }
            val invalid = File(dir, "invalid.cbz").apply { writeText("not a ZIP") }
            try {
                val notZip = child.copy(url = dirUri.buildUpon().fragment(invalid.name).build().toString())
                assertTrue(runCatching { LocalContentParser(notZip.url.toUri()).getSeekableArchivePages(notZip) }.isFailure)
            } finally { invalid.delete() }
            assertEquals(filesBefore, dir.list()!!.toSet())
            val unexpected = File(dir, "replaced.txt").apply { writeText("synthetic") }
            assertTrue(runCatching {
                LocalContentParser(dir.toURI().toString().toUri()).getPersistentPreparationCatalogue()
            }.isFailure)
            assertEquals(filesBefore + unexpected.name, dir.list()!!.toSet())
            val bytes = archive.readBytes()
            fun chapter(url: String) = ContentChapter(id = 17, title = "Chapter", number = 1f, volume = 0, url = url,
                scanlator = null, uploadDate = 0L, branch = null, source = source)
            val item = chapter(archive.toZipUri("").toString())
            val urls = LocalContentParser(item.url.toUri()).getSeekableArchivePages(item).map { it.url.toUri() }
            assertEquals(1, urls.size)
            assertEquals(PreparedSrRuntime.Status.NOT_PREPARED, rt.inspect(key, item).status)
            assertEquals(PreparedSrRuntime.Status.UNAVAILABLE, rt.inspect(key, chapter("https://example.invalid/book")).status)
            val loose = File(root, "loose").apply { mkdirs() }
            assertEquals(PreparedSrRuntime.Status.UNAVAILABLE, rt.inspect(key, chapter(loose.toURI().toString())).status)
            rt.setQuota(256)
            val model = settings.readerSuperResolutionAnime4kMode
            val noise = settings.readerSuperResolutionNoiseLevel
            val quality = settings.readerSuperResolutionOutputQuality
            var encoded = 0
            rt.prepare(key, urls, model, noise, quality) { encoded++ }
            assertEquals(1, encoded)
            assertEquals(PreparedSrRuntime.Status.READY, rt.inspect(key, item).status)
            make(0xff664499.toInt())
            assertEquals(PreparedSrRuntime.Status.STALE, rt.inspect(key, item).status)
            archive.writeBytes(bytes)
            rt.setQuota(0)
            val fresh = PreparedSrRuntime(context, settings, manager)
            assertFalse(fresh.enabled)
            assertTrue(fresh.readable)
            assertEquals(0L, fresh.space().available)
            val recipe = manager.preparedRecipe(model, noise, quality)!!
            val session = fresh.openReadSession()!!
            session.use {
                val held = it.page(urls.single(), recipe)!!
                val originalImage = held.readBytes()
                val altered = originalImage.clone().also { data -> data[0] = data[0].inc() }
                held.writeBytes(altered)
                assertEquals(PreparedSrRuntime.Status.MISSING_OUTPUT, fresh.inspect(key, item).status)
                held.writeBytes(originalImage)
                assertEquals(PreparedSrRuntime.Status.READY, fresh.inspect(key, item).status)
                // Temporarily inaccessible original: explicitly retained files are not deleted.
                val moved = File(root, "moved.cbz")
                check(archive.renameTo(moved))
                assertEquals(PreparedSrRuntime.Status.UNAVAILABLE, fresh.inspect(key, item).status)
                check(moved.renameTo(archive))
                assertEquals(PreparedSrRuntime.Status.READY, fresh.inspect(key, item).status)
                assertEquals(1, fresh.clearPrepared())
                assertTrue(held.isFile)
                assertEquals(PreparedSrRuntime.Status.NOT_PREPARED, fresh.inspect(key, item).status)
                assertArrayEquals(bytes, archive.readBytes())
            }
            assertEquals(0L, fresh.space().occupied)
            fresh.setQuota(256)
            fresh.prepare(key, urls, model, noise, quality) { encoded++ }
            assertEquals(2, encoded)
            assertEquals(PreparedSrRuntime.Status.READY, fresh.inspect(key, item).status)
            assertArrayEquals(bytes, archive.readBytes())
        } finally {
            manager.release()
            bridge.set(null, old)
            instance.set(null, oldInstance)
            root.deleteRecursively()
        }
    }
}
