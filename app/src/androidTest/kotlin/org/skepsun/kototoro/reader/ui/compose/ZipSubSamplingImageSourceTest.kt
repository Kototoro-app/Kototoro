package org.skepsun.kototoro.reader.ui.compose

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntRect
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import me.saket.telephoto.subsamplingimage.ImageBitmapOptions
import me.saket.telephoto.subsamplingimage.internal.ImageRegionDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class ZipSubSamplingImageSourceTest {

    private val factoryParams = object : ImageRegionDecoder.FactoryParams {
        override val imageOptions = ImageBitmapOptions()
    }
    private val tile = IntRect(0, 0, 8, 8)

    @Test
    fun queuedDecodeAfterCloseCancelsOnlyTheStaleTile() = runBlocking {
        withZip { archive ->
            val source = ZipSubSamplingImageSource(archive, "page.png")
            val stale = source.decoder().create(factoryParams)
            assertEquals(Size(8f, 8f), stale.decodeRegion(tile, 1).painter.intrinsicSize)
            val queued = CompletableDeferred<Unit>()
            val dispatchTile = CompletableDeferred<Unit>()
            val oldJob = launch {
                queued.complete(Unit)
                dispatchTile.await()
                stale.decodeRegion(tile, 1)
            }
            queued.await()
            stale.close()
            stale.close()
            dispatchTile.complete(Unit)
            oldJob.join()
            assertTrue(oldJob.isCancelled)

            val replacement = source.decoder().create(factoryParams)
            try {
                assertEquals(Size(8f, 8f), replacement.decodeRegion(tile, 1).painter.intrinsicSize)
            } finally {
                replacement.close()
            }
        }
    }

    @Test
    fun missingEntryStillFailsAsIoError() = runBlocking {
        withZip { archive ->
            try {
                ZipSubSamplingImageSource(archive, "missing.png").decoder().create(factoryParams)
                fail("A missing ZIP entry must not be treated as a cancelled tile")
            } catch (e: IOException) {
                assertTrue(e.message.orEmpty().contains("ZIP entry not found"))
            }
        }
    }

    private inline fun withZip(block: (File) -> Unit) {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val archive = File.createTempFile("zip-decoder-test", ".cbz", context.cacheDir)
        try {
            ZipOutputStream(archive.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("page.png"))
                val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
                try {
                    bitmap.eraseColor(Color.BLACK)
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, zip))
                } finally {
                    bitmap.recycle()
                }
                zip.closeEntry()
            }
            block(archive)
        } finally {
            archive.delete()
        }
    }
}
