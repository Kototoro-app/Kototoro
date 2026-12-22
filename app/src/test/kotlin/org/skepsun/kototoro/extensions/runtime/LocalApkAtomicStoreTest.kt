package org.skepsun.kototoro.extensions.runtime

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.io.IOException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class LocalApkAtomicStoreTest {

    @Test
    fun `atomic replace writes the complete new archive and removes temporary files`(@TempDir root: File) {
        val target = File(root, "pkg/example.apk")
        target.parentFile!!.mkdirs()
        target.writeText("old")
        target.setLastModified(1000L)
        target.setReadOnly()
        val source = File(root, "download.tmp").apply {
            writeText("new archive contents")
            setLastModified(2000L)
        }

        LocalApkExtensionSupport.replaceManagedApkAtomically(source, target)

        assertEquals("new archive contents", target.readText())
        assertEquals(2000L, target.lastModified())
        assertFalse(File(target.parentFile, "${target.name}.tmp").exists())
        assertFalse(File(target.parentFile, "${target.name}.bak").exists())
    }

    @Test
    fun `atomic replace keeps the previous archive when the source cannot be read`(@TempDir root: File) {
        val target = File(root, "example.apk").apply { writeText("old archive") }
        val missingSource = File(root, "missing.tmp")

        assertThrows(IOException::class.java) {
            LocalApkExtensionSupport.replaceManagedApkAtomically(missingSource, target)
        }

        assertEquals("old archive", target.readText())
        assertFalse(File(root, "example.apk.tmp").exists())
        assertFalse(File(root, "example.apk.bak").exists())
    }

    @Test
    fun `atomic replace fails before touching the old archive when its directory cannot be created`(
        @TempDir root: File,
    ) {
        val blockingFile = File(root, "not-a-directory").apply { writeText("file") }
        val target = File(blockingFile, "example.apk")
        val source = File(root, "download.tmp").apply { writeText("new") }

        assertThrows(IOException::class.java) {
            LocalApkExtensionSupport.replaceManagedApkAtomically(source, target)
        }

        assertEquals("file", blockingFile.readText())
        assertTrue(source.isFile)
    }

    @Test
    fun `storeManagedApk replaces the nested copy removes legacy direct archive and invalidates load cache`(
        @TempDir root: File,
    ) {
        val filesDir = File(root, "files").apply { mkdirs() }
        val cacheDir = File(root, "cache").apply { mkdirs() }
        val context = mockk<Context> {
            every { this@mockk.filesDir } returns filesDir
            every { codeCacheDir } returns cacheDir
        }
        val ecosystem = "mihon"
        val packageName = "eu.kanade.tachiyomi.extension.en.example"
        val managedRoot = File(File(filesDir, "extensions"), ecosystem).apply { mkdirs() }
        val legacyDirect = File(managedRoot, "$packageName.apk").apply { writeText("legacy") }
        val cacheFile = File(File(cacheDir, "extension_apk_cache"), "$ecosystem-$packageName.apk").apply {
            parentFile!!.mkdirs()
            writeText("stale cache")
        }
        val nested = File(File(managedRoot, packageName), "$packageName.apk").apply {
            parentFile!!.mkdirs()
            writeText("older nested")
        }
        val source = File(root, "download.tmp").apply { writeText("updated archive") }

        val result = LocalApkExtensionSupport.storeManagedApk(
            context = context,
            ecosystem = ecosystem,
            packageName = packageName,
            sourceFile = source,
        )

        assertEquals(nested.absoluteFile, result.absoluteFile)
        assertEquals("updated archive", nested.readText())
        assertFalse(legacyDirect.exists())
        assertFalse(cacheFile.exists())
        assertTrue(source.isFile)
    }

    @Test
    fun `storeManagedApk leaves the old managed copy untouched when validation never stores the source`(
        @TempDir root: File,
    ) {
        val filesDir = File(root, "files").apply { mkdirs() }
        val cacheDir = File(root, "cache").apply { mkdirs() }
        val context = mockk<Context> {
            every { this@mockk.filesDir } returns filesDir
            every { codeCacheDir } returns cacheDir
        }
        val packageName = "eu.kanade.tachiyomi.extension.en.example"
        val nested = File(File(File(File(filesDir, "extensions"), "mihon"), packageName), "$packageName.apk")
            .apply {
                parentFile!!.mkdirs()
                writeText("old managed")
            }
        val missingSource = File(root, "download.tmp")

        assertThrows(IOException::class.java) {
            LocalApkExtensionSupport.storeManagedApk(
                context = context,
                ecosystem = "mihon",
                packageName = packageName,
                sourceFile = missingSource,
            )
        }

        assertEquals("old managed", nested.readText())
    }
}
