package org.skepsun.kototoro.reader.ui.compose

import android.content.ContentResolver
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.ui.unit.IntSize
import androidx.exifinterface.media.ExifInterface
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkStatic
import io.mockk.unmockkConstructor
import io.mockk.unmockkStatic
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ReaderPageMetricsTest {

    @Test
    fun `applyExifOrientationToBounds swaps width and height for 90, 270, transpose, and transverse`() {
        val raw = IntSize(800, 1200)
        val swapped = IntSize(1200, 800)

        assertEquals(swapped, applyExifOrientationToBounds(raw, ExifInterface.ORIENTATION_ROTATE_90))
        assertEquals(swapped, applyExifOrientationToBounds(raw, ExifInterface.ORIENTATION_ROTATE_270))
        assertEquals(swapped, applyExifOrientationToBounds(raw, ExifInterface.ORIENTATION_TRANSPOSE))
        assertEquals(swapped, applyExifOrientationToBounds(raw, ExifInterface.ORIENTATION_TRANSVERSE))
    }

    @Test
    fun `applyExifOrientationToBounds keeps raw dimensions for non-swapping orientations`() {
        val raw = IntSize(800, 1200)

        assertEquals(raw, applyExifOrientationToBounds(raw, ExifInterface.ORIENTATION_NORMAL))
        assertEquals(raw, applyExifOrientationToBounds(raw, ExifInterface.ORIENTATION_ROTATE_180))
        assertEquals(raw, applyExifOrientationToBounds(raw, ExifInterface.ORIENTATION_FLIP_HORIZONTAL))
        assertEquals(raw, applyExifOrientationToBounds(raw, ExifInterface.ORIENTATION_FLIP_VERTICAL))
        assertEquals(raw, applyExifOrientationToBounds(raw, ExifInterface.ORIENTATION_UNDEFINED))
    }

    @Test
    fun `probeOrientedImageBounds returns null for missing file or unsupported URI scheme`() {
        val missing = File("/tmp/kototoro-nonexistent-page-${System.nanoTime()}.png")
        assertNull(probeOrientedImageBounds(missing))

        val context = mockk<Context>(relaxed = true)
        val httpUri = mockk<Uri>(relaxed = true) {
            every { scheme } returns "https"
        }
        assertNull(probeOrientedImageBounds(context, httpUri))
    }

    @Test
    fun `probeOrientedImageBounds applies EXIF orientation for local file, zip entry, and content URI`() {
        val tempFile = File.createTempFile("kototoro-metrics-", ".jpg").apply {
            writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()))
            deleteOnExit()
        }
        val tempZip = File.createTempFile("kototoro-metrics-", ".cbz").apply { deleteOnExit() }
        ZipOutputStream(tempZip.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("001.jpg"))
            zos.write(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()))
            zos.closeEntry()
        }

        mockkStatic(BitmapFactory::class)
        mockkConstructor(ExifInterface::class)
        try {
            every { BitmapFactory.decodeFile(any(), any()) } answers {
                val options = secondArg<BitmapFactory.Options>()
                options.outWidth = 800
                options.outHeight = 1200
                null
            }
            every { BitmapFactory.decodeStream(any(), any(), any()) } answers {
                val options = thirdArg<BitmapFactory.Options>()
                options.outWidth = 600
                options.outHeight = 900
                null
            }
            every {
                anyConstructed<ExifInterface>().getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            } returns ExifInterface.ORIENTATION_ROTATE_90

            // 1. Local file
            assertEquals(IntSize(1200, 800), probeOrientedImageBounds(tempFile))

            // 2. Zip archive URI
            val context = mockk<Context>(relaxed = true)
            val zipUri = mockk<Uri>(relaxed = true) {
                every { scheme } returns "file+zip"
                every { path } returns tempZip.absolutePath
                every { fragment } returns "001.jpg"
            }
            assertEquals(IntSize(900, 600), probeOrientedImageBounds(context, zipUri))

            // 3. content:// URI
            val resolver = mockk<ContentResolver>()
            val contentUri = mockk<Uri>(relaxed = true) {
                every { scheme } returns "content"
            }
            every { context.contentResolver } returns resolver
            every { resolver.openInputStream(contentUri) } answers {
                ByteArrayInputStream(byteArrayOf(1, 2, 3, 4)) as InputStream
            }
            assertEquals(IntSize(900, 600), probeOrientedImageBounds(context, contentUri))
        } finally {
            unmockkConstructor(ExifInterface::class)
            unmockkStatic(BitmapFactory::class)
            tempFile.delete()
            tempZip.delete()
        }
    }
}
