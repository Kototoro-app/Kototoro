package org.skepsun.kototoro.core.util.zip

import java.io.IOException
import java.nio.file.Path
import java.util.zip.ZipFile
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class VerifiedZipEntriesTest {
    @TempDir lateinit var temp: Path

    @Test fun `central directory reads real CRC size and order without consuming channel`() {
        val file = temp.resolve("sample.cbz").toFile()
        val names = listOf("chap/1.jpg", "chap/画面.jpg", "other/2.jpg")
        ZipOutputStream(file.outputStream()).use { zip ->
            names.forEachIndexed { index, name ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(ByteArray(12 + index) { (index + 1).toByte() })
                zip.closeEntry()
            }
        }
        val expected = ZipFile(file).use { zip ->
            names.take(2).reversed().map { name ->
                zip.getEntry(name).let { VerifiedZipEntry(it.name, it.size, it.crc) }
            }
        }
        file.inputStream().channel.use { channel ->
            channel.position(5)
            assertEquals(expected, readVerifiedZipEntries(channel, names.take(2).reversed()))
            assertTrue(channel.isOpen)
            assertEquals(5L, channel.position())
            assertThrows(IOException::class.java) { readVerifiedZipEntries(channel, listOf("missing")) }
            assertEquals(5L, channel.position())
            assertThrows(IllegalArgumentException::class.java) { readVerifiedZipEntries(channel, listOf(names[0], names[0])) }
        }
    }

    @Test fun `directory entry is not eligible page`() {
        val file = temp.resolve("directory.cbz").toFile()
        ZipOutputStream(file.outputStream()).use {
            it.putNextEntry(ZipEntry("dir/"))
            it.closeEntry()
        }
        file.inputStream().channel.use {
            assertThrows(IOException::class.java) { readVerifiedZipEntries(it, listOf("dir/")) }
        }
    }
}
