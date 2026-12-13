package org.skepsun.kototoro.core.util.zip

import okio.FileSystem
import okio.Path.Companion.toOkioPath
import okio.buffer
import okio.openZip
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ZipEntryPathTest {

    @Test
    fun `a ZIP root has no entry name`() {
        for (value in listOf("", "/", "\\")) {
            assertEquals(ZIP_ROOT_PATH, value.toZipEntryPath())
            assertEquals("", value.toZipEntryPath().zipEntryName())
        }
    }

    @Test
    fun `listed names and fragments reopen nested ZIP entries across host separators`(@TempDir dir: File) {
        val file = dir.resolve("book.cbz")
        val name = "第 1 章/one #1.jpg"
        ZipOutputStream(file.outputStream()).use { output ->
            output.putNextEntry(ZipEntry(name))
            output.write("page".toByteArray())
            output.closeEntry()
        }
        FileSystem.SYSTEM.openZip(file.toOkioPath()).use { zip ->
            val page = zip.list(zip.list(ZIP_ROOT_PATH).single()).single()
            assertEquals(name, page.zipEntryName())
            for (fragment in listOf(name, "/$name", name.replace('/', '\\'), "\\$name")) {
                val path = fragment.toZipEntryPath()
                assertEquals(page, path)
                assertEquals("page", zip.source(path).buffer().use { it.readUtf8() })
            }
        }
    }
}
