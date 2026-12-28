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
import org.junit.jupiter.api.Assertions.assertTrue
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

    @Test
    fun `probeOrientedImageBounds falls back to JXL decoder when BitmapFactory returns unknown bounds`() {
        val tempJxl = File.createTempFile("kototoro-metrics-", ".jxl").apply {
            // Bare JXL codestream signature (0xFF 0x0A)
            writeBytes(byteArrayOf(0xFF.toByte(), 0x0A.toByte(), 0x00, 0x00))
            deleteOnExit()
        }
        mockkStatic(BitmapFactory::class)
        io.mockk.mockkObject(org.skepsun.kototoro.core.image.MihonImageDecoderCompat)
        try {
            every { BitmapFactory.decodeFile(any(), any()) } answers {
                val options = secondArg<BitmapFactory.Options>()
                options.outWidth = -1
                options.outHeight = -1
                null
            }
            every {
                org.skepsun.kototoro.core.image.MihonImageDecoderCompat.probeSize(any(), any(), any())
            } returns (3600 to 2700)

            assertEquals(IntSize(3600, 2700), probeOrientedImageBounds(tempJxl))
        } finally {
            io.mockk.unmockkObject(org.skepsun.kototoro.core.image.MihonImageDecoderCompat)
            unmockkStatic(BitmapFactory::class)
            tempJxl.delete()
        }
    }

    @Test
    fun `probeOrientedImageBoundsFromSingleStream routes JXL container before BitmapFactory without mark invalidation`() {
        // ISOBMFF JXL container signature: 00 00 00 0C 4A 58 4C 20 0D 0A 87 0A
        val jxlContainer = byteArrayOf(
            0x00, 0x00, 0x00, 0x0C,
            0x4A, 0x58, 0x4C, 0x20,
            0x0D, 0x0A, 0x87.toByte(), 0x0A,
            0x00, 0x00, 0x00, 0x00,
        )
        io.mockk.mockkObject(org.skepsun.kototoro.core.image.MihonImageDecoderCompat)
        try {
            every {
                org.skepsun.kototoro.core.image.MihonImageDecoderCompat.probeSize(any(), any(), any())
            } returns (3600 to 2700)

            val result = probeOrientedImageBoundsFromSingleStream(
                ByteArrayInputStream(jxlContainer),
                "content+zip://archive#page7.jxl",
            )
            assertEquals(IntSize(3600, 2700), result)
        } finally {
            io.mockk.unmockkObject(org.skepsun.kototoro.core.image.MihonImageDecoderCompat)
        }
    }

    @Test
    fun `probeOrientedImageBoundsFromSingleStream detects mif1 AVIF compatible brand beyond 32 bytes`() {
        // ftyp box of size 40 with major="mif1", minor=0, compatible brands=["msf1","heic","miaf","heix","avif"]
        val ftyp = ByteArray(40)
        ftyp[3] = 40
        "ftypmif1".toByteArray(Charsets.US_ASCII).copyInto(ftyp, 4)
        "msf1heicmiafheixavif".toByteArray(Charsets.US_ASCII).copyInto(ftyp, 16)
        assertTrue(org.skepsun.kototoro.core.image.isAvifFileType(ftyp))
    }
}
