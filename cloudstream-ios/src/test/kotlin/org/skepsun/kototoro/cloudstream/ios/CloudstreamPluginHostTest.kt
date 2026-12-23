package org.skepsun.kototoro.cloudstream.ios

import com.lagradost.cloudstream3.APIHolder
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.source.host.SourceHostPlugin
import org.skepsun.kototoro.source.host.SourceHostPluginKey
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Updating a loaded Cloudstream plugin: the running version serves until its replacement loaded and was recorded. */
class CloudstreamPluginHostTest {
    @TempDir
    lateinit var directory: Path

    private fun fixtureDex(): ByteArray {
        val fixture = System.getProperty("kototoro.cloudstream.fixture.cs3")?.let(Path::of)
        assumeTrue(fixture != null && Files.isRegularFile(fixture), "Android SDK with d8 is required to build the fixture plugin")
        return ZipFile(fixture!!.toFile()).use { zip -> zip.getInputStream(zip.getEntry("classes.dex")).readBytes() }
    }

    /** A `.cs3` of the fixture's classes whose manifest names [pluginClass]; [build] makes each archive's hash unique. */
    private fun archive(file: String, dex: ByteArray, pluginClass: String, build: String): SourceHostPlugin {
        val path = directory.resolve(file)
        ZipOutputStream(Files.newOutputStream(path)).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write("""{"requiresResources":false,"version":1,"pluginClassName":"$pluginClass","name":"FixtureRepo"}""".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("classes.dex")); zip.write(dex); zip.closeEntry()
            zip.putNextEntry(ZipEntry("build.txt")); zip.write(build.toByteArray()); zip.closeEntry()
        }
        return SourceHostPlugin(path.toString(), "FixtureRepo", MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path)).joinToString("") { "%02x".format(it) }, 1)
    }

    private fun providers() = synchronized(APIHolder.allProviders) { APIHolder.allProviders.count { it.name == "Fixture Stream" } }

    @Test
    fun `a failed update keeps the running version`() {
        val dex = fixtureDex()
        val host = CloudstreamPluginHost(directory.resolve("cache"), null, OkHttpClient(), null)
        try {
            val first = archive("first.cs3", dex, "fixture.cloudstream.BareFixturePlugin", "1")
            host.update(listOf(first))
            val name = host.sources().getValue(SourceHostPluginKey("CLOUDSTREAM", "FixtureRepo")).single().name
            assertTrue(host.owns(name))

            // The new version converts but its plugin class is missing: the old one keeps serving.
            val broken = archive("broken.cs3", dex, "fixture.cloudstream.Missing", "2")
            assertThrows(IOException::class.java) { host.update(listOf(broken)) }
            assertTrue(host.owns(name))
            assertFalse(host.differs(listOf(first)))

            // The new version loads, but its install record cannot be written: it goes, the old one stays.
            val second = archive("second.cs3", dex, "fixture.cloudstream.BareFixturePlugin", "3")
            assertThrows(IllegalStateException::class.java) { host.update(listOf(second)) { error("record not written") } }
            assertTrue(host.owns(name))
            assertFalse(host.differs(listOf(first)))
            assertEquals(1, providers())

            // A good update replaces it in one step, leaving one provider.
            host.update(listOf(second))
            assertFalse(host.differs(listOf(second)))
            assertTrue(host.owns(name))
            assertEquals(1, providers())
        } finally {
            host.close()
        }
        assertEquals(0, providers())
    }

    @Test
    fun `cleanup failing after a recorded switch keeps the new version running`() {
        val dex = fixtureDex()
        val cache = directory.resolve("cache")
        val host = CloudstreamPluginHost(cache, null, OkHttpClient(), null)
        val accessible = PosixFilePermissions.fromString("rwx------")
        try {
            val first = archive("first.cs3", dex, "fixture.cloudstream.BareFixturePlugin", "1")
            host.update(listOf(first))
            val name = host.sources().getValue(SourceHostPluginKey("CLOUDSTREAM", "FixtureRepo")).single().name

            // The record is written, then the converted-classes directory can no longer be listed: pruning fails.
            val second = archive("second.cs3", dex, "fixture.cloudstream.BareFixturePlugin", "2")
            host.update(listOf(second)) {
                Files.setPosixFilePermissions(cache, PosixFilePermissions.fromString("-wx------"))
            }
            assumeTrue(!Files.isReadable(cache), "running as a user that reads any directory")
            // The update still succeeded: the new version serves, in step with the record, and only one provider runs.
            assertFalse(host.differs(listOf(second)))
            assertTrue(host.owns(name))
            assertEquals(1, providers())

            // Removing it while cleanup keeps failing still unloads it.
            host.update(emptyList())
            assertFalse(host.owns(name))
            assertEquals(0, providers())
        } finally {
            if (Files.isDirectory(cache)) Files.setPosixFilePermissions(cache, accessible)
            host.close()
        }
    }
}
