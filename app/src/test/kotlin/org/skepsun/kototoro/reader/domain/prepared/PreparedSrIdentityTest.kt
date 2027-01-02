package org.skepsun.kototoro.reader.domain.prepared

import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class PreparedSrIdentityTest {
    @TempDir lateinit var temp: Path

    @Test fun `single work archive rewrite does not invalidate unchanged chapter`() {
        val file = temp.resolve("synthetic.cbz").toFile()
        fun zip(chapter: String, other: String) {
            ZipOutputStream(file.outputStream()).use {
                for ((name, text) in listOf("1/a.jpg" to chapter, "1/b.jpg" to "page 2", "2/a.jpg" to other)) {
                    it.putNextEntry(ZipEntry(name))
                    it.write(text.toByteArray())
                    it.closeEntry()
                }
            }
        }
        val names = listOf("1/a.jpg", "1/b.jpg")
        zip("page 1", "old")
        val first = PreparedSrIdentity.fromFileZip(file, names)
        zip("page 1", "unrelated append/rewrite")
        assertEquals(first, PreparedSrIdentity.fromFileZip(file, names))
        assertNotEquals(first.fingerprint, PreparedSrIdentity.fromFileZip(file, names.reversed()).fingerprint)
        zip("page X", "unchanged")
        assertNotEquals(first.fingerprint, PreparedSrIdentity.fromFileZip(file, names).fingerprint)
        assertThrows(IllegalStateException::class.java) {
            PreparedSrIdentity.fromFileZip(file, listOf("missing"))
        }
    }

    @Test fun `sources archive URI and all recipe fields separate identities`() {
        val a = PreparedSrIdentity.owner("source:A", 3, 4)
        assertNotEquals(a, PreparedSrIdentity.owner("source:B", 3, 4))
        assertNotEquals(a, PreparedSrIdentity.owner("source:A", 3, 5))
        val entries = listOf(PreparedSrIdentity.Entry("a.jpg", 10, 25))
        assertNotEquals(
            PreparedSrIdentity.fromEntries("content://fixture/a", entries),
            PreparedSrIdentity.fromEntries("content://fixture/b", entries),
        )
        val recipe = PreparedSrIdentity.recipe("engine", "revisionA", 2, 1, 92, "encoder-v1")
        assertNotEquals(recipe, PreparedSrIdentity.recipe("engine", "revisionB", 2, 1, 92, "encoder-v1"))
        assertNotEquals(recipe, PreparedSrIdentity.recipe("engine", "revisionA", 2, 1, 93, "encoder-v1"))
        assertThrows(IllegalArgumentException::class.java) {
            PreparedSrIdentity.fromEntries("content://fixture/a", entries + entries)
        }
    }
}
