package org.skepsun.kototoro.backups.webdav

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.backups.ui.periodical.RemoteNamespace

class WebDavBackupCatalogTest {
    private fun classify(vararg names: String) = WebDavBackupCatalog.classify(
        names.mapIndexed { index, name -> WebDavResource(name, index.toLong(), index.toLong()) },
    )

    @Test
    fun `generations retain prefixes versions and writer generations`() {
        val files = classify("kototoro-v7-a.zip", "kototoro-data-v8-a.zip", "kototoro-v2-data-v9-a.zip",
            "kototoro-v3-work-v10-a.zip")
        assertEquals(listOf(10, 9, 8, 7), files.map { it.dataVersion })
        assertEquals(listOf(3, 2, 1, 1), files.map { it.writerGeneration })
    }

    @Test
    fun `zip extension ignores case but generation prefixes remain case sensitive`() {
        val files = classify("KOTOTORO-v3-work-v8-a.ZIP", "other-v2-a.zip", "kototoro-v3-work-v8-a.txt", "plain.zip")
        assertEquals(3, files.size)
        assertEquals(listOf(null, 2, 3), files.map { it.dataVersion })
        assertEquals(listOf(RemoteNamespace.V1), files.map { it.namespace }.distinct())
    }

    @Test
    fun `strict version overflow does not fall back to another version`() {
        val files = classify("kototoro-v999999999999-v7-a.zip", "kototoro-v2-data-vbad-v8-a.zip",
            "kototoro-v3-work-vbad-v8-a.zip", "legacy-v8-a.zip")
        assertEquals(8, files.first().dataVersion)
        assertEquals(listOf(null, null, null), files.drop(1).map { it.dataVersion })
    }

    @Test
    fun `timestamps descend and equal timestamps are settled by version and name`() {
        val files = WebDavBackupCatalog.classify(
            listOf(WebDavResource("a.zip", 0, -1), WebDavResource("b.zip", 5, 2),
                WebDavResource("c.zip", 5, 3), WebDavResource("d.zip", -1, 4)),
        )
        assertEquals(listOf("c.zip", "b.zip", "a.zip", "d.zip"), files.map { it.name })
        assertEquals(-1L, files[2].size)

        val sameSecond = listOf("kototoro-v3-work-v10-a.zip", "kototoro-v3-work-v9-b.zip", "kototoro-v3-work-v9-a.zip")
        for (answer in listOf(sameSecond, sameSecond.reversed())) {
            val sorted = WebDavBackupCatalog.classify(answer.map { WebDavResource(it, 5, 1) })
            assertEquals(sameSecond, sorted.map { it.name })
            assertEquals(sameSecond.drop(1), WebDavBackupCatalog.retired(sorted, 1, RemoteNamespace.V3).map { it.name })
        }
    }

    @Test
    fun `latest prefers generation before date and handles fallback`() {
        val files = classify("kototoro-v3-work-v8-old.zip", "kototoro-v2-data-v7-new.zip", "kototoro-v9-newest.zip")
        assertEquals(RemoteNamespace.V3, WebDavBackupCatalog.latest(files)?.namespace)
        assertEquals(
            RemoteNamespace.V2,
            WebDavBackupCatalog.latest(files.filter { it.namespace != RemoteNamespace.V3 })?.namespace,
        )
        assertNull(WebDavBackupCatalog.latest(emptyList()))
    }

    @Test
    fun `retention only removes excess files from selected generation`() {
        val files = classify("kototoro-v3-work-v8-old.zip", "kototoro-v3-work-v8-new.zip", "kototoro-v2-data-v7-a.zip")
        assertEquals(listOf("kototoro-v3-work-v8-old.zip"),
            WebDavBackupCatalog.retired(files, 1, RemoteNamespace.V3).map { it.name })
        for (limit in listOf(-1, 0, 2, 9)) {
            assertEquals(emptyList<WebDavBackupFile>(), WebDavBackupCatalog.retired(files, limit, RemoteNamespace.V3))
        }
    }

    @Test
    fun `remote names preserve platform formatted timestamp`() {
        val patterns = listOf("kototoro-v8-20261002-231500-[0-9a-f]{8}\\.zip",
            "kototoro-v2-data-v8-20261002-231500-[0-9a-f]{8}\\.zip",
            "kototoro-v3-work-v8-20261002-231500-[0-9a-f]{8}\\.zip",
            "kototoro-pure-work-v8-20261002-231500-[0-9a-f]{8}\\.purebk")
        RemoteNamespace.entries.zip(patterns) { namespace, pattern ->
            val name = WebDavBackupCatalog.remoteName(8, namespace, "20261002-231500")
            assertTrue(Regex(pattern).matches(name), name)
            val file = classify(name).single()
            assertEquals(namespace, file.namespace)
            assertEquals(8, file.dataVersion)
        }
    }

    @Test
    fun `two devices uploading in the same second do not share a name`() {
        for (namespace in RemoteNamespace.entries) {
            val names = List(50) { WebDavBackupCatalog.remoteName(8, namespace, "20261002-231500") }
            assertEquals(50, names.toSet().size)
        }
    }

    /** Copied from the apps up to 2.8.2, on Android and the desktop: the start gives generation and version. */
    @Test
    fun `released apps read the version of a name with a random end`() {
        repeat(200) {
            val name = WebDavBackupCatalog.remoteName(12, RemoteNamespace.V3, "20261002-231500")
            assertTrue(name.endsWith(".zip", ignoreCase = true) && name.startsWith("kototoro-v3-work-v"))
            assertEquals("12", Regex("^kototoro-v3-work-v([0-9]+)-").find(name)?.groupValues?.get(1))
            val old = WebDavBackupCatalog.remoteName(12, RemoteNamespace.V1, "20261002-231500")
            assertEquals("12", Regex("-v([0-9]+)-").find(old)?.groupValues?.get(1))
        }
    }

    @Test
    fun `endpoint preserves shared directory and percent encoded names`() {
        val endpoint = WebDavEndpoint("https://fixture.test/base///", "/backup/path/")
        assertEquals("https://fixture.test/base/backup/path/", endpoint.url())
        assertEquals("https://fixture.test/base/backup/path/a%20b.zip", endpoint.url("a%20b.zip"))
        assertEquals("https://fixture.test/", WebDavEndpoint("https://fixture.test/", "").url())
    }

    @Test
    fun `a Pure backup is its own category`() {
        val files = classify("kototoro-v3-work-v8-a.zip", "kototoro-pure-work-v9-old.purebk", "kototoro-pure-work-v10-new.purebk")
        assertEquals(listOf(RemoteNamespace.PURE, RemoteNamespace.PURE, RemoteNamespace.V3), files.map { it.namespace })
        assertEquals(listOf(10, 9, 8), files.map { it.dataVersion })
        assertEquals(listOf("kototoro-pure-work-v9-old.purebk"),
            WebDavBackupCatalog.retired(files, 1, RemoteNamespace.PURE).map { it.name })
        assertEquals(emptyList<WebDavBackupFile>(), WebDavBackupCatalog.retired(files, 1, RemoteNamespace.V3))
        assertEquals("kototoro-v3-work-v8-a.zip", WebDavBackupCatalog.latest(files)?.name)
        assertEquals(listOf("kototoro-v3-work-v8-a.zip"), WebDavBackupCatalog.withoutPure(files).map { it.name })
        assertNull(WebDavBackupCatalog.latest(classify("kototoro-pure-work-v9-a.purebk")))
    }

    /** The rules of every full app released before Kototoro Pure had its own name; they cannot be changed any more. */
    @Test
    fun `released full apps never see a Pure backup`() {
        val name = WebDavBackupCatalog.remoteName(8, RemoteNamespace.PURE, "20261002-231500")
        assertTrue(name.startsWith("kototoro-pure-work-v8-20261002-231500-") && name.endsWith(".purebk"), name)
        assertEquals(false, name.endsWith(".zip", ignoreCase = true))
        assertEquals(false, name.startsWith("kototoro-v3-work-v"))
        assertEquals(false, name.startsWith("kototoro-v2-data-v"))
    }
}
